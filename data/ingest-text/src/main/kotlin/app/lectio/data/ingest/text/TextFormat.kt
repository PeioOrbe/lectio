package app.lectio.data.ingest.text

import app.lectio.core.model.TextSource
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
         * Un tipo concreto manda (`text/markdown` es Markdown aunque se llame `.txt`), pero muchos
         * gestores de ficheros dan uno genérico: `application/octet-stream`, o `text/plain` para un
         * `.md`. Con un tipo genérico o sin tipo, manda la extensión; y `text/plain` sin una
         * extensión de Markdown es texto plano, se llame como se llame.
         */
        fun of(
            mimeType: String?,
            fileName: String?,
        ): TextFormat? {
            val mime = mimeType?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            val byExtension = when (extensionOf(fileName)) {
                in MARKDOWN_EXTENSIONS -> MARKDOWN
                in PLAIN_EXTENSIONS -> PLAIN
                else -> null
            }
            return when {
                mime in MARKDOWN_MIMES -> MARKDOWN
                mime == null || mime in GENERIC_MIMES -> byExtension
                mime == PLAIN_MIME -> byExtension ?: PLAIN
                else -> null
            }
        }

        /** El título por defecto: el nombre del fichero sin su extensión (`Mi libro.txt` → `Mi libro`). */
        fun titleOf(fileName: String?): String? {
            val name = fileName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val dot = name.lastIndexOf('.')
            return (if (dot > 0) name.substring(0, dot) else name).trim().takeIf { it.isNotEmpty() }
        }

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
        private val GENERIC_MIMES = setOf("application/octet-stream", "application/unknown", "*/*")
        private val MARKDOWN_EXTENSIONS = setOf("md", "markdown")
        private val PLAIN_EXTENSIONS = setOf("txt")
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
}
