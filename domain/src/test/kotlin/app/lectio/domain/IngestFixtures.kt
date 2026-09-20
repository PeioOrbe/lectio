package app.lectio.domain

import app.lectio.engine.ingest.DocMeta
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextLine
import app.lectio.engine.ingest.TextRun
import app.lectio.engine.ingest.testing.Docs

/**
 * Documentos de prueba para la revisión y la importación, sobre la página A5 de [Docs]: un libro
 * con cabecera repetida, número de página, títulos en letra grande y párrafos justificados con
 * sangría, y documentos sin geometría como los de un TXT.
 */
object IngestFixtures {
    /** La cabecera que se repite en lo alto de cada página del libro. */
    const val RUNNING_HEADER = "Manual del buen lector"

    /** Un bloque de una página: un título o un párrafo ya partido en renglones. */
    sealed interface Block

    data class Title(val text: String) : Block

    data class Para(val rows: List<String>) : Block

    /** Un párrafo partido en renglones de la columna de [Docs], como lo maqueta un libro. */
    fun para(text: String): Para {
        val rows = ArrayList<String>()
        val sb = StringBuilder()
        var capacity = ((Docs.COLUMN_WIDTH - Docs.BODY_SIZE) / Docs.CHAR_WIDTH).toInt()
        for (word in text.split(' ')) {
            if (sb.isNotEmpty() && sb.length + 1 + word.length > capacity) {
                rows += sb.toString()
                sb.clear()
                capacity = (Docs.COLUMN_WIDTH / Docs.CHAR_WIDTH).toInt()
            }
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(word)
        }
        if (sb.isNotEmpty()) rows += sb.toString()
        return Para(rows)
    }

    /**
     * Una página del libro: la cabecera arriba (fuera de la columna), los bloques desde la primera
     * línea base y el número de página abajo, que es el índice más [firstNumber].
     */
    fun bookPage(
        index: Int,
        blocks: List<Block>,
        firstNumber: Int = 11,
    ): Page {
        val lines = ArrayList<TextLine>()
        lines += Docs.line(RUNNING_HEADER, y = HEADER_Y, fontSize = SMALL_SIZE, width = HEADER_WIDTH)
        var y = Docs.FIRST_BASELINE
        for (block in blocks) {
            when (block) {
                is Title -> {
                    if (lines.size > 1) y += Docs.LEADING
                    lines += Docs.line(block.text, y = y, fontSize = TITLE_SIZE)
                    y += 2 * Docs.LEADING
                }
                is Para -> block.rows.forEachIndexed { i, row ->
                    val indent = if (i == 0) Docs.BODY_SIZE else 0f
                    val last = i == block.rows.lastIndex
                    val width = if (last) row.length * Docs.CHAR_WIDTH else Docs.COLUMN_WIDTH - indent
                    lines += Docs.line(row, x = Docs.LEFT + indent, y = y, width = width)
                    y += Docs.LEADING
                }
            }
        }
        val number = "${index + firstNumber}"
        lines += Docs.line(number, x = PAGE_NUMBER_X, y = FOOTER_Y, fontSize = SMALL_SIZE)
        return Page(index, Docs.PAGE_WIDTH, Docs.PAGE_HEIGHT, lines)
    }

    /** Una línea sin geometría, con su papel y su unión con la siguiente, como la da un TXT. */
    fun plainLine(
        text: String,
        breakAfter: LineBreak = LineBreak.PARAGRAPH,
        role: LineRole = LineRole.BODY,
    ): TextLine = TextLine(listOf(TextRun(text)), role = role, breakAfter = breakAfter)

    fun plainDoc(vararg lines: TextLine): DocumentModel = DocumentModel(
        pages = listOf(Page(0, 0f, 0f, lines.toList())),
        meta = DocMeta(hasGeometry = false),
    )

    /** Una página con geometría y sin nada de texto: lo que da un PDF escaneado. */
    fun blankPage(index: Int): Page = Page(index, Docs.PAGE_WIDTH, Docs.PAGE_HEIGHT, emptyList())

    /** Prosa corriente para rellenar páginas: 48 palabras, dos frases. */
    const val PROSE: String = "La lectura atenta exige tiempo y calma, porque cada idea nueva se apoya en las " +
        "anteriores y la memoria de trabajo tiene un límite claro. Por eso conviene leer despacio al " +
        "principio, repasar lo que no se entiende y volver después sobre el texto con una pregunta concreta."

    private const val HEADER_Y = 30f
    private const val FOOTER_Y = 570f
    private const val SMALL_SIZE = 9f
    private const val TITLE_SIZE = 18f
    private const val HEADER_WIDTH = 100f
    private const val PAGE_NUMBER_X = 205f
}
