package app.lectio.data.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.io.ByteArrayOutputStream
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La miniatura de la portada (G593), con los gráficos nativos de Robolectric: descodifica y codifica de
 * verdad, así que lo que se comprueba es el JPEG que saldría en el móvil, no un doble.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverThumbnailsTest {

    /** Una portada grande baja a 240 px de ancho con su proporción, en JPEG. */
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
        sizeOf(CoverThumbnails.encode(png(1_000, 3_000), widthPx = 100).shouldNotBeNull()) shouldBe (100 to 300)
    }

    /** Nunca agranda: una más estrecha que el ancho pedido se queda con el suyo. */
    @Test
    fun unaPortadaEstrechaNoSeAgranda() {
        sizeOf(CoverThumbnails.encode(png(120, 180)).shouldNotBeNull()) shouldBe (120 to 180)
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

    /** Lo que no es una imagen da null: el libro se queda sin portada, sin fallar la importación. */
    @Test
    fun loQueNoEsUnaImagenDaNull() {
        CoverThumbnails.encode(ByteArray(0)).shouldBeNull()
        CoverThumbnails.encode("<svg xmlns='http://www.w3.org/2000/svg'/>".toByteArray()).shouldBeNull()
        CoverThumbnails.encode(ByteArray(64) { it.toByte() }).shouldBeNull()
    }

    @Test
    fun anchoYCalidadImposiblesSonUnError() {
        shouldThrow<IllegalArgumentException> { CoverThumbnails.encode(png(10, 10), widthPx = 0) }
        shouldThrow<IllegalArgumentException> { CoverThumbnails.encode(png(10, 10), quality = 101) }
        shouldThrow<IllegalArgumentException> { CoverThumbnails.encode(png(10, 10), quality = -1) }
    }

    /** La reducción de `BitmapFactory` deja la imagen **al menos** del ancho pedido: la final siempre baja. */
    @Test
    fun laReduccionPreviaNoBajaNuncaDelAnchoPedido() {
        listOf(
            2_000 to 8, // 2.000 / 8 = 250 ≥ 240; / 16 = 125 < 240
            960 to 4,
            959 to 2,
            480 to 2,
            479 to 1,
            240 to 1,
            100 to 1,
        ).forEach { (width, sample) ->
            withClue(width) { CoverThumbnails.sampleSize(width, 240) shouldBe sample }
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

    /** Las dos primeras marcas de un JPEG: SOI (FF D8) y el inicio de la siguiente (FF). */
    private fun isJpeg(bytes: ByteArray): Boolean =
        bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()

    private fun sizeOf(image: ByteArray): Pair<Int, Int> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(image, 0, image.size, bounds)
        return bounds.outWidth to bounds.outHeight
    }
}
