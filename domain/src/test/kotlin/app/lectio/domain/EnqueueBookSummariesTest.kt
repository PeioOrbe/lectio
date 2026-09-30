package app.lectio.domain

import app.lectio.core.model.SummaryLevel.CHAPTER
import app.lectio.core.model.SummaryLevel.CHUNK
import app.lectio.core.model.SummaryStatus.DONE
import app.lectio.core.model.SummaryStatus.PENDING
import app.lectio.core.model.TextRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.corpus.CorpusReservation
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * Meter en la cola lo que se ha leído (`EnqueueBookSummaries`, fase 9, docs/10 §145–§148b). Encolar no
 * envía nada: solo escribe filas PENDING, y solo de textos propios con la función encendida. Lo que
 * cuenta como leído es un trozo **leído entero**, y la primera vez que se encola un texto van también
 * los trozos que ya se habían leído (el relleno), pero solo desde un libro tocado: `enqueueAllInPipeline`
 * no rellena (R3 de la revisión de la fase 9).
 */
class EnqueueBookSummariesTest : StringSpec({

    "con la función apagada no se crea ninguna fila, ni se despierta la cola" {
        val rig = SummaryEnqueueRig(UserPreferences())
        rig.book()
        rig.read(0)

        rig.enqueuer.enqueueRead(SummaryBook.ID) shouldBe 0
        rig.enqueuer.enqueueAllInPipeline() shouldBe 0
        rig.enqueuer.enqueueTouchedSince(SummaryBook.ACCEPTED_AT) shouldBe 0
        rig.summaries.all.shouldBeEmpty()
        rig.scheduler.kicks shouldBe 0
    }

    "un texto curado, reservado para una medida o quitado no recibe ninguna" {
        val excluded = listOf(
            "curado" to SummaryBook.text.copy(isCurated = true),
            "línea base" to SummaryBook.text.copy(reservedFor = CorpusReservation.BASELINE.name),
            "transferencia" to SummaryBook.text.copy(reservedFor = CorpusReservation.TRANSFER.name),
            "quitado" to SummaryBook.text.copy(removedAt = SummaryBook.READ_AT),
        )
        excluded.forEach { (why, text) ->
            withClue(why) {
                val rig = SummaryEnqueueRig()
                rig.book(text)
                rig.read(0)

                rig.enqueuer.enqueueRead(SummaryBook.ID) shouldBe 0
                rig.enqueuer.enqueueTouchedSince(SummaryBook.ACCEPTED_AT) shouldBe 0
                rig.summaries.all.shouldBeEmpty()
                rig.scheduler.kicks shouldBe 0
            }
        }
    }

    "un paso completado de un trozo crea su fila PENDING, y los leídos antes se rellenan en la misma llamada" {
        val rig = SummaryEnqueueRig()
        rig.book()
        rig.read(0)
        rig.read(1)
        rig.read(2)

        rig.enqueuer.enqueueRead(SummaryBook.ID) shouldBe 3
        rig.summaries.all.map { it.id } shouldContainExactly listOf("faro/CHUNK/0", "faro/CHUNK/1", "faro/CHUNK/2")
        rig.summaries.all.forEach {
            it.status shouldBe PENDING
            it.attempts shouldBe 0
            it.enqueuedAt shouldBe SummaryBook.NOW
        }
    }

    "un paso abandonado no cuenta: el trozo no está leído entero" {
        val rig = SummaryEnqueueRig()
        rig.book()
        rig.read(0, completed = false)

        rig.enqueuer.enqueueRead(SummaryBook.ID) shouldBe 0
        rig.summaries.all.shouldBeEmpty()
    }

    "releer un trozo ya resumido no crea nada ni lo vuelve a poner en la cola" {
        val rig = SummaryEnqueueRig()
        rig.book()
        val done = SummaryBook.row(CHUNK, 0, DONE, lastAttemptAt = SummaryBook.READ_AT)
        rig.summaries.put(done)
        rig.read(0)
        rig.read(0)

        rig.enqueuer.enqueueRead(SummaryBook.ID) shouldBe 0
        rig.summaries.all shouldContainExactly listOf(done)
    }

    "con la puerta ocupada no se despierta la cola; libre y con el envío confirmado, sí" {
        val rig = SummaryEnqueueRig()
        rig.book()
        rig.read(0)

        rig.gate.enter()
        rig.enqueuer.enqueueRead(SummaryBook.ID) shouldBe 1
        rig.scheduler.kicks shouldBe 0

        rig.gate.exit()
        rig.read(1)
        rig.enqueuer.enqueueRead(SummaryBook.ID) shouldBe 1
        rig.scheduler.kicks shouldBe 1
    }

    "sin confirmar el envío para ese servidor se encola, pero la cola no se despierta" {
        val rig = SummaryEnqueueRig(SummaryBook.notConfirmed)
        rig.book()
        rig.read(0)

        rig.enqueuer.enqueueRead(SummaryBook.ID) shouldBe 1
        rig.summaries.all.map { it.id } shouldContainExactly listOf("faro/CHUNK/0")
        rig.scheduler.kicks shouldBe 0
    }

    "un texto que no existe no escribe nada ni despierta la cola" {
        val rig = SummaryEnqueueRig()

        rig.enqueuer.enqueueRead("no-existe") shouldBe 0
        rig.scheduler.kicks shouldBe 0
    }

    "enqueueAllInPipeline promueve lo que se quedó sin encolar en los textos que ya tienen filas, sin kick" {
        val rig = SummaryEnqueueRig()
        rig.book()
        (0..1).forEach { rig.read(it) }
        // como tras una restauración: los dos trozos del primer capítulo resumidos y el capítulo sin fila
        rig.summaries.put(
            SummaryBook.row(CHUNK, 0, DONE, lastAttemptAt = SummaryBook.READ_AT),
            SummaryBook.row(CHUNK, 1, DONE, lastAttemptAt = SummaryBook.READ_AT),
        )
        // otro texto leído, sin ninguna fila: no está en la cola y no se toca
        rig.book(TestRecords.text("otro"))
        rig.read(0, textId = "otro")

        rig.enqueuer.enqueueAllInPipeline() shouldBe 1
        rig.summaries.row("faro/CHAPTER/0")?.status shouldBe PENDING
        rig.summaries.ofText("otro").shouldBeEmpty()
        rig.scheduler.kicks shouldBe 0
    }

    "R3: enqueueAllInPipeline no rellena trozos: los leídos con la función apagada de un libro no tocado se quedan" {
        // la función se encendió, se leyó el trozo 0 y tuvo fila; se apagó, se leyeron el 1, el 2 y el 3; se
        // volvió a encender (otro instante de confirmación) y el libro no se ha vuelto a abrir
        val rig = SummaryEnqueueRig()
        rig.book()
        rig.read(0, at = SummaryBook.ACCEPTED_AT.minusSeconds(7_200))
        rig.summaries.put(SummaryBook.row(CHUNK, 0))
        (1..3).forEach { rig.read(it, at = SummaryBook.ACCEPTED_AT.minusSeconds(3_600)) }

        rig.enqueuer.enqueueAllInPipeline() shouldBe 0
        withClue("ni el aviso que se acaba de confirmar ni la decisión de la fase dejan enviarlos") {
            rig.summaries.all.map { it.id } shouldContainExactly listOf("faro/CHUNK/0")
        }
        withClue("tampoco los ve enqueueTouchedSince, que es quien rellena: el libro no se tocó después") {
            rig.enqueuer.enqueueTouchedSince(SummaryBook.ACCEPTED_AT) shouldBe 0
        }
        withClue("leerlo otra vez sí lo trae entero, con su relleno") {
            rig.read(3, at = SummaryBook.ACCEPTED_AT.plusSeconds(60))
            rig.enqueuer.enqueueTouchedSince(SummaryBook.ACCEPTED_AT) shouldBe 3
        }
    }

    "enqueueTouchedSince encola el primer trozo de un libro nuevo leído después de confirmar, sin enqueueRead" {
        val rig = SummaryEnqueueRig()
        rig.book()
        rig.read(0, at = SummaryBook.ACCEPTED_AT.plusSeconds(60))
        rig.book(TestRecords.text("viejo"))
        rig.read(0, textId = "viejo", at = SummaryBook.ACCEPTED_AT.minusSeconds(60))

        rig.enqueuer.enqueueTouchedSince(SummaryBook.ACCEPTED_AT) shouldBe 1
        rig.summaries.all.map { it.id } shouldContainExactly listOf("faro/CHUNK/0")
        withClue("el leído antes de encender la función y no tocado después no se envía") {
            rig.summaries.ofText("viejo").shouldBeEmpty()
        }
        rig.scheduler.kicks shouldBe 0
    }

    "enqueueTouchedSince: leído justo en el instante cuenta, y el que se vuelve a leer después va con su relleno" {
        val rig = SummaryEnqueueRig()
        rig.book()
        rig.read(0, at = SummaryBook.ACCEPTED_AT.minusSeconds(3_600))
        rig.read(1, at = SummaryBook.ACCEPTED_AT)

        rig.enqueuer.enqueueTouchedSince(SummaryBook.ACCEPTED_AT) shouldBe 2
        rig.summaries.all.map { it.id } shouldContainExactly listOf("faro/CHUNK/0", "faro/CHUNK/1")
    }

    "encolar dos veces lo mismo es idempotente" {
        val rig = SummaryEnqueueRig()
        rig.book()
        rig.read(0)

        rig.enqueuer.enqueueRead(SummaryBook.ID) shouldBe 1
        rig.enqueuer.enqueueRead(SummaryBook.ID) shouldBe 0
        rig.enqueuer.enqueueTouchedSince(SummaryBook.ACCEPTED_AT) shouldBe 0
        rig.enqueuer.enqueueAllInPipeline() shouldBe 0
        rig.summaries.all.map { it.id } shouldContainExactly listOf("faro/CHUNK/0")
    }

    "un capítulo se encola desde aquí cuando sus trozos ya están cerrados, y no antes" {
        val rig = SummaryEnqueueRig()
        rig.book()
        (0..1).forEach { rig.read(it) }
        rig.summaries.put(SummaryBook.row(CHUNK, 0, DONE, lastAttemptAt = SummaryBook.READ_AT))
        val chapter = SummaryPlanner.idOf(SummaryBook.ID, CHAPTER, 0)

        rig.enqueuer.enqueueRead(SummaryBook.ID) shouldBe 1
        rig.summaries.row("faro/CHUNK/1")?.status shouldBe PENDING
        withClue("el capítulo espera a que el trozo 1 termine") { rig.summaries.row(chapter) shouldBe null }

        rig.summaries.markAttempt("faro/CHUNK/1", 3, failed = true, error = "UNUSABLE: x", at = SummaryBook.NOW)
        withClue("un trozo fallido no bloquea su capítulo") {
            rig.enqueuer.enqueueRead(SummaryBook.ID) shouldBe 1
            rig.summaries.row(chapter)?.status shouldBe PENDING
        }
    }
})

/** Los puertos de [EnqueueBookSummaries] en memoria, con el libro de [SummaryBook] a mano. */
private class SummaryEnqueueRig(
    preferences: UserPreferences = SummaryBook.ready,
) {
    val sessions = FakeSessionRepository()
    val texts = FakeTextRepository(sessions)
    val summaries = FakeSummaryRepository()
    val settings = FakeSettingsRepository(preferences)
    val gate = PresentationGate()
    val scheduler = RecordingSummaryScheduler()
    val enqueuer = EnqueueBookSummaries(
        texts = texts,
        sessions = sessions,
        summaries = summaries,
        settings = settings,
        gate = gate,
        scheduler = scheduler,
        clock = Clock.fixed(SummaryBook.NOW, ZoneOffset.UTC),
    )
    private var sessionCount = 0

    /** Un libro con los segmentos y el cuerpo de [SummaryBook], con el id de [text]. */
    fun book(text: TextRecord = SummaryBook.text) = SummaryBook.putInto(texts, text)

    /** Una lectura libre del trozo [chunk] de [textId], terminada o abandonada. */
    suspend fun read(
        chunk: Int,
        textId: String = SummaryBook.ID,
        at: Instant = SummaryBook.READ_AT,
        completed: Boolean = true,
    ) {
        sessionCount++
        sessions.create(TestRecords.session("s$sessionCount", textId, "$textId-k$chunk", at.toEpochMilli(), completed))
    }
}
