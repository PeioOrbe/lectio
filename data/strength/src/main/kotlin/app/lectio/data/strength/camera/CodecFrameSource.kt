package app.lectio.data.strength.camera

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import app.lectio.domain.strength.CameraUnavailableException
import java.io.IOException
import java.nio.Buffer
import java.util.concurrent.atomic.AtomicBoolean

/** Lo que se le pide al códec: el tamaño del fotograma codificado, los fotogramas por segundo y la tasa. */
internal data class EncoderSpec(
    val widthPx: Int,
    val heightPx: Int,
    val fps: Int,
    val bitrateBps: Int,
)

/**
 * El pegamento con `MediaCodec` (fase 12, contrato de la capa B, §4.1, G743): un codificador H.264 cuya entrada es una
 * superficie ([inputSurface]) que se le da a CameraX, y cuya salida, en modo asíncrono y en **su propio hilo** —el de
 * vaciado—, se copia a la memoria y se le da a una [EncodedFrameSink], que la escribe.
 *
 * Configurado como pide el contrato: superficie de entrada (`COLOR_FormatSurface`), **perfil Baseline** con el nivel
 * más alto que admita el códec y `max-bframes = 0` —sin fotogramas B los PTS salen en orden, y el del último es la
 * duración—, la tasa ajustada a lo que admite el códec ([spec]), los fotogramas por segundo de la cámara y un fotograma
 * clave por segundo. Sin audio.
 *
 * **Todo lo que toca el códec tras crearlo va por su hilo**, también soltarlo: así ninguna salida se copia mientras
 * otro hilo lo libera. Pedir un fotograma clave y cerrar la entrada se pueden pedir desde cualquiera.
 *
 * **Sin test, a propósito**: Robolectric no tiene códec. Se prueba en la tableta; lo que hace con la salida sí tiene
 * test ([RecordingPipeline]).
 */
internal class CodecFrameSource private constructor(
    private val codec: MediaCodec,
    private val thread: HandlerThread,
    private val callback: DrainCallback,
    /** La entrada del códec: la superficie que se le da al `SurfaceRequest` de CameraX. */
    val inputSurface: Surface,
    /** Lo que se le pidió de verdad al códec, ya ajustado a lo que admite. */
    val spec: EncoderSpec,
) : EncodedFrameSource {
    private val handler = Handler(thread.looper)
    private val released = AtomicBoolean(false)

    override fun start(sink: EncodedFrameSink) {
        callback.sink = sink
        try {
            codec.start()
        } catch (e: IllegalStateException) {
            throw CameraUnavailableException("el códec H.264 no arranca", e)
        }
    }

    override fun requestKeyFrame() {
        if (released.get()) return
        try {
            codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        } catch (e: IllegalStateException) {
            strengthWarn("el códec no aceptó la petición de fotograma clave: ${e.javaClass.simpleName}")
        }
    }

    override fun signalEndOfStream() {
        if (released.get()) return
        try {
            codec.signalEndOfInputStream()
        } catch (e: IllegalStateException) {
            // Un códec que ya falló no dará su final: quien espera lo espera con su plazo.
            strengthWarn("el códec no aceptó el final de la entrada: ${e.javaClass.simpleName}")
        }
    }

    override fun release() {
        if (released.compareAndSet(false, true)) handler.post { teardown() }
    }

    /** En el hilo del códec, detrás de toda salida pendiente: ninguna llega ya a quien escucha. */
    private fun teardown() {
        callback.stopped = true
        try {
            codec.stop()
        } catch (ignored: IllegalStateException) {
            // No llegó a arrancar, o ya había fallado: soltarlo basta.
        }
        codec.release()
        inputSurface.release()
        thread.quitSafely()
    }

    companion object {
        private const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
        private const val THREAD_NAME = "LectioStrengthCodec"

        /**
         * `MediaFormat.KEY_MAX_B_FRAMES`, que es de la API 29: antes, el códec ignora la clave, y el perfil Baseline ya
         * no tiene fotogramas B.
         */
        private const val KEY_MAX_B_FRAMES = "max-bframes"

        /**
         * Crea y configura el codificador para [requested], sin arrancarlo. Lanza [CameraUnavailableException] si la
         * tableta no tiene un codificador H.264 que admita ese tamaño; si lanza, no queda nada abierto.
         */
        fun create(requested: EncoderSpec): CodecFrameSource {
            val codec = codecStep("crear el codificador H.264") { MediaCodec.createEncoderByType(MIME) }
            val thread = HandlerThread(THREAD_NAME).apply { start() }
            var created: CodecFrameSource? = null
            try {
                created = codecStep("configurar el codificador H.264") { configure(codec, thread, requested) }
                return created
            } finally {
                if (created == null) {
                    codec.release()
                    thread.quitSafely()
                }
            }
        }

        private fun configure(
            codec: MediaCodec,
            thread: HandlerThread,
            requested: EncoderSpec,
        ): CodecFrameSource {
            val capabilities = codec.codecInfo.getCapabilitiesForType(MIME)
            val spec = fitted(requested, capabilities)
            val callback = DrainCallback()
            codec.setCallback(callback, Handler(thread.looper))
            codec.configure(formatFor(spec, capabilities), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            return CodecFrameSource(codec, thread, callback, codec.createInputSurface(), spec)
        }

        /** [requested] con la tasa dentro de lo que admite el códec; lanza si no admite el tamaño. */
        private fun fitted(
            requested: EncoderSpec,
            capabilities: MediaCodecInfo.CodecCapabilities,
        ): EncoderSpec {
            val video = capabilities.videoCapabilities
                ?: throw CameraUnavailableException("el codificador H.264 no dice qué vídeo admite")
            if (!video.isSizeSupported(requested.widthPx, requested.heightPx)) {
                throw CameraUnavailableException(
                    "el codificador H.264 no admite ${requested.widthPx}x${requested.heightPx}",
                )
            }
            return requested.copy(bitrateBps = video.bitrateRange.clamp(requested.bitrateBps))
        }

        private fun formatFor(
            spec: EncoderSpec,
            capabilities: MediaCodecInfo.CodecCapabilities,
        ): MediaFormat = MediaFormat.createVideoFormat(MIME, spec.widthPx, spec.heightPx).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, spec.bitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, spec.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, CaptureTimings.KEY_FRAME_INTERVAL_SECONDS)
            setInteger(KEY_MAX_B_FRAMES, 0)
            baselineLevel(capabilities)?.let { level ->
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                setInteger(MediaFormat.KEY_LEVEL, level)
            }
        }

        /** El nivel más alto que el códec admite con el perfil Baseline; null si no lo dice, y entonces el suyo. */
        private fun baselineLevel(capabilities: MediaCodecInfo.CodecCapabilities): Int? = capabilities.profileLevels
            .filter { it.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline }
            .maxOfOrNull { it.level }

        /**
         * Un paso con el códec, con sus fallos como [CameraUnavailableException]: no tener codificador
         * (`IOException`) o uno que no admite lo pedido (`IllegalArgumentException`, o `CodecException`, que es un
         * `IllegalStateException`). Lo demás sube tal cual.
         */
        private inline fun <T> codecStep(
            what: String,
            block: () -> T,
        ): T = runCatching(block).getOrElse { cause ->
            throw when (cause) {
                is CameraUnavailableException -> cause
                is IOException, is IllegalArgumentException, is IllegalStateException ->
                    CameraUnavailableException("no se pudo $what", cause)
                else -> cause
            }
        }
    }
}

/**
 * La salida del códec, en su hilo: cada búfer se copia, se le devuelve en el acto al códec y se le da a [sink]. Tras
 * soltar el códec ([stopped]) no se toca nada más. Solo lo usa [CodecFrameSource].
 */
internal class DrainCallback : MediaCodec.Callback() {
    @Volatile
    var sink: EncodedFrameSink? = null

    @Volatile
    var stopped = false

    /** La entrada es una superficie: no hay búferes de entrada. */
    override fun onInputBufferAvailable(
        codec: MediaCodec,
        index: Int,
    ) = Unit

    override fun onOutputBufferAvailable(
        codec: MediaCodec,
        index: Int,
        info: MediaCodec.BufferInfo,
    ) {
        val target = sink
        if (stopped || target == null) return
        val payload = try {
            copyOut(codec, index, info)
        } catch (e: IllegalStateException) {
            strengthWarn("el códec falló al dar su salida: ${e.javaClass.simpleName}")
            target.onCodecFailure()
            return
        }
        val flags = info.flags
        when {
            (flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0 -> target.onConfig(payload)
            payload.isNotEmpty() -> {
                val key = (flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                target.onFrame(payload, info.presentationTimeUs, key)
            }
            // Un búfer vacío solo trae su marca: la del final, si la lleva.
            else -> Unit
        }
        if ((flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) target.onEndOfStream()
    }

    override fun onError(
        codec: MediaCodec,
        e: MediaCodec.CodecException,
    ) {
        if (e.isTransient) {
            strengthWarn("el códec tuvo un fallo pasajero (${e.diagnosticInfo})")
        } else {
            strengthWarn("el códec falló (${e.diagnosticInfo})")
            if (!stopped) sink?.onCodecFailure()
        }
    }

    override fun onOutputFormatChanged(
        codec: MediaCodec,
        format: MediaFormat,
    ) = Unit

    /** Copia la salida [index] y se la devuelve al códec: lo copiado ya no depende de él. */
    private fun copyOut(
        codec: MediaCodec,
        index: Int,
        info: MediaCodec.BufferInfo,
    ): ByteArray {
        val buffer = codec.getOutputBuffer(index)
        val payload = ByteArray(if (buffer == null) 0 else info.size)
        if (buffer != null) {
            // Por `Buffer` y no por `ByteBuffer`: sus `position` y `limit` con tipo propio son de la API 34.
            val region: Buffer = buffer
            region.position(info.offset)
            region.limit(info.offset + info.size)
            buffer.get(payload)
        }
        codec.releaseOutputBuffer(index, false)
        return payload
    }
}
