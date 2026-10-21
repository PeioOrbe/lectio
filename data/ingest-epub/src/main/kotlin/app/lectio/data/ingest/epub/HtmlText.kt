package app.lectio.data.ingest.epub

import java.io.ByteArrayInputStream
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * Los documentos HTML y XHTML de dentro del libro, con Jsoup (G598, G600). **Solo se analizan bytes que ya
 * están en el ZIP**: Jsoup sabe abrir conexiones, y aquí no se abre ninguna (CLAUDE.md, regla 7; lo vigila
 * la guarda de fuentes de `NetworkPermissionOriginTest`). Tampoco sigue la DTD de un `<!DOCTYPE>`: el
 * analizador de HTML no la lee.
 */
internal object Html {
    /**
     * La codificación la decide Jsoup: la marca de orden de bytes, la declaración XML o el `<meta charset>`
     * y, si no hay ninguna, UTF-8, que es la de un EPUB. Las entidades de HTML (`&nbsp;`, `&#8212;`) se
     * decodifican; las que declara un subconjunto interno de la DTD no ([withoutInternalSubset]).
     */
    fun parse(bytes: ByteArray): Document = Jsoup.parse(ByteArrayInputStream(withoutInternalSubset(bytes)), null, "")

    /**
     * [bytes] con el subconjunto interno de su `<!DOCTYPE … [ … ]>` cambiado por `<!DOCTYPE html>`. El
     * analizador de HTML no sabe leerlo: cierra la DTD en el primer `>`, que es el de un `<!ENTITY …>`, y el
     * `]>` que queda acaba en el `<body>` como un párrafo del capítulo. Un EPUB hecho a mano lo escribe para
     * declarar `&nbsp;`, que el HTML ya conoce; una entidad propia (`&autor;`) se queda escrita tal cual,
     * como en el OPF, donde las de la DTD tampoco se expanden.
     *
     * Se busca solo en la cabecera, antes de `<html`, y leyendo los bytes como Latin-1, que vale para
     * cualquier codificación que escriba ASCII como ASCII (UTF-8, Latin-1, Windows-1252). Un capítulo en
     * UTF-16 con subconjunto interno no se arregla: es el límite conocido.
     */
    fun withoutInternalSubset(bytes: ByteArray): ByteArray {
        val head = String(bytes, 0, minOf(bytes.size, PROLOG_BYTES), Charsets.ISO_8859_1)
        val doctype = INTERNAL_SUBSET.find(head)
        val html = head.indexOf("<html", ignoreCase = true)
        val inProlog = doctype != null && (html < 0 || doctype.range.first < html)
        if (doctype == null || !inProlog) return bytes
        val replacement = PLAIN_DOCTYPE.toByteArray(Charsets.US_ASCII)
        return bytes.copyOfRange(0, doctype.range.first) + replacement +
            bytes.copyOfRange(doctype.range.last + 1, bytes.size)
    }

    /** Hasta dónde se busca la DTD: la cabecera de un XHTML, con un subconjunto interno largo. */
    private const val PROLOG_BYTES = 65_536
    private const val PLAIN_DOCTYPE = "<!DOCTYPE html>"

    /** `<!DOCTYPE` con lo que sea hasta su `[`, el subconjunto entero y el `]>` que lo cierra. */
    private val INTERNAL_SUBSET = Regex("""<!DOCTYPE[^\[>]*\[[\s\S]*?\]\s*>""", RegexOption.IGNORE_CASE)
}

/** Un trozo de texto con su cursiva y su negrita. */
internal data class StyledText(
    val text: String,
    val italic: Boolean,
    val bold: Boolean,
)

/** El texto como lo pinta un navegador: los espacios de HTML juntados en uno. */
internal object HtmlText {
    /**
     * Los trozos de un párrafo, con los espacios de HTML —espacio, tabulador, saltos y avance de página— juntados
     * en uno también de un trozo al siguiente, sin espacios en los extremos y con los trozos seguidos del mismo
     * estilo unidos. El espacio sin ruptura no es de HTML y se queda (lo trata la normalización, docs/05 §3.1).
     * El guion blando se quita: en un EPUB solo dice dónde se puede partir una palabra, y el libro no tiene
     * renglones propios que partir.
     *
     * Cada racha del mismo estilo se junta en un `StringBuilder` y se escribe una vez al cerrarse: un párrafo
     * con cientos de miles de trozos (un `<span></span>` entre cada letra) cuesta lo que mide, y no lo que mide
     * al cuadrado.
     */
    fun runs(pieces: List<StyledText>): List<StyledText> {
        val out = RunsBuilder()
        val collapser = Collapser()
        for (piece in pieces) {
            val text = collapser.collapse(piece.text)
            if (text.isNotEmpty()) out.append(text, piece.italic, piece.bold)
        }
        return out.build()
    }

    /** Lo que cruza de un trozo al siguiente al juntar espacios: si lo último que quedó fue un espacio. */
    private class Collapser {
        private var afterSpace = true // al principio de la línea, como tras un espacio: los del extremo se van

        fun collapse(raw: String): String {
            val text = StringBuilder(raw.length)
            for (c in raw) {
                val kept = when {
                    c.code == SOFT_HYPHEN -> null
                    isCollapsible(c) -> if (afterSpace) null else ' '
                    else -> c
                }
                if (kept != null) {
                    text.append(kept)
                    afterSpace = kept == ' '
                }
            }
            return text.toString()
        }
    }

    /** Las rachas del mismo estilo, cada una en su `StringBuilder` hasta que cambia el estilo. */
    private class RunsBuilder {
        private val out = ArrayList<StyledText>()
        private val current = StringBuilder()
        private var italic = false
        private var bold = false

        fun append(
            text: String,
            italic: Boolean,
            bold: Boolean,
        ) {
            if (current.isNotEmpty() && (italic != this.italic || bold != this.bold)) close()
            this.italic = italic
            this.bold = bold
            current.append(text)
        }

        /** Sin el espacio del final, que es como mucho uno, en la última racha; si se queda vacía, fuera. */
        fun build(): List<StyledText> {
            if (current.endsWith(' ')) current.setLength(current.length - 1)
            close()
            return out
        }

        private fun close() {
            if (current.isNotEmpty()) out += StyledText(current.toString(), italic, bold)
            current.setLength(0)
        }
    }

    /** [text] con los espacios de HTML juntados y sin los de los extremos: el de un título. */
    fun collapse(text: String): String =
        runs(listOf(StyledText(text, italic = false, bold = false))).joinToString("") { it.text }

    /** Las palabras de un atributo de lista (`class`, `epub:type`, `role`). */
    fun tokens(value: String): List<String> = value.split(WHITESPACE).filter { it.isNotEmpty() }

    /** Sin espacios de ningún tipo de más ni en los extremos: el de una etiqueta del índice. */
    fun clean(value: String): String = value.replace(WHITESPACE, " ").trim()

    private fun isCollapsible(c: Char): Boolean = c == ' ' || c == '\t' || c == '\n' || c == '\r' || c.code == FORM_FEED

    private const val SOFT_HYPHEN = 0xAD
    private const val FORM_FEED = 0x0C
    private val WHITESPACE = Regex("\\s+")
}

/**
 * Un párrafo que solo es un adorno de cambio de escena: `* * *`, `***`, `⁂`, `~`, `#`, una viñeta, un
 * florón o cualquier símbolo de los bloques de dingbats, símbolos varios o formas geométricas, hasta
 * [MAX_MARKS] sin contar espacios, y ni una letra ni una cifra. Las rayas y los puntos no cuentan: «—…» es
 * un silencio en un diálogo, no un cambio de escena.
 */
internal object Ornaments {
    private const val MAX_MARKS = 12

    /** `*` `#` `~` `§` `·` `•` `※` `⁂` `⁎` `∗`, por su código para que ninguno se pierda por el camino. */
    private val MARKS: Set<Int> = setOf(0x2A, 0x23, 0x7E, 0xA7, 0xB7, 0x2022, 0x203B, 0x2042, 0x204E, 0x2217)

    /** Formas geométricas, símbolos varios y dingbats (❦, ✻, ★…). */
    private val SYMBOL_BLOCKS: List<IntRange> = listOf(0x25A0..0x25FF, 0x2600..0x26FF, 0x2700..0x27BF)

    fun isSceneBreak(text: String): Boolean {
        val marks = text.filterNot { it.isWhitespace() }
        return marks.length in 1..MAX_MARKS && marks.all { isOrnament(it.code) }
    }

    private fun isOrnament(code: Int): Boolean = code in MARKS || SYMBOL_BLOCKS.any { code in it }
}
