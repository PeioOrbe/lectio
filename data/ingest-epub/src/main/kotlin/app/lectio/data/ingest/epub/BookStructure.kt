package app.lectio.data.ingest.epub

import java.text.Normalizer
import java.util.Locale

/** Un bloque de un documento del spine: el documento por su sitio entre los leídos, y el bloque por el suyo. */
internal data class BlockRef(
    val document: Int,
    val block: Int,
)

/**
 * Los documentos leídos del spine por su ruta, como los nombran el índice y las llamadas de nota (B10, B11):
 * la ruta tal cual y, si no está, sin distinguir mayúsculas ni la forma Unicode. El ZIP no distingue
 * mayúsculas para quien lo lee (`EpubArchive`), y guarda los nombres como los escribió el sistema de quien
 * lo comprimió: `Capítulo` en NFD en macOS, en NFC en el OPF.
 */
internal class SpinePaths(documents: List<SpineDocument>) {
    private val exact = HashMap<String, Int>()
    private val folded = HashMap<String, Int>()

    init {
        documents.forEachIndexed { i, document ->
            exact.putIfAbsent(document.path, i)
            folded.putIfAbsent(fold(document.path), i)
        }
    }

    fun indexOf(path: String): Int? = exact[path] ?: folded[fold(path)]

    companion object {
        /** [path] en NFC y en minúsculas: dos rutas que un EPUB puede usar para el mismo fichero. */
        fun fold(path: String): String = Normalizer.normalize(path, Normalizer.Form.NFC).lowercase(Locale.ROOT)

        /** [path] tal cual, en NFC y en NFD, sin repetir: las formas en que el ZIP puede guardarlo. */
        fun variants(path: String): List<String> = listOf(
            path,
            Normalizer.normalize(path, Normalizer.Form.NFC),
            Normalizer.normalize(path, Normalizer.Form.NFD),
        ).distinct()
    }
}

/**
 * Las notas de un libro que no las marca como tales (B2, B30): lo que nombran las llamadas de nota del
 * cuerpo ([NoteCalls]). Un EPUB 2 de ePubLibre, de Calibre o de Gutenberg trae sus notas como párrafos
 * corrientes (`<p id="nt1">`, `<div class="footnote">`), en el capítulo o en un fichero de notas, y sin esto se
 * leerían en mitad del capítulo o como un capítulo «Notas» más.
 *
 * - Es nota lo que salió del elemento al que lleva una llamada, si son párrafos, no pasan de
 *   [MAX_NOTE_BLOCKS] y ninguno lleva a su vez una llamada: un párrafo con llamadas es cuerpo, y así la vuelta
 *   desde una nota no aparta nunca el párrafo de su llamada. Un ancla vacía (el `<a id>` del principio de una
 *   nota) nombra el párrafo en el que está.
 * - El ancla de algo que no se lee (una nota de EPUB 3, que ya no se lee) no nombra nada.
 * - Un documento cuyos párrafos son todos notas es un fichero de notas, y no se lee entero, título incluido.
 *
 * Límite conocido: de una nota de varios párrafos que se nombra con un ancla vacía en el primero (las de
 * Gutenberg) solo se aparta ese primero; los demás se leen.
 */
internal class NoteBodies private constructor(
    private val notes: Set<BlockRef>,
    private val notesDocuments: Set<Int>,
) {
    fun isNote(
        document: Int,
        block: Int,
    ): Boolean = BlockRef(document, block) in notes

    fun isNotesDocument(document: Int): Boolean = document in notesDocuments

    companion object {
        /** Los párrafos de una nota, como mucho: más ya no es una nota. 🟦 */
        const val MAX_NOTE_BLOCKS = 10

        fun of(
            documents: List<SpineDocument>,
            paths: SpinePaths,
        ): NoteBodies {
            val notes = HashSet<BlockRef>()
            documents.forEachIndexed { d, document ->
                for (block in document.content.blocks) {
                    val targets = (block as? XhtmlBlock.Paragraph)?.noteTargets.orEmpty()
                    targets.forEach { href -> notes += targetOf(href, d, documents, paths) }
                }
            }
            val notesDocuments = notes.mapTo(HashSet()) { it.document }
                .filterTo(HashSet()) { onlyNotes(it, documents[it].content.blocks, notes) }
            return NoteBodies(notes, notesDocuments)
        }

        /** Los bloques de la nota a la que lleva [href] desde el documento [from]; ninguno si no es una nota. */
        private fun targetOf(
            href: String,
            from: Int,
            documents: List<SpineDocument>,
            paths: SpinePaths,
        ): List<BlockRef> {
            val document = documentOf(href, from, documents, paths) ?: return emptyList()
            val content = documents[document].content
            val range = EpubPaths.fragmentOf(href)?.let { content.anchors[it] }?.let(::rangeOf)
            val note = range?.takeIf { isNote(it, content.blocks) }
            return note?.map { BlockRef(document, it) }.orEmpty()
        }

        /** El documento de [href]: el mismo si solo lleva fragmento (`#n1`), y si no, el que nombra su ruta. */
        private fun documentOf(
            href: String,
            from: Int,
            documents: List<SpineDocument>,
            paths: SpinePaths,
        ): Int? = if (href.substringBefore('#').isBlank()) {
            from
        } else {
            EpubPaths.resolve(EpubPaths.directoryOf(documents[from].path), href)?.let(paths::indexOf)
        }

        /** Los bloques que salieron del elemento del ancla, o el que contiene un ancla vacía. */
        private fun rangeOf(anchor: XhtmlAnchor): IntRange? = when {
            anchor.skipped -> null
            anchor.end > anchor.start -> anchor.start until anchor.end
            else -> anchor.start..anchor.start
        }

        private fun isNote(
            range: IntRange,
            blocks: List<XhtmlBlock>,
        ): Boolean = range.last < blocks.size &&
            range.last - range.first < MAX_NOTE_BLOCKS &&
            range.all { (blocks[it] as? XhtmlBlock.Paragraph)?.noteTargets?.isEmpty() == true }

        private fun onlyNotes(
            document: Int,
            blocks: List<XhtmlBlock>,
            notes: Set<BlockRef>,
        ): Boolean = blocks.indices.all { blocks[it] !is XhtmlBlock.Paragraph || BlockRef(document, it) in notes }
    }
}
