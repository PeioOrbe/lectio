package app.lectio.domain

import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextStyles
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.engine.ingest.ChunkConfig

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
        if (restored) texts.restore(found.id)
        // tras restaurar desde la nube la fila está y el fichero no: reimportar es lo que lo repone
        val contentRestored = texts.restoreContent(found.id, content, notes, bibliography)
        if (assets != null) restoreAssets(assets, found, styles, coverImage)
        val text = if (restored) texts.get(found.id) ?: found.copy(removedAt = null) else found
        return ImportOutcome(
            text = text,
            alreadyExisted = true,
            restored = restored,
            contentRestored = contentRestored,
            firstChunk = firstChunk(texts.segments(found.id, SegmentKind.CHUNK)),
        )
    }

    /**
     * Los estilos, si faltan ([TextAssetRepository.restoreStyles] no sobrescribe); la portada, si falta, que
     * lo dice [TextAssetRepository.coverPath] —también una vacía o cortada—. Qué es una imagen lo decide
     * [TextAssetRepository.saveCoverImage], y no aquí: una vacía o una que no se deja leer da false y el
     * texto se queda sin portada.
     */
    private suspend fun restoreAssets(
        assets: TextAssetRepository,
        found: TextRecord,
        styles: TextStyles?,
        coverImage: ByteArray?,
    ) {
        if (styles != null) assets.restoreStyles(found.id, styles)
        if (coverImage != null && assets.coverPath(found.contentHash) == null) {
            assets.saveCoverImage(found.contentHash, coverImage)
        }
    }
}
