package app.lectio.data.ingest.epub

import java.nio.charset.Charset

/**
 * Si unos bytes parecen un documento de marcas —XHTML, HTML o XML— o lo que deja un cifrado ([EpubDrm]).
 * Jsoup lee cualquier cosa como HTML: unos bytes cifrados salen como párrafos de caracteres sueltos y de
 * sustitución, sin error. Esto lo mira antes, con dos señales baratas sobre el principio del fichero:
 *
 * - lo primero que no es un blanco ni la marca de orden de bytes es `<`, como en todo documento de marcas
 *   (`<?xml`, `<!DOCTYPE`, `<html>`);
 * - casi no hay caracteres de control: un texto no lleva ninguno salvo los blancos, y en unos bytes al azar
 *   lo es uno de cada nueve.
 *
 * El principio se lee byte a byte (ISO-8859-1), que vale igual para UTF-8 y para las codificaciones de un
 * byte: lo que se cuenta son los bytes de control, que en UTF-8 solo son caracteres de control. Si el
 * documento es UTF-16 —por su marca de orden de bytes o, sin ella, porque empieza por `<?` en UTF-16, como
 * pide XML (apéndice F)—, se lee en UTF-16. Un documento vacío o en blanco no es una señal de nada, y pasa.
 */
internal object TextSniffer {
    fun looksLikeMarkup(bytes: ByteArray): Boolean {
        val head = head(bytes)
        val first = head.firstOrNull { !it.isWhitespace() && it.code != BYTE_ORDER_MARK }
        val startsAsMarkup = first == null || first == '<'
        val controls = head.count(::isControl)
        return startsAsMarkup && controls * PER_MILLE <= head.length * MAX_CONTROLS_PER_MILLE
    }

    /** Los primeros [HEAD_BYTES] bytes, decodificados como se dice arriba y sin la marca de orden de bytes. */
    private fun head(bytes: ByteArray): String {
        val length = minOf(bytes.size, HEAD_BYTES)
        val charset = charsetOf(bytes)
        val skip = if (charset == Charsets.ISO_8859_1 && startsWith(bytes, UTF_8_BOM)) UTF_8_BOM.size else 0
        return String(bytes, skip, length - skip, charset)
    }

    /** UTF-16 por su marca de orden de bytes o por un `<?` en UTF-16 sin ella; si no, byte a byte. */
    private fun charsetOf(bytes: ByteArray): Charset = when {
        startsWith(bytes, UTF_16BE_BOM) || startsWith(bytes, UTF_16BE_XML) -> Charsets.UTF_16BE
        startsWith(bytes, UTF_16LE_BOM) || startsWith(bytes, UTF_16LE_XML) -> Charsets.UTF_16LE
        else -> Charsets.ISO_8859_1
    }

    private fun startsWith(
        bytes: ByteArray,
        prefix: ByteArray,
    ): Boolean = bytes.size >= prefix.size && prefix.indices.all { bytes[it] == prefix[it] }

    /** Un carácter de control que no es un blanco de texto (tabulador, saltos de línea, avance de página). */
    private fun isControl(c: Char): Boolean = (c.code < SPACE && c.code !in TEXT_CONTROLS) || c.code == DELETE

    /** Lo que se mira del principio de cada documento: unas líneas bastan, y un capítulo cifrado lo es entero. */
    private const val HEAD_BYTES = 4_096

    /** Los caracteres de control que se toleran por cada mil: diez, lejos del ciento y pico de unos bytes al azar. */
    private const val MAX_CONTROLS_PER_MILLE = 10
    private const val PER_MILLE = 1_000
    private const val BYTE_ORDER_MARK = 0xFEFF
    private const val SPACE = 0x20
    private const val DELETE = 0x7F

    /** Tabulador, salto de línea, avance de página y retorno de carro. */
    private val TEXT_CONTROLS = setOf(0x09, 0x0A, 0x0C, 0x0D)
    private val UTF_8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    private val UTF_16BE_BOM = byteArrayOf(0xFE.toByte(), 0xFF.toByte())
    private val UTF_16LE_BOM = byteArrayOf(0xFF.toByte(), 0xFE.toByte())

    /** `<?` en UTF-16 sin marca de orden de bytes. */
    private val UTF_16BE_XML = byteArrayOf(0x00, 0x3C, 0x00, 0x3F)
    private val UTF_16LE_XML = byteArrayOf(0x3C, 0x00, 0x3F, 0x00)
}
