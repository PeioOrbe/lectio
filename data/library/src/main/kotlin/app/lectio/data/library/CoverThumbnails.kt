package app.lectio.data.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * La miniatura de una portada (G593): la imagen que trae el libro, reducida a [WIDTH_PX] de ancho y
 * guardada en JPEG, que es lo que se guarda en `covers/{contentHash}.jpg`. La portada de un EPUB puede
 * ser una foto de varios megapíxeles y la biblioteca la pinta a 48 dp; guardarla entera llenaría la copia
 * de la nube, que se la lleva (docs/03 §5.1), y una miniatura de unos 30 KB no.
 *
 * Los 240 px y la calidad 80 son conjeturas 🟦 (G593): la fila de la biblioteca la pinta a 48 dp, que son
 * 126 px a 420 dpi, y lo que pidan la ficha y la tableta (G618) se mira con ellas delante.
 *
 * Nunca **agranda**: una portada más estrecha que [WIDTH_PX] se guarda con su ancho, porque agrandarla
 * pesaría más sin verse mejor. Lo transparente sale **blanco**, porque el JPEG no tiene canal alfa y sin
 * fondo saldría negro. Y lo que no es una imagen que Android sepa leer da null: el libro se queda sin
 * portada, que es lo que la biblioteca ya sabe pintar. Lo mismo si Android no consigue escribir el JPEG.
 */
object CoverThumbnails {
    const val WIDTH_PX: Int = 240
    const val QUALITY: Int = 80

    private const val MAX_QUALITY = 100

    fun encode(
        image: ByteArray,
        widthPx: Int = WIDTH_PX,
        quality: Int = QUALITY,
    ): ByteArray? {
        require(widthPx > 0) { "ancho imposible: $widthPx" }
        require(quality in 0..MAX_QUALITY) { "calidad fuera de 0–100: $quality" }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(image, 0, image.size, bounds)
        val decoded = if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            // ya reducida a la mitad tantas veces como quepa sin bajar del ancho pedido
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, widthPx) }
            BitmapFactory.decodeByteArray(image, 0, image.size, options)
        } else {
            null
        }
        return decoded?.let { thumbnailOf(it, bounds.outWidth, bounds.outHeight, widthPx, quality) }
    }

    /**
     * La miniatura de [decoded], que ya viene reducida por `inSampleSize`: la proporción sale de las medidas
     * [originalWidth] × [originalHeight], porque las de la reducida pierden los restos de cada mitad.
     */
    private fun thumbnailOf(
        decoded: Bitmap,
        originalWidth: Int,
        originalHeight: Int,
        widthPx: Int,
        quality: Int,
    ): ByteArray? {
        val width = min(widthPx, originalWidth)
        val height = max(1, (originalHeight.toDouble() * width / originalWidth).roundToInt())
        val thumbnail = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return try {
            Canvas(thumbnail).apply {
                drawColor(Color.WHITE)
                drawBitmap(decoded, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            val out = ByteArrayOutputStream()
            if (thumbnail.compress(Bitmap.CompressFormat.JPEG, quality, out)) out.toByteArray() else null
        } finally {
            decoded.recycle()
            thumbnail.recycle()
        }
    }

    /**
     * El `inSampleSize` de `BitmapFactory`: la mayor potencia de dos que deja la imagen **al menos** tan
     * ancha como [targetWidth], para que la reducción final sea siempre hacia abajo. 1 si ya es más estrecha.
     */
    internal fun sampleSize(
        width: Int,
        targetWidth: Int,
    ): Int {
        var sample = 1
        while (width / (sample * 2) >= targetWidth) sample *= 2
        return sample
    }
}
