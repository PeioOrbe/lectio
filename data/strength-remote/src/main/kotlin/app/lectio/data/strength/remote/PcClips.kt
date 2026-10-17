package app.lectio.data.strength.remote

import app.lectio.domain.strength.ClipRequest
import app.lectio.domain.strength.ClipsResult
import app.lectio.domain.strength.CutClip
import kotlinx.serialization.Serializable

/*
 * Los clips y el borrado de la grabación en el PC (`pc/fuerza/protocol.md` §2.4, capa E, G765 y G769): el cuerpo de
 * `POST …/clips` y lo que significa cada respuesta de esa ruta y de `DELETE …/recording`. Como en `PcReplies.kt`, una
 * respuesta que no trae el cuerpo que el protocolo dice para su estado no es del protocolo, y nunca cuenta como un
 * éxito: un clip que no se entiende no se guarda en ninguna serie, y una grabación que no se sabe borrada no lo está.
 */

private const val HTTP_OK = 200
private const val HTTP_NOT_FOUND = 404

private const val ERROR_NO_RECORDING = "no_recording"

/** El nombre de un clip (`protocol.md` §2.4): el único que el PC da, y el único que acepta al pedirlo. */
private val CLIP_NAME = Regex("[0-9]{8}_[0-9]{6}-serie-[0-9]{2,}\\.mp4")

/** Un SHA-256 en hexadecimal, en mayúscula o minúscula. */
private val SHA256_HEX = Regex("[0-9a-fA-F]{64}")

/** `{"clips": [{"setId": "…", "orderIndex": 0, "startMicros": N, "endMicros": M}, …]}`, en el orden de [requests]. */
internal fun clipsBody(requests: List<ClipRequest>): String = pcJson.encodeToString(
    ClipsRequestBody.serializer(),
    ClipsRequestBody(requests.map { ClipSpan(it.setId, it.orderIndex, it.startMicros, it.endMicros) }),
)

/**
 * `POST …/clips` (`protocol.md` §2.4).
 *
 * - `200 {"clips": [...]}` **con uno por cada pedido y en su orden** —el mismo `setId` en cada puesto—: cada uno, o
 *   cortado (`name`, `bytes`, `sha256`) o `{"missing": true}`. Un `name` que no es el de un clip, un SHA-256 que no
 *   tiene sus 64 cifras o un tamaño negativo hacen que la respuesta entera no sea del protocolo, y es `Failed`: así un
 *   PC confundido no deja un clip en la serie que no es ni un nombre que no se podrá pedir. Uno que trae `missing` se
 *   da por no cortado aunque traiga lo demás: ante la duda, la grabación de la tableta no se borra.
 * - `404 {"error": "no_recording"}`, **con ese cuerpo**: la sesión no tiene ninguna grabación en el PC. Un 404 sin él
 *   —un PC de antes de la capa E, que no conoce la ruta— no es eso, y es `Failed`.
 * - Cualquier otra cosa —`400 bad_request`, `500 clips_unavailable` o `storage`, `401`— es `Failed`, con su estado.
 *
 * Los SHA-256 vuelven en minúscula, que es como se comparan al descargar.
 */
internal fun clipsResultOf(
    reply: PcReply,
    requests: List<ClipRequest>,
): ClipsResult = when {
    reply.status == HTTP_OK -> cutOf(reply.body, requests) ?: ClipsResult.Failed(failureOf(reply))
    reply.status == HTTP_NOT_FOUND && errorOf(reply.body) == ERROR_NO_RECORDING -> ClipsResult.NoRecording
    else -> ClipsResult.Failed(failureOf(reply))
}

/**
 * `DELETE …/recording` (`protocol.md` §2.4): `200 {"deleted": n}`, con `n` ≥ 0, es que el PC ya no tiene la grabación
 * —0 si no tenía nada—. Cualquier otra respuesta, también un 500 `storage` que borró una parte, es que no se sabe.
 */
internal fun recordingDeletedOf(reply: PcReply): Boolean = reply.status == HTTP_OK &&
    (orNullIfInvalid { pcJson.decodeFromString(DeletedReply.serializer(), reply.body) }?.deleted ?: -1) >= 0

/** Los cortados y los que faltan, o null si [body] no es la respuesta a [requests] ([clipsResultOf]). */
private fun cutOf(
    body: String,
    requests: List<ClipRequest>,
): ClipsResult.Cut? {
    val entries = orNullIfInvalid { pcJson.decodeFromString(ClipsReply.serializer(), body) }?.clips
        ?.takeIf { reply -> reply.map { it.setId } == requests.map { it.setId } }
    val cut = entries?.filterNot { it.missing }?.map { it.toCutClip() }
    return if (entries == null || cut == null || null in cut) {
        null
    } else {
        ClipsResult.Cut(clips = cut.filterNotNull(), missing = entries.filter { it.missing }.map { it.setId })
    }
}

@Serializable
private data class ClipsRequestBody(val clips: List<ClipSpan>)

@Serializable
private data class ClipSpan(
    val setId: String,
    val orderIndex: Int,
    val startMicros: Long,
    val endMicros: Long,
)

@Serializable
private data class ClipsReply(val clips: List<ClipEntry>)

/** Uno de la respuesta: cortado, con su nombre, su tamaño y su SHA-256, o `missing`. */
@Serializable
private data class ClipEntry(
    val setId: String,
    val name: String? = null,
    val bytes: Long? = null,
    val sha256: String? = null,
    val missing: Boolean = false,
) {
    /** El clip, o null si le falta algo o lo trae con otra forma. */
    fun toCutClip(): CutClip? {
        val clipName = name?.takeIf { CLIP_NAME.matches(it) }
        val size = bytes?.takeIf { it >= 0 }
        val hash = sha256?.takeIf { SHA256_HEX.matches(it) }?.lowercase()
        return if (clipName != null && size != null && hash != null) CutClip(setId, clipName, size, hash) else null
    }
}

@Serializable
private data class DeletedReply(val deleted: Int)
