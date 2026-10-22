package app.lectio.feature.bookreader

import androidx.lifecycle.SavedStateHandle
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionRecord
import app.lectio.core.ui.marks.MarkKey
import app.lectio.domain.ComfortUnavailable
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs
import java.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent

/**
 * El lector cómodo (`BookReaderViewModel`) con los casos de uso de verdad sobre puertos en memoria y las páginas de
 * [FakePageSource] (capas-cd §7 «:feature:bookreader» y los ajustes 1, 2 y 14). Lo que se comprueba es lo que queda
 * escrito —las sesiones cómodas y sus fragmentos— y dónde aterriza la página, que es lo que dicen las decisiones:
 *
 * - **Abrir** va al marcador con el ancla exacta, y un libro terminado a «Fin» (G582, G630); abrir no escribe nada.
 * - **Un curado** no se abre por ningún camino y no escribe nada (G579).
 * - **La apertura perezosa** (G580): mirar o saltar páginas y salir no abre ninguna sesión.
 * - **La regla 6** (G586 y el ajuste 1): cambiar «Aa» —al cerrar el panel— o la pantalla cierra la sesión, y la
 *   siguiente pasada abre otra en la misma palabra con la presentación nueva congelada.
 * - **El puente con el RSVP** (G605, G627, G628 y los ajustes 2 y 14).
 * - **Aterrizar en una palabra** va a la página de su último carácter (G603, capa C): con páginas cortadas a mitad
 *   de palabra, la de su primer carácter sería la de antes.
 * - **Lo que sobrevive** a la muerte del proceso, a `ON_PAUSE` y a los 30 minutos fuera (G629, G634).
 * - **Lo que la pantalla necesita saber**: las teclas de volumen (G636), el orden de «Atrás», «Salir» sin ese orden,
 *   quitar una marca desde la lista (G612) y la pantalla encendida (G620).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookReaderViewModelTest : StringSpec({
    "abre en el marcador del libro, con el ancla exacta, y abrir no escribe nada" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            // una lectura en otra apertura deja el marcador a mitad de una página: la palabra 37 del primer trozo
            rig.readInAnotherSitting(text.id, chunk = 0, words = 0..MARKER_LAST, finish = false)
            rig.markerWord(text.id) shouldBe MARKER_LAST + 1
            val written = rig.sessions.all.size
            val blocks = rig.sessions.blocks.size

            val vm = rig.viewModel()
            rig.open(vm, text.id)

            val reading = vm.reading()
            val page = reading.page.shouldBeInstanceOf<ShownPage.Text>()
            val words = rig.book(text.id).words
            page.page shouldBeSameInstanceAs rig.sources.last().realAt(words.landingOffsetOf(MARKER_LAST + 1))
            withClue("el ancla es la palabra del marcador, no la primera de la página") {
                reading.sliderWord shouldBe MARKER_LAST + 1
                reading.bookPercent shouldBe words.percentAt(MARKER_LAST + 1)
            }
            reading.canTrain shouldBe true
            rig.sessions.all shouldHaveSize written
            rig.sessions.blocks shouldHaveSize blocks
        }
    }

    "un libro terminado se abre en «Fin» (G630)" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val chunks = rig.chunks(text.id)
            chunks.indices.forEach {
                rig.readInAnotherSitting(text.id, it, 0 until chunks[it].wordCount, finish = true)
            }

            val vm = rig.viewModel()
            rig.open(vm, text.id)

            val reading = vm.reading()
            val end = reading.page.shouldBeInstanceOf<ShownPage.BookEnd>()
            end.finished shouldBe true
            end.chunksLeft shouldBe 0
            reading.canTrain shouldBe false
            reading.pageInChapter.shouldBeNull()
            reading.minutesLeft.shouldBeNull()
        }
    }

    "un curado no se abre en páginas, no pagina nada y no escribe nada (G579)" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            rig.texts.replace(text.copy(isCurated = true))

            val vm = rig.viewModel()
            rig.open(vm, text.id)

            vm.uiState.value shouldBe BookReaderUiState.Unavailable(ComfortUnavailable.CURATED)
            rig.sources.shouldBeEmpty()
            rig.send(vm, BookReaderIntent.Next, BookReaderIntent.TrainFromHere, BookReaderIntent.Back)
            rig.events shouldContainExactly listOf(BookReaderEvent.Exit)
            rig.sessions.all.shouldBeEmpty()
            rig.sessions.blocks.shouldBeEmpty()
        }
    }

    "mirar y saltar páginas y salir no abre ninguna sesión; la primera pasada con tiempo abre una (G580)" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val glance = rig.viewModel()
            rig.open(glance, text.id)
            rig.skipPage(glance)
            rig.skipPage(glance)
            rig.send(glance, BookReaderIntent.Back)

            rig.events shouldContainExactly listOf(BookReaderEvent.Exit)
            rig.sessions.all.shouldBeEmpty()
            rig.markerWord(text.id) shouldBe 0

            val vm = rig.viewModel()
            rig.open(vm, text.id)
            val first = vm.reading().page.span
            first.first shouldBe 0
            rig.readPage(vm)

            val session = rig.sessions.all.single()
            session.isOpen shouldBe true
            session.mode shouldBe ReadingMode.COMFORT
            session.sittingId shouldBe session.id
            val block = rig.sessions.blocks.single()
            block.startWordIndex shouldBe 0
            block.endWordIndex shouldBe first.end - 1
            withClue("el marcador queda en la primera palabra de la página que se ve (G581)") {
                rig.markerWord(text.id) shouldBe vm.reading().page.span.first
            }
        }
    }

    "«Aa» se aplica en vivo y, al cerrarlo, cierra la sesión: la siguiente pasada abre otra en la misma palabra" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.readPage(vm)
            val before = rig.sessions.all.single()

            rig.send(vm, BookReaderIntent.OpenSheet(ReaderSheet.Aa))
            rig.send(vm, BookReaderIntent.ChangeComfort { it.copy(fontSizeSp = BIGGER_FONT_SP) })
            withClue("con «Aa» abierto se pinta con la letra nueva y la sesión sigue") {
                rig.sources shouldHaveSize 2
                vm.reading().comfort.fontSizeSp shouldBe BIGGER_FONT_SP
                rig.sessions.get(before.id).shouldNotBeNull().isOpen shouldBe true
            }
            rig.send(vm, BookReaderIntent.CloseSheet)

            val closed = rig.sessions.get(before.id).shouldNotBeNull()
            closed.isOpen shouldBe false
            closed.completed shouldBe false
            closed.continuedToEnd shouldBe false
            val sameWord = rig.sessions.blocks.last().endWordIndex + 1

            rig.readPage(vm)
            val next = rig.sessions.all.single { it.id != before.id }
            next.config.fontSizeSp shouldBe BIGGER_FONT_SP
            before.config.fontSizeSp shouldBe ComfortPreferences().fontSizeSp
            next.sittingId shouldBe before.sittingId
            rig.sessions.blocks.first { it.sessionId == next.id }.startWordIndex shouldBe sameWord
        }
    }

    "cerrar «Aa» con un cambio que no repagina, sin sesión abierta, reinicia la visita (G908)" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.sessions.all.shouldBeEmpty()

            // la página lleva a la vista tiempo de sobra para contar cuando se cambia el tema...
            rig.now += ComfortReaderRig.READ_NANOS
            rig.send(vm, BookReaderIntent.OpenSheet(ReaderSheet.Aa))
            rig.send(vm, BookReaderIntent.ChangeComfort { it.copy(theme = ReaderTheme.DARK) })
            rig.send(vm, BookReaderIntent.CloseSheet)
            withClue("el tema no repagina: se sigue pintando con las mismas páginas") { rig.sources shouldHaveSize 1 }

            // ...pero la visita empezó al cerrar «Aa»: pasarla ahora es un salto, y no abre ninguna sesión
            rig.skipPage(vm)
            withClue("el tiempo con la presentación de antes no cuenta (G908)") { rig.sessions.all.shouldBeEmpty() }

            // con tiempo desde entonces, la página siguiente sí cuenta
            rig.readPage(vm)
            rig.sessions.all shouldHaveSize 1
        }
    }

    "cambiar la pantalla con la sesión abierta la cierra; la pasada siguiente la abre en la misma palabra (ajuste 1)" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.readPage(vm)
            val before = rig.sessions.all.single()
            val word = vm.reading().page.span.first

            rig.send(vm, BookReaderIntent.Layout(rig.screen(ComfortReaderRig.TABLET_WIDTH_PX)))

            rig.sources shouldHaveSize 2
            rig.sources.first().closed shouldBe true
            val closed = rig.sessions.get(before.id).shouldNotBeNull()
            closed.isOpen shouldBe false
            closed.completed shouldBe false
            withClue("la página nueva lleva la primera palabra de la que se veía") {
                val span = vm.reading().page.span
                (word in span.first until span.end) shouldBe true
            }

            rig.readPage(vm)
            val next = rig.sessions.all.single { it.id != before.id }
            val margin = ComfortReaderRig.TABLET_WIDTH_PX / ComfortReaderRig.MARGIN_DIVISOR
            next.config.horizontalMarginDp shouldBe margin
            before.config.horizontalMarginDp shouldNotBe margin
            val local = rig.book(text.id).words.locate(word)
            next.segmentId shouldBe local.segmentId
            rig.sessions.blocks.first { it.sessionId == next.id }.startWordIndex shouldBe local.word
        }
    }

    "«Entrenar desde aquí» guarda, cierra y espera a que esté escrito antes de pedir el RSVP en la primera palabra" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.readPage(vm)
            rig.readPage(vm)
            val session = rig.sessions.all.single()
            rig.sessions.blocks shouldHaveSize 1
            val shown = vm.reading().page.span

            rig.now += ComfortReaderRig.READ_NANOS
            rig.send(vm, BookReaderIntent.TrainFromHere)

            val place = rig.book(text.id).words.locate(shown.first)
            rig.events shouldContainExactly listOf(BookReaderEvent.Train(text.id, place.segmentId, place.word))
            withClue("cuando llega Train, la sesión ya está guardada y cerrada") {
                rig.openAtEvent shouldContainExactly listOf(0)
            }
            rig.sessions.get(session.id).shouldNotBeNull().isOpen shouldBe false
            withClue("la página a la vista no cuenta (G627): lo guardado acaba en la anterior") {
                rig.sessions.blocks shouldHaveSize 2
                rig.sessions.blocks.last().endWordIndex shouldBe place.word - 1
            }
        }
    }

    "el regreso del RSVP aterriza con el ancla exacta, y la siguiente pasada abre la sesión en esa palabra" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val chunks = rig.chunks(text.id)
            val vm = rig.viewModel()
            rig.open(vm, text.id)

            rig.send(vm, BookReaderIntent.Returned(ReturnedPlace(chunks[1].id, RETURNED_WORD)))

            val global = rig.book(text.id).words.globalOf(chunks[1].id, RETURNED_WORD).shouldNotBeNull()
            val reading = vm.reading()
            reading.sliderWord shouldBe global
            val span = reading.page.span
            (global in span.first until span.end) shouldBe true
            rig.sessions.all.shouldBeEmpty()

            rig.readPage(vm)
            val session = rig.sessions.all.single()
            session.segmentId shouldBe chunks[1].id
            rig.sessions.blocks.single().startWordIndex shouldBe RETURNED_WORD
        }
    }

    "una palabra partida entre dos páginas es de la segunda: el marcador y el regreso aterrizan en ella (G603)" {
        comfortReaderTest { rig ->
            rig.splitWords = true
            val text = rig.importBook()
            val words = rig.book(text.id).words
            val glance = rig.viewModel()
            rig.open(glance, text.id)
            // las palabras que una página empieza a mitad: su primer carácter queda en la página de antes
            val split = rig.sources.single().real.values.flatten()
                .map { words.wordAt(it.startOffset) to it.startOffset }
                .filter { (w, start) -> w < words.totalWords && words.startOffsetOf(w) < start }
                .map { (w, _) -> w }
            val marker = split.first { it > 0 && words.locate(it).chunk == 0 }
            val returned = words.locate(split.first { words.locate(it).chunk == 1 })

            rig.readInAnotherSitting(text.id, chunk = 0, words = 0 until marker, finish = false)
            rig.markerWord(text.id) shouldBe marker
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            withClue("el marcador, en la página de su último carácter (landingOffsetOf), no en la de antes") {
                vm.reading().page.shouldBeInstanceOf<ShownPage.Text>().page shouldBeSameInstanceAs
                    rig.sources.last().realAt(words.landingOffsetOf(marker))
                vm.reading().sliderWord shouldBe marker
            }

            rig.send(vm, BookReaderIntent.Returned(ReturnedPlace(returned.segmentId, returned.word)))
            val global = words.globalOf(returned.segmentId, returned.word).shouldNotBeNull()
            withClue("el regreso del RSVP, también en la página que contiene la palabra") {
                val span = vm.reading().page.span
                (global in span.first until span.end) shouldBe true
                vm.reading().sliderWord shouldBe global
            }
        }
    }

    "el regreso al final de un trozo sin nada sin leer detrás aterriza en «Fin» (ajuste 14)" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val chunks = rig.chunks(text.id)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            val endOfFirst = ReturnedPlace(chunks[0].id, chunks[0].wordCount)

            rig.send(vm, BookReaderIntent.Returned(endOfFirst))
            withClue("con el trozo siguiente sin leer, la página de su primera palabra") {
                vm.reading().page.shouldBeInstanceOf<ShownPage.Text>()
                vm.reading().sliderWord shouldBe chunks[0].wordCount
            }

            (1 until chunks.size).forEach {
                rig.readInAnotherSitting(text.id, it, 0 until chunks[it].wordCount, finish = true)
            }
            rig.send(vm, BookReaderIntent.Returned(endOfFirst))

            val end = vm.reading().page.shouldBeInstanceOf<ShownPage.BookEnd>()
            end.finished shouldBe false
            end.chunksLeft shouldBe 1
        }
    }

    "tras «Entrenar desde aquí», volver sin regreso y con una sesión del RSVP más nueva va al marcador (ajuste 2)" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.readPage(vm)
            rig.send(vm, BookReaderIntent.TrainFromHere)
            val train = rig.events.single().shouldBeInstanceOf<BookReaderEvent.Train>()
            rig.send(vm, BookReaderIntent.Background)

            // el RSVP lee desde la palabra pedida y sale por un camino sin resultado
            val rsvp = rig.rsvpReading(text.id, train.segmentId, train.startWord until train.startWord + RSVP_WORDS)
            val marker = rig.book(text.id).words.globalOf(train.segmentId, train.startWord + RSVP_WORDS)
                .shouldNotBeNull()
            rig.markerWord(text.id) shouldBe marker
            rig.send(vm, BookReaderIntent.Foreground)

            vm.reading().sliderWord shouldBe marker
            rig.sessions.get(rsvp.id).shouldNotBeNull().mode shouldBe ReadingMode.RSVP
            withClue("pasar la página no hace retroceder el marcador") {
                rig.readPage(vm)
                rig.markerWord(text.id).shouldNotBeNull() shouldBeGreaterThan marker
            }
        }
    }

    "tras la muerte del proceso vuelve a la misma página y ancla, cierra la sesión huérfana y sigue la tanda" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val saved = SavedStateHandle()
            val before = rig.viewModel(saved)
            rig.open(before, text.id)
            rig.readPage(before)
            rig.readPage(before)
            rig.send(before, BookReaderIntent.Background)
            val orphan = rig.sessions.all.single()
            orphan.isOpen shouldBe true
            val shown = before.reading()

            val after = rig.viewModel(SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) }))
            withClue("ya aterrizó en esta entrada: el bodyOffset de la ruta no vuelve a contar") {
                rig.open(after, text.id, bodyOffset = 0)
            }

            val restored = after.reading()
            restored.page.span shouldBe shown.page.span
            restored.sliderWord shouldBe shown.sliderWord
            val closed = rig.sessions.get(orphan.id).shouldNotBeNull()
            closed.isOpen shouldBe false
            closed.completed shouldBe false

            rig.readPage(after)
            val next = rig.sessions.all.single { it.id != orphan.id }
            next.sittingId shouldBe orphan.sittingId
        }
    }

    "ON_PAUSE guarda lo leído con tiempo y la sesión sigue abierta" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.readPage(vm)
            rig.readPage(vm)
            rig.sessions.blocks shouldHaveSize 1

            rig.send(vm, BookReaderIntent.Background)

            rig.sessions.blocks shouldHaveSize 2
            rig.sessions.blocks.last().endWordIndex shouldBe vm.reading().page.span.first - 1
            rig.sessions.all.single().isOpen shouldBe true
        }
    }

    "una sesión que caducó estando fuera se olvida al volver, y la siguiente pasada abre otra (Lapsed)" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.readPage(vm)
            val first = rig.sessions.all.single()
            rig.send(vm, BookReaderIntent.Background)
            rig.clock.advance(Duration.ofMinutes(OUTSIDE_MINUTES))

            rig.send(vm, BookReaderIntent.Foreground)

            val lapsed = rig.sessions.get(first.id).shouldNotBeNull()
            lapsed.isOpen shouldBe false
            lapsed.completed shouldBe false
            val word = vm.reading().page.span.first
            rig.readPage(vm)
            val next = rig.sessions.all.single { it.id != first.id }
            next.isOpen shouldBe true
            withClue("lo nuevo no se escribe en la sesión caducada") {
                rig.sessions.blocks.filter { it.sessionId == first.id } shouldHaveSize 1
            }
            rig.sessions.blocks.single { it.sessionId == next.id }.startWordIndex shouldBe
                rig.book(text.id).words.locate(word).word
        }
    }

    "las teclas de volumen pasan página solo con la opción, sin panel ni selección, y no cierran la sesión (G636)" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.readPage(vm)
            vm.reading().volumeKeysTurnPages shouldBe false

            rig.send(vm, BookReaderIntent.ChangeComfort { it.copy(volumeKeys = true) })
            vm.reading().volumeKeysTurnPages shouldBe true
            withClue("las teclas de volumen no van a la sesión (G586): sigue abierta") {
                rig.sessions.all.single().isOpen shouldBe true
            }

            rig.send(vm, BookReaderIntent.OpenSheet(ReaderSheet.Toc))
            vm.reading().volumeKeysTurnPages shouldBe false
            rig.send(vm, BookReaderIntent.CloseSheet)
            vm.reading().volumeKeysTurnPages shouldBe true
            val page = vm.reading().page.shouldBeInstanceOf<ShownPage.Text>().page
            rig.send(vm, BookReaderIntent.Select(page.startOffset, page.startOffset + SELECTED_CHARS))
            vm.reading().volumeKeysTurnPages shouldBe false
        }
    }

    "«Atrás» cierra la selección, el panel y las barras, y solo después sale" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            val page = vm.reading().page.shouldBeInstanceOf<ShownPage.Text>().page
            // la selección y las barras no se ven a la vez (la barra de arriba taparía la de la selección): el orden
            // se recorre con la selección y el panel, y después con el panel y las barras
            rig.send(
                vm,
                BookReaderIntent.OpenSheet(ReaderSheet.Toc),
                BookReaderIntent.Select(page.startOffset, page.startOffset + SELECTED_CHARS),
            )
            vm.reading().selection.shouldNotBeNull()

            rig.send(vm, BookReaderIntent.Back)
            vm.reading().selection.shouldBeNull()
            vm.reading().sheet shouldBe ReaderSheet.Toc
            rig.send(vm, BookReaderIntent.ToggleBars)
            rig.send(vm, BookReaderIntent.Back)
            vm.reading().sheet.shouldBeNull()
            vm.reading().bars shouldBe true
            rig.send(vm, BookReaderIntent.Back)
            vm.reading().bars shouldBe false
            rig.events.shouldBeEmpty()

            rig.send(vm, BookReaderIntent.Back)
            rig.events shouldContainExactly listOf(BookReaderEvent.Exit)
        }
    }

    "«Salir» (la flecha, «Cerrar el libro», «Volver») sale sin recorrer el orden de «Atrás» y cierra la sesión" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.readPage(vm)
            val session = rig.sessions.all.single()
            rig.send(vm, BookReaderIntent.ToggleBars, BookReaderIntent.OpenSheet(ReaderSheet.Toc))

            rig.send(vm, BookReaderIntent.Leave)
            withClue("con un panel y las barras a la vista, que «Atrás» cerraría antes, sale a la primera") {
                rig.events shouldContainExactly listOf(BookReaderEvent.Exit)
            }
            rig.sessions.get(session.id).shouldNotBeNull().isOpen shouldBe false
        }
    }

    "quitar una marca desde la lista la borra; si es el subrayado seleccionado, la selección se va con él (G612)" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            val page = vm.reading().page.shouldBeInstanceOf<ShownPage.Text>().page
            rig.send(
                vm,
                BookReaderIntent.ToggleBookmark,
                BookReaderIntent.Select(page.startOffset, page.startOffset + SELECTED_CHARS),
                BookReaderIntent.Highlight(HighlightColor.YELLOW),
            )
            val highlight = rig.highlights.all.single()
            val bookmark = rig.bookmarks.all.single()
            rig.send(vm, BookReaderIntent.Select(highlight.startOffset, highlight.endOffset))
            vm.reading().selection?.highlightId shouldBe highlight.id

            rig.send(vm, BookReaderIntent.DeleteMark(MarkKey.Highlight(highlight.id)))
            rig.highlights.all.shouldBeEmpty()
            vm.reading().selection.shouldBeNull()
            vm.reading().bookmarked shouldBe true

            rig.send(vm, BookReaderIntent.DeleteMark(MarkKey.Bookmark(bookmark.id)))
            rig.bookmarks.all.shouldBeEmpty()
            vm.reading().bookmarked shouldBe false
            withClue("las marcas no son una medida: no escriben ninguna sesión") { rig.sessions.all.shouldBeEmpty() }
        }
    }

    "la pantalla se suelta a los 10 minutos sin tocar nada y un toque la vuelve a sujetar (G620)" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            vm.reading().screenHeld shouldBe true

            advanceTimeBy(SCREEN_HOLD_MILLIS - 1)
            runCurrent()
            vm.reading().screenHeld shouldBe true
            advanceTimeBy(2)
            runCurrent()
            vm.reading().screenHeld shouldBe false

            rig.send(vm, BookReaderIntent.Touched)
            vm.reading().screenHeld shouldBe true
        }
    }

    "hacer algo dentro de un panel reinicia el plazo de la pantalla encendida, como tocar la página (G907)" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.send(vm, BookReaderIntent.OpenSheet(ReaderSheet.Search("")))

            advanceTimeBy(SCREEN_HOLD_MILLIS - 1)
            runCurrent()
            rig.send(vm, BookReaderIntent.Query("pingüino"))
            advanceTimeBy(SCREEN_HOLD_MILLIS - 1)
            runCurrent()
            withClue("escribir en la búsqueda, con el panel abierto, cuenta como tocar") {
                vm.reading().screenHeld shouldBe true
            }
            advanceTimeBy(2)
            runCurrent()
            vm.reading().screenHeld shouldBe false
        }
    }

    "una página provisional se cambia una vez por la de verdad, en la misma palabra y sin escribir nada (ajuste 13)" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            rig.readInAnotherSitting(text.id, chunk = 0, words = 0..FAR_MARKER_LAST, finish = false)
            val written = rig.sessions.blocks.size
            rig.cutPages = mapOf(0 to 1, 1 to 0)
            val vm = rig.viewModel()
            rig.open(vm, text.id)

            val provisional = vm.reading()
            provisional.page.shouldBeInstanceOf<ShownPage.Text>().page.provisional shouldBe true
            provisional.pageInChapter.shouldBeNull()
            provisional.pagesInChapter.shouldBeNull()
            provisional.sliderWord shouldBe FAR_MARKER_LAST + 1

            rig.sources.single().cutAll()
            rig.settle()

            val real = vm.reading()
            val page = real.page.shouldBeInstanceOf<ShownPage.Text>()
            page.page.provisional shouldBe false
            real.pageInChapter shouldBe page.page.index.shouldNotBeNull() + 1
            real.pagesInChapter shouldBe rig.sources.single().real.getValue(0).size
            real.sliderWord shouldBe FAR_MARKER_LAST + 1
            rig.sessions.blocks shouldHaveSize written
        }
    }
})

/** Una lectura del RSVP de [words] del trozo [segmentId], abierta y sin cerrar: la de un regreso sin resultado. */
private suspend fun ComfortReaderRig.rsvpReading(
    textId: String,
    segmentId: String,
    words: IntRange,
): SessionRecord {
    val material = prepare(textId, segmentId)
    val session = lifecycle.start(material, ReadingMode.RSVP, device, initialWpm = RSVP_WPM)
    val block = sessions.blocks.last().copy(
        id = "rsvp-${session.id}",
        sessionId = session.id,
        orderIndex = 0,
        mode = ReadingMode.RSVP,
        startWordIndex = words.first,
        endWordIndex = words.last,
        endedAt = clock.instant(),
    )
    sessions.saveBlock(session, block, emptyList(), emptyList(), emptyList())
    return session
}

private const val MARKER_LAST = 36
private const val FAR_MARKER_LAST = 60
private const val RETURNED_WORD = 13
private const val RSVP_WORDS = 30
private const val RSVP_WPM = 300
private const val BIGGER_FONT_SP = 24f
private const val SELECTED_CHARS = 5
private const val OUTSIDE_MINUTES = 31L
private const val SCREEN_HOLD_MILLIS = 600_000L
