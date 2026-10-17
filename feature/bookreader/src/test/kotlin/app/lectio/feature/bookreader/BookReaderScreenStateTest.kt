package app.lectio.feature.bookreader

import app.lectio.core.model.BookmarkRecord
import app.lectio.core.model.ComfortLimits
import app.lectio.core.model.ComfortMargins
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.SegmentKind
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent

/**
 * Lo que el lector cómodo le da a la pantalla, con los casos de uso de verdad sobre los dobles de [ComfortReaderRig]:
 *
 * - **El porcentaje de cada marca** ya está calculado cuando la lista lo pide —fuera del hilo principal y con su
 *   propio mapa de palabras—: pedirlo no tokeniza nada ni echa del mapa del lector los trozos de la página.
 * - **«Aa»** aplica cada cambio a lo último que se pidió: dos toques seguidos se suman.
 * - **Las barras y la selección** no se ven a la vez: la de arriba taparía la barra de la selección y sus toques.
 * - **La búsqueda** dice de qué consulta son sus aciertos (G611).
 * - **Si abrir el libro o su primera página fallan**, el lector lo dice y ofrece «Volver».
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookReaderScreenStateTest : StringSpec({
    "el porcentaje de cada marca ya está calculado: pedirlo no tokeniza nada ni vacía el mapa de la página" {
        comfortReaderTest { rig ->
            val text = rig.importBook(List(CHAPTERS) { "Capítulo $it" to PARAGRAPHS })
            val chunks = rig.chunks(text.id)
            withClue("más trozos con marca de los que guarda el mapa de palabras del lector (8)") {
                chunks.size shouldBeGreaterThan CACHED_CHUNKS
            }
            chunks.forEachIndexed { i, chunk -> rig.bookmarks.add(bookmark("b$i", text.id, chunk.charStart + 2)) }
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            val reading = vm.reading()
            reading.marks.bookmarks shouldHaveSize chunks.size

            // lo que hace «Marcadores y subrayados» al abrirse, en el hilo principal: el porcentaje de cada marca
            val tokenized = rig.profile.words
            val percents = reading.marks.bookmarks.map { reading.percentAt(it.bodyOffset) }
            withClue("pedir el porcentaje de cada marca no tokeniza ningún trozo") {
                rig.profile.words shouldBe tokenized
            }
            withClue("y la página siguiente, en el mismo trozo, sigue en el mapa del lector: pasarla no tokeniza") {
                rig.skipPage(vm)
                rig.profile.words shouldBe tokenized
            }

            val words = rig.book(text.id).words
            val expected = reading.marks.bookmarks.map { words.percentAt(words.wordAt(it.bodyOffset)) }
            withClue("con la regla de la ficha: BodyWordMap.percentAt de wordAt") {
                percents shouldContainExactly expected
            }
            percents.distinct().size shouldBeGreaterThan 1
        }
    }

    "«Aa» aplica cada cambio a lo último que se pidió: dos «A+» seguidos suben dos pasos y «Anchos» no los deshace" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.send(vm, BookReaderIntent.OpenSheet(ReaderSheet.Aa))
            val start = vm.reading().comfort

            // tres toques antes de que llegue nada: el panel sigue enseñando los ajustes de antes
            vm.onIntent(BookReaderIntent.ChangeComfort(::larger))
            vm.onIntent(BookReaderIntent.ChangeComfort(::larger))
            vm.onIntent(BookReaderIntent.ChangeComfort { it.copy(margins = ComfortMargins.WIDE) })
            rig.settle()

            val saved = rig.settings.current.comfort
            saved.fontSizeSp shouldBe start.fontSizeSp + 2 * ComfortLimits.FONT_STEP_SP
            saved.margins shouldBe ComfortMargins.WIDE
            vm.reading().comfort shouldBe saved
        }
    }

    "seleccionar esconde las barras, y sacar las barras quita la selección: no se ven a la vez" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            val page = vm.reading().page.shouldBeInstanceOf<ShownPage.Text>().page

            rig.send(vm, BookReaderIntent.ToggleBars)
            vm.reading().bars shouldBe true
            rig.send(vm, BookReaderIntent.Select(page.startOffset, page.startOffset + SELECTED_CHARS))
            withClue("la barra de arriba taparía la de la selección, con sus colores y sus toques") {
                vm.reading().selection.shouldNotBeNull()
                vm.reading().bars shouldBe false
            }

            // «Mostrar controles» de TalkBack con la selección puesta
            rig.send(vm, BookReaderIntent.ToggleBars)
            vm.reading().bars shouldBe true
            vm.reading().selection.shouldBeNull()
        }
    }

    "los aciertos de la búsqueda dicen de qué consulta son: lo que se escribe no tiene ninguno hasta buscarlo (G611)" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.send(vm, BookReaderIntent.OpenSheet(ReaderSheet.Search("")))
            vm.reading().searchedFor.shouldBeNull()

            rig.send(vm, BookReaderIntent.Query(WORD))
            withClue("mientras se escribe, todavía no se ha buscado") {
                vm.reading().searchedFor shouldNotBe WORD
                vm.reading().searchHits.shouldBeEmpty()
            }
            advanceTimeBy(SEARCH_WAIT_MILLIS)
            runCurrent()

            vm.reading().searchedFor shouldBe WORD
            vm.reading().searchHits.shouldNotBeEmpty()
        }
    }

    "si abrir el libro falla, lo dice con «Volver» en vez de quedarse en blanco" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val body = rig.texts.content(text.id)
            val segments = rig.texts.observeSegments(text.id).first()
            val last = segments.filter { it.kind == SegmentKind.CHUNK }.maxBy { it.orderIndex }
            // unos trozos que no caben en el cuerpo: una base corrupta, que OpenComfortBook no disfraza de nada
            val broken = segments.map { if (it == last) it.copy(charEnd = body.length + OVERFLOW) else it }
            rig.texts.save(text, body, broken)

            val vm = rig.viewModel()
            rig.open(vm, text.id)

            vm.uiState.value shouldBe BookReaderUiState.Failed
            withClue("el fallo queda registrado") {
                rig.warnings.single().shouldBeInstanceOf<IllegalArgumentException>()
            }
            rig.warnings.clear()
            rig.send(vm, BookReaderIntent.Leave)
            rig.events shouldContainExactly listOf(BookReaderEvent.Exit)
            rig.sessions.all.shouldBeEmpty()
        }
    }

    "si cortar la primera página falla, lo dice con «Volver» en vez de quedarse en blanco" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val failure = IllegalStateException("el paginador no pudo cortar")
            rig.pagingFails = failure

            val vm = rig.viewModel()
            rig.open(vm, text.id)

            vm.uiState.value shouldBe BookReaderUiState.Failed
            withClue("el fallo queda registrado") { rig.warnings shouldContainExactly listOf(failure) }
            rig.warnings.clear()
            withClue("otras medidas no lo vuelven a intentar a medias: sigue diciéndolo") {
                rig.send(vm, BookReaderIntent.Layout(rig.screen(ComfortReaderRig.TABLET_WIDTH_PX)))
                vm.uiState.value shouldBe BookReaderUiState.Failed
            }
            rig.send(vm, BookReaderIntent.Back)
            rig.events shouldContainExactly listOf(BookReaderEvent.Exit)
        }
    }
})

/** «A+»: un paso más, sin pasar del tope. */
private fun larger(comfort: ComfortPreferences): ComfortPreferences = comfort.copy(
    fontSizeSp = (comfort.fontSizeSp + ComfortLimits.FONT_STEP_SP).coerceAtMost(ComfortLimits.MAX_FONT_SP),
)

private fun bookmark(
    id: String,
    textId: String,
    at: Int,
) = BookmarkRecord(id = id, textId = textId, bodyOffset = at, quote = "marca", createdAt = CREATED)

private val CREATED: Instant = Instant.parse("2026-10-17T10:00:00Z")

/** Seis capítulos de ocho párrafos: con trozos de 100 a 200 palabras, más de ocho trozos. */
private const val CHAPTERS = 6
private const val PARAGRAPHS = 8

/** Los trozos que guarda tokenizados el mapa de palabras del lector (`BodyWordMap`). */
private const val CACHED_CHUNKS = 8
private const val SELECTED_CHARS = 5
private const val OVERFLOW = 50

/** Una palabra del vocabulario de los libros del arnés: sale en todos los párrafos. */
private const val WORD = "lectura"

/** Lo que espera la búsqueda a que se deje de escribir (250 ms, capas-cd §5), y un poco más. */
private const val SEARCH_WAIT_MILLIS = 251L
