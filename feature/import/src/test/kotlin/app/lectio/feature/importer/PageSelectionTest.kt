package app.lectio.feature.importer

import app.lectio.engine.ingest.PageRangeResult
import app.lectio.engine.ingest.PageRanges
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll

/**
 * El selector de páginas de docs/05 §5: el campo y las miniaturas son la misma selección, y lo que se
 * extrae es lo que se ve.
 */
class PageSelectionTest : StringSpec({
    val book = PageSelectionUi(pageCount = 52)

    "por defecto, todo el documento: se extrae entero y se puede seguir" {
        book.wholeDocument shouldBe true
        book.canContinue shouldBe true
        book.selectedCount shouldBe 52
        PageSelection.pagesToExtract(book) shouldBe null
    }

    "el ejemplo de docs/05 §5, «12-18, 25, 40-», son las páginas 12 a 18, la 25 y de la 40 al final" {
        val typed = PageSelection.typed(book, "12-18, 25, 40-")
        typed.wholeDocument shouldBe false
        typed.error shouldBe null
        typed.canContinue shouldBe true
        PageSelection.pagesToExtract(typed) shouldBe ((11..17) + 24 + (39..51)).toSet()
        typed.selectedCount shouldBe 7 + 1 + 13
    }

    "cada error de PageRanges llega explicado, con lo escrito tal cual" {
        listOf(
            "" to RangeError.Empty,
            "12, a" to RangeError.Syntax("a"),
            "18-12" to RangeError.Reversed("18-12", 18, 12),
            "60-" to RangeError.OutOfRange("60-", 60, 52),
            "0" to RangeError.OutOfRange("0", 0, 52),
        ).forEach { (text, error) ->
            val typed = PageSelection.typed(book, text)
            typed.error shouldBe error
            typed.canContinue shouldBe false
        }
    }

    "mientras lo escrito no vale, las miniaturas siguen con lo último que valía" {
        val valid = PageSelection.typed(book, "12-18")
        val broken = PageSelection.typed(valid, "12-18, x")
        broken.selected shouldBe (11..17).toSet()
        broken.canContinue shouldBe false
    }

    "tocar una página con el documento entero la quita y deja todas las demás en el campo" {
        val toggled = PageSelection.toggled(book, 11)
        toggled.wholeDocument shouldBe false
        toggled.rangeText shouldBe "1–11, 13–52"
        toggled.isSelected(11) shouldBe false
        toggled.selectedCount shouldBe 51
    }

    "desmarcar la única página deja el campo vacío, con su error, y no se puede seguir" {
        val one = PageSelection.typed(book, "7")
        val none = PageSelection.toggled(one, 6)
        none.rangeText shouldBe ""
        none.error shouldBe RangeError.Empty
        none.canContinue shouldBe false
    }

    "volver a «todo el documento» quita el error; «páginas concretas» sin nada escrito no lo enseña aún" {
        val broken = PageSelection.typed(book, "x")
        PageSelection.whole(broken).error shouldBe null
        PageSelection.whole(broken).canContinue shouldBe true
        val specific = PageSelection.specific(book)
        specific.wholeDocument shouldBe false
        specific.error shouldBe null
        specific.canContinue shouldBe false
    }

    "una página fuera del documento no cambia nada" {
        PageSelection.toggled(book, 52) shouldBe book
        PageSelection.toggled(book, -1) shouldBe book
    }

    "tras cualquier serie de toques, el campo dice exactamente lo que marcan las miniaturas" {
        checkAll(
            PropTestConfig(seed = SEED, iterations = 300),
            Arb.int(1..80),
            Arb.list(Arb.int(0..79), 0..40),
        ) { pageCount, touches ->
            var state = PageSelectionUi(pageCount = pageCount)
            touches.filter { it < pageCount }.forEach { state = PageSelection.toggled(state, it) }
            val shown = (0 until pageCount).filter(state::isSelected).toSet()
            if (state.wholeDocument) {
                shown.size shouldBe pageCount
            } else if (shown.isEmpty()) {
                state.error shouldBe RangeError.Empty
            } else {
                PageRanges.parse(state.rangeText, pageCount) shouldBe PageRangeResult.Valid(shown)
                PageSelection.pagesToExtract(state) shouldBe shown
                state.selectedCount shouldBe shown.size
            }
        }
    }

    "tocar dos veces la misma página deja la selección como estaba" {
        checkAll(PropTestConfig(seed = SEED, iterations = 200), Arb.int(2..60), Arb.int(0..59)) { pageCount, page ->
            val start = PageSelection.typed(PageSelectionUi(pageCount = pageCount), "1-${pageCount / 2 + 1}")
            val target = page % pageCount
            val twice = PageSelection.toggled(PageSelection.toggled(start, target), target)
            twice.selected shouldBe start.selected
        }
    }
}) {
    private companion object {
        /** Los módulos Android no fijan la semilla de kotest como los motores: va aquí. */
        const val SEED = 20260919L
    }
}
