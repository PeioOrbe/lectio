package app.lectio.domain

import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Dónde está la portada real de un texto (G639, G666): la miniatura que guardó la importación en
 * `covers/{contentHash}.jpg` ([TextAssetRepository.coverPath]). La piden los ViewModels de la biblioteca, la ficha,
 * el inicio y el lector cómodo, que con la ruta pintan la portada; sin ella, pintan la generada. Vive en el dominio
 * y no en la interfaz porque es un dato que se busca, no algo que se pinta.
 */
fun interface CoverLookup {
    /** La ruta de la portada de [text], o null si no tiene: entonces se pinta la generada. */
    suspend fun pathOf(text: TextRecord): String?
}

/**
 * El [CoverLookup] de la app, sobre [assets]. Es uno para toda la app (un singleton), así que recuerda las portadas
 * **encontradas** por `contentHash` y no vuelve a mirar el disco por ellas.
 *
 * - **Solo mira el disco para un EPUB propio** (`source == EPUB` y no curado): solo el EPUB trae portada (G593). Un
 *   curado, un pegado, un TXT, un Markdown o un PDF dan null sin tocar el disco.
 * - Mira en [io] (`Dispatchers.IO`): `coverPath` lee el principio y el final del fichero.
 * - **No recuerda las que faltan**: eso lo hace cada ViewModel, que pide cada `contentHash` una sola vez en su vida
 *   (G666). Así, reimportar un libro que repone su portada la enseña la próxima vez que se abre la pantalla.
 *
 * Una ruta recordada cuyo fichero desaparece después (el texto se quitó) no se olvida aquí: quien la pinta no la
 * puede leer y pinta la generada, que es lo mismo que pasaría sin ruta.
 */
class AssetCoverLookup(
    private val assets: TextAssetRepository,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : CoverLookup {
    private val found = ConcurrentHashMap<String, String>()

    override suspend fun pathOf(text: TextRecord): String? {
        if (text.source != TextSource.EPUB || text.isCurated) return null
        val hash = text.contentHash
        return found[hash] ?: withContext(io) { assets.coverPath(hash) }?.also { found[hash] = it }
    }
}
