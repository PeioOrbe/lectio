package app.lectio.data.ingest.text

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Las codificaciones que reconoce [TextDecoding]. */
enum class TextEncoding(val charset: Charset) {
    UTF_8(Charsets.UTF_8),
    UTF_16LE(Charsets.UTF_16LE),
    UTF_16BE(Charsets.UTF_16BE),
    WINDOWS_1252(Charset.forName("windows-1252")),
    ISO_8859_1(Charsets.ISO_8859_1),
}

data class DecodedText(
    /** El texto, sin la marca de orden de bytes y con todos los saltos de línea como `\n`. */
    val text: String,
    val encoding: TextEncoding,
    /** true si el fichero declaraba su codificación con una BOM; false si se dedujo de los bytes. */
    val hadBom: Boolean,
)

/**
 * De los bytes de un fichero de texto a un `String` (docs/05 §2.3). Un `.txt` español antiguo suele
 * estar en latin-1 o en Windows-1252, y leído como UTF-8 da `Ã±` donde había una `ñ`: la
 * codificación hay que deducirla, porque un TXT no la declara.
 *
 * El orden de las pruebas:
 *
 * 1. **BOM** (UTF-8, UTF-16 LE, UTF-16 BE): el fichero dice lo que es, y manda.
 * 2. **UTF-8 estricto**, que rechaza cualquier secuencia mal formada. Un texto en latin-1 con tildes
 *    casi nunca es UTF-8 válido por casualidad: `é` es `E9`, que en UTF-8 tendría que ir seguido de
 *    dos bytes de continuación, y en español va seguido de una letra.
 * 3. **Windows-1252** si hay algún byte entre `0x80` y `0x9F`. En ISO-8859-1 esos bytes son
 *    controles C1, que no aparecen en texto real; en Windows-1252 son las comillas `“ ”`, la raya,
 *    los puntos suspensivos o el euro, que el Bloc de notas guardaba en «ANSI».
 * 4. Si no, **ISO-8859-1**. Fuera de `0x80`–`0x9F` las dos codificaciones coinciden, así que elegir
 *    una u otra no cambia el texto.
 *
 * UTF-32 no se reconoce: su BOM empieza como la de UTF-16 LE y nadie guarda así un texto.
 */
object TextDecoding {
    fun decode(bytes: ByteArray): DecodedText {
        val bom = Bom.entries.firstOrNull { it.matches(bytes) }
        val utf8 = if (bom == null) strictUtf8(bytes) else null
        val (text, encoding) = when {
            bom != null -> String(bytes, bom.bytes.size, bytes.size - bom.bytes.size, bom.encoding.charset) to
                bom.encoding
            utf8 != null -> utf8 to TextEncoding.UTF_8
            else -> legacyEncoding(bytes).let { String(bytes, it.charset) to it }
        }
        return DecodedText(normalizeLineBreaks(text), encoding, hadBom = bom != null)
    }

    /**
     * Todos los saltos de línea como `\n`: `\r\n` (Windows), `\r` suelto (Mac clásico), NEL, y el
     * separador de línea de Unicode. El separador de párrafo de Unicode se convierte en una línea en
     * blanco, que es como marca los párrafos un TXT.
     */
    fun normalizeLineBreaks(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            when (val c = text[i]) {
                '\r' -> {
                    sb.append('\n')
                    if (i + 1 < text.length && text[i + 1] == '\n') i++
                }
                NEXT_LINE, LINE_SEPARATOR -> sb.append('\n')
                PARAGRAPH_SEPARATOR -> sb.append("\n\n")
                else -> sb.append(c)
            }
            i++
        }
        return sb.toString()
    }

    /**
     * true si los primeros bytes tienen un `0x00` y el fichero no es UTF-16 con BOM: ningún texto
     * en UTF-8 ni en las codificaciones de un byte lleva nulos, y un PDF o un ZIP renombrados a
     * `.txt` sí. Decodificarlos daría un texto de basura que parecería importado.
     */
    fun looksBinary(bytes: ByteArray): Boolean {
        val bom = Bom.entries.firstOrNull { it.matches(bytes) }
        if (bom == Bom.UTF_16LE || bom == Bom.UTF_16BE) return false
        val end = minOf(bytes.size, BINARY_PROBE_BYTES)
        return (0 until end).any { bytes[it] == 0.toByte() }
    }

    /** Windows-1252 si hay algún byte de los controles C1 de latin-1; si no, latin-1. */
    private fun legacyEncoding(bytes: ByteArray): TextEncoding =
        if (bytes.any { (it.toInt() and BYTE_MASK) in C1_RANGE }) TextEncoding.WINDOWS_1252 else TextEncoding.ISO_8859_1

    private fun strictUtf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (ignored: CharacterCodingException) {
        null
    }

    @Suppress("MagicNumber") // las marcas de orden de bytes, tal como las fija Unicode
    private enum class Bom(
        val encoding: TextEncoding,
        vararg values: Int,
    ) {
        UTF_8(TextEncoding.UTF_8, 0xEF, 0xBB, 0xBF),
        UTF_16LE(TextEncoding.UTF_16LE, 0xFF, 0xFE),
        UTF_16BE(TextEncoding.UTF_16BE, 0xFE, 0xFF),
        ;

        val bytes: ByteArray = ByteArray(values.size) { values[it].toByte() }

        fun matches(data: ByteArray): Boolean = data.size >= bytes.size && bytes.indices.all { data[it] == bytes[it] }
    }

    private const val BYTE_MASK = 0xFF

    /** Los bytes que en ISO-8859-1 son controles C1 y en Windows-1252 son signos tipográficos. */
    private val C1_RANGE = 0x80..0x9F

    /** Basta con mirar el principio: un binario tiene nulos enseguida, en la cabecera. */
    private const val BINARY_PROBE_BYTES = 8192

    private val NEXT_LINE = Char(0x85)
    private val LINE_SEPARATOR = Char(0x2028)
    private val PARAGRAPH_SEPARATOR = Char(0x2029)
}
