package app.lectio.data.strength.camera

import android.graphics.ImageFormat
import android.util.Size
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred

/**
 * Una lectura del color en curso (fase 12, capa E, G826): el `ImageAnalysis` que `StrengthCameraController.sampleColor`
 * enlaza junto al encuadre **solo mientras lee**, con su analizador y su hilo. **Sin test, a propósito**, como el resto
 * del pegamento con CameraX: lo que decide qué color sale —[colorBox], [ColorFrames] y [jfifToArgb]— es puro y lo
 * tiene.
 *
 * CameraX le da los fotogramas de uno en uno en su hilo, y no da el siguiente hasta que se cierra el anterior: cada uno
 * se cierra aquí, cuente o no. Un fotograma que no es `YUV_420_888` acaba la lectura sin color.
 */
internal class ColorReading(
    /** El análisis, ya construido ([colorAnalysis]); lo enlaza y lo quita el controlador. */
    val analysis: ImageAnalysis,
    /** El fotograma del encuadre (`SurfaceRequest.resolution`), para casar los recuadros ([colorBox]), o null. */
    private val viewSize: Size?,
) {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, THREAD_NAME) }
    private val frames = ColorFrames()

    /** El color, en cuanto lo hay; null si los fotogramas no sirven. */
    val color = CompletableDeferred<Int?>()

    /** Empieza a recibir fotogramas: hasta aquí, el análisis no tiene a quién dárselos. */
    fun listen() {
        analysis.setAnalyzer(executor, ::analyze)
    }

    /** Deja de recibirlos y suelta su hilo; el que estuviera a medias acaba, y se cierra. */
    fun stop() {
        analysis.clearAnalyzer()
        executor.shutdown()
    }

    private fun analyze(image: ImageProxy) {
        image.use { frame ->
            if (!color.isCompleted && frames.wants(frame.imageInfo.timestamp)) read(frame)
        }
    }

    private fun read(frame: ImageProxy) {
        val planes = frame.planes
        if (frame.format != ImageFormat.YUV_420_888 || planes.size < YUV_PLANES) {
            color.complete(null)
        } else {
            val box = colorBox(
                width = frame.width,
                height = frame.height,
                viewWidth = viewSize?.width ?: frame.width,
                viewHeight = viewSize?.height ?: frame.height,
            )
            frames.add(planes[0].yuv(), planes[1].yuv(), planes[2].yuv(), box)?.let { color.complete(it) }
        }
    }

    private companion object {
        const val THREAD_NAME = "lectio-color"

        /** Luminancia, Cb y Cr. */
        const val YUV_PLANES = 3
    }
}

private fun ImageProxy.PlaneProxy.yuv(): YuvPlane = YuvPlane(buffer, rowStride, pixelStride)
