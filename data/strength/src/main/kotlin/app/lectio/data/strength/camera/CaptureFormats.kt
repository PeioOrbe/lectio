package app.lectio.data.strength.camera

import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.Lfz1Disc
import app.lectio.core.model.Lfz1Header
import app.lectio.core.model.StrengthPreferences
import app.lectio.domain.strength.BarRig
import java.time.Instant
import kotlin.math.abs

/**
 * Lo que dio de verdad la cámara al preparar una grabación (fase 12, contrato de la capa B, §4.1; G778 y G798): el
 * fotograma **codificado** —el del sensor, tal como lo pide `SurfaceRequest.resolution`—, cuánto hay que girarlo para
 * verlo de pie, si está en espejo, y los fotogramas por segundo y la tasa que se le pidieron al códec, ya ajustados a
 * lo que admiten la cámara y el códec. De aquí salen las dos cosas que se congelan: la cabecera del fichero ([header])
 * y el formato de la sesión ([captureFormat]).
 */
internal data class PreparedFormat(
    val encodedWidthPx: Int,
    val encodedHeightPx: Int,
    /** Lo que hay que girar el fotograma codificado, en el sentido de las agujas del reloj, para verlo de pie. */
    val rotationDegrees: Int,
    /** Si lo codificado está en espejo ([encodedIsMirrored]). */
    val mirrored: Boolean,
    val fps: Int,
    val bitrateBps: Int,
) {
    /**
     * El formato que congela la sesión (G778): el fotograma **de pie**, como lo recibe el detector —con un giro de
     * 90 o 270 grados, el ancho y el alto se cruzan—, y la cámara frontal.
     */
    fun captureFormat(): CaptureFormat {
        val quarterTurn = rotationDegrees % HALF_TURN_DEGREES != 0
        return CaptureFormat(
            widthPx = if (quarterTurn) encodedHeightPx else encodedWidthPx,
            heightPx = if (quarterTurn) encodedWidthPx else encodedHeightPx,
            fps = fps,
            bitrateBps = bitrateBps,
            lens = StrengthPreferences.FRONT_LENS,
        )
    }

    /**
     * La cabecera `LFZ1` de la sesión (G798): el fotograma codificado, su giro y su espejo, como los da el códec; y,
     * desde la capa C (contrato de la capa C1 §1), la barra y los discos **del congelado** de la sesión, [rig],
     * siempre: son los que el PC puede encontrar en la barra de esta sesión, aunque los ajustes cambien después.
     */
    fun header(
        sessionId: String,
        startedAt: Instant,
        rig: BarRig,
    ): Lfz1Header = Lfz1Header(
        sessionId = sessionId,
        codec = Lfz1Header.CODEC_H264,
        widthPx = encodedWidthPx,
        heightPx = encodedHeightPx,
        rotationDegrees = rotationDegrees,
        mirrored = mirrored,
        fps = fps,
        bitrateBps = bitrateBps,
        lens = StrengthPreferences.FRONT_LENS,
        startedAt = startedAt.toString(),
        barWeightKg = rig.barWeightKg,
        discs = rig.discs.map { Lfz1Disc.of(it) },
    )

    private companion object {
        const val HALF_TURN_DEGREES = 180
    }
}

/**
 * El rango de fotogramas por segundo que se le pide a la cámara para [requestedFps] (contrato §4.1): fijo, para que la
 * exposición automática de la frontal no baje a ~15 fps con poca luz y el congelado no diga un deseo (G778).
 *
 * - Si la cámara admite exactamente `[fps, fps]`, ese.
 * - Si no, el rango **fijo** que admita más cerca de lo pedido —a igual distancia, el más bajo, que el códec aguanta
 *   seguro—: así lo congelado es lo que la cámara da y no lo que se pidió.
 * - Si no admite ninguno fijo, o no dice cuáles admite, `[fps, fps]` igualmente, y CameraX se acerca lo que pueda.
 *   **Lo que no cubre**: entonces el congelado dice lo pedido, y lo que de verdad pasó está en los PTS del fichero.
 *   Tampoco que la cámara alcance un rango que dice admitir con la resolución que eligió: eso lo decide CameraX.
 */
internal fun targetFrameRate(
    requestedFps: Int,
    supported: Collection<IntRange>,
): IntRange {
    val exact = requestedFps..requestedFps
    val fixed = supported.filter { it.first == it.last && it.first > 0 }
    return if (exact in supported || fixed.isEmpty()) {
        exact
    } else {
        fixed.minWith(compareBy<IntRange> { abs(it.first - requestedFps) }.thenBy { it.first })
    }
}

/**
 * Si lo codificado está en espejo, con la cámara frontal, a partir de `SurfaceRequest.TransformationInfo.isMirroring`
 * (G798: el detector lee izquierda y derecha, y los discos de cada lado).
 *
 * `isMirroring` **no** dice si el búfer está en espejo, sino si quien lo pinta tiene que voltearlo para enseñar lo que
 * el `Preview` quiere enseñar de la frontal, que es un espejo (su modo de fábrica, `MIRROR_MODE_ON_FRONT_ONLY`). Así
 * que lo codificado ya está en espejo justo cuando no hay que voltearlo:
 *
 * - **Lo normal**: la cámara escribe directamente en la superficie del códec. El espejo de la frontal es entonces una
 *   marca de transformación que `MediaCodec` ignora (lo dice `OutputConfiguration.setMirrorMode` de Camera2: con
 *   `MediaCodec`, el modo de espejo no tiene efecto), `isMirroring` es true, y el fichero es la imagen tal como la ve
 *   la cámara: **no** está en espejo.
 * - Si CameraX copia la imagen por OpenGL antes —con efectos, o por una peculiaridad del dispositivo—, la voltea al
 *   copiarla, `isMirroring` es false y lo codificado **sí** está en espejo.
 *
 * **Sin comprobar en un dispositivo**: se comprueba en la tableta levantando la mano derecha y mirando de qué lado sale
 * en el fichero.
 */
internal fun encodedIsMirrored(consumerShouldMirror: Boolean): Boolean = !consumerShouldMirror

/** Los plazos y el ritmo de la captura (contrato §4.1). Conjeturas 🟦, salvo donde se dice. */
internal object CaptureTimings {
    /**
     * Cuánto se espera, al preparar, a que la frontal dé su primer fotograma: enlazar, abrir la cámara, configurar el
     * códec y el primero. Una cámara ocupada o desactivada no da ninguno, y entonces no se abre ninguna sesión.
     */
    const val PREPARE_TIMEOUT_MILLIS = 6_000L

    /** Cuánto se espera a que CameraX suelte la superficie del códec al parar, antes de cerrar su entrada. */
    const val SURFACE_RELEASE_TIMEOUT_MILLIS = 2_000L

    /** Cuánto se espera el final del códec al parar; lo que no salga en ese tiempo no se escribe. */
    const val END_OF_STREAM_TIMEOUT_MILLIS = 3_000L

    /** Cada cuánto se lleva al disco lo escrito, en otro hilo (contrato §4.1, 🟦). */
    const val SYNC_EVERY_MILLIS = 2_000L

    /** Un fotograma clave por segundo (contrato §4.1, 🟦): desde él se puede seguir el directo tras un corte. */
    const val KEY_FRAME_INTERVAL_SECONDS = 1
}
