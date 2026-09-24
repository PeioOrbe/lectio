package app.lectio.engine.scheduling

/**
 * El periodo de fotograma, en nanosegundos, de una pantalla que refresca a [refreshHz]: el
 * `Display.getMode().refreshRate` del dispositivo, que la sesión guarda en `displayRefreshHz`
 * (docs/02 §2.3). Es el `frameNanos` de [PresentationScheduler] y de [TimingRecorder].
 *
 * Truncado al nanosegundo, como lo calculaban el lector y el modo 1 cada uno por su lado: a 60 Hz,
 * 16 666 666 ns. Vive aquí, y una sola vez, porque es parte de la línea temporal: un ejercicio que lo
 * redondeara de otra manera tendría fotogramas de otra duración que la lectura en el mismo móvil.
 */
fun frameNanosOf(refreshHz: Float): Long {
    require(refreshHz > 0f && refreshHz.isFinite()) { "una pantalla refresca a más de 0 Hz: $refreshHz" }
    return (NANOS_PER_SECOND / refreshHz).toLong()
}

private const val NANOS_PER_SECOND = 1_000_000_000.0
