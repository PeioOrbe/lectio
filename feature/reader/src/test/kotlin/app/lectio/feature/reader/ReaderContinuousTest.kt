package app.lectio.feature.reader

import androidx.lifecycle.SavedStateHandle
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionRole
import app.lectio.core.model.UserPreferences
import app.lectio.core.ui.text.toLabel
import app.lectio.domain.RecordBlock
import app.lectio.domain.RemoteModelAccess
import app.lectio.domain.SessionLifecycle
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
import java.time.Duration
import java.time.Instant

/**
 * La lectura de corrido (fase 9) de punta a punta, con el arnés de [ReaderRig]: un texto propio de tres
 * trozos que se lee sin decidir cuánto —una sesión por trozo, sin resumen ni preguntas entre ellos—, el
 * resumen de la tanda al parar o al llegar al final, «Seguir leyendo» por la palabra guardada, y las
 * continuaciones, que terminan el trozo sin ser nunca completas (docs/03 §2.3).
 */
class ReaderContinuousTest : StringSpec({
    "al acabar un trozo sigue el siguiente sin resumen, a la velocidad que se llevaba y sin sondeo" {
        readerTest(BOOK_PREFS) { rig ->
            val adaptive = AnnouncedProbe(targetWpm = TARGET_WPM, probeWpm = PROBE_WPM)
            rig.adaptive = adaptive
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            chunks shouldHaveSize 3
            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)

            // el primer trozo pide la sugerencia sin sondeo: sin preguntas no hay con qué medirlo (D5)
            vm.reading().continuous shouldBe true
            vm.reading().wpm shouldBe TARGET_WPM
            rig.sessions.all.single().role shouldBe SessionRole.STANDARD.name
            rig.go(vm)
            rig.send(vm, ReaderIntent.SpeedUp)
            val wpm = vm.reading().wpm
            wpm shouldBe TARGET_WPM + STEP
            rig.toEnd(vm)

            // ni resumen ni cuestionario: el trozo siguiente, preparándose en el mismo lector
            vm.uiState.value shouldBe ReaderUiState.Loading
            vm.material.value.shouldNotBeNull().segment?.id shouldBe chunks[1].id
            val first = rig.sessions.all.single()
            first.isOpen shouldBe false
            first.completed shouldBe true
            first.continuedToEnd shouldBe false
            first.segmentId shouldBe chunks[0].id

            rig.compile(vm)
            val second = rig.sessions.all.last()
            second.isOpen shouldBe true
            second.segmentId shouldBe chunks[1].id
            second.nominalWpm shouldBe wpm
            second.role shouldBe SessionRole.STANDARD.name
            val reading = vm.reading()
            reading.wpm shouldBe wpm
            reading.runner.currentWord shouldBe 0
            reading.resumed shouldBe false
            // la cuenta atrás del trozo nuevo es de principio: dice dónde va la lectura en el libro
            reading.started shouldBe false
            reading.continuous shouldBe true
            reading.book.shouldNotBeNull().wordsBefore shouldBe chunks[0].wordCount
            // una sola sugerencia en toda la tanda, y sin leer el anuncio del sondeo
            adaptive.stateReads shouldBe 1
            adaptive.announcementReads shouldBe 0
            // las dos sesiones son de la misma tanda: la de la primera
            first.sittingId shouldBe first.id
            second.sittingId shouldBe first.id
            rig.events.shouldBeEmpty()
        }
    }

    "parar a mitad de un trozo enseña el resumen de la tanda, con las sumas de sus sesiones, sin salir ni preguntar" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)
            rig.readChunk(vm)
            rig.go(vm)
            rig.frames(vm, FRAMES)

            // parar es el diálogo de salida: con el reloj parado, y confirmado, al resumen de la tanda
            rig.send(vm, ReaderIntent.RequestExit)
            vm.reading().confirmExit shouldBe true
            rig.send(vm, ReaderIntent.ConfirmExit)

            val (first, second) = rig.sessions.all
            second.isOpen shouldBe false
            second.completed shouldBe false
            second.continuedToEnd shouldBe false
            second.sittingId shouldBe first.sittingId
            val summary = vm.uiState.value.shouldBeInstanceOf<ReaderUiState.SittingEnded>().summary
            summary.textId shouldBe text.id
            summary.wordsPresented shouldBe first.wordsPresented + second.wordsPresented
            summary.activeMillis shouldBe first.activeMillis + second.activeMillis
            summary.achievedWpm shouldBe
                RecordBlock.wpm(summary.wordsPresented, summary.activeMillis * RecordBlock.NANOS_PER_MILLI)
            summary.chunksFinished shouldBe 1
            summary.bookFinished shouldBe false
            summary.reachedBookEnd shouldBe false
            summary.chunksLeft shouldBe 0
            summary.offerBookQuiz shouldBe false
            // el lector y la ficha dicen lo mismo: donde se paró es donde «Seguir leyendo» vuelve
            val progress = rig.progressOf(text.id).shouldNotBeNull()
            summary.place shouldBe progress.place.shouldNotBeNull().toLabel()
            summary.place.shouldNotBeNull().finished shouldBe false
            // ni salida ni cuestionario: la tanda se queda en el lector hasta que se sale, y solo dice dónde se
            // quedó (fase 11), que es esa misma palabra
            val marker = progress.position.shouldNotBeNull()
            val stoppedAt = ReaderEvent.StoppedAt(marker.chunk.segment.id, marker.word)
            rig.events shouldContainExactly listOf(stoppedAt)
            rig.send(vm, ReaderIntent.Leave)
            rig.events shouldContainExactly listOf(stoppedAt, ReaderEvent.Exit)
        }
    }

    "parar en la cuenta atrás del primer trozo da un resumen sin WPM, y con la comprensión sin medir (P1)" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)
            vm.reading().phase shouldBe Phase.COUNTDOWN

            rig.send(vm, ReaderIntent.RequestExit, ReaderIntent.ConfirmExit)

            val stopped = rig.sessions.all.single()
            stopped.isOpen shouldBe false
            stopped.wordsPresented shouldBe 0
            val summary = vm.uiState.value.shouldBeInstanceOf<ReaderUiState.SittingEnded>().summary
            summary.wordsPresented shouldBe 0
            summary.activeMillis shouldBe 0L
            // ni «0 WPM» ni ninguna otra cifra: no se presentó nada que medir
            summary.achievedWpm.shouldBeNull()
            summary.chunksFinished shouldBe 0
            // ni salida ni cuestionario; dónde se quedó (fase 11) es la primera palabra, por la que iba a empezar
            rig.events shouldContainExactly listOf(ReaderEvent.StoppedAt(stopped.segmentId.shouldNotBeNull(), 0))
        }
    }

    "«Seguir leyendo» abre otra tanda por la palabra guardada, que termina el trozo sin ser completa" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)
            rig.readChunk(vm)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.RequestExit, ReaderIntent.ConfirmExit)
            val (first, stopped) = rig.sessions.all
            val lastSeen = rig.sessions.blocks.filter { it.sessionId == stopped.id }.maxOf { it.endWordIndex }

            rig.send(vm, ReaderIntent.ContinueReading)
            vm.uiState.value shouldBe ReaderUiState.Loading
            rig.compile(vm)

            rig.sessions.all shouldHaveSize 3
            val third = rig.sessions.all.last()
            third.isOpen shouldBe true
            third.segmentId shouldBe chunks[1].id
            // otra tanda: su propio id, no el de la parada
            third.sittingId shouldBe third.id
            third.sittingId shouldNotBe first.sittingId
            val reading = vm.reading()
            reading.runner.currentWord shouldBe lastSeen + 1
            reading.resumed shouldBe true
            reading.continuous shouldBe true

            rig.go(vm)
            rig.toEnd(vm)
            val closed = rig.sessions.get(third.id).shouldNotBeNull()
            closed.completed shouldBe false
            closed.continuedToEnd shouldBe true
            closed.excludedFromAnalysis shouldBe true
            // el trozo queda leído para el libro, y la tanda sigue por el siguiente
            val progress = rig.progressOf(text.id).shouldNotBeNull()
            progress.overview.chunksRead shouldBe 2
            progress.overview.chapters.flatMap { it.chunks }.single { it.segment.id == chunks[1].id }.read shouldBe true
            vm.uiState.value shouldBe ReaderUiState.Loading
            vm.material.value.shouldNotBeNull().segment?.id shouldBe chunks[2].id
        }
    }

    "otro día, «Seguir leyendo» cierra la sesión que quedó abierta y abre otra en la palabra exacta" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val saved = rig.interruptedContinuously(text.id)
            val old = rig.sessions.all.single()

            rig.clock.advance(SessionLifecycle.RESUME_WINDOW.plus(Duration.ofMinutes(1)))
            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)

            val closed = rig.sessions.get(old.id).shouldNotBeNull()
            closed.isOpen shouldBe false
            closed.completed shouldBe false
            rig.sessions.all shouldHaveSize 2
            val fresh = rig.sessions.all.last()
            fresh.isOpen shouldBe true
            fresh.segmentId shouldBe chunks[0].id
            fresh.sittingId shouldBe fresh.id
            vm.reading().runner.currentWord shouldBe saved.endWordIndex + 1
            vm.reading().resumed shouldBe true

            // la continuación hereda lo de antes sin contarlo, y al llegar al final deja el trozo leído
            rig.go(vm)
            rig.toEnd(vm)
            val ended = rig.sessions.get(fresh.id).shouldNotBeNull()
            ended.completed shouldBe false
            ended.continuedToEnd shouldBe true
            ended.wordsPresented shouldBe rig.sessions.blocks.filter { it.sessionId == fresh.id }
                .flatMap { it.startWordIndex..it.endWordIndex }
                .toSet()
                .size
            vm.material.value.shouldNotBeNull().segment?.id shouldBe chunks[1].id
        }
    }

    "dentro de la ventana de 30 minutos se retoma la misma sesión, que al terminar el trozo queda completa" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val saved = rig.interruptedContinuously(text.id)
            val old = rig.sessions.all.single()

            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)
            rig.sessions.all.single().id shouldBe old.id
            rig.sessions.all.single().isOpen shouldBe true
            vm.reading().continuous shouldBe true
            vm.reading().runner.currentWord shouldBe saved.endWordIndex + 1

            rig.go(vm)
            rig.toEnd(vm)
            val closed = rig.sessions.get(old.id).shouldNotBeNull()
            closed.completed shouldBe true
            closed.continuedToEnd shouldBe false
            // y sigue encadenando, en una tanda nueva: la retomada se queda en la suya
            rig.compile(vm)
            val next = rig.sessions.all.last()
            next.segmentId shouldBe chunks[1].id
            next.sittingId shouldBe next.id
            next.sittingId shouldNotBe closed.sittingId
        }
    }

    "«Retomar» de corrido sigue la sesión pedida y, al terminar su trozo, encadena el siguiente" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            // una lectura trozo a trozo, desde la ficha, que se queda abierta
            val before = rig.viewModel()
            rig.open(before, text.id, segmentId = chunks[0].id)
            rig.go(before)
            rig.frames(before, FRAMES)
            rig.send(before, ReaderIntent.WentToBackground)
            val open = rig.sessions.all.single()
            open.sittingId.shouldBeNull()

            val vm = rig.viewModel()
            rig.open(vm, text.id, sessionId = open.id, continuous = true)
            rig.sessions.all.single().id shouldBe open.id
            vm.reading().continuous shouldBe true
            rig.go(vm)
            rig.toEnd(vm)

            val closed = rig.sessions.get(open.id).shouldNotBeNull()
            closed.completed shouldBe true
            closed.sittingId.shouldBeNull()
            vm.uiState.value shouldBe ReaderUiState.Loading
            rig.compile(vm)
            val next = rig.sessions.all.last()
            next.segmentId shouldBe chunks[1].id
            next.sittingId shouldBe next.id
        }
    }

    "una continuación que se quedó abierta sin fragmentos se retoma en la palabra del marcador, no en la 0 (R7)" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val saved = rig.interruptedContinuously(text.id)
            rig.clock.advance(SessionLifecycle.RESUME_WINDOW.plus(Duration.ofMinutes(1)))
            val unsaved = rig.continuationDiedInCountdown(text.id)
            // el inicio y la ficha dicen la palabra de ayer
            val marker = rig.progressOf(text.id).shouldNotBeNull().position.shouldNotBeNull()
            marker.chunk.segment.id shouldBe chunks[0].id
            marker.word shouldBe saved.endWordIndex + 1

            // dentro de la ventana, «Seguir leyendo» retoma esa misma sesión, y por donde dicen ellos
            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)
            rig.sessions.all shouldHaveSize 2
            rig.sessions.all.last().id shouldBe unsaved.id
            vm.reading().runner.currentWord shouldBe marker.word
            vm.reading().resumed shouldBe true

            // sigue siendo una continuación: hereda lo de antes sin contarlo, termina el trozo sin ser completa
            // y su primer fragmento empieza en el marcador, que así no vuelve atrás
            rig.go(vm)
            rig.toEnd(vm)
            val ended = rig.sessions.get(unsaved.id).shouldNotBeNull()
            ended.completed shouldBe false
            ended.continuedToEnd shouldBe true
            rig.sessions.blocks.filter { it.sessionId == unsaved.id }.minOf { it.startWordIndex } shouldBe marker.word
            vm.material.value.shouldNotBeNull().segment?.id shouldBe chunks[1].id
        }
    }

    "«Retomar» una continuación que se quedó abierta sin fragmentos también sigue por la palabra del marcador (R7)" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val saved = rig.interruptedContinuously(text.id)
            rig.clock.advance(SessionLifecycle.RESUME_WINDOW.plus(Duration.ofMinutes(1)))
            val unsaved = rig.continuationDiedInCountdown(text.id)

            val vm = rig.viewModel()
            rig.open(vm, text.id, sessionId = unsaved.id, continuous = true)
            rig.sessions.all shouldHaveSize 2
            vm.reading().runner.currentWord shouldBe saved.endWordIndex + 1

            rig.go(vm)
            rig.toEnd(vm)
            val ended = rig.sessions.get(unsaved.id).shouldNotBeNull()
            ended.completed shouldBe false
            ended.continuedToEnd shouldBe true
        }
    }

    "la relectura de un trozo ya leído que se quedó abierta sin fragmentos se retoma en la 0: el marcador no está ahí" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val first = rig.viewModel()
            rig.open(first, text.id, segmentId = chunks[0].id)
            rig.go(first)
            rig.toEnd(first)
            // releído desde la lista de la ficha, y el proceso muere en la cuenta atrás
            val again = rig.viewModel()
            rig.open(again, text.id, segmentId = chunks[0].id)
            val reread = rig.sessions.all.last()
            reread.isOpen shouldBe true
            // releer uno ya leído no mueve el marcador (D12): sigue por el siguiente sin leer
            rig.progressOf(text.id).shouldNotBeNull().position.shouldNotBeNull().chunk.segment.id shouldBe chunks[1].id

            val vm = rig.viewModel()
            rig.open(vm, text.id, sessionId = reread.id, continuous = true)
            rig.sessions.all shouldHaveSize 2
            vm.reading().runner.currentWord shouldBe 0
            rig.go(vm)
            rig.toEnd(vm)
            rig.sessions.get(reread.id).shouldNotBeNull().completed shouldBe true
        }
    }

    "al encadenar, un trozo leído a medias empieza en su marcador y no en la 0; uno que nadie empezó, en la 0 (R7)" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            // el segundo trozo, abierto desde la lista de la ficha y dejado a medias
            val skipped = rig.viewModel()
            rig.open(skipped, text.id, segmentId = chunks[1].id)
            rig.go(skipped)
            rig.frames(skipped, FRAMES * 4)
            rig.send(skipped, ReaderIntent.RequestExit, ReaderIntent.ConfirmExit)
            val halfway = rig.sessions.blocks.single().endWordIndex
            halfway shouldBeGreaterThan 0
            // el primero, también desde la lista, se queda abierto, y «Retomar» lo sigue de corrido hasta el final
            val before = rig.viewModel()
            rig.open(before, text.id, segmentId = chunks[0].id)
            rig.go(before)
            rig.frames(before, FRAMES)
            rig.send(before, ReaderIntent.WentToBackground)
            val open = rig.sessions.all.last()
            val vm = rig.viewModel()
            rig.open(vm, text.id, sessionId = open.id, continuous = true)
            rig.go(vm)
            rig.toEnd(vm)
            rig.sessions.get(open.id).shouldNotBeNull().completed shouldBe true

            // el siguiente sin leer es el segundo, que sigue donde se dejó
            vm.material.value.shouldNotBeNull().segment?.id shouldBe chunks[1].id
            rig.compile(vm)
            val chained = rig.sessions.all.last()
            chained.segmentId shouldBe chunks[1].id
            vm.reading().runner.currentWord shouldBe halfway + 1
            vm.reading().resumed shouldBe true
            // una continuación: termina el trozo sin ser completa, y su primer fragmento empieza en el marcador
            rig.go(vm)
            rig.toEnd(vm)
            val ended = rig.sessions.get(chained.id).shouldNotBeNull()
            ended.completed shouldBe false
            ended.continuedToEnd shouldBe true
            rig.sessions.blocks.filter { it.sessionId == chained.id }.minOf { it.startWordIndex } shouldBe halfway + 1

            // y el tercero, que nadie empezó, desde su primera palabra
            vm.material.value.shouldNotBeNull().segment?.id shouldBe chunks[2].id
            rig.compile(vm)
            vm.reading().runner.currentWord shouldBe 0
            vm.reading().resumed shouldBe false
        }
    }

    "al acabar el último trozo sale el resumen del libro terminado, y el cuestionario del libro por la navegación" {
        readerTest(BOOK_PREFS) { rig ->
            rig.remoteAccess = RemoteModelAccess.READY
            val text = rig.import(BOOK)
            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)
            rig.readChunk(vm)
            rig.readChunk(vm)
            rig.go(vm)
            rig.toEnd(vm)

            val summary = vm.uiState.value.shouldBeInstanceOf<ReaderUiState.SittingEnded>().summary
            summary.bookFinished shouldBe true
            summary.reachedBookEnd shouldBe true
            summary.chunksLeft shouldBe 0
            summary.chunksFinished shouldBe 3
            val place = summary.place.shouldNotBeNull()
            place.finished shouldBe true
            place.percent shouldBe 100
            summary.wordsPresented shouldBe rig.sessions.all.sumOf { it.wordsPresented }
            // con la función encendida, la tarjeta de la ficha se vería: el lector ofrece lo mismo
            summary.offerBookQuiz shouldBe true
            summary.bookQuizTurnedOff shouldBe false
            rig.sessions.all shouldHaveSize 3
            rig.sessions.all.forEach { s ->
                s.completed shouldBe true
                s.sittingId shouldBe rig.sessions.all.first().id
            }
            // ni salida ni cuestionario por sí solo; dónde se quedó (fase 11) es el final del último trozo
            val last = rig.texts.segments(text.id, SegmentKind.CHUNK).last()
            val end = ReaderEvent.StoppedAt(last.id, last.wordCount)
            rig.events shouldContainExactly listOf(end)

            // un doble toque —o Intro con teclado, o TalkBack— con el resumen aún en pantalla durante el
            // fundido: la navegación recibe un solo cuestionario, y ninguno más después (R6)
            rig.send(vm, ReaderIntent.OpenBookQuiz, ReaderIntent.OpenBookQuiz)
            rig.events shouldContainExactly listOf(end, ReaderEvent.OpenBookQuiz(text.id, chapterSegmentId = null))
            rig.send(vm, ReaderIntent.OpenBookQuiz)
            rig.events shouldContainExactly listOf(end, ReaderEvent.OpenBookQuiz(text.id, chapterSegmentId = null))
        }
    }

    "con la función apagada, el final del libro dice que las preguntas están apagadas en vez de ofrecerlas" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)
            rig.go(vm)
            rig.toEnd(vm)

            val summary = vm.uiState.value.shouldBeInstanceOf<ReaderUiState.SittingEnded>().summary
            summary.bookFinished shouldBe true
            summary.offerBookQuiz shouldBe false
            summary.bookQuizTurnedOff shouldBe true
            // ni salida ni cuestionario: solo dónde se quedó (fase 11), el final del único trozo
            val only = rig.texts.segments(text.id, SegmentKind.CHUNK).single()
            rig.events shouldContainExactly listOf(ReaderEvent.StoppedAt(only.id, only.wordCount))
        }
    }

    "en un texto que no va al PC el final del libro no ofrece el cuestionario ni dice que esté apagado" {
        readerTest { rig ->
            rig.remoteAccess = RemoteModelAccess.READY
            val text = rig.import(SHORT)
            // quitado de la biblioteca mientras se leía: ya no va al modelo del PC (SummaryPlanner.isEligible)
            rig.texts.replace(text.copy(removedAt = Instant.parse("2026-09-23T10:00:00Z")))
            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)
            rig.go(vm)
            rig.toEnd(vm)

            val summary = vm.uiState.value.shouldBeInstanceOf<ReaderUiState.SittingEnded>().summary
            summary.bookFinished shouldBe true
            summary.offerBookQuiz shouldBe false
            summary.bookQuizTurnedOff shouldBe false
        }
    }

    "llegar al último trozo con uno anterior sin leer no es terminar el libro: dice dónde y cuántos faltan (H13)" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            // el trozo 2 leído desde la ficha: el marcador sigue por el 3, y el 1 queda detrás sin leer
            val before = rig.viewModel()
            rig.open(before, text.id, segmentId = chunks[1].id)
            rig.go(before)
            rig.toEnd(before)

            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)
            vm.material.value.shouldNotBeNull().segment?.id shouldBe chunks[2].id
            rig.go(vm)
            rig.toEnd(vm)

            val summary = vm.uiState.value.shouldBeInstanceOf<ReaderUiState.SittingEnded>().summary
            summary.reachedBookEnd shouldBe true
            summary.bookFinished shouldBe false
            summary.chunksLeft shouldBe 1
            // el final del último trozo, que `placeAt` da por terminado al 100 %: aquí ni lo uno ni lo otro
            val place = summary.place.shouldNotBeNull()
            place.finished shouldBe false
            place.percent shouldBe 99

            // «Seguir leyendo» lleva al trozo que falta
            rig.send(vm, ReaderIntent.ContinueReading)
            rig.compile(vm)
            vm.material.value.shouldNotBeNull().segment?.id shouldBe chunks[0].id
            vm.reading().runner.currentWord shouldBe 0
        }
    }

    "la cuenta atrás de un trozo que abre un capítulo con título lleva el título; la de uno a mitad, no" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.importBook(listOf("La memoria" to 6, "El olvido" to 3))
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            chunks shouldHaveSize 3
            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)

            vm.reading().chapterCard shouldBe "La memoria"
            vm.reading().book.shouldNotBeNull().chapterLabel shouldBe "La memoria"
            rig.readChunk(vm)
            vm.reading().chapterCard.shouldBeNull()
            vm.reading().book.shouldNotBeNull().chapterLabel shouldBe "La memoria"
            rig.readChunk(vm)
            vm.reading().chapterCard shouldBe "El olvido"

            // trozo a trozo no hay tarjeta: la cuenta atrás dice qué trozo es, como siempre
            val other = rig.viewModel()
            rig.open(other, text.id, segmentId = chunks[0].id)
            other.reading().continuous shouldBe false
            other.reading().chapterCard.shouldBeNull()
            other.reading().chunk.shouldNotBeNull().chapter shouldBe "La memoria"
        }
    }

    "un texto curado no va de corrido: se lee trozo a trozo, con su resumen y sus preguntas" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            rig.texts.replace(text.copy(isCurated = true))
            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)
            vm.reading().continuous shouldBe false
            vm.reading().chapterCard.shouldBeNull()
            rig.go(vm)
            rig.toEnd(vm)

            val summary = vm.uiState.value.shouldBeInstanceOf<ReaderUiState.Finished>().summary
            summary.completed shouldBe true
            summary.canMeasure shouldBe true
            rig.sessions.all.single().sittingId.shouldBeNull()
        }
    }

    "de corrido, un ajuste congelado reabre en la misma palabra; esa sesión termina el trozo y la tanda sigue (G12)" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            val word = vm.reading().runner.currentWord
            word shouldBeGreaterThan 0

            rig.send(vm, ReaderIntent.OpenPanel, ReaderIntent.ToggleOrp)
            rig.compile(vm)
            rig.sessions.all shouldHaveSize 2
            val (first, second) = rig.sessions.all
            first.isOpen shouldBe false
            first.completed shouldBe false
            second.segmentId shouldBe chunks[0].id
            second.sittingId shouldBe first.sittingId
            vm.reading().runner.currentWord shouldBe word
            vm.reading().continuous shouldBe true
            // a mitad del trozo no se abre ningún capítulo
            vm.reading().chapterCard.shouldBeNull()

            rig.go(vm)
            rig.toEnd(vm)
            val ended = rig.sessions.get(second.id).shouldNotBeNull()
            ended.continuedToEnd shouldBe true
            ended.completed shouldBe false
            // sin resumen: el trozo queda leído y la tanda sigue por el siguiente
            vm.uiState.value shouldBe ReaderUiState.Loading
            vm.material.value.shouldNotBeNull().segment?.id shouldBe chunks[1].id
            rig.progressOf(text.id).shouldNotBeNull().overview.chunksRead shouldBe 1
        }
    }

    "trozo a trozo, una continuación de G12 retomada que llega al final no es completa ni se puede medir" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.OpenPanel, ReaderIntent.ToggleOrp)
            rig.compile(vm)
            val continuation = rig.sessions.all.last()
            rig.go(vm)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.WentToBackground)
            rig.sessions.blocks.first { it.sessionId == continuation.id }.startWordIndex shouldBeGreaterThan 0

            // retomada dentro de la ventana: hereda lo de antes y ve el resto, pero no lo vio entero de una vez
            val next = rig.viewModel()
            rig.open(next, text.id, sessionId = continuation.id)
            rig.go(next)
            rig.toEnd(next)

            val closed = rig.sessions.get(continuation.id).shouldNotBeNull()
            closed.completed shouldBe false
            closed.continuedToEnd shouldBe true
            closed.excludedFromAnalysis shouldBe true
            val summary = next.uiState.value.shouldBeInstanceOf<ReaderUiState.Finished>().summary
            summary.completed shouldBe false
            summary.canMeasure shouldBe false
            rig.sessions.all.forEach { it.sittingId.shouldBeNull() }
        }
    }

    "si el proceso muere en el resumen del libro terminado, el lector restaurado sale sin volver al primer trozo" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val saved = SavedStateHandle()
            val vm = rig.viewModel(savedState = saved)
            rig.open(vm, text.id, continuous = true)
            rig.readChunk(vm)
            rig.readChunk(vm)
            rig.go(vm)
            rig.toEnd(vm)
            vm.uiState.value.shouldBeInstanceOf<ReaderUiState.SittingEnded>().summary.bookFinished shouldBe true
            val before = rig.sessions.all

            // la ruta vuelve con sus mismos argumentos: de corrido, sin sesión; el marcador ya no tiene trozo
            val restored = rig.viewModel(savedState = rig.afterDeath(saved))
            restored.start(text.id, segmentId = null, sessionId = null, continuous = true)
            rig.settle()

            // lo primero lo dijo el lector de antes al llegar al final (fase 11): el restaurado ya no lo repite
            val last = rig.texts.segments(text.id, SegmentKind.CHUNK).last()
            withClue("la última sesión de la tanda está cerrada: se sale, sin abrir el primer trozo otra vez") {
                rig.events shouldContainExactly listOf(ReaderEvent.StoppedAt(last.id, last.wordCount), ReaderEvent.Exit)
                restored.material.value.shouldBeNull()
                rig.sessions.all shouldBe before
            }
        }
    }

    "si el proceso muere a mitad de un trozo de corrido, el lector restaurado retoma su sesión y sigue encadenando" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val saved = SavedStateHandle()
            val vm = rig.viewModel(savedState = saved)
            rig.open(vm, text.id, continuous = true)
            rig.readChunk(vm)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            // el último punto de guardado antes de que el sistema mate la app en segundo plano
            rig.send(vm, ReaderIntent.WentToBackground)
            val open = rig.sessions.all.last()
            open.segmentId shouldBe chunks[1].id
            val block = rig.sessions.blocks.last()

            val restored = rig.viewModel(savedState = rig.afterDeath(saved))
            rig.open(restored, text.id, continuous = true)

            withClue("la misma sesión, en su palabra: ni una continuación nueva ni otra sesión") {
                rig.sessions.all shouldHaveSize 2
                rig.sessions.all.last().id shouldBe open.id
                restored.reading().runner.currentWord shouldBe block.endWordIndex + 1
                restored.reading().resumed shouldBe true
                restored.reading().continuous shouldBe true
            }
            rig.go(restored)
            rig.toEnd(restored)
            rig.sessions.get(open.id).shouldNotBeNull().completed shouldBe true
            restored.material.value.shouldNotBeNull().segment?.id shouldBe chunks[2].id
            rig.events.shouldBeEmpty()
        }
    }
})

/** Lee el trozo que está en la cuenta atrás hasta el final, y mide el siguiente, que la tanda ya preparó. */
private fun ReaderRig.readChunk(vm: ReaderViewModel) {
    go(vm)
    toEnd(vm)
    compile(vm)
}

/**
 * Una tanda de corrido interrumpida a mitad del primer trozo: presenta un rato y pasa a segundo plano, que
 * guarda el fragmento con la sesión abierta. Devuelve ese fragmento.
 */
private fun ReaderRig.interruptedContinuously(textId: String) = viewModel().let { vm ->
    open(vm, textId, continuous = true)
    go(vm)
    frames(vm, FRAMES)
    send(vm, ReaderIntent.WentToBackground)
    sessions.blocks.single()
}

/**
 * «Seguir leyendo» abre la continuación en la palabra del marcador y el proceso muere en la cuenta atrás,
 * antes de enseñar nada: la sesión se queda abierta y sin ningún fragmento, y la palabra en que empezó no
 * está guardada en ninguna parte (R7). Devuelve esa sesión.
 */
private fun ReaderRig.continuationDiedInCountdown(textId: String) = viewModel().let { vm ->
    open(vm, textId, continuous = true)
    vm.reading().runner.currentWord shouldBeGreaterThan 0
    val unsaved = sessions.all.last()
    unsaved.isOpen shouldBe true
    sessions.blocks.none { it.sessionId == unsaved.id } shouldBe true
    unsaved
}

private const val FRAMES = 30
private const val STEP = 25
private const val TARGET_WPM = 300
private const val PROBE_WPM = 345

/** Trozos de 100 a 200 palabras: el libro de nueve párrafos de 50 sale en tres de 150. */
private val BOOK_PREFS = UserPreferences(chunkMinWords = 100, chunkMaxWords = 200)

/** Un libro propio sin capítulos: nueve párrafos de [ReaderRig.PARAGRAPH_WORDS] palabras. */
private val BOOK = (0 until 9).joinToString("\n") { ReaderRig.bookParagraph(it) }
