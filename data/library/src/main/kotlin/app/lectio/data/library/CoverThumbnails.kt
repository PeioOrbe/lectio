package app.lectio.data.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * La miniatura de una portada (G593): la imagen que trae el libro, reducida hasta caber en
 * [MAX_WIDTH_PX] × [MAX_HEIGHT_PX] con su proporción y guardada en JPEG, que es lo que se guarda en
 * `covers/{contentHash}.jpg`. La portada de un EPUB puede ser una foto de varios megapíxeles y la
 * biblioteca la pinta a 48 dp; guardarla entera llenaría la copia de la nube, que se la lleva (docs/03
 * §5.1) y que, si pasa de 25 MB, deja sin respaldo `lectio.db` entera.
 *
 * Por eso hay **tres topes**, y no solo el ancho:
 *
 * - **Las medidas**: el ancho y el alto, los dos. Una tira de 1.200 × 24.000 sale de 18 × 360, no de
 *   240 × 4.800.
 * - **Los bytes**: el JPEG no pasa nunca de [MAX_BYTES]. Si a [QUALITY] pasa, se baja la calidad de 10 en 10
 *   hasta [MIN_QUALITY]; si ni así cabe, no hay miniatura. G593 calculó unos 30 KB por portada; lo que lo
 *   garantiza es este tope y no la calidad, que con una imagen muy detallada da más.
 * - **La memoria**: la imagen se descodifica ya reducida (`inSampleSize`, de los dos lados), y una que pase
 *   de [MAX_SOURCE_PIXELS] o que, aun reducida, ocupara más de [MAX_DECODED_AREAS] veces el recuadro
 *   [MAX_WIDTH_PX] × [MAX_HEIGHT_PX] —una tira tan estrecha que reducirla no la acorta— da null **sin
 *   descodificarla**.
 *
 * Las medidas, la calidad y los topes son conjeturas 🟦 (G593): la fila de la biblioteca la pinta a 48 dp,
 * que son 126 px a 420 dpi, y lo que pidan la ficha y la tableta (G618) se mira con ellas delante.
 *
 * Nunca **agranda**: una portada que ya cabe se guarda con sus medidas, porque agrandarla pesaría más sin
 * verse mejor. Lo transparente sale **blanco**, porque el JPEG no tiene canal alfa y sin fondo saldría
 * negro. Y lo que no es una imagen que Android sepa leer da null: el libro se queda sin portada, que es lo
 * que la biblioteca ya sabe pintar. Lo mismo si Android no consigue escribir el JPEG.
 */
object CoverThumbnails {
    const val MAX_WIDTH_PX: Int = 240
    const val MAX_HEIGHT_PX: Int = 360
    const val QUALITY: Int = 80

    /** La calidad más baja a la que se intenta caber en [MAX_BYTES]. */
    const val MIN_QUALITY: Int = 40

    /** 40 KB: la miniatura más pesada que se guarda. */
    const val MAX_BYTES: Int = 40 * 1_024

    /** 100 megapíxeles: muy por encima de cualquier portada; una imagen mayor solo tardaría en descodificarse. */
    const val MAX_SOURCE_PIXELS: Long = 100_000_000L

    /**
     * Cuántas veces el área del recuadro de la miniatura puede ocupar la imagen descodificada. Reducida de los
     * dos lados, una portada normal queda por debajo de cuatro —menos del doble por lado, salvo el redondeo—;
     * pasar de dieciséis pide una tira cuyo lado corto se queda en muy pocos píxeles, que la reducción no
     * puede partir. Con el recuadro por defecto, dieciséis son 1,4 megapíxeles, unos 5,5 MB.
     */
    const val MAX_DECODED_AREAS: Int = 16

    private const val MAX_QUALITY = 100
    private const val QUALITY_STEP = 10

    fun encode(
        image: ByteArray,
        maxWidthPx: Int = MAX_WIDTH_PX,
        maxHeightPx: Int = MAX_HEIGHT_PX,
        quality: Int = QUALITY,
        maxBytes: Int = MAX_BYTES,
    ): ByteArray? {
        require(maxWidthPx > 0 && maxHeightPx > 0) { "medidas imposibles: $maxWidthPx × $maxHeightPx" }
        require(quality in 0..MAX_QUALITY) { "calidad fuera de 0–100: $quality" }
        require(maxBytes > 0) { "tope de bytes imposible: $maxBytes" }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(image, 0, image.size, bounds)
        val plan = planOf(bounds.outWidth, bounds.outHeight, maxWidthPx, maxHeightPx)
        val decoded = plan?.let {
            val options = BitmapFactory.Options().apply { inSampleSize = it.sampleSize }
            BitmapFactory.decodeByteArray(image, 0, image.size, options)
        }
        return if (plan != null && decoded != null) thumbnailOf(decoded, plan, quality, maxBytes) else null
    }

    /**
     * Cómo reducir una imagen de [sourceWidth] × [sourceHeight] para que quepa en [maxWidth] × [maxHeight]:
     * las medidas de la miniatura, con la proporción de la original, y el `inSampleSize` con que
     * descodificarla. null si no tiene medidas —Android no la supo leer—, si pasa de [MAX_SOURCE_PIXELS] o si
     * descodificarla pediría más de [MAX_DECODED_AREAS] veces el área de [maxWidth] × [maxHeight].
     *
     * Cabe por el lado que más aprieta: el ancho si `maxWidth / sourceWidth` es la menor de las dos razones, el
     * alto si no. El otro lado sale de las medidas **originales**, no de las de la imagen ya reducida, que
     * pierden los restos de cada mitad; y nunca baja de 1 px.
     */
    internal fun planOf(
        sourceWidth: Int,
        sourceHeight: Int,
        maxWidth: Int,
        maxHeight: Int,
    ): Plan? {
        val readable = sourceWidth > 0 && sourceHeight > 0 && sourceWidth.toLong() * sourceHeight <= MAX_SOURCE_PIXELS
        if (!readable) return null
        val fits = sourceWidth <= maxWidth && sourceHeight <= maxHeight
        val widthBound = maxWidth.toLong() * sourceHeight <= maxHeight.toLong() * sourceWidth
        val width = when {
            fits -> sourceWidth
            widthBound -> maxWidth
            else -> max(1, (sourceWidth.toDouble() * maxHeight / sourceHeight).roundToInt())
        }
        val height = when {
            fits -> sourceHeight
            widthBound -> max(1, (sourceHeight.toDouble() * maxWidth / sourceWidth).roundToInt())
            else -> maxHeight
        }
        val sample = sampleSize(sourceWidth, sourceHeight, width, height)
        val decodedPixels = ceilDiv(sourceWidth, sample) * ceilDiv(sourceHeight, sample)
        return Plan(width, height, sample).takeIf {
            decodedPixels <= MAX_DECODED_AREAS.toLong() * maxWidth * maxHeight
        }
    }

    /** Las medidas de la miniatura y el `inSampleSize` con que se descodifica la original ([planOf]). */
    internal data class Plan(
        val width: Int,
        val height: Int,
        val sampleSize: Int,
    )

    /**
     * El `inSampleSize` de `BitmapFactory`: la mayor potencia de dos que deja la imagen **al menos** tan ancha
     * como [targetWidth] y tan alta como [targetHeight], para que la reducción final sea siempre hacia abajo.
     * 1 si ya es más pequeña por alguno de los dos lados.
     */
    internal fun sampleSize(
        width: Int,
        height: Int,
        targetWidth: Int,
        targetHeight: Int,
    ): Int {
        var sample = 1
        while (width / (sample * 2) >= targetWidth && height / (sample * 2) >= targetHeight) sample *= 2
        return sample
    }

    /**
     * Las calidades que se prueban, de [quality] hacia abajo de 10 en 10 sin pasar de [MIN_QUALITY], que es la
     * última. Una [quality] que ya está por debajo de [MIN_QUALITY] se prueba sola.
     */
    internal fun qualitiesFrom(quality: Int): Sequence<Int> = generateSequence(quality) { previous ->
        if (previous > MIN_QUALITY) max(MIN_QUALITY, previous - QUALITY_STEP) else null
    }

    /**
     * La miniatura de [decoded], que ya viene reducida por `inSampleSize`, a las medidas de [plan] y en el
     * primer JPEG de [qualitiesFrom] que no pase de [maxBytes]; null si ninguno cabe.
     */
    private fun thumbnailOf(
        decoded: Bitmap,
        plan: Plan,
        quality: Int,
        maxBytes: Int,
    ): ByteArray? {
        val thumbnail = Bitmap.createBitmap(plan.width, plan.height, Bitmap.Config.ARGB_8888)
        return try {
            Canvas(thumbnail).apply {
                drawColor(Color.WHITE)
                drawBitmap(decoded, null, Rect(0, 0, plan.width, plan.height), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            // el primero que cabe; si Android no consigue escribir uno, null y no se prueba otro
            qualitiesFrom(quality).map { jpegOf(thumbnail, it) }.firstOrNull { it == null || it.size <= maxBytes }
        } finally {
            decoded.recycle()
            thumbnail.recycle()
        }
    }

    private fun jpegOf(
        bitmap: Bitmap,
        quality: Int,
    ): ByteArray? {
        val out = ByteArrayOutputStream()
        return if (bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) out.toByteArray() else null
    }

    private fun ceilDiv(
        dividend: Int,
        divisor: Int,
    ): Long = (dividend.toLong() + divisor - 1) / divisor
}
