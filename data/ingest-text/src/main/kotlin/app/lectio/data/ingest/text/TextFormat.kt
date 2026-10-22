package app.lectio.data.ingest.text

import app.lectio.core.model.TextSource
import app.lectio.engine.ingest.DocMeta
import app.lectio.engine.ingest.DocumentModel

/** Los formatos que lee :data:ingest-text (docs/05 §2.3), con la fuente que se guarda en el texto. */
enum class TextFormat(val source: TextSource) {
    PLAIN(TextSource.TXT),
    MARKDOWN(TextSource.MARKDOWN),
    ;

    companion object {
        /**
         * El formato de un fichero por su tipo MIME y su nombre, o null si no es de este módulo.
         *
         * Basta con que encaje una de las dos cosas, y solo se rechaza el fichero si no encaja ninguna
         * (decidido con el integrador el 20-09-2026): los gestores de ficheros y las apps que comparten
         * dan tipos para todos los gustos —`application/octet-stream`, `application/pdf` para un `.txt`,
         * `text/plain` para un `.md`, o ninguno—, y un `.txt` que se abre es mejor que un «formato no
         * admitido». El tipo concreto de Markdown manda sobre la extensión (`text/markdown` es Markdown
         * aunque se llame `.txt`); si no, manda la extensión, y solo cuando no dice nada, el tipo.
         *
         * **Un `.epub` no es nunca de este módulo**, diga lo que diga el tipo (fase 11, G598): es un ZIP, y lo
         * lee `:data:ingest-epub`. Los gestores de ficheros dan a veces `text/plain` a un `.epub`, y con él el
         * tipo lo haría texto; como quien importa elige el primer extractor que dice poder leer el fichero, y
         * el conjunto de extractores no tiene orden, dos que lo reclamaran lo darían a uno u otro al azar.
         */
        fun of(
            mimeType: String?,
            fileName: String?,
        ): TextFormat? {
            val mime = mimeType?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            val byMime = when {
                mime in MARKDOWN_MIMES -> MARKDOWN
                mime == PLAIN_MIME -> PLAIN
                else -> null
            }
            val extension = extensionOf(fileName)
            val byExtension = when (extension) {
                in MARKDOWN_EXTENSIONS -> MARKDOWN
                in PLAIN_EXTENSIONS -> PLAIN
                else -> null
            }
            return when {
                extension in OTHER_EXTRACTORS -> null
                byMime == MARKDOWN -> MARKDOWN
                else -> byExtension ?: byMime
            }
        }

        /**
         * El título por defecto: el nombre del fichero sin su extensión (`Mi libro.txt` → `Mi libro`), con los
         * guiones bajos como espacios (`mi_libro.txt` → `mi libro`, G905): un nombre sin espacios se partía por la
         * mitad en la portada y en la ficha.
         */
        fun titleOf(fileName: String?): String? {
            val name = fileName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val dot = name.lastIndexOf('.')
            val stem = if (dot > 0) name.substring(0, dot) else name
            return stem.replace('_', ' ').replace(WHITESPACE, " ").trim().takeIf { it.isNotEmpty() }
        }

        private val WHITESPACE = Regex("\\s+")

        /**
         * El nombre de fichero al final del último tramo de una URI, cuando el sistema no dio el suyo.
         * En una URI de documento ese tramo es el identificador del proveedor, que lleva ruta
         * (`primary:Download/libro.txt`), y en una `file://` de Windows, barras invertidas.
         */
        fun fileNameOf(lastPathSegment: String?): String? =
            lastPathSegment?.substringAfterLast('/')?.substringAfterLast('\\')?.substringAfterLast(':')
                ?.takeIf { it.isNotBlank() }

        private fun extensionOf(fileName: String?): String? =
            fileName?.substringAfterLast('.', missingDelimiterValue = "")?.trim()?.lowercase()?.takeIf {
                it.isNotEmpty()
            }

        private const val PLAIN_MIME = "text/plain"
        private val MARKDOWN_MIMES = setOf("text/markdown", "text/x-markdown")
        private val MARKDOWN_EXTENSIONS = setOf("md", "markdown")
        private val PLAIN_EXTENSIONS = setOf("txt")

        /** Las extensiones de lo que lee otro extractor aunque el tipo diga texto: el EPUB. */
        private val OTHER_EXTRACTORS = setOf("epub")
    }
}

/**
 * De los bytes de un fichero al [DocumentModel], sin Android: decodifica ([TextDecoding]) y parsea
 * según el formato. El título es el del frontmatter en Markdown y, si no hay, [fileTitle].
 */
object TextDocuments {
    fun parse(
        bytes: ByteArray,
        format: TextFormat,
        fileTitle: String?,
        config: PlainTextConfig = PlainTextConfig(),
    ): DocumentModel {
        val text = TextDecoding.decode(bytes).text
        return when (format) {
            TextFormat.PLAIN -> PlainTextParser(config).parse(text, title = fileTitle)
            TextFormat.MARKDOWN -> MarkdownParser.parse(text).let { doc ->
                doc.copy(meta = doc.meta.copy(title = doc.meta.title ?: fileTitle))
            }
        }
    }

    /**
     * Solo el título y el autor, sin parsear el cuerpo: es lo único que se pide al abrir el documento, y
     * parsear un libro de 16 MiB para leer dos campos duplicaba el trabajo de importarlo. En texto plano
     * no hay nada que leer, y en Markdown basta el frontmatter de la cabecera.
     */
    fun meta(
        bytes: ByteArray,
        format: TextFormat,
        fileTitle: String?,
    ): DocMeta = when (format) {
        TextFormat.PLAIN -> DocMeta(title = fileTitle, hasGeometry = false)
        TextFormat.MARKDOWN -> MarkdownParser.parse(frontMatterOf(TextDecoding.decode(bytes).text)).meta
            .let { it.copy(title = it.title ?: fileTitle) }
    }

    /** La cabecera del fichero hasta el cierre del frontmatter, o vacío si no empieza por uno. */
    private fun frontMatterOf(markdown: String): String {
        val firstBreak = markdown.indexOf('\n')
        val opens = firstBreak > 0 && markdown.substring(0, firstBreak).trimEnd() == FRONT_MATTER_FENCE
        val end = if (opens) FRONT_MATTER_END.find(markdown, startIndex = firstBreak) else null
        return if (end == null) "" else markdown.substring(0, end.range.last + 1)
    }

    private const val FRONT_MATTER_FENCE = "---"

    /** El cierre del frontmatter: una línea con `---` o con `...`, como los admite commonmark. */
    private val FRONT_MATTER_END = Regex("^(---|\\.\\.\\.)[ \\t]*$", RegexOption.MULTILINE)
}
