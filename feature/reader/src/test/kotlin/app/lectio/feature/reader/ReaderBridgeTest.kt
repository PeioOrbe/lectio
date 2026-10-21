package app.lectio.feature.reader

import androidx.lifecycle.SavedStateHandle
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.ui.text.toLabel
import app.lectio.domain.SessionLifecycle
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Duration

/**
 * El puente del lector en páginas (fase 11) al RSVP, visto desde el RSVP, con el arnés de [ReaderRig].
 *
 * - **Ida** (G627): «Entrenar desde aquí» abre una tanda de corrido en el trozo y la palabra pedidos
 *   (`startWord`), y no en el marcador del libro ni en la sesión abierta que `resumable` ofrecería. La palabra
 *   se acota a las del trozo, solo vale de corrido y no sobrevive a la muerte del proceso: la entrada
 *   restaurada retoma la sesión que abrió y, si caducó, manda el marcador. Si esa sesión murió sin guardar
 *   ninguna palabra —en los avisos o en la cuenta atrás—, empieza donde se abrió, que la entrada apuntó (D16).
 * - **Vuelta** (G628): la tanda dice dónde se quedó ([ReaderEvent.StoppedAt]) al pararla, al llegar al final
 *   del libro —el final del último trozo ([FreeSession.endAt])— y al no saber qué trozo sigue. Decirlo no es
 *   navegar: el lector se queda con el resumen de la tanda. «Seguir leyendo» lo retira
 *   ([ReaderEvent.NewSitting], D15). Qué hace la navegación con ello —apuntarlo en la entrada de debajo solo si
 *   es el lector en páginas, y quitarlo— no es de este módulo, aunque aquí se imita para ver qué quedaría.
 */
class ReaderBridgeTest : StringSpec({
    "desde una palabra, la tanda empieza en ese trozo y en esa palabra, sin el marcador ni resumable()" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            chunks shouldHaveSize 3
            // el marcador, en el primer trozo, con su sesión abierta y caducada: `resumable` la cerraría
            val earlier = rig.readAWhile(text.id)
            rig.clock.advance(SessionLifecycle.RESUME_WINDOW.plus(Duration.ofMinutes(1)))
            rig.progressOf(text.id).shouldNotBeNull().position.shouldNotBeNull().chunk.segment.id shouldBe
                chunks[0].id

            val vm = rig.viewModel()
            rig.open(vm, text.id, segmentId = chunks[1].id, continuous = true, startWord = START)

            vm.material.value.shouldNotBeNull().segment?.id shouldBe chunks[1].id
            val reading = vm.reading()
            reading.runner.currentWord shouldBe START
            reading.resumed shouldBe true
            reading.continuous shouldBe true
            rig.sessions.all shouldHaveSize 2
            val fresh = rig.sessions.all.last()
            fresh.isOpen shouldBe true
            fresh.segmentId shouldBe chunks[1].id
            fresh.sittingId shouldBe fresh.id
            withClue("sin resumable(): la sesión caducada del marcador sigue como estaba") {
                rig.sessions.get(earlier.id).shouldNotBeNull().isOpen shouldBe true
            }

            // una continuación: hereda lo de antes sin contarlo, termina el trozo sin ser completa y la tanda
            // sigue por el trozo siguiente, sin decir nada a la navegación
            rig.go(vm)
            rig.toEnd(vm)
            val ended = rig.sessions.get(fresh.id).shouldNotBeNull()
            ended.completed shouldBe false
            ended.continuedToEnd shouldBe true
            rig.sessions.blocks.filter { it.sessionId == fresh.id }.minOf { it.startWordIndex } shouldBe START
            vm.material.value.shouldNotBeNull().segment?.id shouldBe chunks[2].id
            rig.events.shouldBeEmpty()
        }
    }

    "la palabra pedida se acota a las del trozo: más allá de la última, la última; antes de la primera, la 0" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val beyond = rig.viewModel()
            val far = chunks[1].wordCount + PAST_THE_END
            rig.open(beyond, text.id, segmentId = chunks[1].id, continuous = true, startWord = far)
            val words = beyond.material.value.shouldNotBeNull().tokens.count { it.isWord }
            beyond.reading().runner.currentWord shouldBe words - 1
            beyond.reading().resumed shouldBe true

            val before = rig.viewModel()
            rig.open(before, text.id, segmentId = chunks[1].id, continuous = true, startWord = BEFORE_THE_START)
            before.reading().runner.currentWord shouldBe 0
            before.reading().resumed shouldBe false
            before.reading().continuous shouldBe true
        }
    }

    "la palabra pedida solo vale de corrido: trozo a trozo, o en un texto curado, se lee desde la primera" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val single = rig.viewModel()
            rig.open(single, text.id, segmentId = chunks[1].id, startWord = START)
            single.reading().continuous shouldBe false
            single.reading().runner.currentWord shouldBe 0

            // un curado no va de corrido (ContinuousReading.applies): su trozo, entero, como siempre
            rig.texts.replace(text.copy(isCurated = true))
            val curated = rig.viewModel()
            rig.open(curated, text.id, segmentId = chunks[2].id, continuous = true, startWord = START)
            curated.material.value.shouldNotBeNull().segment?.id shouldBe chunks[2].id
            curated.reading().continuous shouldBe false
            curated.reading().runner.currentWord shouldBe 0
        }
    }

    "tras matar el proceso, la entrada restaurada retoma su sesión en su palabra y no vuelve a la pedida" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val saved = SavedStateHandle()
            val (open, block) = rig.trainedFrom(text.id, chunks[1].id, saved)
            block.endWordIndex + 1 shouldBeGreaterThan START

            // la ruta vuelve con sus mismos argumentos, la palabra pedida incluida
            val restored = rig.viewModel(savedState = rig.afterDeath(saved))
            rig.open(restored, text.id, segmentId = chunks[1].id, continuous = true, startWord = START)

            withClue("la misma sesión, por la palabra siguiente a la última guardada") {
                rig.sessions.all.single().id shouldBe open.id
                restored.reading().runner.currentWord shouldBe block.endWordIndex + 1
            }
            // y sigue siendo la continuación que empezó en la palabra pedida: nunca completa
            rig.go(restored)
            rig.toEnd(restored)
            val ended = rig.sessions.get(open.id).shouldNotBeNull()
            ended.completed shouldBe false
            ended.continuedToEnd shouldBe true
        }
    }

    "si el proceso muere en la cuenta atrás, sin ninguna palabra guardada, se retoma en la pedida y no en el trozo 0" {
        // D16: el marcador está en otro trozo, y la sesión abierta en la palabra pedida no guardó ningún fragmento:
        // ni `restore` ni el marcador saben dónde empezaba, y se volvía a la palabra 0 del trozo
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            rig.progressOf(text.id).shouldNotBeNull().position.shouldNotBeNull().chunk.segment.id shouldBe chunks[0].id
            val saved = SavedStateHandle()
            val open = rig.diedInCountdown(text.id, chunks[1].id, saved)

            val restored = rig.viewModel(savedState = rig.afterDeath(saved))
            rig.open(restored, text.id, segmentId = chunks[1].id, continuous = true, startWord = START)

            withClue("la misma sesión, en la palabra en que se abrió, que sigue siendo una continuación") {
                rig.sessions.all.single().id shouldBe open.id
                restored.reading().runner.currentWord shouldBe START
                restored.reading().resumed shouldBe true
            }
            withClue("y pararla ahí, sin leer nada, devuelve a las páginas esa misma palabra") {
                rig.send(restored, ReaderIntent.RequestExit, ReaderIntent.ConfirmExit)
                rig.events shouldContainExactly listOf(ReaderEvent.StoppedAt(chunks[1].id, START))
            }
        }
    }

    "la palabra en que se abrió manda también sobre un marcador anterior del mismo trozo" {
        // D16: el trozo pedido se empezó antes desde la lista de la ficha y su marcador se quedó al principio;
        // retomar ahí volvía a presentar palabras que «Entrenar desde aquí» no pidió
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val earlier = rig.viewModel()
            rig.open(earlier, text.id, segmentId = chunks[1].id)
            rig.go(earlier)
            rig.frames(earlier, FRAMES)
            rig.send(earlier, ReaderIntent.WentToBackground)
            val marker = rig.progressOf(text.id).shouldNotBeNull().position.shouldNotBeNull()
            marker.chunk.segment.id shouldBe chunks[1].id
            marker.word shouldBeGreaterThan 0
            marker.word shouldBeLessThan START
            val saved = SavedStateHandle()
            val open = rig.diedInCountdown(text.id, chunks[1].id, saved)

            val restored = rig.viewModel(savedState = rig.afterDeath(saved))
            rig.open(restored, text.id, segmentId = chunks[1].id, continuous = true, startWord = START)

            rig.sessions.all shouldHaveSize 2
            rig.sessions.all.last().id shouldBe open.id
            restored.reading().runner.currentWord shouldBe START
        }
    }

    "la que murió en la cuenta atrás tras reabrirse por un ajuste se retoma en la palabra en que se reabrió (G12)" {
        // D16, la otra forma: la sesión de G12 se abre en la palabra que traía la pasada, que ningún fragmento
        // guardó si el ajuste llegó en la cuenta atrás; el marcador no la sabe, y se volvía a la 0
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val saved = SavedStateHandle()
            val vm = rig.viewModel(savedState = saved)
            rig.open(vm, text.id, segmentId = chunks[1].id, continuous = true, startWord = START)
            val first = rig.sessions.all.single()
            rig.send(vm, ReaderIntent.ToggleOrp)
            rig.compile(vm)
            val reopened = rig.sessions.all.last()
            reopened.id shouldNotBe first.id
            reopened.isOpen shouldBe true
            vm.reading().runner.currentWord shouldBe START
            vm.reading().phase shouldBe Phase.COUNTDOWN
            rig.sessions.blocks.filter { it.startWordIndex >= 0 }.shouldBeEmpty()

            val restored = rig.viewModel(savedState = rig.afterDeath(saved))
            rig.open(restored, text.id, segmentId = chunks[1].id, continuous = true, startWord = START)

            rig.sessions.all.last().id shouldBe reopened.id
            restored.reading().runner.currentWord shouldBe START
        }
    }

    "si la sesión que murió sin palabra la abrió «Seguir leyendo», se retoma en el marcador y no en la pedida" {
        // D16 no resucita la palabra de la ruta: la sesión de la tanda nueva empezó donde se paró la anterior
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val saved = SavedStateHandle()
            val vm = rig.viewModel(savedState = saved)
            rig.open(vm, text.id, segmentId = chunks[1].id, continuous = true, startWord = START)
            rig.go(vm)
            rig.frames(vm, FRAMES * READ_LONGER)
            rig.send(vm, ReaderIntent.RequestExit, ReaderIntent.ConfirmExit)
            val marker = rig.progressOf(text.id).shouldNotBeNull().position.shouldNotBeNull()
            marker.chunk.segment.id shouldBe chunks[1].id
            marker.word shouldBeGreaterThan START
            rig.send(vm, ReaderIntent.ContinueReading)
            rig.compile(vm)
            val again = rig.sessions.all.last()
            again.isOpen shouldBe true
            vm.reading().runner.currentWord shouldBe marker.word

            val restored = rig.viewModel(savedState = rig.afterDeath(saved))
            rig.open(restored, text.id, segmentId = chunks[1].id, continuous = true, startWord = START)

            rig.sessions.all.last().id shouldBe again.id
            restored.reading().runner.currentWord shouldBe marker.word
        }
    }

    "si la sesión de la entrada restaurada caducó, manda el marcador y no la palabra pedida de antes" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val saved = SavedStateHandle()
            val (open, _) = rig.trainedFrom(text.id, chunks[1].id, saved)
            rig.clock.advance(SessionLifecycle.RESUME_WINDOW.plus(Duration.ofMinutes(1)))
            val marker = rig.progressOf(text.id).shouldNotBeNull().position.shouldNotBeNull()
            marker.chunk.segment.id shouldBe chunks[1].id
            marker.word shouldNotBe START

            val restored = rig.viewModel(savedState = rig.afterDeath(saved))
            rig.open(restored, text.id, segmentId = chunks[1].id, continuous = true, startWord = START)

            rig.lapsedAndReplaced(open, chunks[1].id)
            withClue("el marcador: la sesión caducada ya había leído desde la palabra pedida") {
                restored.reading().runner.currentWord shouldBe marker.word
            }
        }
    }

    "con una sesión pedida en la ruta que caduca al mirarla, también manda el marcador y no la palabra pedida" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val (open, _) = rig.trainedFrom(text.id, chunks[1].id, SavedStateHandle())
            rig.clock.advance(SessionLifecycle.RESUME_WINDOW.plus(Duration.ofMinutes(1)))
            val marker = rig.progressOf(text.id).shouldNotBeNull().position.shouldNotBeNull()
            marker.word shouldNotBe START

            // la sesión se mira antes que la palabra: que caduque al mirarla no deja pasar a la palabra
            val vm = rig.viewModel()
            rig.open(vm, text.id, segmentId = chunks[1].id, sessionId = open.id, continuous = true, startWord = START)

            rig.lapsedAndReplaced(open, chunks[1].id)
            vm.reading().runner.currentWord shouldBe marker.word
        }
    }

    "al parar, dice dónde se quedó: la palabra siguiente a la última vista, la del marcador y la del resumen" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val vm = rig.viewModel()
            rig.open(vm, text.id, segmentId = chunks[1].id, continuous = true, startWord = START)
            rig.go(vm)
            rig.frames(vm, FRAMES * READ_LONGER)
            rig.send(vm, ReaderIntent.RequestExit, ReaderIntent.ConfirmExit)

            val stopped = rig.sessions.all.single()
            stopped.isOpen shouldBe false
            val next = rig.sessions.blocks.filter { it.sessionId == stopped.id }.maxOf { it.endWordIndex } + 1
            next shouldBeGreaterThan START
            val stoppedAt = ReaderEvent.StoppedAt(chunks[1].id, next)
            rig.events shouldContainExactly listOf(stoppedAt)
            val progress = rig.progressOf(text.id).shouldNotBeNull()
            val marker = progress.position.shouldNotBeNull()
            marker.chunk.segment.id shouldBe chunks[1].id
            marker.word shouldBe next
            val summary = vm.uiState.value.shouldBeInstanceOf<ReaderUiState.SittingEnded>().summary
            summary.place shouldBe progress.place.shouldNotBeNull().toLabel()

            // decirlo no es navegar: el resumen de la tanda sigue en el lector hasta que se sale
            rig.send(vm, ReaderIntent.Leave)
            rig.events shouldContainExactly listOf(stoppedAt, ReaderEvent.Exit)
        }
    }

    "tras «Seguir leyendo», salir sin parar no deja a las páginas el regreso de la parada de antes" {
        // D15: la tanda nueva lee el resto del trozo y pasa al siguiente; atrás entre los dos, o «Volver» en un
        // error, saca el lector sin parar. Lo apuntado al parar la primera aterrizaba las páginas allí, antes de
        // lo leído, y su primera página pasada hacía retroceder el marcador
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val vm = rig.viewModel()
            rig.open(vm, text.id, segmentId = chunks[1].id, continuous = true, startWord = START)
            rig.go(vm)
            rig.frames(vm, FRAMES * READ_LONGER)
            rig.send(vm, ReaderIntent.RequestExit, ReaderIntent.ConfirmExit)
            val stopped = rig.events.single().shouldBeInstanceOf<ReaderEvent.StoppedAt>()
            pagesReturnAfter(rig.events) shouldBe stopped

            rig.send(vm, ReaderIntent.ContinueReading)
            rig.compile(vm)
            rig.go(vm)
            rig.toEnd(vm)
            vm.uiState.value shouldBe ReaderUiState.Loading
            vm.material.value.shouldNotBeNull().segment?.id shouldBe chunks[2].id

            withClue("la parada de antes ya no es dónde está la lectura: sin regreso, las páginas van al marcador") {
                rig.events shouldContainExactly listOf(stopped, ReaderEvent.NewSitting)
                pagesReturnAfter(rig.events).shouldBeNull()
            }
            withClue("y si la tanda nueva se para, apunta lo suyo") {
                rig.compile(vm)
                rig.send(vm, ReaderIntent.RequestExit, ReaderIntent.ConfirmExit)
                pagesReturnAfter(rig.events) shouldBe ReaderEvent.StoppedAt(chunks[2].id, 0)
            }
        }
    }

    "parar en la cuenta atrás, sin haber leído nada, devuelve la palabra pedida: la página se queda donde estaba" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val vm = rig.viewModel()
            rig.open(vm, text.id, segmentId = chunks[1].id, continuous = true, startWord = START)
            vm.reading().phase shouldBe Phase.COUNTDOWN

            rig.send(vm, ReaderIntent.RequestExit, ReaderIntent.ConfirmExit)

            vm.uiState.value.shouldBeInstanceOf<ReaderUiState.SittingEnded>()
            rig.events shouldContainExactly listOf(ReaderEvent.StoppedAt(chunks[1].id, START))
        }
    }

    "al llegar al final del libro, dice el final del último trozo (endAt), también con trozos de antes sin leer" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val vm = rig.viewModel()
            rig.open(vm, text.id, segmentId = chunks[2].id, continuous = true, startWord = START)
            rig.go(vm)
            rig.toEnd(vm)

            val summary = vm.uiState.value.shouldBeInstanceOf<ReaderUiState.SittingEnded>().summary
            summary.reachedBookEnd shouldBe true
            summary.bookFinished shouldBe false
            summary.chunksLeft shouldBe 2
            withClue("una más allá de la última palabra del trozo, que es lo que el resumen enseña como lugar") {
                rig.events shouldContainExactly listOf(ReaderEvent.StoppedAt(chunks[2].id, chunks[2].wordCount))
            }
        }
    }

    "si no se sabe qué trozo sigue, dice dónde se quedó, como al parar" {
        readerTest(BOOK_PREFS) { rig ->
            val text = rig.import(BOOK)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val vm = rig.viewModel()
            rig.open(vm, text.id, segmentId = chunks[1].id, continuous = true, startWord = START)
            rig.go(vm)
            // el texto se vuelve a trocear mientras se lee: el trozo leído ya no es suyo, y no hay «siguiente»
            val segments = SegmentKind.entries.flatMap { rig.texts.segments(text.id, it) }
            rig.texts.save(text, rig.texts.content(text.id), segments.map { it.copy(id = it.id + RECHUNKED) })
            rig.toEnd(vm)

            val reading = rig.sessions.all.single()
            reading.isOpen shouldBe false
            val next = rig.sessions.blocks.filter { it.sessionId == reading.id }.maxOf { it.endWordIndex } + 1
            val summary = vm.uiState.value.shouldBeInstanceOf<ReaderUiState.SittingEnded>().summary
            summary.reachedBookEnd shouldBe false
            rig.events shouldContainExactly listOf(ReaderEvent.StoppedAt(chunks[1].id, next))
        }
    }
})

/**
 * Una tanda de corrido desde el marcador que presenta un rato y pasa a segundo plano: su sesión se queda
 * abierta, con un fragmento guardado. Devuelve esa sesión.
 */
private fun ReaderRig.readAWhile(textId: String): SessionRecord = viewModel().let { vm ->
    open(vm, textId, continuous = true)
    go(vm)
    frames(vm, FRAMES)
    send(vm, ReaderIntent.WentToBackground)
    sessions.all.last()
}

/**
 * «Entrenar desde aquí» en [segmentId] desde [START], en una entrada de la navegación con [saved]: presenta un
 * rato y pasa a segundo plano, que guarda el fragmento con la sesión abierta. Devuelve la sesión y ese fragmento.
 */
private fun ReaderRig.trainedFrom(
    textId: String,
    segmentId: String,
    saved: SavedStateHandle,
): Pair<SessionRecord, BlockRecord> = viewModel(savedState = saved).let { vm ->
    open(vm, textId, segmentId = segmentId, continuous = true, startWord = START)
    go(vm)
    frames(vm, FRAMES * READ_LONGER)
    send(vm, ReaderIntent.WentToBackground)
    sessions.all.last() to sessions.blocks.last()
}

/**
 * «Entrenar desde aquí» en [segmentId] desde [START], en una entrada de la navegación con [saved], y el sistema mata
 * el proceso en la cuenta atrás (D16): la sesión ya está abierta y sin ningún fragmento con palabra, así que la
 * palabra en que empezó no está en la base. Devuelve esa sesión.
 */
private fun ReaderRig.diedInCountdown(
    textId: String,
    segmentId: String,
    saved: SavedStateHandle,
): SessionRecord = viewModel(savedState = saved).let { vm ->
    open(vm, textId, segmentId = segmentId, continuous = true, startWord = START)
    vm.reading().phase shouldBe Phase.COUNTDOWN
    val unsaved = sessions.all.last()
    unsaved.isOpen shouldBe true
    unsaved.segmentId shouldBe segmentId
    sessions.blocks.none { it.sessionId == unsaved.id && it.startWordIndex >= 0 } shouldBe true
    unsaved
}

/**
 * Lo que la navegación deja apuntado en el lector en páginas de debajo tras [events], como hace `:app`
 * (`handBackToPages` y `withdrawPagesReturn`): cada [ReaderEvent.StoppedAt] lo apunta, y [ReaderEvent.NewSitting]
 * lo quita. null si no queda nada, y entonces las páginas aterrizan en el marcador del libro.
 */
private fun pagesReturnAfter(events: List<ReaderEvent>): ReaderEvent.StoppedAt? =
    events.fold<ReaderEvent, ReaderEvent.StoppedAt?>(null) { kept, event ->
        when (event) {
            is ReaderEvent.StoppedAt -> event
            ReaderEvent.NewSitting -> null
            else -> kept
        }
    }

/** [lapsed] se cerró sin completar al caducar, y otra sesión abierta lee [segmentId] en su lugar. */
private suspend fun ReaderRig.lapsedAndReplaced(
    lapsed: SessionRecord,
    segmentId: String,
) {
    val closed = sessions.get(lapsed.id).shouldNotBeNull()
    closed.isOpen shouldBe false
    closed.completed shouldBe false
    sessions.all shouldHaveSize 2
    val fresh = sessions.all.last()
    fresh.isOpen shouldBe true
    fresh.segmentId shouldBe segmentId
}

/** La palabra del trozo por la que se pide empezar: a mitad de trozo, ni la primera ni la última. */
private const val START = 40

private const val FRAMES = 30

/** Cuántas veces [FRAMES] presenta una lectura que tiene que pasar de [START] con holgura. */
private const val READ_LONGER = 4

/** Lo que una palabra pedida se pasa del final del trozo. */
private const val PAST_THE_END = 500

/** Una palabra pedida antes de la primera. */
private const val BEFORE_THE_START = -3

/** Lo que se añade a cada id al volver a trocear el texto: ningún trozo conserva el suyo. */
private const val RECHUNKED = "-otra"

/** Trozos de 100 a 200 palabras: el libro de nueve párrafos de 50 sale en tres de 150. */
private val BOOK_PREFS = UserPreferences(chunkMinWords = 100, chunkMaxWords = 200)

/** Un libro propio sin capítulos: nueve párrafos de [ReaderRig.PARAGRAPH_WORDS] palabras. */
private val BOOK = (0 until 9).joinToString("\n") { ReaderRig.bookParagraph(it) }
