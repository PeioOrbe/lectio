package app.lectio.domain

import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextStyles
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.engine.ingest.ChunkConfig
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Lo común a importar un texto pegado ([ImportPastedText]) y un documento ([ImportDocument]). */
internal object TextImports {
    private const val TITLE_CHARS = 60

    /** Sin título, las primeras palabras del texto: su primera línea no vacía, hasta 60 caracteres. */
    fun defaultTitle(content: String): String =
        content.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(TITLE_CHARS).orEmpty()

    /**
     * El tamaño de trozo de los ajustes (docs/10 §68d), pasado antes por `coherent()`: un fichero de
     * ajustes antiguo o editado a mano no puede dar un mínimo mayor que el máximo.
     */
    fun chunkConfig(preferences: UserPreferences): ChunkConfig =
        preferences.coherent().let { ChunkConfig(it.chunkMinWords, it.chunkMaxWords) }

    /** El primer trozo, por donde se empieza a leer; null si no hay ninguno. */
    fun firstChunk(segments: List<TextSegmentRecord>): TextSegmentRecord? =
        segments.filter { it.kind == SegmentKind.CHUNK }.minByOrNull { it.orderIndex }

    /**
     * Reimportar un contenido que ya estaba (docs/05 §6): no se duplica, se devuelve el que había. Si
     * estaba quitado de la biblioteca, vuelve a ella (docs/03 §2.1: encontrarlo por el hash no lo
     * devuelve solo), con sus trozos y las sesiones que ya tuviera.
     *
     * Y si la fila está pero el fichero no —lo que queda tras restaurar desde la nube, que no se lleva
     * `filesDir/texts/` (docs/03 §5.1)—, reimportar el mismo documento **repone el cuerpo**, con sus
     * notas y su bibliografía. Es la única forma de recuperarlos, porque el original no se copia
     * (docs/10 §28a); los trozos y las sesiones siguen valiendo, porque el contenido es el mismo.
     *
     * Desde la fase 11 repone también lo que acompaña al cuerpo, si quien importa lo trae ([assets] y lo
     * que le toque): los **estilos** ([styles], G591), que viajan con el cuerpo y faltan con él, pero que se
     * reponen **aunque el cuerpo ya estuviera** —un texto importado antes de la v12 no los tenía—; y la
     * **portada** ([coverImage], G593), por el `contentHash` del texto encontrado. Los dos, solo si faltan:
     * lo que ya está no se sobrescribe, como el cuerpo. Los parámetros son opcionales porque el texto pegado
     * no trae ninguno; sin ellos esto hace lo de antes.
     *
     * [coverImage] es la imagen **tal como viene en el libro**, no la miniatura: la reduce
     * [TextAssetRepository.saveCoverImage], que con una imagen que no se puede leer devuelve false sin
     * lanzar. Así una portada rota no tumba el reimportar que la traía, y el texto vuelve igual, sin ella.
     *
     * Lo que escribe va **entero**, aunque cancelen a quien reimporta a medias (revisión de la capa B, B24): el
     * «Atrás» de la revisión mientras se guarda no puede dejar el texto devuelto a la biblioteca sin el cuerpo,
     * los estilos o la portada que se venían a reponer. Y los estilos y la portada son **lo que acompaña** al
     * texto: si fallan al escribirse, el texto ya está y el resultado lo dice ([ImportOutcome.assetsFailed]) en
     * lugar de fallar como si no se hubiera guardado nada (B26).
     */
    @Suppress("LongParameterList") // lo de antes y, opcionales, los tres de la fase 11
    suspend fun reimported(
        texts: TextRepository,
        found: TextRecord,
        content: String,
        notes: List<String> = emptyList(),
        bibliography: List<String> = emptyList(),
        assets: TextAssetRepository? = null,
        styles: TextStyles? = null,
        coverImage: ByteArray? = null,
    ): ImportOutcome {
        val restored = found.removedAt != null
        currentCoroutineContext().ensureActive()
        val (contentRestored, assetsSaved) = withContext(NonCancellable) {
            if (restored) texts.restore(found.id)
            // tras restaurar desde la nube la fila está y el fichero no: reimportar es lo que lo repone
            val bodyBack = texts.restoreContent(found.id, content, notes, bibliography)
            bodyBack to (assets == null || restoreAssets(assets, found, styles, coverImage))
        }
        val text = if (restored) texts.get(found.id) ?: found.copy(removedAt = null) else found
        return ImportOutcome(
            text = text,
            alreadyExisted = true,
            restored = restored,
            contentRestored = contentRestored,
            firstChunk = firstChunk(texts.segments(found.id, SegmentKind.CHUNK)),
            assetsFailed = !assetsSaved,
        )
    }

    /**
     * Escribe lo que acompaña a un texto ya guardado —sus estilos, su portada— y devuelve si se pudo. Un fallo
     * no lanza: el texto ya está, y lo que falta lo repone reimportar (B26). La cancelación y los `Error` sí
     * siguen su camino: no son un fallo de escritura que se pueda decir y seguir.
     */
    suspend fun bestEffort(write: suspend () -> Unit): Boolean = runCatching { write() }
        .onFailure { if (it !is Exception || it is CancellationException) throw it }
        .isSuccess

    /**
     * Los estilos, si faltan ([TextAssetRepository.restoreStyles] no sobrescribe); la portada, si falta, que
     * lo dice [TextAssetRepository.coverPath] —también una vacía o cortada—. Qué es una imagen lo decide
     * [TextAssetRepository.saveCoverImage], y no aquí: una vacía o una que no se deja leer da false y el
     * texto se queda sin portada. Devuelve false si alguna de las dos falló al escribirse ([bestEffort]); cada
     * una se intenta aunque la otra falle.
     */
    private suspend fun restoreAssets(
        assets: TextAssetRepository,
        found: TextRecord,
        styles: TextStyles?,
        coverImage: ByteArray?,
    ): Boolean {
        val stylesSaved = styles == null || bestEffort { assets.restoreStyles(found.id, styles) }
        val coverSaved = coverImage == null ||
            bestEffort {
                if (assets.coverPath(found.contentHash) == null) assets.saveCoverImage(found.contentHash, coverImage)
            }
        return stylesSaved && coverSaved
    }
}
