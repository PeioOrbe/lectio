package app.lectio.data.ingest.epub

import java.io.ByteArrayOutputStream

/**
 * Las rutas de un EPUB (docs/05 §2.2). Dentro del ZIP cada fichero se nombra por su ruta desde la raíz
 * (`OEBPS/Text/Capítulo 1.xhtml`); el OPF, el índice y los capítulos los nombran con referencias de URL
 * relativas a su propia carpeta (`../Text/Cap%C3%ADtulo%201.xhtml#nota3`), con `%` para lo que no es ASCII
 * o es un espacio y con un fragmento detrás. Aquí se pasa de lo segundo a lo primero.
 */
internal object EpubPaths {
    /** La carpeta de [path], sin la barra final; vacía si está en la raíz. */
    fun directoryOf(path: String): String = path.substringBeforeLast('/', missingDelimiterValue = "")

    /**
     * La ruta dentro del ZIP a la que lleva [href] desde la carpeta [base], sin su fragmento; null si no
     * lleva a ningún fichero del libro: vacía (`#nota3` es el mismo documento), con esquema (`http:`,
     * `mailto:`) o saliéndose de la raíz con `..`. Una referencia que empieza por `/` va desde la raíz.
     */
    fun resolve(
        base: String,
        href: String,
    ): String? {
        val reference = href.substringBefore('#').substringBefore('?').trim()
        val outside = reference.isEmpty() || SCHEME.containsMatchIn(reference)
        return if (outside) null else normalize(joined(base, decode(reference)))
    }

    /** El fragmento de [href], lo de detrás de `#`, decodificado; null si no tiene o está vacío. */
    fun fragmentOf(href: String): String? =
        href.substringAfter('#', missingDelimiterValue = "").takeIf { it.isNotEmpty() }?.let(::decode)

    /**
     * [text] con sus escapes `%XX` convertidos en los bytes UTF-8 que nombran. A diferencia de
     * `URLDecoder`, un `+` se queda como está: en una ruta no es un espacio. Un `%` que no va seguido de dos
     * cifras hexadecimales se queda tal cual.
     */
    fun decode(text: String): String {
        if ('%' !in text) return text
        val bytes = ByteArrayOutputStream(text.length)
        var i = 0
        while (i < text.length) i = decodeAt(text, i, bytes)
        return bytes.toByteArray().toString(Charsets.UTF_8)
    }

    /**
     * Escribe en [bytes] lo que empieza en [i] —un escape, o el tramo hasta el siguiente `%`— y devuelve
     * dónde sigue.
     */
    private fun decodeAt(
        text: String,
        i: Int,
        bytes: ByteArrayOutputStream,
    ): Int {
        val escaped = if (text[i] == '%') hexByteAt(text, i + 1) else null
        if (escaped != null) {
            bytes.write(escaped)
            return i + ESCAPE_LENGTH
        }
        // hasta el siguiente %, entero: así un par sustituto nunca se parte en dos
        val next = text.indexOf('%', i + 1).let { if (it < 0) text.length else it }
        bytes.write(text.substring(i, next).toByteArray(Charsets.UTF_8))
        return next
    }

    private fun hexByteAt(
        text: String,
        at: Int,
    ): Int? {
        val high = text.getOrNull(at)?.let { Character.digit(it, HEX) } ?: -1
        val low = text.getOrNull(at + 1)?.let { Character.digit(it, HEX) } ?: -1
        return if (high >= 0 && low >= 0) high * HEX + low else null
    }

    private fun joined(
        base: String,
        reference: String,
    ): String = if (reference.startsWith('/') || base.isEmpty()) reference else "$base/$reference"

    /** Sin `.` ni `..` ni barras de más; null si sube por encima de la raíz o no queda nada. */
    private fun normalize(path: String): String? {
        val segments = ArrayList<String>()
        for (segment in path.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (segments.isEmpty()) return null else segments.removeAt(segments.lastIndex)
                else -> segments += segment
            }
        }
        return segments.joinToString("/").takeIf { it.isNotEmpty() }
    }

    private const val HEX = 16

    /** `%` y dos cifras. */
    private const val ESCAPE_LENGTH = 3

    /** Un esquema de URL, como `http:` o `mailto:`: lo que lleva fuera del libro. */
    private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")
}
