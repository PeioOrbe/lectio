package app.lectio.feature.bookreader

import androidx.lifecycle.SavedStateHandle
import app.lectio.domain.BodyWordMap
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi

/**
 * Lo que el lector cómodo espera a tener escrito y lo que recupera tras la muerte del proceso (capas-cd §3 «El
 * ejecutor» y «Muerte del proceso», G634), con una base que tarda cuando hace falta (`RigSessions.gate`): con los
 * dobles en memoria todo queda escrito antes de mirar, y un test que no lo frena pasaría aunque nadie esperase.
 *
 * - **«Entrenar desde aquí» y «Atrás»** no navegan hasta que el último fragmento y el cierre están escritos: el RSVP
 *   y el inicio tienen que ver la sesión ya cerrada, y el inicio cierra la que encuentre abierta (G629).
 * - **Tras la muerte del proceso** se vuelve a la página que se veía **con su ancla**, que no es su primera palabra
 *   cuando se aterrizó con el ancla exacta; y un regreso del RSVP que llega antes del primer aterrizaje manda sobre la
 *   página guardada y el marcador (capas-cd §6). La hoja de la nota no vuelve: lo que no se guardó se pierde (G634).
 * - **La nota de una selección nueva** se guarda aunque la página cambie con el panel abierto: el panel lleva lo
 *   seleccionado (ajuste 13: una provisional se cambia sola por la de verdad).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookReaderWaitAndRestoreTest : StringSpec({
    "«Entrenar desde aquí» no pide el RSVP hasta que la base ha escrito el último fragmento y el cierre" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.readPage(vm)
            rig.readPage(vm)
            val session = rig.sessions.all.single()
            val gate = CompletableDeferred<Unit>()
            rig.sessions.gate = gate

            rig.now += ComfortReaderRig.READ_NANOS
            rig.send(vm, BookReaderIntent.TrainFromHere)
            withClue("con el fragmento a medio escribir no se navega: la sesión sigue abierta") {
                rig.events.shouldBeEmpty()
                rig.sessions.get(session.id).shouldNotBeNull().isOpen shouldBe true
            }

            gate.complete(Unit)
            rig.settle()
            rig.events.single().shouldBeInstanceOf<BookReaderEvent.Train>()
            withClue("cuando llega Train, la sesión ya está escrita y cerrada") {
                rig.openAtEvent shouldContainExactly listOf(0)
            }
        }
    }

    "«Atrás» no sale hasta que la base ha escrito el último fragmento y el cierre" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.readPage(vm)
            rig.readPage(vm)
            val session = rig.sessions.all.single()
            val gate = CompletableDeferred<Unit>()
            rig.sessions.gate = gate

            rig.now += ComfortReaderRig.READ_NANOS
            rig.send(vm, BookReaderIntent.Back)
            withClue("con el fragmento a medio escribir no se sale: la sesión sigue abierta") {
                rig.events.shouldBeEmpty()
                rig.sessions.get(session.id).shouldNotBeNull().isOpen shouldBe true
            }

            gate.complete(Unit)
            rig.settle()
            rig.events shouldContainExactly listOf(BookReaderEvent.Exit)
            rig.openAtEvent shouldContainExactly listOf(0)
            rig.sessions.get(session.id).shouldNotBeNull().isOpen shouldBe false
        }
    }

    "tras la muerte del proceso vuelve a la página que se veía con su ancla exacta, no a su primera palabra" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val words = rig.book(text.id).words
            val saved = SavedStateHandle()
            val before = rig.viewModel(saved)
            rig.open(before, text.id)
            // el regreso del RSVP aterriza con el ancla exacta a mitad de una página del segundo trozo
            val place = words.locate(rig.midPageWordIn(chunk = 1, words = words))
            rig.send(before, BookReaderIntent.Returned(ReturnedPlace(place.segmentId, place.word)))
            val global = words.globalOf(place.segmentId, place.word).shouldNotBeNull()
            val shown = before.reading()
            withClue("el ancla es la palabra del regreso, a mitad de la página, y el marcador sigue al principio") {
                shown.sliderWord shouldBe global
                shown.page.span.first shouldNotBe global
                rig.markerWord(text.id) shouldBe 0
            }
            // con la nota de una selección a medio escribir
            val page = shown.page.shouldBeInstanceOf<ShownPage.Text>().page
            rig.send(before, BookReaderIntent.Select(page.startOffset, page.startOffset + SELECTED_CHARS))
            val selection = before.reading().selection.shouldNotBeNull()
            rig.send(before, BookReaderIntent.OpenSheet(ReaderSheet.Note(null, "", selection, QUOTE)))
            rig.send(before, BookReaderIntent.Background)

            val after = rig.viewModel(SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) }))
            rig.open(after, text.id)

            val restored = after.reading()
            restored.page.span shouldBe shown.page.span
            withClue("el ancla guardada, no la primera palabra de la página ni el marcador") {
                restored.sliderWord shouldBe global
            }
            withClue("la hoja de la nota y su borrador no sobreviven a la muerte del proceso (NoteEditorSheet, G634)") {
                restored.sheet.shouldBeNull()
                restored.selection.shouldBeNull()
            }
            rig.readPage(after)
            val session = rig.sessions.all.single()
            session.segmentId shouldBe place.segmentId
            withClue("el primer fragmento empieza en el ancla: lo de antes en la página no se dio por leído") {
                rig.sessions.blocks.single().startWordIndex shouldBe place.word
            }
        }
    }

    "un regreso del RSVP que llega antes del primer aterrizaje manda sobre la página guardada y el marcador" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val words = rig.book(text.id).words
            val saved = SavedStateHandle()
            val before = rig.viewModel(saved)
            rig.open(before, text.id)
            rig.readPage(before)
            rig.send(before, BookReaderIntent.TrainFromHere)
            rig.send(before, BookReaderIntent.Background)
            rig.events.single().shouldBeInstanceOf<BookReaderEvent.Train>()
            val savedPage = before.reading().page.span

            // el proceso muere con el RSVP encima; al volver, la ruta entrega el regreso antes de medir la pantalla
            val place = words.locate(rig.midPageWordIn(chunk = 1, words = words))
            val global = words.globalOf(place.segmentId, place.word).shouldNotBeNull()
            val after = rig.viewModel(SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) }))
            after.start(text.id, null)
            after.onIntent(BookReaderIntent.Device(rig.device))
            after.onIntent(BookReaderIntent.Returned(ReturnedPlace(place.segmentId, place.word)))
            rig.settle()
            withClue("sin las medidas de la pantalla todavía no hay página") {
                after.uiState.value shouldBe BookReaderUiState.Loading
            }

            rig.send(after, BookReaderIntent.Layout(rig.screen()))
            val landed = after.reading()
            withClue("aterriza en el regreso con el ancla exacta, no en la página guardada ni en el marcador") {
                (global in savedPage.first until savedPage.end) shouldBe false
                landed.sliderWord shouldBe global
                (global in landed.page.span.first until landed.page.span.end) shouldBe true
            }
        }
    }

    "la nota de una selección nueva se guarda aunque la página cambie con el panel abierto (ajuste 13)" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            rig.readInAnotherSitting(text.id, chunk = 0, words = 0..FAR_MARKER_LAST, finish = false)
            val written = rig.sessions.blocks.size
            rig.cutPages = mapOf(0 to 1, 1 to 0)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            val provisional = vm.reading().page.shouldBeInstanceOf<ShownPage.Text>().page
            provisional.provisional shouldBe true
            rig.send(vm, BookReaderIntent.Select(provisional.startOffset, provisional.startOffset + SELECTED_CHARS))
            val selection = vm.reading().selection.shouldNotBeNull()
            // lo que manda la barra de la selección al tocar «Nota»: el panel, con lo seleccionado y su cita
            rig.send(vm, BookReaderIntent.OpenSheet(ReaderSheet.Note(null, "", selection, QUOTE)))

            // mientras se escribe, la página de verdad llega y sustituye a la provisional: la selección se va
            rig.sources.single().cutAll()
            rig.settle()
            vm.reading().page.shouldBeInstanceOf<ShownPage.Text>().page.provisional shouldBe false
            vm.reading().selection.shouldBeNull()
            vm.reading().sheet.shouldBeInstanceOf<ReaderSheet.Note>().quote shouldBe QUOTE

            rig.send(vm, BookReaderIntent.SaveNote(NOTE))
            val highlight = rig.highlights.all.single()
            highlight.startOffset shouldBe selection.start
            highlight.endOffset shouldBe selection.end
            highlight.note shouldBe NOTE
            vm.reading().sheet.shouldBeNull()
            withClue("una marca no es una medida: no escribe ningún fragmento") {
                rig.sessions.blocks.size shouldBe written
            }
        }
    }
})

/**
 * Una palabra del trozo [chunk] que **no** es la primera de su página: tres después del principio de la primera página
 * que está entera en ese trozo y le deja sitio. Así el ancla exacta y `página.first` son palabras distintas, y pasar
 * esa página con tiempo abre una sola sesión, la de ese trozo.
 */
internal fun ComfortReaderRig.midPageWordIn(
    chunk: Int,
    words: BodyWordMap,
): Int {
    val pages = sources.last().real.values.flatten().map { words.wordAt(it.startOffset) to words.wordAt(it.endOffset) }
    val roomy = pages.first { (first, end) ->
        words.locate(first).chunk == chunk && first + INTO_PAGE < end && end <= words.bounds.endOf(chunk)
    }
    return roomy.first + INTO_PAGE
}

private const val SELECTED_CHARS = 5
private const val FAR_MARKER_LAST = 60
private const val INTO_PAGE = 3
private const val QUOTE = "lo seleccionado"
private const val NOTE = "idea para el capítulo 3"
