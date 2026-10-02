package app.lectio.domain

import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SummaryLevel.BOOK
import app.lectio.core.model.SummaryLevel.CHAPTER
import app.lectio.core.model.SummaryLevel.CHUNK
import app.lectio.core.model.SummaryStatus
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

    "lastProblem y attempted: sin intentos, nada y sin intento; si no, lo que dice el último intento" {
        val rig = ObserveGenerationRig()
        rig.readAll()
        rig.summaries.put(SummaryBook.row(CHUNK, 0), SummaryBook.row(CHUNK, 1))
        rig.now().let {
            it.lastProblem.shouldBeNull()
            it.attempted.shouldBeFalse()
        }

        val early = SummaryBook.NOW.minusSeconds(600)
        rig.summaries.put(SummaryBook.row(CHUNK, 0, DONE, lastAttemptAt = early))
        // cada fila, con el último intento del libro en la del trozo 1: la del trozo 0 es de antes
        val cases = listOf(
            "UNREACHABLE: CONNECTION_REFUSED" to QueueProblem.UNREACHABLE,
            "SERVER_ERROR: HTTP 500" to QueueProblem.SERVER_ERROR,
            "SERVER_ERROR: TIMEOUT" to QueueProblem.SERVER_ERROR,
            "SERVER_INCOMPATIBLE: HTTP 401" to QueueProblem.SERVER_INCOMPATIBLE,
            "MODEL_MISSING: qwen3.5:9b" to QueueProblem.MODEL_MISSING,
            "TOO_LONG: 5000/2944" to QueueProblem.NOT_SENDABLE,
            "SEGMENT_MISSING" to QueueProblem.NOT_SENDABLE,
            "SEGMENT_CHANGED" to QueueProblem.NOT_SENDABLE,
            "NOTHING_TO_SUMMARIZE" to QueueProblem.NOT_SENDABLE,
            "UNUSABLE: json roto" to null,
            "TIMED_OUT" to null,
            "NO_QUESTIONS: KEY_MISMATCH=2" to null,
        )
        cases.forEach { (lastError, problem) ->
            withClue(lastError) {
                val status = when {
                    problem == QueueProblem.NOT_SENDABLE -> FAILED
                    lastError.startsWith("NO_QUESTIONS") -> DONE
                    else -> SummaryStatus.PENDING
                }
                rig.summaries.put(
                    SummaryBook.row(CHUNK, 1, status, lastError = lastError, lastAttemptAt = SummaryBook.NOW),
                )
                rig.now().lastProblem shouldBe problem
                rig.now().attempted.shouldBeTrue()
            }
        }

        rig.summaries.put(SummaryBook.row(CHUNK, 1, DONE, lastAttemptAt = SummaryBook.NOW))
        withClue("una DONE sin nota llegó al PC y se procesó") {
            rig.now().lastProblem.shouldBeNull()
            rig.now().attempted.shouldBeTrue()
        }
    }

    "un 5xx o un plazo agotado tras conectar no es «no se pudo conectar»: SERVER_ERROR, no UNREACHABLE" {
        val rig = ObserveGenerationRig()
        rig.readAll()
        rig.summaries.put(
            SummaryBook.row(CHUNK, 0, lastError = "UNREACHABLE: TIMEOUT", lastAttemptAt = SummaryBook.READ_AT),
            SummaryBook.row(CHUNK, 1, lastError = "SERVER_ERROR: HTTP 500", lastAttemptAt = SummaryBook.NOW),
        )

        rig.now().lastProblem shouldBe QueueProblem.SERVER_ERROR
    }

    "sin el cuerpo del texto, sus trozos pendientes no esperan al PC: van a chunksWithoutBody" {
        val rig = ObserveGenerationRig()
        rig.readAll(at = SummaryBook.ACCEPTED_AT.plusSeconds(60))
        rig.summaries.put(
            SummaryBook.row(CHUNK, 0, DONE, lastAttemptAt = SummaryBook.READ_AT),
            // la pasada marca el primer trozo pendiente, que es el que pide primero, y se salta el texto
            SummaryBook.row(CHUNK, 1, lastError = "CONTENT_MISSING"),
            SummaryBook.row(CHUNK, 2),
            SummaryBook.row(CHUNK, 3),
        )

        val generation = rig.now()
        generation.chunksWithoutBody shouldBe 3
        generation.chunksPending shouldBe 0
        withClue("sin el texto no se cierran, y sin ellos el libro no llega") { generation.bookPending.shouldBeFalse() }
        generation.nothingPending.shouldBeTrue()
        generation.waitingForPc.shouldBeFalse()
    }

    "una marca de CONTENT_MISSING que ya no está en el primer trozo pendiente es de antes: la pasada leyó el cuerpo" {
        val rig = ObserveGenerationRig()
        rig.readAll()
        rig.summaries.put(
            SummaryBook.row(CHUNK, 0, lastError = "UNREACHABLE: CONNECTION_REFUSED", lastAttemptAt = SummaryBook.NOW),
            SummaryBook.row(CHUNK, 1, lastError = "CONTENT_MISSING"),
        )

        rig.now().let {
            it.chunksWithoutBody shouldBe 0
            it.chunksPending shouldBe 2
        }
    }

    "R1: CONTENT_MISSING no es un intento: no cuenta para lastProblem aunque conserve un lastAttemptAt de antes" {
        val rig = ObserveGenerationRig()
        rig.readAll()
        // el trozo 1 se intentó en NOW (el PC apagado) y después una restauración se llevó el cuerpo
        rig.summaries.put(SummaryBook.row(CHUNK, 1, lastError = "CONTENT_MISSING", lastAttemptAt = SummaryBook.NOW))
        withClue("su motivo ya no es el de aquel intento: no hay ningún intento que contar") {
            rig.now().attempted.shouldBeFalse()
            rig.now().lastProblem.shouldBeNull()
        }

        rig.summaries.put(
            SummaryBook.row(CHUNK, 0, FAILED, lastError = "TOO_LONG: 5000/2944", lastAttemptAt = SummaryBook.READ_AT),
        )
        rig.now().let {
            withClue("el último intento de verdad es el del trozo 0") {
                it.lastProblem shouldBe QueueProblem.NOT_SENDABLE
            }
            it.attempted.shouldBeTrue()
            it.chunksWithoutBody shouldBe 1
        }
    }

    "waitingForPc: con el modelo ausente o un servidor que no entiende la petición, lo pendiente no espera al PC" {
        val rig = ObserveGenerationRig()
        rig.read(0, 1)
        listOf(
            "MODEL_MISSING: qwen3.5:9b" to false,
            "SERVER_INCOMPATIBLE: HTTP 405" to false,
            "SERVER_ERROR: HTTP 500" to true,
            "UNREACHABLE: CONNECTION_REFUSED" to true,
        ).forEach { (lastError, waiting) ->
            withClue(lastError) {
                rig.summaries.put(SummaryBook.row(CHUNK, 0, lastError = lastError, lastAttemptAt = SummaryBook.NOW))
                rig.now().waitingForPc shouldBe waiting
            }
        }
    }

    "R3: leído con la función apagada y no tocado después, un trozo sin fila no entrará y el libro no falta" {
        val before = ObserveGenerationRig()
        before.readAll(at = SummaryBook.ACCEPTED_AT.minusSeconds(60))
        // los dos primeros se leyeron con la función encendida la vez anterior y tienen fila
        before.summaries.put(
            SummaryBook.row(CHUNK, 0, DONE, lastAttemptAt = SummaryBook.READ_AT),
            SummaryBook.row(CHUNK, 1, DONE, lastAttemptAt = SummaryBook.READ_AT),
        )
        withClue("enqueueAllInPipeline ya no rellena: los trozos 2 y 3 no se enviarán, y el libro tampoco") {
            before.now().bookPending.shouldBeFalse()
        }

        val after = ObserveGenerationRig()
        after.readAll(at = SummaryBook.ACCEPTED_AT.plusSeconds(60))
        after.summaries.put(
            SummaryBook.row(CHUNK, 0, DONE, lastAttemptAt = SummaryBook.READ_AT),
            SummaryBook.row(CHUNK, 1, DONE, lastAttemptAt = SummaryBook.READ_AT),
        )
        withClue("tocado después de encender la función, enqueueTouchedSince lo rellena") {
            after.now().bookPending.shouldBeTrue()
        }
    }

    "§147: con solo filas retenidas nada espera al PC, y el libro sin fila no va a llegar" {
        // encoladas con la función encendida la vez anterior, antes de apagarla y volverla a confirmar (G467)
        val rig = ObserveGenerationRig()
        rig.readAll(at = BEFORE_ACCEPTED)
        rig.summaries.put(
            SummaryBook.row(CHUNK, 0, DONE, lastAttemptAt = BEFORE_ACCEPTED).copy(enqueuedAt = BEFORE_ACCEPTED),
            SummaryBook.row(CHUNK, 1, DONE, lastAttemptAt = BEFORE_ACCEPTED).copy(enqueuedAt = BEFORE_ACCEPTED),
            SummaryBook.row(CHUNK, 2).copy(enqueuedAt = BEFORE_ACCEPTED),
            SummaryBook.row(CHUNK, 3).copy(enqueuedAt = BEFORE_ACCEPTED),
        )

        rig.now().let {
            withClue("la pasada no las pide: no esperan al PC sino a que vuelvas a leer el libro (P1)") {
                it.chunksPending shouldBe 0
                it.waitingForPc.shouldBeFalse()
            }
            withClue("sus trozos no se cerrarán, y sin ellos el segundo capítulo y el libro tampoco") {
                it.bookPending.shouldBeFalse()
            }
            it.nothingPending.shouldBeTrue()
            it.held shouldBe 2
            withClue(
                "dos trozos llegaron al PC y dos se retuvieron: «tu PC procesó lo leído» sería falso, y «no se ha " +
                    "enviado nada» también (docs/00 P1)",
            ) {
                BookQuizUnavailable.withoutQuestions(textEligible = true, chunksRead = 4, generation = it) shouldBe
                    BookQuizUnavailable.HELD
            }
        }

        rig.read(3, at = SummaryBook.ACCEPTED_AT.plusSeconds(60))
        withClue("leído otra vez desde la confirmación, vuelven a salir y a contar") {
            rig.now().let {
                it.chunksPending shouldBe 2
                it.bookPending.shouldBeTrue()
                it.waitingForPc.shouldBeTrue()
                it.held shouldBe 0
            }
        }
    }

    "§147: un capítulo o el libro retenidos tampoco esperan al PC" {
        val rig = ObserveGenerationRig()
        rig.readAll(at = BEFORE_ACCEPTED)
        val chunks = (0..3).map {
            SummaryBook.row(CHUNK, it, DONE, lastAttemptAt = BEFORE_ACCEPTED).copy(enqueuedAt = BEFORE_ACCEPTED)
        }
        rig.summaries.put(
            *chunks.toTypedArray(),
            SummaryBook.row(CHAPTER, 0, DONE, lastAttemptAt = BEFORE_ACCEPTED).copy(enqueuedAt = BEFORE_ACCEPTED),
            SummaryBook.row(CHAPTER, 1).copy(enqueuedAt = BEFORE_ACCEPTED),
        )
        rig.now().let {
            it.chaptersPending shouldBe 0
            withClue("el capítulo retenido no se cerrará, y el libro no se encolará") { it.bookPending.shouldBeFalse() }
        }

        rig.summaries.put(
            SummaryBook.row(CHAPTER, 1, DONE, lastAttemptAt = BEFORE_ACCEPTED).copy(enqueuedAt = BEFORE_ACCEPTED),
            SummaryBook.row(BOOK, 0).copy(enqueuedAt = BEFORE_ACCEPTED),
        )
        rig.now().bookPending.shouldBeFalse()
        withClue("el libro promovido al volver a encender la función lleva su instante de ahora y sí espera (R3)") {
            rig.summaries.put(SummaryBook.row(BOOK, 0).copy(enqueuedAt = SummaryBook.NOW))
            rig.now().bookPending.shouldBeTrue()
        }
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

/** Una hora antes de confirmar el aviso de [SummaryBook.ready]: lo encolado o leído con la función apagada. */
private val BEFORE_ACCEPTED: Instant = SummaryBook.ACCEPTED_AT.minusSeconds(3_600)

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
