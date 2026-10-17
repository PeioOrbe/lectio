package app.lectio.data.strength.camera

import java.nio.ByteBuffer
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * El color de un disco leído con la cámara frontal (fase 12, capa E, G769): el recuadro donde se lee, su media y los
 * fotogramas que cuentan. Es lo que se prueba sin CameraX (`ColorSamplingTest`); el pegamento —enlazar el
 * `ImageAnalysis` y darle sus fotogramas— está en `StrengthCameraController` y `ColorReading`, y se prueba en la
 * tableta.
 */

/**
 * El recuadro donde se lee el color de un disco (G769), **el mismo que pinta el encuadre**: un cuadrado **centrado** en
 * el fotograma, de lado [SIDE_FRACTION] del lado corto del fotograma.
 *
 * **Cómo se casan el pintado y el leído.** El encuadre (un `Preview`) y la lectura (un `ImageAnalysis`) son dos salidas
 * de la misma cámara, y Camera2 da cada salida como el mayor recorte **centrado** del sensor con su proporción. Con la
 * misma proporción —las dos se piden a 16:9 (`FrontCamera.kt`)— ven lo mismo, cada una con sus píxeles, y un cuadrado
 * centrado cuyo lado es una fracción del lado corto cubre la misma parte de la escena en las dos. No le afecta el giro
 * —un cuarto de vuelta alrededor del centro deja el cuadrado donde estaba, y el lado corto sigue siendo el corto— ni el
 * espejo de la frontal, que lo voltea sobre sí mismo. Si CameraX diera la lectura con otra proporción, el cuadrado se
 * mide sobre la parte de la lectura que tiene la del encuadre ([colorBox]), que nunca es mayor que lo que enseña el
 * encuadre: lo leído nunca se sale de lo pintado; a lo sumo es más pequeño.
 *
 * **Para la pantalla que lo pinta**: sobre el fotograma **tal como se ve** —con `ContentScale.Fit`, entero y centrado
 * en su caja—, un cuadrado centrado de lado [SIDE_FRACTION] × el lado corto de lo que ocupa el fotograma en pantalla,
 * que no es la caja que lo contiene.
 */
object ColorSampleBox {
    /**
     * El lado del recuadro, como fracción del lado corto del fotograma 🟦: lo bastante pequeño para que lo llene el
     * papel de color del canto de un disco puesto cerca de la cámara, y con miles de píxeles que promediar (en una
     * lectura de 640 × 360, un cuadrado de 54 × 54).
     */
    const val SIDE_FRACTION = 0.15
}

/** Los plazos de una lectura del color 🟦 (G769). */
internal object ColorSampleTimings {
    /**
     * Los fotogramas que se descartan, desde el primero de la lectura: enlazarla reconfigura la cámara, y la exposición
     * y el balance de blancos pueden tardar en volver a donde estaban con el encuadre solo.
     */
    const val SETTLE_NANOS = 400_000_000L

    /** Los fotogramas que se promedian después: a 30 por segundo, un sexto de segundo. */
    const val FRAMES = 5

    /** Lo más que se espera el color desde que se enlaza la lectura; sin él, la cámara no da imagen (null). */
    const val TIMEOUT_MILLIS = 3_000L
}

/** Un rectángulo de píxeles: de [left] a [right] y de [top] a [bottom], sin incluir ni [right] ni [bottom]. */
internal data class PixelBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

/**
 * El recuadro del color ([ColorSampleBox]) en un fotograma de la lectura de [width] × [height], sabiendo que el del
 * encuadre es de [viewWidth] × [viewHeight] —su `SurfaceRequest.resolution`—, los dos en la orientación del sensor;
 * sin saberlo, se le pasan los de la lectura. Centrado y nunca vacío: un píxel como poco.
 *
 * El lado se mide sobre la parte centrada de la lectura con la proporción del encuadre: con la misma proporción es la
 * lectura entera, y con otra, nunca más de lo que enseña el encuadre ([ColorSampleBox]).
 */
internal fun colorBox(
    width: Int,
    height: Int,
    viewWidth: Int,
    viewHeight: Int,
    fraction: Double = ColorSampleBox.SIDE_FRACTION,
): PixelBox {
    require(width > 0 && height > 0 && viewWidth > 0 && viewHeight > 0) {
        "un fotograma de $width × $height con un encuadre de $viewWidth × $viewHeight no existe"
    }
    // Más apaisada la lectura que el encuadre —comparado en enteros, para que dos proporciones iguales lo sean—: todo
    // su alto y el ancho que le corresponde; si no, todo su ancho y el alto que le corresponde.
    val (partWidth, partHeight) = if (width.toLong() * viewHeight > viewWidth.toLong() * height) {
        height.toDouble() * viewWidth / viewHeight to height.toDouble()
    } else {
        width.toDouble() to width.toDouble() * viewHeight / viewWidth
    }
    val side = (fraction * min(partWidth, partHeight)).roundToInt().coerceIn(1, min(width, height))
    val left = (width - side) / 2
    val top = (height - side) / 2
    return PixelBox(left, top, left + side, top + side)
}

/** Un plano de una imagen `YUV_420_888`: sus bytes, cuánto avanza una fila y cuánto un píxel. */
internal class YuvPlane(
    private val buffer: ByteBuffer,
    private val rowStride: Int,
    private val pixelStride: Int,
) {
    /** El valor de la muestra ([x], [y]) del plano, de 0 a 255, sin mover la posición de sus bytes. */
    fun at(
        x: Int,
        y: Int,
    ): Int = buffer.get(y * rowStride + x * pixelStride).toInt() and BYTE_MASK
}

/**
 * La media de un recuadro de uno o varios fotogramas `YUV_420_888`, en sumas: la luminancia de cada píxel del recuadro
 * y el color de cada muestra de croma que cae en él, que va a la mitad de resolución en los dos ejes. Promediar en
 * YCbCr y convertir una vez es lo mismo que convertir cada píxel y promediar, porque la conversión es lineal
 * ([jfifToArgb]).
 */
internal class YuvBoxMean {
    private var sumY = 0L
    private var samplesY = 0L
    private var sumU = 0L
    private var sumV = 0L
    private var samplesUv = 0L

    fun add(
        y: YuvPlane,
        u: YuvPlane,
        v: YuvPlane,
        box: PixelBox,
    ) {
        for (row in box.top until box.bottom) {
            for (column in box.left until box.right) {
                sumY += y.at(column, row)
                samplesY++
            }
        }
        for (row in box.top / 2 until (box.bottom + 1) / 2) {
            for (column in box.left / 2 until (box.right + 1) / 2) {
                sumU += u.at(column, row)
                sumV += v.at(column, row)
                samplesUv++
            }
        }
    }

    /** El color medio en ARGB opaco; null sin ninguna muestra. */
    fun argb(): Int? = if (samplesY == 0L || samplesUv == 0L) {
        null
    } else {
        jfifToArgb(sumY.toDouble() / samplesY, sumU.toDouble() / samplesUv, sumV.toDouble() / samplesUv)
    }
}

/**
 * Los fotogramas de una lectura del color: los de los primeros [settleNanos] no cuentan
 * ([ColorSampleTimings.SETTLE_NANOS]); de los [frames] siguientes se suma el recuadro, y su media es el color. **De un
 * solo hilo**: CameraX da los fotogramas de uno en uno, en el de la lectura.
 */
internal class ColorFrames(
    private val settleNanos: Long = ColorSampleTimings.SETTLE_NANOS,
    private val frames: Int = ColorSampleTimings.FRAMES,
) {
    private val mean = YuvBoxMean()
    private var firstNanos: Long? = null
    private var taken = 0

    /**
     * Si cuenta el fotograma de [timestampNanos] (el instante del sensor, `ImageInfo.timestamp`): no los del arranque,
     * ni ninguno cuando ya hay color. El primero que llega marca el arranque.
     */
    fun wants(timestampNanos: Long): Boolean {
        val first = firstNanos ?: timestampNanos.also { firstNanos = it }
        return taken < frames && timestampNanos - first >= settleNanos
    }

    /** Suma el recuadro de un fotograma que cuenta ([wants]); da el color con el último, y null hasta entonces. */
    fun add(
        y: YuvPlane,
        u: YuvPlane,
        v: YuvPlane,
        box: PixelBox,
    ): Int? {
        mean.add(y, u, v, box)
        taken++
        return if (taken == frames) mean.argb() else null
    }
}

/**
 * Un color YCbCr de JFIF —BT.601 de rango completo, el espacio de color de una salida `YUV_420_888` de Camera2— en ARGB
 * opaco, con cada canal redondeado y acotado a 0–255. **Lo que no cubre**: una cámara que diera el YUV en rango
 * reducido; el color saldría algo apagado, igual para todos los discos.
 */
internal fun jfifToArgb(
    y: Double,
    cb: Double,
    cr: Double,
): Int {
    val red = y + CR_TO_RED * (cr - CHROMA_ZERO)
    val green = y - CB_TO_GREEN * (cb - CHROMA_ZERO) - CR_TO_GREEN * (cr - CHROMA_ZERO)
    val blue = y + CB_TO_BLUE * (cb - CHROMA_ZERO)
    return OPAQUE or (channelOf(red) shl RED_SHIFT) or (channelOf(green) shl GREEN_SHIFT) or channelOf(blue)
}

private const val BYTE_MASK = 0xFF
private const val MAX_CHANNEL = 255
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8

/** El croma de un gris en JFIF. */
private const val CHROMA_ZERO = 128.0

// Los coeficientes de JFIF (BT.601 de rango completo): de YCbCr a RGB.
private const val CR_TO_RED = 1.402
private const val CB_TO_GREEN = 0.344136
private const val CR_TO_GREEN = 0.714136
private const val CB_TO_BLUE = 1.772

/** El alfa de un color opaco, 0xFF000000. */
private val OPAQUE = 0xFF000000.toInt()

private fun channelOf(value: Double): Int = value.roundToInt().coerceIn(0, MAX_CHANNEL)
