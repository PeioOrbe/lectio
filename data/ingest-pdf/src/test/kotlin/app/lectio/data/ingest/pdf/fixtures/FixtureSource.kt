package app.lectio.data.ingest.pdf.fixtures

/**
 * El texto de un fixture tal como lo escribe una persona, en `fixtures/source/NOMBRE.src.txt`, con
 * lo que el generador necesita saber para maquetarlo. Un bloque por línea:
 *
 * - `# Título` y `## 1. Sección`: títulos de nivel 1 y 2, como en [app.lectio.engine.ingest.EditableText].
 * - `[3] Texto de la nota`: la nota al pie 3.
 * - Cualquier otra línea no vacía: un párrafo.
 *
 * Dentro de un párrafo:
 *
 * - `{3}` es la llamada volada de la nota 3, pegada a la palabra (`tradición{3}.`).
 * - `|` fuerza un fin de línea en ese punto. Dentro de una palabra la corta con un guion
 *   (`concen|tración`); detrás de un guion de unión la corta sin añadir otro (`teórico-|práctico`);
 *   al final de una palabra corta entre palabras. `||` hace lo mismo y además cierra la página.
 *
 * El texto esperado de la ingesta ([expectedBody], [expectedNotes]) sale de aquí quitando las
 * marcas: es la verdad del generador, no la salida de ningún limpiador.
 */
internal object FixtureSource {
    sealed interface Block {
        data class Heading(
            val level: Int,
            val text: String,
        ) : Block

        data class Paragraph(
            val text: String,
        ) : Block

        data class Note(
            val number: Int,
            val text: String,
        ) : Block
    }

    private val HEADING = Regex("^(#{1,6})\\s+(.+)$")
    private val NOTE = Regex("^\\[(\\d+)]\\s+(.+)$")
    val CALL = Regex("\\{(\\d+)}")

    fun parse(source: String): List<Block> = source.lines().map(String::trim).filter(String::isNotEmpty).map { line ->
        val heading = HEADING.matchEntire(line)
        val note = NOTE.matchEntire(line)
        when {
            heading != null -> Block.Heading(heading.groupValues[1].length, heading.groupValues[2])
            note != null -> Block.Note(note.groupValues[1].toInt(), note.groupValues[2])
            else -> Block.Paragraph(line)
        }
    }

    /** El texto sin marcas de maquetación ni llamadas de nota. */
    fun plain(text: String): String = text.replace(CALL, "").replace("|", "")

    /**
     * El cuerpo que la ingesta debe producir, exactamente como lo escribe `EditableText.from`: un
     * párrafo por línea y los títulos como líneas `#`, separados por `\n` y **sin salto al final**.
     * Sin encabezados, números de página ni notas. El test de la cadena completa lo compara tal cual.
     */
    fun expectedBody(blocks: List<Block>): String = blocks.mapNotNull { block ->
        when (block) {
            is Block.Heading -> "#".repeat(block.level) + " " + plain(block.text)
            is Block.Paragraph -> plain(block.text)
            is Block.Note -> null
        }
    }.joinToString(separator = "\n")

    /**
     * Las notas al pie, una por línea y en el orden de sus números, que es el de aparición, con el
     * número delante tal como se imprime; como `ComposedText.footnotes` unidas por `\n`, sin salto
     * al final.
     */
    fun expectedNotes(blocks: List<Block>): String = blocks.filterIsInstance<Block.Note>().sortedBy { it.number }
        .joinToString(separator = "\n") { "${it.number} ${plain(it.text)}" }
}
