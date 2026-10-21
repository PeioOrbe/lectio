package app.lectio.domain.strength

import java.io.File
import kotlinx.coroutines.flow.first

/**
 * «Ver clip» (fase 12, capa E, G824; encargo §3): el clip de una serie, pedido al PC, que es donde viven los clips —ni
 * en la tableta, ni en el respaldo, ni en la exportación—. La tableta solo guarda su nombre y su SHA-256, y con ese
 * SHA-256 se comprueba lo que llega ([StrengthPcLink.downloadClip]).
 *
 * **Cada cosa se dice por lo que es**: sin PC, [ClipFetch.PcUnreachable] —«el PC no responde»—, nunca «no hay clip»;
 * [ClipFetch.NoClip] solo cuando la serie no tiene ninguno guardado, y entonces no se le pregunta a nadie. Un PC
 * emparejado con una dirección que no es `http` de la red local cuenta como sin emparejar, sin abrir nada (regla 7),
 * como al subir.
 *
 * El fichero de [ClipFetch.Saved] está en la caché y **es de quien lo pidió**, que lo borra al dejar de enseñarlo.
 */
class FetchClip(
    private val history: StrengthHistory,
    private val pairings: PcPairingStore,
    private val link: StrengthPcLink,
) {
    suspend operator fun invoke(
        sessionId: String,
        setId: String,
    ): ClipFetch {
        val clip = savedClip(sessionId, setId) ?: return ClipFetch.NoClip
        val pairing = pairings.read()?.takeIf { it.endpoint.isLanHttp }
        return if (pairing == null) {
            ClipFetch.NotPaired
        } else {
            fetchedAs(link.downloadClip(pairing, sessionId, clip.name, clip.sha256))
        }
    }

    /** El clip guardado de la serie [setId] de [sessionId]; null si la serie no está o no tiene ninguno. */
    private suspend fun savedClip(
        sessionId: String,
        setId: String,
    ): SavedClip? {
        val set = history.observeSession(sessionId).first()?.records?.sets?.firstOrNull { it.id == setId }
        val name = set?.clipName
        val sha256 = set?.clipSha256
        return if (name == null || sha256 == null) null else SavedClip(name, sha256)
    }

    private fun fetchedAs(download: ClipDownload): ClipFetch = when (download) {
        is ClipDownload.Saved -> ClipFetch.Saved(download.file)
        ClipDownload.NotOnPc -> ClipFetch.NotOnPc
        ClipDownload.Unauthorized -> ClipFetch.Unauthorized
        ClipDownload.Unreachable -> ClipFetch.PcUnreachable
        ClipDownload.Corrupt -> ClipFetch.Corrupt
    }

    private class SavedClip(
        val name: String,
        val sha256: String,
    )
}

/** Lo que da «Ver clip» ([FetchClip]), con una frase distinta para cada caso en la pantalla. */
sealed interface ClipFetch {
    /** Descargado y comprobado, en [file], de la caché: quien lo pidió lo borra al acabar. */
    data class Saved(val file: File) : ClipFetch

    /** La serie no tiene clip guardado. */
    data object NoClip : ClipFetch

    /** El PC responde y no tiene ese clip: «el PC no tiene ese clip». */
    data object NotOnPc : ClipFetch

    /** El PC no acepta el token. */
    data object Unauthorized : ClipFetch

    /** El PC no responde: «el PC no responde», que no es «no hay clip». */
    data object PcUnreachable : ClipFetch

    /** Llegó, y su SHA-256 no es el guardado: «el clip llegó dañado». No se enseña, y el fichero ya está borrado. */
    data object Corrupt : ClipFetch

    /** No hay PC emparejado, o su dirección no es `http` de la red local. */
    data object NotPaired : ClipFetch
}
