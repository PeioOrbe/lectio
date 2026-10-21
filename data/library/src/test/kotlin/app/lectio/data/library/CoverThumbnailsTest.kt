package app.lectio.data.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.longs.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import java.io.ByteArrayOutputStream
import java.util.Random
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La miniatura de la portada (G593), con los gráficos nativos de Robolectric: descodifica y codifica de
 * verdad, así que lo que se comprueba es el JPEG que saldría en el móvil, no un doble. Y sus tres topes
 * (A16): las medidas por los dos lados, los bytes del JPEG y la memoria de descodificarla.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverThumbnailsTest {

    /** Una portada grande baja a 240 × 360 con su proporción, en JPEG. */
    @Test
    fun unaPortadaGrandeBajaA240PxConSuProporcionEnJpeg() {
        val thumbnail = CoverThumbnails.encode(png(960, 1_440)).shouldNotBeNull()
        isJpeg(thumbnail) shouldBe true
        sizeOf(thumbnail) shouldBe (240 to 360)
    }

    /** Muy grande y apaisada: se descodifica reducida (inSampleSize) y la proporción sale de la original. */
    @Test
    fun unaPortadaMuyGrandeConservaLaProporcionDeLaOriginal() {
        // a 1/8 se descodifica a 250 × 124, porque la división trunca, y con esas medidas saldrían 119 de alto;
        // con las originales, 999 × 240 / 2.000, son 120
        sizeOf(CoverThumbnails.encode(png(2_000, 999)).shouldNotBeNull()) shouldBe (240 to 120)
        sizeOf(CoverThumbnails.encode(png(1_000, 3_000), maxWidthPx = 100).shouldNotBeNull()) shouldBe (100 to 300)
    }

    /**
     * El alto también tiene tope (A16): una tira alta y estrecha baja hasta 360 de alto, y no se queda con su
     * ancho y 6.000 de alto, que es lo que daba acotar solo el ancho. Y una apaisada sigue mandando por el ancho.
     */
    @Test
    fun unaTiraAltaBajaHastaElAltoMaximo() {
        sizeOf(CoverThumbnails.encode(png(100, 6_000)).shouldNotBeNull()) shouldBe (6 to 360)
        sizeOf(CoverThumbnails.encode(png(300, 900)).shouldNotBeNull()) shouldBe (120 to 360)
        sizeOf(CoverThumbnails.encode(png(6_000, 100)).shouldNotBeNull()) shouldBe (240 to 4)
    }

    /** Nunca agranda: una que ya cabe se queda con sus medidas, también si cabe justa. */
    @Test
    fun unaPortadaQueCabeNoSeAgranda() {
        sizeOf(CoverThumbnails.encode(png(120, 180)).shouldNotBeNull()) shouldBe (120 to 180)
        sizeOf(CoverThumbnails.encode(png(240, 360)).shouldNotBeNull()) shouldBe (240 to 360)
        sizeOf(CoverThumbnails.encode(png(30, 360)).shouldNotBeNull()) shouldBe (30 to 360)
    }

    /** El JPEG no tiene alfa: lo transparente sale blanco y no negro. */
    @Test
    fun loTransparenteSaleBlanco() {
        val thumbnail = CoverThumbnails.encode(png(480, 720, Color.TRANSPARENT)).shouldNotBeNull()
        val pixel = BitmapFactory.decodeByteArray(thumbnail, 0, thumbnail.size).getPixel(120, 180)
        withClue(Integer.toHexString(pixel)) {
            Color.red(pixel) shouldBeGreaterThan 240
            Color.green(pixel) shouldBeGreaterThan 240
            Color.blue(pixel) shouldBeGreaterThan 240
        }
    }

    /** Y el color de una portada opaca se conserva, dentro de lo que pierde el JPEG. */
    @Test
    fun elColorDeUnaPortadaOpacaSeConserva() {
        val thumbnail = CoverThumbnails.encode(png(480, 720, Color.rgb(30, 60, 200))).shouldNotBeNull()
        val pixel = BitmapFactory.decodeByteArray(thumbnail, 0, thumbnail.size).getPixel(120, 180)
        withClue(Integer.toHexString(pixel)) {
            (Color.red(pixel) in 20..40) shouldBe true
            (Color.green(pixel) in 50..70) shouldBe true
            (Color.blue(pixel) in 190..210) shouldBe true
        }
    }

    /**
     * El JPEG no pasa nunca del tope de bytes (A16). Con ruido, que es lo que peor comprime: si a la calidad
     * pedida no cabe, se baja la calidad hasta que cabe; y si ni a la más baja cabe, no hay miniatura, nunca
     * una que pase del tope. Los tamaños salen del propio codificador, así que no dependen de su versión.
     */
    @Test
    fun elJpegNoPasaDelTopeDeBytesYBajaLaCalidadParaCaber() {
        val noise = noisePng(240, 360)
        val atQuality = CoverThumbnails.encode(noise, maxBytes = Int.MAX_VALUE).shouldNotBeNull()
        val atFloor = CoverThumbnails.encode(
            noise,
            quality = CoverThumbnails.MIN_QUALITY,
            maxBytes = Int.MAX_VALUE,
        ).shouldNotBeNull()
        withClue("${atQuality.size} bytes a ${CoverThumbnails.QUALITY}; ${atFloor.size} a la más baja") {
            atFloor.size shouldBeLessThan atQuality.size
        }

        val cap = (atQuality.size + atFloor.size) / 2
        val capped = CoverThumbnails.encode(noise, maxBytes = cap).shouldNotBeNull()
        capped.size shouldBeLessThanOrEqual cap
        isJpeg(capped) shouldBe true
        sizeOf(capped) shouldBe (240 to 360)

        // ni a la calidad más baja cabe: sin miniatura, o una que cabe, pero nunca una que pase
        listOf(atFloor.size - 1, 1).forEach { tight ->
            val result = CoverThumbnails.encode(noise, maxBytes = tight)
            withClue(tight) { (result == null || result.size <= tight) shouldBe true }
        }
        CoverThumbnails.encode(noise, maxBytes = 1).shouldBeNull()
        CoverThumbnails.encode(noise)?.let { it.size shouldBeLessThanOrEqual CoverThumbnails.MAX_BYTES }
    }

    /** Una portada normal cabe de sobra en el tope por defecto, a la calidad por defecto. */
    @Test
    fun unaPortadaNormalCabeEnElTopePorDefecto() {
        val cover = png(960, 1_440, Color.rgb(30, 60, 200))
        val thumbnail = CoverThumbnails.encode(cover).shouldNotBeNull()
        thumbnail.size shouldBeLessThanOrEqual CoverThumbnails.MAX_BYTES
        // a la calidad por defecto, sin bajarla: la misma que sin tope
        thumbnail.size shouldBe CoverThumbnails.encode(cover, maxBytes = Int.MAX_VALUE).shouldNotBeNull().size
    }

    /** Lo que no es una imagen da null: el libro se queda sin portada, sin fallar la importación. */
    @Test
    fun loQueNoEsUnaImagenDaNull() {
        CoverThumbnails.encode(ByteArray(0)).shouldBeNull()
        CoverThumbnails.encode("<svg xmlns='http://www.w3.org/2000/svg'/>".toByteArray()).shouldBeNull()
        CoverThumbnails.encode(ByteArray(64) { it.toByte() }).shouldBeNull()
    }

    @Test
    fun medidasCalidadYTopeImposiblesSonUnError() {
        shouldThrow<IllegalArgumentException> { CoverThumbnails.encode(png(10, 10), maxWidthPx = 0) }
        shouldThrow<IllegalArgumentException> { CoverThumbnails.encode(png(10, 10), maxHeightPx = 0) }
        shouldThrow<IllegalArgumentException> { CoverThumbnails.encode(png(10, 10), quality = 101) }
        shouldThrow<IllegalArgumentException> { CoverThumbnails.encode(png(10, 10), quality = -1) }
        shouldThrow<IllegalArgumentException> { CoverThumbnails.encode(png(10, 10), maxBytes = 0) }
    }

    /**
     * La reducción de `BitmapFactory` deja la imagen **al menos** de las medidas pedidas, por los dos lados: la
     * final siempre baja. Y es la mayor que lo cumple.
     */
    @Test
    fun laReduccionPreviaNoBajaNuncaDeLasMedidasPedidas() {
        listOf(
            // el ancho manda (el alto no aprieta)
            listOf(2_000, 100_000, 240, 1, 8), // 2.000 / 8 = 250 ≥ 240; / 16 = 125 < 240
            listOf(960, 100_000, 240, 1, 4),
            listOf(959, 100_000, 240, 1, 2),
            listOf(479, 100_000, 240, 1, 1),
            listOf(240, 100_000, 240, 1, 1),
            listOf(100, 100_000, 240, 1, 1),
            // el alto manda
            listOf(100_000, 2_000, 1, 240, 8),
            listOf(100_000, 359, 1, 360, 1),
            // los dos a la vez: la tira de 100 × 6.000 hacia 6 × 360
            listOf(100, 6_000, 6, 360, 16),
            listOf(960, 1_440, 240, 360, 4),
        ).forEach { row ->
            val width = row[0]
            val height = row[1]
            val targetWidth = row[2]
            val targetHeight = row[3]
            withClue("$width × $height hacia $targetWidth × $targetHeight") {
                CoverThumbnails.sampleSize(width, height, targetWidth, targetHeight) shouldBe row[4]
            }
        }
    }

    /**
     * Lo que se niega antes de descodificar (A16): una imagen sin medidas, una de más de 100 megapíxeles y una
     * tira tan estrecha que reducirla no la acorta y descodificarla pediría más de dieciséis recuadros.
     */
    @Test
    fun loQueNoCabeEnMemoriaSeNiegaSinDescodificarlo() {
        CoverThumbnails.planOf(0, 100, 240, 360).shouldBeNull()
        CoverThumbnails.planOf(-1, -1, 240, 360).shouldBeNull()
        CoverThumbnails.planOf(20_000, 20_000, 240, 360).shouldBeNull()
        CoverThumbnails.planOf(10_000, 10_001, 240, 360).shouldBeNull()
        CoverThumbnails.planOf(1, 2_000_000, 240, 360).shouldBeNull()
        CoverThumbnails.planOf(Int.MAX_VALUE, Int.MAX_VALUE, 240, 360).shouldBeNull()

        // justo en los topes, se admite
        CoverThumbnails.planOf(10_000, 10_000, 240, 360) shouldBe CoverThumbnails.Plan(240, 240, 32)
        CoverThumbnails.planOf(1, 1_382_400, 240, 360) shouldBe CoverThumbnails.Plan(1, 360, 1)
        CoverThumbnails.planOf(1, 1_382_401, 240, 360).shouldBeNull()
    }

    /**
     * Para cualquier imagen de hasta 10.000 px por lado: la miniatura cabe en el recuadro, nunca agranda,
     * conserva la proporción salvo el redondeo de un lado, la reducción previa no baja de la miniatura y es la
     * mayor que lo cumple, y lo descodificado no pasa del tope de memoria.
     */
    @Test
    fun elPlanCabeNoAgrandaYConservaLaProporcion() = runTest {
        val config = PropTestConfig(seed = 20_261_016, iterations = 2_000)
        val side = Arb.int(1..10_000)
        // recuadros de 100 a 400 px por lado: con uno de 1 × 1, una tira de 1 × 10.000 sí pasaría del tope
        val box = Arb.int(100..400)
        checkAll(config, side, side, box, box) { width, height, maxWidth, maxHeight ->
            val plan = CoverThumbnails.planOf(width, height, maxWidth, maxHeight).shouldNotBeNull()
            withClue("$width × $height en $maxWidth × $maxHeight: $plan") {
                plan.width shouldBeLessThanOrEqual min(maxWidth, width)
                plan.height shouldBeLessThanOrEqual min(maxHeight, height)
                plan.width shouldBeGreaterThanOrEqual 1
                plan.height shouldBeGreaterThanOrEqual 1
                // un lado toca su tope, o la imagen ya cabía y se queda como está
                val touchesBox = plan.width == maxWidth || plan.height == maxHeight
                val fits = width <= maxWidth && height <= maxHeight
                val unchanged = fits && plan == CoverThumbnails.Plan(width, height, 1)
                (touchesBox || unchanged) shouldBe true
                // la proporción, salvo medio píxel del lado que se calcula (o el píxel mínimo)
                val skew = abs(plan.width.toLong() * height - plan.height.toLong() * width)
                skew shouldBeLessThanOrEqual max(width, height).toLong()
                // la reducción previa: no baja de la miniatura, y doblarla bajaría por algún lado
                width / plan.sampleSize shouldBeGreaterThanOrEqual plan.width
                height / plan.sampleSize shouldBeGreaterThanOrEqual plan.height
                val doubled = plan.sampleSize * 2
                (width / doubled < plan.width || height / doubled < plan.height) shouldBe true
            }
        }
    }

    private fun png(
        width: Int,
        height: Int,
        color: Int = Color.rgb(200, 40, 40),
    ): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    /** Ruido de color con semilla fija: lo que peor comprime un JPEG. */
    private fun noisePng(
        width: Int,
        height: Int,
    ): ByteArray {
        val random = Random(20_261_016L)
        val pixels = IntArray(width * height) {
            Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256))
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    /** Las dos primeras marcas de un JPEG: SOI (FF D8) y el inicio de la siguiente (FF). */
    private fun isJpeg(bytes: ByteArray): Boolean =
        bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()

    private fun sizeOf(image: ByteArray): Pair<Int, Int> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(image, 0, image.size, bounds)
        return bounds.outWidth to bounds.outHeight
    }
}
