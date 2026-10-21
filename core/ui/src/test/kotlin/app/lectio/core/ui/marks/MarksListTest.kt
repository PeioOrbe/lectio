package app.lectio.core.ui.marks

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.i18n.R
import app.lectio.core.model.BookmarkRecord
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.HighlightRecord
import app.lectio.domain.BookChapter
import app.lectio.domain.MarkActions
import app.lectio.domain.TextMarks
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.random.Random
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Las filas de la lista de marcas (G612), sin Android: una por marca, **en el orden del libro**, con el capítulo que
 * la contiene, el porcentaje que da quien la usa, y el color y la nota solo en los subrayados. Las marcas y los
 * capítulos salen de un `Random` con semilla fija.
 */
class MarkRowsTest : StringSpec({

    "una fila por marca, en el orden del libro, con su capítulo, su porcentaje, su color y su nota" {
        checkAll(PropTestConfig(seed = SEED, iterations = ITERATIONS), Arb.long()) { seed ->
            val random = Random(seed)
            val chapters = randomChapters(random)
            val length = chapters.last().bodyEnd
            val marks = randomMarks(random, length)
            val percentAt = { offset: Int -> offset * PERCENT / length }

            val rows = markRowsOf(marks, chapters, percentAt)

            rows.size shouldBe marks.bookmarks.size + marks.highlights.size
            rows.map { it.key } shouldContainExactlyInAnyOrder
                marks.bookmarks.map { MarkKey.Bookmark(it.id) } + marks.highlights.map { MarkKey.Highlight(it.id) }
            rows.zipWithNext().forEach { (a, b) ->
                withClue("$a antes que $b") { (a.bodyOffset <= b.bodyOffset) shouldBe true }
            }
            rows.forEach { row ->
                val chapter = chapters.last { it.bodyStart <= row.bodyOffset }
                withClue(row) {
                    row.chapterLabel shouldBe chapter.label
                    row.percent shouldBe percentAt(row.bodyOffset)
                }
            }
            marks.bookmarks.forEach { b ->
                rows.single { it.key == MarkKey.Bookmark(b.id) } shouldBe MarkRow(
                    key = MarkKey.Bookmark(b.id),
                    bodyOffset = b.bodyOffset,
                    chapterLabel = labelAt(chapters, b.bodyOffset),
                    percent = percentAt(b.bodyOffset),
                    quote = b.quote,
                    color = null,
                    note = null,
                )
            }
            marks.highlights.forEach { h ->
                val row = rows.single { it.key == MarkKey.Highlight(h.id) }
                row.bodyOffset shouldBe h.startOffset
                row.quote shouldBe h.quote
                row.color shouldBe h.color
                row.note shouldBe h.note
            }
        }
    }

    "en el mismo sitio, el marcador va antes que el subrayado" {
        val marks = TextMarks(listOf(bookmark("b", 40)), listOf(highlight("a", 40, 60), highlight("c", 10, 20)))

        markRowsOf(marks, CHAPTERS, percentAt = { 0 }).map { it.key } shouldContainExactly listOf(
            MarkKey.Highlight("c"),
            MarkKey.Bookmark("b"),
            MarkKey.Highlight("a"),
        )
    }

    "un libro sin capítulos con título deja la etiqueta vacía, y sin marcas no hay filas" {
        val untitled = listOf(BookChapter(0, null, "", 0, 500, 0, 90))

        val one = TextMarks(listOf(bookmark("b", 120)), emptyList())

        markRowsOf(one, untitled, percentAt = { 24 }).single().chapterLabel shouldBe ""
        markRowsOf(TextMarks.EMPTY, CHAPTERS, percentAt = { 0 }).shouldBeEmpty()
    }

    "dónde está: el tipo de marca y, si el capítulo tiene título, el capítulo" {
        whereTemplate(row(MarkKey.Bookmark("b"), "Capítulo primero")) shouldBe R.string.marks_where_bookmark
        whereTemplate(row(MarkKey.Bookmark("b"), "")) shouldBe R.string.marks_where_bookmark_no_chapter
        whereTemplate(row(MarkKey.Highlight("h"), "Capítulo primero")) shouldBe R.string.marks_where_highlight
        whereTemplate(row(MarkKey.Highlight("h"), "  ")) shouldBe R.string.marks_where_highlight_no_chapter
    }

    "la cita de un marcador cortado lleva «…»; la de un subrayado, nunca, y los saltos de línea son espacios" {
        val cut = "a".repeat(MarkActions.BOOKMARK_QUOTE_CHARS)
        displayedQuote(row(MarkKey.Bookmark("b"), "", quote = cut)) shouldBe "$cut…"
        displayedQuote(row(MarkKey.Bookmark("b"), "", quote = "Fin del capítulo.")) shouldBe "Fin del capítulo."
        displayedQuote(row(MarkKey.Highlight("h"), "", quote = cut)) shouldBe cut
        val twoLines = row(MarkKey.Highlight("h"), "", quote = "Capítulo II\nQue trata")
        displayedQuote(twoLines) shouldBe "Capítulo II Que trata"
    }

    "los filtros: todo, solo los marcadores y solo lo que tiene una nota que enseñar" {
        val rows = listOf(
            row(MarkKey.Bookmark("b"), ""),
            row(MarkKey.Highlight("sin"), ""),
            row(MarkKey.Highlight("con"), "", note = "una nota"),
            row(MarkKey.Highlight("blanca"), "", note = "   "),
        )

        rows.filter(MarkFilter.ALL::admits) shouldBe rows
        rows.filter(MarkFilter.BOOKMARKS::admits).map { it.key.id } shouldContainExactly listOf("b")
        rows.filter(MarkFilter.NOTED::admits).map { it.key.id } shouldContainExactly listOf("con")
    }
}) {
    private companion object {
        const val SEED = 20_261_017L
        const val ITERATIONS = 300
        const val PERCENT = 100

        val CHAPTERS = listOf(
            BookChapter(0, "c1", "Capítulo primero", 0, 1_000, 0, 180),
            BookChapter(1, "c2", "Capítulo II", 1_000, 2_000, 180, 360),
        )

        /** De dos a doce capítulos seguidos desde el 0, con etiquetas españolas, alguna vacía. */
        fun randomChapters(random: Random): List<BookChapter> {
            val count = random.nextInt(2, 13)
            var start = 0
            return List(count) { index ->
                val end = start + random.nextInt(50, 4_000)
                val label = if (random.nextInt(5) == 0) "" else LABELS[random.nextInt(LABELS.size)] + " $index"
                BookChapter(index, "c$index", label, start, end, 0, 0).also { start = end }
            }
        }

        /** Hasta treinta marcadores y treinta subrayados en `[0, length)`, algunos en el mismo sitio. */
        fun randomMarks(
            random: Random,
            length: Int,
        ): TextMarks {
            val spots = List(random.nextInt(1, 8)) { random.nextInt(length) }
            val at = { if (random.nextBoolean()) spots[random.nextInt(spots.size)] else random.nextInt(length) }
            val bookmarks = List(random.nextInt(0, 31)) { bookmark("b$it", at()) }
            val highlights = List(random.nextInt(0, 31)) {
                val start = at()
                highlight(
                    id = "h$it",
                    start = start,
                    end = minOf(length, start + random.nextInt(1, 200)).coerceAtLeast(start + 1),
                    color = HighlightColor.entries[random.nextInt(HighlightColor.entries.size)],
                    note = listOf(null, "", "¿Qué es «adarga»?", "Nota — larga\ncon salto").random(random),
                )
            }
            return TextMarks(bookmarks.shuffled(random), highlights.shuffled(random))
        }

        fun labelAt(
            chapters: List<BookChapter>,
            offset: Int,
        ): String = chapters.last { it.bodyStart <= offset }.label

        val LABELS = listOf("Capítulo", "Parte I · Capítulo", "¿Quién es Rocinante?", "Epílogo —")
    }
}

/**
 * La lista de marcas dibujada (G612), con Robolectric y en español: tocar una fila es ir a ella, los filtros dejan
 * ver lo suyo, y **quitar un subrayado con nota pregunta antes** —cancelar no quita nada—, mientras que un marcador o
 * un subrayado sin nota se quitan sin preguntar.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp")
class MarksListTest {
    @get:Rule
    val compose = createComposeRule()

    private val opened = ArrayList<Int>()
    private val deleted = ArrayList<MarkKey>()
    private val edited = ArrayList<String>()

    @Test
    fun tocarUnaFilaVaASuSitio() {
        show(listOf(BOOKMARK_ROW))

        compose.onNodeWithText(BOOKMARK_QUOTE, substring = true).performSemanticsAction(SemanticsActions.OnClick)

        opened shouldContainExactly listOf(BOOKMARK_ROW.bodyOffset)
    }

    @Test
    fun dondeEstaVaEnMayusculasConElCapituloYElPorcentaje() {
        show(listOf(NOTED_ROW))

        compose.onNodeWithText("SUBRAYADO · CAPÍTULO PRIMERO · 12$NBSP%").assertExists()
    }

    @Test
    fun unMarcadorSeQuitaSinPreguntar() {
        show(listOf(BOOKMARK_ROW))

        compose.onNodeWithText("Quitar").performClick()

        deleted shouldContainExactly listOf(BOOKMARK_ROW.key)
    }

    @Test
    fun unSubrayadoSinNotaSeQuitaSinPreguntar() {
        show(listOf(PLAIN_ROW))

        compose.onNodeWithText("Quitar").performClick()

        deleted shouldContainExactly listOf(PLAIN_ROW.key)
    }

    @Test
    fun unSubrayadoConNotaPreguntaYCancelarNoQuitaNada() {
        show(listOf(NOTED_ROW))

        compose.onNodeWithText("Quitar").performClick()
        compose.onNodeWithText("¿Quitar el subrayado?").assertExists()
        compose.onNodeWithText("Cancelar").performClick()

        deleted.shouldBeEmpty()
        compose.onNodeWithText("¿Quitar el subrayado?").assertDoesNotExist()
    }

    @Test
    fun unSubrayadoConNotaSeQuitaAlConfirmar() {
        show(listOf(NOTED_ROW))

        compose.onNodeWithText("Quitar").performClick()
        compose.onNode(hasText("Quitar") and hasAnyAncestor(isDialog())).performClick()

        deleted shouldContainExactly listOf(NOTED_ROW.key)
    }

    @Test
    fun editarOAnadirLaNotaDeUnSubrayado() {
        show(listOf(NOTED_ROW, PLAIN_ROW))

        compose.onNodeWithText("Editar la nota").performClick()
        compose.onNodeWithText("Añadir una nota").performClick()

        edited shouldContainExactly listOf(NOTED_ROW.key.id, PLAIN_ROW.key.id)
    }

    @Test
    fun losFiltrosCuentanYDejanVerLoSuyo() {
        show(listOf(BOOKMARK_ROW, PLAIN_ROW, NOTED_ROW))

        compose.onNodeWithText("Todo · 3").assertExists()
        compose.onNodeWithText("Con nota · 1").performClick()

        compose.onNodeWithText(NOTED_ROW.quote).assertExists()
        compose.onNodeWithText(PLAIN_ROW.quote).assertDoesNotExist()
        compose.onNodeWithText(BOOKMARK_QUOTE, substring = true).assertDoesNotExist()

        compose.onNodeWithText("Marcadores · 1").performClick()
        compose.onNodeWithText(BOOKMARK_QUOTE, substring = true).assertExists()
        compose.onNodeWithText(NOTED_ROW.quote).assertDoesNotExist()
    }

    @Test
    fun sinMarcasLoDiceSinFiltros() {
        show(emptyList())

        compose.onNodeWithText("Este libro no tiene marcadores ni subrayados.").assertExists()
        compose.onNodeWithText("Todo · 0").assertDoesNotExist()
    }

    private fun show(rows: List<MarkRow>) {
        compose.setContent {
            MaterialTheme {
                MarksList(
                    rows = rows,
                    swatch = { Color.Yellow },
                    onOpen = { opened += it },
                    onDelete = { deleted += it },
                    onEditNote = { edited += it },
                )
            }
        }
        compose.waitForIdle()
    }

    private companion object {
        val NBSP = Char(0x00A0)
        const val BOOKMARK_QUOTE = "En un lugar de la Mancha"

        val BOOKMARK_ROW = MarkRow(MarkKey.Bookmark("b1"), 0, "Capítulo primero", 0, BOOKMARK_QUOTE, null, null)
        val PLAIN_ROW =
            MarkRow(MarkKey.Highlight("h1"), 300, "Capítulo primero", 5, "vellorí", HighlightColor.BLUE, null)
        val NOTED_ROW = MarkRow(
            MarkKey.Highlight("h2"),
            700,
            "Capítulo primero",
            12,
            "lanza en astillero, adarga antigua, rocín flaco y galgo corredor",
            HighlightColor.YELLOW,
            "Los cuatro atributos del hidalgo pobre.",
        )
    }
}

private fun row(
    key: MarkKey,
    chapter: String,
    quote: String = "una cita",
    note: String? = null,
) = MarkRow(key, 0, chapter, 0, quote, (key as? MarkKey.Highlight)?.let { HighlightColor.GREEN }, note)

private fun bookmark(
    id: String,
    at: Int,
) = BookmarkRecord(id, "t", at, "cita de $id", CREATED)

private fun highlight(
    id: String,
    start: Int,
    end: Int,
    color: HighlightColor = HighlightColor.YELLOW,
    note: String? = null,
) = HighlightRecord(id, "t", start, end, "cita de $id", color, note, CREATED, CREATED)

private val CREATED: Instant = Instant.parse("2026-10-17T10:00:00Z")
