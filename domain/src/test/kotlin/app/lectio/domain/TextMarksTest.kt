package app.lectio.domain

import app.lectio.core.model.BookmarkRecord
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.HighlightRecord
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.first

/**
 * Las marcas del lector cómodo (G594 y G612): el marcador es un interruptor por página, su cita son los primeros
 * caracteres de la página tal cual, la de un subrayado es exactamente lo subrayado, y después solo cambian el color
 * y la nota, cada uno sin tocar el otro.
 */
class TextMarksTest : StringSpec({

    val start = Instant.parse("2026-10-17T09:00:00Z")

    /** Un cuerpo con tildes, ñ, `¿`, comillas latinas y raya, de más de ochenta caracteres por página. */
    val body = "¿Qué año fue aquel? —preguntó Íñigo—. «El de la gran nevada», contestó la señora, " +
        "sin levantar la vista de la labor. Afuera, el viento silbaba entre los álamos del camino.\n" +
        "Nadie volvió a hablar de ello.\n"
    val second = body.indexOf("Nadie")

    class Fixture {
        val bookmarks = FakeBookmarks()
        val highlights = FakeHighlights()
        val clock = SteppingClock(Instant.parse("2026-10-17T09:00:00Z"))
        val marks = MarkActions(bookmarks, highlights, CountingIds("m"), clock)
        val observe = ObserveTextMarks(bookmarks, highlights)
    }

    // --- marcadores ---

    "poner el marcador en una página sin ninguno lo pone en su principio, con sus primeros 80 caracteres tal cual" {
        val f = Fixture()

        f.marks.toggleBookmark("libro", body, pageStart = 0, pageEnd = second, existing = emptyList())

        f.bookmarks.all shouldContainExactly listOf(
            BookmarkRecord("m1", "libro", bodyOffset = 0, quote = body.substring(0, 80), createdAt = start),
        )
        body.substring(0, 80).length shouldBe MarkActions.BOOKMARK_QUOTE_CHARS
    }

    "en una página más corta, la cita es la página entera, salto de línea incluido" {
        val f = Fixture()

        f.marks.toggleBookmark("libro", body, pageStart = second, pageEnd = body.length, existing = emptyList())

        f.bookmarks.all.single().quote shouldBe "Nadie volvió a hablar de ello.\n"
        f.bookmarks.all.single().bodyOffset shouldBe second
    }

    "volver a pulsarlo lo quita, con todos los de esa página; los de otras páginas y otros libros se quedan" {
        val f = Fixture()
        val here = BookmarkRecord("a", "libro", 0, "¿Qué", start)
        val alsoHere = BookmarkRecord("b", "libro", second - 1, "camino", start)
        val elsewhere = BookmarkRecord("c", "libro", second, "Nadie", start)
        val otherBook = BookmarkRecord("d", "otro", 10, "otro", start)
        listOf(here, alsoHere, elsewhere, otherBook).forEach { f.bookmarks.add(it) }

        f.marks.toggleBookmark("libro", body, 0, second, existing = listOf(here, alsoHere, elsewhere, otherBook))

        f.bookmarks.all shouldContainExactly listOf(elsewhere, otherBook)
    }

    "un marcador de otro libro en el mismo sitio no cuenta como el de esta página" {
        val f = Fixture()
        val otherBook = BookmarkRecord("d", "otro", 0, "otro", start)
        f.bookmarks.add(otherBook)

        f.marks.toggleBookmark("libro", body, 0, second, existing = listOf(otherBook))

        f.bookmarks.all.map { it.id } shouldContainExactly listOf("d", "m1")
    }

    "la cita no parte una letra escrita con dos caracteres" {
        val f = Fixture()
        // el emoji ocupa los caracteres 79 y 80: los ochenta primeros lo partirían
        val withEmoji = "a".repeat(79) + "📖" + " sigue el texto."

        f.marks.toggleBookmark("libro", withEmoji, 0, withEmoji.length, existing = emptyList())

        f.bookmarks.all.single().quote shouldBe "a".repeat(79)
        withClue("si el par es lo único que cabe, entra entero") {
            MarkActions.quoteEnd("📖", 0, 1) shouldBe 2
        }
    }

    "una página sin texto o fuera del cuerpo es un error de quien llama" {
        val f = Fixture()
        shouldThrow<IllegalArgumentException> { f.marks.toggleBookmark("libro", body, 5, 5, emptyList()) }
        shouldThrow<IllegalArgumentException> { f.marks.toggleBookmark("libro", body, 0, body.length + 1, emptyList()) }
        shouldThrow<IllegalArgumentException> { f.marks.toggleBookmark("libro", body, -1, 4, emptyList()) }
        f.bookmarks.all.shouldBeEmpty()
    }

    // --- subrayados ---

    "subrayar cita exactamente lo subrayado, nace sin nota y devuelve su id" {
        val f = Fixture()
        val from = body.indexOf("«")
        val to = body.indexOf("»") + 1

        val id = f.marks.highlight("libro", body, from, to, HighlightColor.GREEN)

        f.highlights.all shouldContainExactly listOf(
            HighlightRecord(
                id = id,
                textId = "libro",
                startOffset = from,
                endOffset = to,
                quote = "«El de la gran nevada»",
                color = HighlightColor.GREEN,
                note = null,
                createdAt = start,
                updatedAt = start,
            ),
        )
    }

    "cambiar el color conserva la nota, cambiar la nota conserva el color, y quitarla es null y no vacía" {
        val f = Fixture()
        f.marks.highlight("libro", body, 0, 19, HighlightColor.YELLOW)
        fun current() = f.highlights.all.single()

        f.clock.advance(Duration.ofMinutes(1))
        f.marks.setNote(current(), "La pregunta de Íñigo.")
        f.clock.advance(Duration.ofMinutes(1))
        f.marks.recolor(current(), HighlightColor.PINK)

        current().note shouldBe "La pregunta de Íñigo."
        current().color shouldBe HighlightColor.PINK
        current().createdAt shouldBe start
        current().updatedAt shouldBe start.plus(Duration.ofMinutes(2))
        current().quote shouldBe "¿Qué año fue aquel?"

        f.marks.setNote(current(), "")
        current().note shouldBe ""
        f.marks.setNote(current(), null)
        current().note shouldBe null
        current().color shouldBe HighlightColor.PINK
    }

    "un tramo vacío o fuera del cuerpo no se subraya" {
        val f = Fixture()
        shouldThrow<IllegalArgumentException> { f.marks.highlight("libro", body, 7, 7, HighlightColor.BLUE) }
        shouldThrow<IllegalArgumentException> { f.marks.highlight("libro", body, 9, 4, HighlightColor.BLUE) }
        shouldThrow<IllegalArgumentException> {
            f.marks.highlight("libro", body, 0, body.length + 1, HighlightColor.BLUE)
        }
        f.highlights.all.shouldBeEmpty()
    }

    "quitar un subrayado o un marcador los quita; quitar lo que ya no está no es un error" {
        val f = Fixture()
        val id = f.marks.highlight("libro", body, 0, 4, HighlightColor.BLUE)
        f.marks.toggleBookmark("libro", body, 0, second, emptyList())

        f.marks.removeHighlight(id)
        f.marks.removeHighlight(id)
        f.marks.removeBookmark(f.bookmarks.all.single().id)
        f.marks.removeBookmark("no-existe")

        f.highlights.all.shouldBeEmpty()
        f.bookmarks.all.shouldBeEmpty()
    }

    // --- las dos juntas ---

    "las marcas de un libro, al día y solo las suyas" {
        val f = Fixture()
        f.observe("libro").first() shouldBe TextMarks.EMPTY

        f.marks.toggleBookmark("libro", body, second, body.length, emptyList())
        f.marks.toggleBookmark("otro", body, 0, second, emptyList())
        val late = f.marks.highlight("libro", body, second, second + 5, HighlightColor.YELLOW)
        val early = f.marks.highlight("libro", body, 0, 4, HighlightColor.BLUE)

        val marks = f.observe("libro").first()
        marks.bookmarks.map { it.bodyOffset } shouldContainExactly listOf(second)
        withClue("en el orden del libro") { marks.highlights.map { it.id } shouldContainExactly listOf(early, late) }
    }
})
