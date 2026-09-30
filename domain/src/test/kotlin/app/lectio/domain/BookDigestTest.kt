package app.lectio.domain

import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SummaryLevel.BOOK
import app.lectio.core.model.SummaryLevel.CHAPTER
import app.lectio.core.model.SummaryLevel.CHUNK
import app.lectio.core.model.SummaryStatus.DONE
import app.lectio.core.model.SummaryStatus.FAILED
import app.lectio.core.model.TextRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.corpus.CorpusReservation
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Qué falta de un libro y por qué (`ObserveBookGeneration`, fase 9, arreglo 6): lo que enseñan la ficha y
 * el cuestionario del libro mientras esperan. Los recuentos son filas PENDING de la cola —lo que no está
 * en ella no espera en ella— y el libro falta también **antes** de tener fila, pero solo si va a llegar:
 * decir «falta el libro» de uno que no se va a encolar nunca es falso para siempre (P1).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookDigestTest : StringSpec({

    "los recuentos son las filas PENDING de cada nivel: una FAILED o una DONE no esperan" {
        val rig = ObserveGenerationRig()
        rig.readAll()
        rig.summaries.put(
            SummaryBook.row(CHUNK, 0, DONE),
            SummaryBook.row(CHUNK, 1, FAILED),
            SummaryBook.row(CHUNK, 2),
            SummaryBook.row(CHUNK, 3),
            SummaryBook.row(CHAPTER, 0),
        )

        val generation = rig.now()
        generation.chunksPending shouldBe 2
        generation.chaptersPending shouldBe 1
        generation.bookPending.shouldBeTrue()
        generation.nothingPending.shouldBeFalse()
        generation.access shouldBe RemoteModelAccess.READY
    }

    "un trozo leído sin fila no cuenta como pendiente: no está en la cola" {
        val rig = ObserveGenerationRig()
        rig.read(0, 1)
        rig.summaries.put(SummaryBook.row(CHUNK, 0))

        rig.now().chunksPending shouldBe 1
    }

    "el libro con su fila: PENDING falta; DONE o FAILED, no" {
        val rig = ObserveGenerationRig()
        rig.readAll()
        rig.summaries.put(SummaryBook.row(BOOK, 0))
        rig.now().bookPending.shouldBeTrue()

        rig.summaries.put(SummaryBook.row(BOOK, 0, DONE))
        rig.now().bookPending.shouldBeFalse()

        rig.summaries.put(SummaryBook.row(BOOK, 0, FAILED))
        rig.now().bookPending.shouldBeFalse()
    }

    "el libro sin fila falta si está terminado, tiene nivel de libro y está en la cola" {
        val rig = ObserveGenerationRig()
        rig.readAll()
        rig.summaries.put(*(0..3).map { SummaryBook.row(CHUNK, it, DONE) }.toTypedArray())

        rig.now().bookPending.shouldBeTrue()
    }

    "sin terminar, el libro no falta todavía: un trozo sin leer lo bloquea" {
        val rig = ObserveGenerationRig()
        rig.read(0, 1, 2)
        rig.summaries.put(*(0..2).map { SummaryBook.row(CHUNK, it, DONE) }.toTypedArray())

        rig.now().bookPending.shouldBeFalse()
    }

    "un texto de un solo trozo no tiene nivel de libro" {
        val rig = ObserveGenerationRig()
        val single = TestRecords.text("solo")
        val chunk = TestRecords.segment("solo-k0", "solo", SegmentKind.CHUNK, 0, 0, 15)
        rig.texts.put(single, "Un texto corto.", listOf(chunk))
        rig.read(0, textId = "solo")
        rig.summaries.put(SummaryBook.row(CHUNK, 0, DONE, textId = "solo"))

        rig.now("solo") shouldBe BookGeneration.idle(RemoteModelAccess.READY)
    }

    "terminado sin filas: falta si se leyó después de encender la función, no si se leyó antes" {
        val after = ObserveGenerationRig()
        after.readAll(at = SummaryBook.ACCEPTED_AT.plusSeconds(60))
        withClue("lo encolará enqueueTouchedSince en cuanto se libere la puerta") {
            after.now().bookPending.shouldBeTrue()
        }

        val before = ObserveGenerationRig()
        before.readAll(at = SummaryBook.ACCEPTED_AT.minusSeconds(60))
        withClue("leído antes de encender la función y no tocado después: no se envía nunca") {
            before.now() shouldBe BookGeneration.idle(RemoteModelAccess.READY)
        }
    }

    "un capítulo con todos sus trozos fallidos bloquea el libro: no se dice que falte" {
        val rig = ObserveGenerationRig()
        rig.readAll()
        rig.summaries.put(
            SummaryBook.row(CHUNK, 0, DONE),
            SummaryBook.row(CHUNK, 1, DONE),
            SummaryBook.row(CHUNK, 2, FAILED),
            SummaryBook.row(CHUNK, 3, FAILED),
            SummaryBook.row(CHAPTER, 0, DONE),
        )

        rig.now().bookPending.shouldBeFalse()
        withClue("con uno de sus trozos todavía pendiente, puede salir bien") {
            rig.summaries.put(SummaryBook.row(CHUNK, 3))
            rig.now().bookPending.shouldBeTrue()
        }
    }

    "si fallaron todas las unidades el libro no llega nunca" {
        val rig = ObserveGenerationRig()
        rig.readAll()
        rig.summaries.put(
            *(0..3).map { SummaryBook.row(CHUNK, it, DONE) }.toTypedArray(),
            SummaryBook.row(CHAPTER, 0, FAILED),
            SummaryBook.row(CHAPTER, 1, FAILED),
        )

        rig.now().bookPending.shouldBeFalse()
    }

    "un texto que no puede ir al PC no espera nada, aunque esté terminado" {
        listOf(
            "curado" to SummaryBook.text.copy(isCurated = true),
            "reservado" to SummaryBook.text.copy(reservedFor = CorpusReservation.BASELINE.name),
            "quitado" to SummaryBook.text.copy(removedAt = SummaryBook.READ_AT),
        ).forEach { (why, text) ->
            withClue(why) {
                val rig = ObserveGenerationRig(text = text)
                rig.readAll()
                rig.summaries.put(*(0..3).map { SummaryBook.row(CHUNK, it, DONE) }.toTypedArray())

                rig.now().bookPending.shouldBeFalse()
            }
        }
    }

    "lastAttemptReachedServer: null sin intentos; false si el más reciente no llegó al PC; true si llegó" {
        val rig = ObserveGenerationRig()
        rig.readAll()
        rig.summaries.put(SummaryBook.row(CHUNK, 0), SummaryBook.row(CHUNK, 1))
        rig.now().lastAttemptReachedServer.shouldBeNull()

        val early = SummaryBook.NOW.minusSeconds(600)
        rig.summaries.put(
            SummaryBook.row(CHUNK, 0, DONE, lastAttemptAt = early),
            SummaryBook.row(CHUNK, 1, lastError = "UNREACHABLE: connection refused", lastAttemptAt = SummaryBook.NOW),
        )
        rig.now().lastAttemptReachedServer shouldBe false

        rig.summaries.put(
            SummaryBook.row(CHUNK, 0, lastError = "UNREACHABLE: timeout", lastAttemptAt = early),
            SummaryBook.row(CHUNK, 1, lastError = "MODEL_MISSING: qwen3.5:9b", lastAttemptAt = SummaryBook.NOW),
        )
        withClue("el servidor contestó, aunque sin el modelo") { rig.now().lastAttemptReachedServer shouldBe true }

        rig.summaries.put(SummaryBook.row(CHUNK, 1, DONE, lastAttemptAt = SummaryBook.NOW))
        withClue("una DONE sin nota llegó al PC") { rig.now().lastAttemptReachedServer shouldBe true }
    }

    "el acceso sale de los ajustes: sin confirmar o apagada, la espera no es del PC" {
        val notConfirmed = ObserveGenerationRig(preferences = SummaryBook.notConfirmed).now()
        notConfirmed.access shouldBe RemoteModelAccess.NOT_CONFIRMED
        ObserveGenerationRig(preferences = UserPreferences()).now() shouldBe BookGeneration.idle(RemoteModelAccess.OFF)
    }

    "vuelve a emitir cuando cambian las filas o los ajustes, y no repite lo mismo" {
        runTest {
            val rig = ObserveGenerationRig()
            rig.read(0)
            val seen = mutableListOf<BookGeneration>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                rig.generation.observe(SummaryBook.ID).toList(seen)
            }
            runCurrent()
            seen shouldContainExactly listOf(BookGeneration.idle(RemoteModelAccess.READY))

            rig.summaries.put(SummaryBook.row(CHUNK, 0))
            runCurrent()
            seen.last().chunksPending shouldBe 1

            rig.settings.update { it.copy(remoteLlmEnabled = false) }
            runCurrent()
            seen.last().access shouldBe RemoteModelAccess.OFF

            val count = seen.size
            rig.settings.update { it.copy(defaultWpm = it.defaultWpm + 25) }
            runCurrent()
            withClue("un ajuste ajeno no cambia nada") { seen.size shouldBe count }
        }
    }
})

/** Los puertos de [ObserveBookGeneration] en memoria, con el libro de [SummaryBook] importado. */
private class ObserveGenerationRig(
    preferences: UserPreferences = SummaryBook.ready,
    text: TextRecord = SummaryBook.text,
) {
    val sessions = FakeSessionRepository()
    val texts = FakeTextRepository(sessions)
    val summaries = FakeSummaryRepository()
    val settings = FakeSettingsRepository(preferences)
    val generation = ObserveBookGeneration(summaries, texts, sessions, settings)
    private var sessionCount = 0

    init {
        SummaryBook.putInto(texts, text)
    }

    suspend fun now(textId: String = SummaryBook.ID): BookGeneration = generation.observe(textId).first()

    /** Los cuatro trozos del libro, leídos enteros en [at]. */
    suspend fun readAll(at: Instant = SummaryBook.READ_AT) = read(0, 1, 2, 3, at = at)

    /** Lecturas libres terminadas de los trozos [chunks] de [textId], en [at]. */
    suspend fun read(
        vararg chunks: Int,
        textId: String = SummaryBook.ID,
        at: Instant = SummaryBook.READ_AT,
    ) {
        chunks.forEach { chunk ->
            sessionCount++
            sessions.create(TestRecords.session("s$sessionCount", textId, "$textId-k$chunk", at.toEpochMilli(), true))
        }
    }
}
