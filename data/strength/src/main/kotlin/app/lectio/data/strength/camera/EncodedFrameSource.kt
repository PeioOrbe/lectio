package app.lectio.data.strength.camera

/**
 * Lo que saca un codificador de vídeo, ya copiado a la memoria del proceso (fase 12, contrato de la capa B, §4.1,
 * G800). La implementa el pegamento con `MediaCodec` ([CodecFrameSource]) y, en los tests, una fuente falsa: la
 * tubería que escribe la grabación ([RecordingPipeline]) no sabe de dónde vienen los fotogramas, y por eso se puede
 * probar sin cámara ni códec, que Robolectric no tiene.
 */
internal interface EncodedFrameSource {
    /** Empieza a codificar y a darle a [sink] lo que salga, en orden y desde un solo hilo. Se llama una vez. */
    fun start(sink: EncodedFrameSink)

    /** Pide un fotograma clave cuanto antes: el códec puede tardar uno o dos fotogramas en darlo. */
    fun requestKeyFrame()

    /** No llegará más entrada: el códec saca lo que le queda y después llama a [EncodedFrameSink.onEndOfStream]. */
    fun signalEndOfStream()

    /** Suelta el códec y lo suyo; después no llega nada más a quien escucha. Se puede llamar más de una vez. */
    fun release()
}

/** Quien recibe lo que saca una [EncodedFrameSource]: siempre desde el mismo hilo, el de vaciado del códec. */
internal interface EncodedFrameSink {
    /** La configuración del códec, SPS y PPS en Annex B (`BUFFER_FLAG_CODEC_CONFIG`). */
    fun onConfig(payload: ByteArray)

    /** Un fotograma en Annex B, con su `presentationTimeUs` tal como lo da el códec. */
    fun onFrame(
        payload: ByteArray,
        presentationTimeUs: Long,
        isKeyFrame: Boolean,
    )

    /** El final de lo codificado: después de esto no llega nada más. */
    fun onEndOfStream()

    /** El códec ya no puede dar nada más, **tampoco su final**: quien esperaba el final no tiene que esperarlo. */
    fun onCodecFailure()
}
