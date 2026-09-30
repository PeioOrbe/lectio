package app.lectio.core.ui.text

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.i18n.R
import app.lectio.domain.BookPlace
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.of
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Qué plantilla dice el lugar en el libro (fase 9, lectura de corrido): sin Android, sobre la elección.
 * «Terminado» solo con el libro acabado; si no, el porcentaje con el capítulo y la página que haya, y
 * nunca una página sin su total.
 */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que es donde va la semilla
class BookPlaceTemplateTest : StringSpec({

    "terminado dice «Terminado», tenga capítulo y página o no" {
        val atTheEnd = label(chapter = "La memoria", page = 300, pageCount = 300, percent = 100, finished = true)

        bookPlaceTemplate(atTheEnd) shouldBe R.string.book_place_finished
        bookPlaceTemplate(label(percent = 100, finished = true)) shouldBe R.string.book_place_finished
    }

    "con capítulo y página, las tres cosas" {
        bookPlaceTemplate(label(chapter = "La memoria", page = 132, pageCount = 300)) shouldBe
            R.string.book_place_chapter_page_percent
    }

    "con página y sin capítulo, la página y el porcentaje" {
        bookPlaceTemplate(label(page = 132, pageCount = 300)) shouldBe R.string.book_place_page_percent
    }

    "con capítulo y sin página, el capítulo y el porcentaje" {
        bookPlaceTemplate(label(chapter = "La memoria")) shouldBe R.string.book_place_chapter_percent
    }

    "sin capítulo ni página, solo el porcentaje" {
        bookPlaceTemplate(label()) shouldBe R.string.book_place_percent
    }

    "una página sin total no se escribe: diría «página 132 de» nada" {
        bookPlaceTemplate(label(chapter = "La memoria", page = 132)) shouldBe R.string.book_place_chapter_percent
        bookPlaceTemplate(label(page = 132)) shouldBe R.string.book_place_percent
        bookPlaceTemplate(label(pageCount = 300)) shouldBe R.string.book_place_percent
    }

    "un capítulo sin título no se nombra" {
        // BookPlace deja la etiqueta vacía sin título; una en blanco escribiría « · 44 %».
        bookPlaceTemplate(label(chapter = "", page = 132, pageCount = 300)) shouldBe R.string.book_place_page_percent
        bookPlaceTemplate(label(chapter = "   ")) shouldBe R.string.book_place_percent
    }

    "toLabel lleva los cinco datos del lugar tal cual" {
        val reading = BookPlace("Parte I · Capítulo 1", page = 132, pageCount = 300, percent = 44, finished = false)
        val done = BookPlace(chapterLabel = "", page = null, pageCount = null, percent = 100, finished = true)

        reading.toLabel() shouldBe BookPlaceLabel("Parte I · Capítulo 1", 132, 300, 44, finished = false)
        done.toLabel() shouldBe BookPlaceLabel("", page = null, pageCount = null, percent = 100, finished = true)
    }

    "cualquier lugar: la plantilla nombra el capítulo y la página solo si los hay, y terminado manda" {
        // La semilla va fija: el plugin de los motores la pone para :engine:*, aquí no hay quien lo haga.
        checkAll(
            PropTestConfig(seed = SEED, iterations = 500),
            Arb.of("", " ", "La memoria", "Parte I · Capítulo 1", "¿Qué es leer?", "Preámbulo — «notas»"),
            Arb.int(1..999).orNull(0.3),
            Arb.int(1..999).orNull(0.3),
            Arb.int(0..100),
            Arb.boolean(),
        ) { chapter, page, pageCount, percent, finished ->
            val named = chapter.isNotBlank()
            val paged = page != null && pageCount != null
            bookPlaceTemplate(BookPlaceLabel(chapter, page, pageCount, percent, finished)) shouldBe when {
                finished -> R.string.book_place_finished
                named && paged -> R.string.book_place_chapter_page_percent
                paged -> R.string.book_place_page_percent
                named -> R.string.book_place_chapter_percent
                else -> R.string.book_place_percent
            }
        }
    }
})

/**
 * La línea escrita, en los dos idiomas (fase 9): el orden de los argumentos de cada plantilla y el «%»,
 * con espacio duro en español y pegado en inglés, como el resto de la app (`quality_extraction`).
 *
 * El porcentaje es una **posición** y la plantilla sin capítulo ni página lo dice («Vas por el 44 %»), no
 * «44 % leído» (R6 de la revisión adversarial): con trozos leídos fuera de orden, por dónde va la palabra y
 * cuánto se ha leído no coinciden, y el inicio, el lector y el resumen de la tanda decían «0 % leído» con
 * seis de diez trozos leídos (docs/00 P1).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BookPlaceTextTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = "es-rES")
    fun enEspanol() {
        texts() shouldBe listOf(
            "La memoria · página 132 de 300 · 44$NBSP%",
            "Página 132 de 300 · 44$NBSP%",
            "La memoria · 44$NBSP%",
            "Vas por el 44$NBSP%",
            "Terminado",
        )
    }

    @Test
    @Config(qualifiers = "en-rUS")
    fun enIngles() {
        texts() shouldBe listOf(
            "La memoria · page 132 of 300 · 44%",
            "Page 132 of 300 · 44%",
            "La memoria · 44%",
            "At 44%",
            "Finished",
        )
    }

    @Test
    @Config(qualifiers = "es-rES")
    fun elPorcentajeSoloNoDiceLeido() {
        // «leído» afirmaría una cantidad, y lo que hay es una posición (R6)
        texts()[PERCENT_ONLY].contains("leído") shouldBe false
    }

    @Test
    @Config(qualifiers = "en-rUS")
    fun thePercentageAloneDoesNotSayRead() {
        texts()[PERCENT_ONLY].contains("read") shouldBe false
    }

    /** Las cinco plantillas, en el orden de [SAMPLES]. */
    private fun texts(): List<String> {
        var texts = emptyList<String>()
        compose.setContent { texts = SAMPLES.map { bookPlaceText(it) } }
        compose.waitForIdle()
        return texts
    }

    private companion object {
        /** El espacio duro del «44 %» español: escrito literal no se vería. */
        val NBSP = Char(0x00A0)

        /** La de solo el porcentaje, en [SAMPLES]. */
        const val PERCENT_ONLY = 3

        val SAMPLES = listOf(
            label(chapter = "La memoria", page = 132, pageCount = 300),
            label(page = 132, pageCount = 300),
            label(chapter = "La memoria"),
            label(),
            label(chapter = "La memoria", page = 300, pageCount = 300, percent = 100, finished = true),
        )
    }
}

private fun label(
    chapter: String = "",
    page: Int? = null,
    pageCount: Int? = null,
    percent: Int = 44,
    finished: Boolean = false,
) = BookPlaceLabel(chapter, page, pageCount, percent, finished)

private const val SEED = 20_260_930L
