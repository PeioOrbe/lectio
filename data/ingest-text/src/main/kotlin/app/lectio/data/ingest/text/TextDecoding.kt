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
 * 3. **UTF-8 con reemplazo** si casi todas las secuencias multibyte son válidas ([MIN_UTF8_SHARE]):
 *    un fichero UTF-8 con un byte suelto de latin-1 —dos ficheros pegados, un correo reenviado— se
 *    lee entero bien, con un `U+FFFD` en ese byte, en lugar de salir todo como `Ã±`.
 * 4. Si no, **Windows-1252** siempre. En los caracteres imprimibles es un superconjunto de
 *    ISO-8859-1: entre `0x80` y `0x9F`, donde latin-1 pone controles C1 que no aparecen en texto
 *    real y que borraría el limpiador de caracteres (docs/05 §3.1), Windows-1252 pone las comillas
 *    `“ ”`, la raya, los puntos suspensivos o el euro, que es lo que el Bloc de notas guardaba en
 *    «ANSI». Decidido con el integrador el 20-09-2026: un `.txt` de Windows no pierde así sus
 *    comillas tipográficas ni sus rayas, y el resto de los bytes se leen igual en las dos.
 *
 * UTF-32 no se reconoce: su BOM empieza como la de UTF-16 LE y nadie guarda así un texto.
 */
object TextDecoding {
    fun decode(bytes: ByteArray): DecodedText {
        val bom = Bom.entries.firstOrNull { it.matches(bytes) }
        val utf8 = if (bom == null) utf8(bytes) else null
        val (text, encoding) = when {
            bom != null -> String(bytes, bom.bytes.size, bytes.size - bom.bytes.size, bom.encoding.charset) to
                bom.encoding
            utf8 != null -> utf8 to TextEncoding.UTF_8
            else -> String(bytes, TextEncoding.WINDOWS_1252.charset) to TextEncoding.WINDOWS_1252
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

    /**
     * El texto como UTF-8, o null si el fichero no lo es. Si el UTF-8 estricto falla, cuenta las
     * secuencias multibyte bien formadas frente a los bytes ≥ `0x80` que no encajan en ninguna: un
     * texto en latin-1 no tiene ninguna válida —tras una letra acentuada tendría que venir un byte de
     * continuación, que en latin-1 es un control C1—, así que basta con separar «casi todas válidas»
     * de «casi ninguna».
     */
    private fun utf8(bytes: ByteArray): String? {
        strictUtf8(bytes)?.let { return it }
        val scan = scanUtf8(bytes)
        val share = if (scan.valid == 0) 0.0 else scan.valid.toDouble() / (scan.valid + scan.invalid)
        // el reemplazo lo pone el propio decodificador: U+FFFD donde el byte no encaja
        return if (share >= MIN_UTF8_SHARE) String(bytes, Charsets.UTF_8) else null
    }

    /** Las secuencias multibyte bien formadas y los bytes ≥ `0x80` que no encajan en ninguna. */
    private class Utf8Scan(
        val valid: Int,
        val invalid: Int,
    )

    private fun scanUtf8(bytes: ByteArray): Utf8Scan {
        var valid = 0
        var invalid = 0
        var i = 0
        while (i < bytes.size) {
            val lead = bytes[i].toInt() and BYTE_MASK
            if (lead < ASCII_LIMIT) {
                i++
                continue
            }
            val length = sequenceLength(bytes, i, lead)
            if (length > 1) valid++ else invalid++
            i += length
        }
        return Utf8Scan(valid, invalid)
    }

    /**
     * Los bytes que ocupa la secuencia que empieza en [at], o 1 si ese byte no empieza ninguna válida:
     * una continuación suelta, un `0xC0`/`0xC1` (que solo darían secuencias sobrelargas) o una secuencia
     * cortada. No comprueba los rangos sobrelargos ni los sustitutos: de esta cuenta solo sale una
     * proporción, y del texto se encarga después el decodificador de la JDK.
     */
    private fun sequenceLength(
        bytes: ByteArray,
        at: Int,
        lead: Int,
    ): Int {
        val expected = when (lead) {
            in TWO_BYTE_LEADS -> TWO_BYTES
            in THREE_BYTE_LEADS -> THREE_BYTES
            in FOUR_BYTE_LEADS -> FOUR_BYTES
            else -> 1
        }
        val complete = expected > 1 &&
            at + expected <= bytes.size &&
            (1 until expected).all { (bytes[at + it].toInt() and BYTE_MASK) in CONTINUATION }
        return if (complete) expected else 1
    }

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

    /**
     * Proporción mínima de secuencias multibyte válidas, entre las válidas y los bytes altos que no
     * encajan, para leer como UTF-8 un fichero que el UTF-8 estricto rechaza. Un texto en latin-1 se
     * queda en 0 o casi, y uno en UTF-8 con un byte suelto de otra codificación pasa de 0,75 en cuanto
     * tiene tres palabras con tilde; no hace falta afinar más.
     */
    private const val MIN_UTF8_SHARE = 0.75

    @Suppress("MagicNumber") // los rangos de UTF-8, tal como los fija Unicode
    private val CONTINUATION = 0x80..0xBF

    @Suppress("MagicNumber")
    private val TWO_BYTE_LEADS = 0xC2..0xDF

    @Suppress("MagicNumber")
    private val THREE_BYTE_LEADS = 0xE0..0xEF

    @Suppress("MagicNumber")
    private val FOUR_BYTE_LEADS = 0xF0..0xF4

    private const val ASCII_LIMIT = 0x80
    private const val TWO_BYTES = 2
    private const val THREE_BYTES = 3
    private const val FOUR_BYTES = 4

    /** Basta con mirar el principio: un binario tiene nulos enseguida, en la cabecera. */
    private const val BINARY_PROBE_BYTES = 8192

    private val NEXT_LINE = Char(0x85)
    private val LINE_SEPARATOR = Char(0x2028)
    private val PARAGRAPH_SEPARATOR = Char(0x2029)
}
