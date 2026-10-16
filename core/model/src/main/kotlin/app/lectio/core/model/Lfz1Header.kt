package app.lectio.core.model

import kotlinx.serialization.Required
import kotlinx.serialization.Serializable

/**
 * El JSON de formato de una grabación de fuerza en `LFZ1` (fase 12, G741; `pc/fuerza/protocol.md` §1.2): lo que va
 * detrás de los 4 bytes `LFZ1` y de su longitud, **los mismos bytes** en el fichero de la tableta, en el primer
 * mensaje del directo y en el fichero del PC. Lo codifica y lo lee `Lfz1`, en `:domain`; vive aquí porque `:domain` no
 * aplica el plugin de serialización y este módulo sí.
 *
 * **El orden de las propiedades es el de los bytes.** `Json { encodeDefaults = true }` las escribe en este orden y sin
 * espacios, y el servicio del PC escribe el mismo JSON con las claves en el mismo orden: así una misma cabecera son
 * los mismos bytes en los dos lados, y lo comprueba un test de cada uno contra
 * `pc/fuerza/protocol/examples/sample.lfz`. Reordenarlas cambiaría los bytes de toda grabación nueva.
 *
 * **Al leer, todas son obligatorias**, también [format], que lleva valor por defecto solo para no repetirlo al
 * escribir (`@Required`): una que falte es una cabecera inválida, y las que no se conocen se ignoran. Las invariantes
 * del `init` son las de `protocol.md` §1.2 y las mismas que comprueba el lector del PC, para que lo que un lado acepta
 * lo acepte el otro; valen también al construirla, porque quien escribe no se salta las reglas de quien lee.
 *
 * **Lo que no comprueba**: que el ancho, el alto y los fotogramas por segundo sean los que dio de verdad el códec, que
 * [codec] sea uno que alguien sepa decodificar, ni qué instante dice [startedAt], que el lector no interpreta.
 */
@Serializable
data class Lfz1Header(
    /** Siempre [FORMAT]: con otro no es una cabecera de este formato. */
    @Required val format: String = FORMAT,
    /** El id de la sesión de la tableta; en el directo, el `{id}` de la ruta. */
    val sessionId: String,
    /** [CODEC_H264] en la v1: H.264 en Annex B, tal como lo da `MediaCodec`. */
    val codec: String,
    /** El ancho del fotograma **codificado**; el congelado de la sesión guarda el de pie (G721). */
    val widthPx: Int,
    val heightPx: Int,
    /** Lo que hay que girar el fotograma para verlo de pie: 0, 90, 180 o 270. */
    val rotationDegrees: Int,
    /** Si lo codificado está en espejo: el detector lee izquierda y derecha, y los discos de cada lado. */
    val mirrored: Boolean,
    /** Los fotogramas por segundo pedidos al códec. */
    val fps: Int,
    /** La tasa pedida al códec, en bits por segundo. */
    val bitrateBps: Int,
    /** La cámara: `FRONT` ([StrengthPreferences.FRONT_LENS]) en la v1. */
    val lens: String,
    /**
     * El instante de tocar «Grabar», el `startedAt` de la sesión, escrito con `Instant.toString()` (ISO-8601 en UTC).
     * Va como texto y no como `Instant` porque el lector **no lo interpreta** (`protocol.md` §1.2): uno que lo leyera
     * rechazaría cabeceras que el PC acepta.
     */
    val startedAt: String,
) {
    init {
        require(format == FORMAT) { "una cabecera LFZ1 dice \"format\": \"$FORMAT\", no \"$format\"" }
        require(sessionId.isNotEmpty()) { "sessionId vacío" }
        require(codec.isNotEmpty()) { "codec vacío" }
        require(lens.isNotEmpty()) { "lens vacío" }
        require(widthPx > 0 && heightPx > 0) { "un fotograma de ${widthPx}x$heightPx no existe" }
        require(fps > 0) { "fps = $fps" }
        require(bitrateBps > 0) { "bitrateBps = $bitrateBps" }
        require(rotationDegrees in ROTATIONS) { "rotationDegrees = $rotationDegrees: solo 0, 90, 180 o 270" }
    }

    companion object {
        /** El nombre del formato: los 4 bytes con que empieza todo fichero y el valor de [format]. */
        const val FORMAT = "LFZ1"

        /** El único códec de la capa B (contrato §4.1). */
        const val CODEC_H264 = "h264"

        /** Los giros que admite [rotationDegrees]. */
        val ROTATIONS: Set<Int> = setOf(0, 90, 180, 270)
    }
}
