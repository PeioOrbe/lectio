package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.filter
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant

/**
 * Las sondas releídas en páginas (G596): una sonda respondida **después** de que su trozo se volviera a
 * leer en el lector cómodo, entre el fin de la lectura medida y la respuesta, no mide solo lo que quedó de
 * esa lectura. Aquí se prueba la regla: qué lectura es la medida, qué es «entre» y qué es «su trozo».
 */
class RetentionRereadsTest : StringSpec({

    "una relectura en páginas del mismo trozo entre la lectura y la respuesta la marca" {
        val steps = listOf(measured(), comfort("p1", atMillis = READ_END + HOUR))

        rereadInPages(probe(), steps, blocks = emptyList()) shouldBe true
    }

    "sin responder no hay respuesta que ensuciar" {
        val steps = listOf(measured(), comfort("p1", atMillis = READ_END + HOUR))

        rereadInPages(probe(completedAtMillis = null), steps, emptyList()) shouldBe false
    }

    "solo cuenta lo que empezó entre el fin de la lectura y la respuesta" {
        withClue("antes de terminar la lectura medida no es una relectura") {
            rereadInPages(probe(), listOf(measured(), comfort("p1", atMillis = READ_END - HOUR)), emptyList()) shouldBe
                false
        }
        withClue("justo al terminar tampoco: «después» es después") {
            rereadInPages(probe(), listOf(measured(), comfort("p1", atMillis = READ_END)), emptyList()) shouldBe
                false
        }
        withClue("después de responder ya no ensucia la respuesta") {
            rereadInPages(probe(), listOf(measured(), comfort("p1", atMillis = ANSWERED + 1)), emptyList()) shouldBe
                false
        }
        withClue("una relectura sin empezar no se leyó") {
            val unstarted = comfort("p1", atMillis = READ_END + HOUR).copy(startedAt = null)
            rereadInPages(probe(), listOf(measured(), unstarted), emptyList()) shouldBe false
        }
    }

    "el instante de la respuesta decide, se relea cuando se relea dentro del intervalo" {
        val inside = Arb.long(READ_END + 1 until ANSWERED)
        val outside = Arb.long(0L until 3 * ANSWERED).filter { it <= READ_END || it >= ANSWERED }
        checkAll(PropTestConfig(seed = SEED), inside, outside) { during, notDuring ->
            rereadInPages(probe(), listOf(measured(), comfort("p1", during)), emptyList()) shouldBe true
            rereadInPages(probe(), listOf(measured(), comfort("p1", notDuring)), emptyList()) shouldBe false
        }
    }

    "solo una relectura en páginas, y solo de su trozo" {
        withClue("otro trozo del mismo texto no es su trozo") {
            val elsewhere = comfort("p1", atMillis = READ_END + HOUR, segmentId = "s2")
            rereadInPages(probe(), listOf(measured(), elsewhere), emptyList()) shouldBe false
        }
        withClue("releer el trozo en otro modo no es esto: lo que no mide es el lector cómodo (G596)") {
            ReadingMode.entries.filter { it != ReadingMode.COMFORT }.forEach { mode ->
                val other = comfort("p1", atMillis = READ_END + HOUR).copy(mode = mode)
                withClue(mode) { rereadInPages(probe(), listOf(measured(), other), emptyList()) shouldBe false }
            }
        }
    }

    "la lectura medida de una sonda con fragmento es la del paso de ese fragmento" {
        // una sesión con plan: el paso 0 es el calentamiento y la lectura medida es el paso 2, sobre s9
        val plan = listOf(
            measured(sessionId = PLAN, stepIndex = 0, segmentId = null).copy(textId = null),
            measured(sessionId = PLAN, stepIndex = 2, segmentId = "s9"),
        )
        val sonda = probe(sessionId = PLAN, blockId = "frag")
        val fragment = fragment("frag", sessionId = PLAN, stepIndex = 2)

        rereadInPages(sonda, plan + comfort("p1", READ_END + HOUR, segmentId = "s9"), listOf(fragment)) shouldBe
            true
        withClue("y no la del paso 0, que no lee nada") {
            rereadInPages(sonda, plan + comfort("p1", READ_END + HOUR, segmentId = "s1"), listOf(fragment)) shouldBe
                false
        }
        withClue("si el fragmento no está, no se sabe qué se leyó y no se inventa") {
            rereadInPages(sonda, plan + comfort("p1", READ_END + HOUR, segmentId = "s9"), emptyList()) shouldBe
                false
        }
        withClue("un fragmento de otra sesión con el mismo id no es el suyo") {
            val ajeno = fragment("frag", sessionId = "otra", stepIndex = 2)
            rereadInPages(sonda, plan + comfort("p1", READ_END + HOUR, segmentId = "s9"), listOf(ajeno)) shouldBe
                false
        }
    }

    "una lectura del texto entero, sin trozo, se relee releyendo cualquier trozo de su texto" {
        val whole = measured(segmentId = null)
        rereadInPages(probe(), listOf(whole, comfort("p1", READ_END + HOUR, segmentId = "s7")), emptyList()) shouldBe
            true
        withClue("y no releyendo otro texto") {
            val other = comfort("p1", READ_END + HOUR, segmentId = "s7").copy(textId = "t2")
            rereadInPages(probe(), listOf(whole, other), emptyList()) shouldBe false
        }
    }

    "la tarjeta pide los fragmentos solo de las sondas que lo pueden necesitar" {
        val sessions = FakeSessionRepository()
        val asked = mutableListOf<String>()
        val counting = object : SessionRepository by sessions {
            override suspend fun blocksOf(sessionId: String): List<BlockRecord> {
                asked += sessionId
                return sessions.blocksOf(sessionId)
            }
        }
        val withBlock = probe(id = "con-fragmento", sessionId = PLAN, blockId = "frag")
        val withoutBlock = probe(id = "sin-fragmento")

        withClue("sin ninguna lectura en páginas no se pide nada") {
            rereadInPagesAmong(listOf(withBlock, withoutBlock), listOf(measured()), counting).shouldBeEmpty()
            asked.shouldBeEmpty()
        }
        withClue("con una relectura que no cae en su intervalo, tampoco") {
            rereadInPagesAmong(listOf(withBlock), listOf(comfort("p1", ANSWERED + HOUR)), counting).shouldBeEmpty()
            asked.shouldBeEmpty()
        }
        val steps = listOf(measured(), comfort("p1", READ_END + HOUR))
        rereadInPagesAmong(listOf(withBlock, withoutBlock), steps, counting) shouldBe setOf("sin-fragmento")
        withClue("la que nombra fragmento los pide, una vez por sesión; la que no, no") {
            asked shouldContainExactly listOf(PLAN)
        }
    }

    // El caso normal en producción: una sonda de una sesión con plan, o del cuestionario libre, nombra su
    // fragmento (`ProbeOrigin.blockId`), y su lectura medida solo se encuentra con los fragmentos que la
    // tarjeta pide a las sesiones.
    "la tarjeta encuentra la relectura de una sonda que nombra su fragmento, con los fragmentos de su sesión" {
        val sessions = FakeSessionRepository()
        sessions.blocks += fragment("frag", sessionId = PLAN, stepIndex = 2)
        // el paso 0 es el calentamiento, que no lee nada; la lectura medida es el paso 2, sobre s9
        val plan = listOf(
            measured(sessionId = PLAN, stepIndex = 0, segmentId = null).copy(textId = null),
            measured(sessionId = PLAN, stepIndex = 2, segmentId = "s9"),
        )
        val sonda = probe(id = "con-fragmento", sessionId = PLAN, blockId = "frag")

        rereadInPagesAmong(listOf(sonda), plan + comfort("p1", READ_END + HOUR, segmentId = "s9"), sessions) shouldBe
            setOf("con-fragmento")
        withClue("control: releer otro trozo del texto no la marca") {
            rereadInPagesAmong(listOf(sonda), plan + comfort("p1", READ_END + HOUR, segmentId = "s1"), sessions)
                .shouldBeEmpty()
        }
    }

    // G596 se aplica a las sondas y no a la ventana de diez minutos (`LoadRetentionCard.unscheduledWindow`):
    // esa ventana se puede releer, pero con los planes de hoy no llega al suelo de G51 y no da ningún punto
    // que la relectura pudiera ensuciar. Si un plan le diera el suelo, este caso se pone en rojo para que la
    // regla llegue también a ella y a `answers.csv`.
    "la ventana de diez minutos no da puntos con los planes de hoy, y por eso no mira relecturas en páginas" {
        val h = TrainingHarness()
        h.own("x", chunks = 8)
        val tenMinutes = listOf(SessionPlanKind.FULL, SessionPlanKind.SHORT)
            .flatMap { kind -> h.ready(kind).steps }
            .filter { it.delayBucket == DelayBucket.MIN_10 }
        withClue("la completa la pide: si dejara de hacerlo, este caso no vigilaría nada") {
            tenMinutes.isEmpty() shouldBe false
        }
        tenMinutes.forEach { step ->
            val mostItems = maxOf(StepQuestionSplit.DEFAULT_KEPT, step.questionCount ?: 0)
            withClue("el paso ${step.index} pide $mostItems ítems; con el suelo, G596 tiene que mirar esta ventana") {
                StepQuestionSplit.measuresAlone(mostItems) shouldBe false
            }
        }
    }
}) {
    private companion object {
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
        const val SEED = 20_261_016L

        /** El fin de la lectura medida; la cita de 24 h, un día después; la respuesta, dos horas tarde. */
        const val READ_END = 10 * DAY
        const val ANSWERED = READ_END + DAY + 2 * HOUR

        const val PLAN = "plan"

        fun probe(
            id: String = "sonda",
            sessionId: String = "leida",
            blockId: String? = null,
            completedAtMillis: Long? = ANSWERED,
        ) = RetentionProbeRecord(
            id = id,
            originSessionId = sessionId,
            originBlockId = blockId,
            scheduledFor = Instant.ofEpochMilli(READ_END + DAY),
            completedAt = completedAtMillis?.let { Instant.ofEpochMilli(it) },
            delayBucket = DelayBucket.HOURS_24,
            score = 0.6,
            questionSetId = "set",
            notifiedAt = null,
        )

        /** La lectura medida: el paso [stepIndex] de [sessionId], sobre [segmentId] de «t1», terminada en READ_END. */
        fun measured(
            sessionId: String = "leida",
            stepIndex: Int = SessionStepRecord.MIRROR_STEP,
            segmentId: String? = "s1",
        ): SessionStepRecord = SessionStepRecord.mirrorOf(
            TestRecords.session(sessionId, "t1", segmentId, READ_END - HOUR, completed = true)
                .copy(endedAt = Instant.ofEpochMilli(READ_END), planKind = SessionPlanKind.READING),
        ).copy(stepIndex = stepIndex)

        /** Un paso del lector cómodo sobre [segmentId] de «t1» que empezó en [atMillis], todavía abierto. */
        fun comfort(
            sessionId: String,
            atMillis: Long,
            segmentId: String = "s1",
        ): SessionStepRecord = SessionStepRecord.mirrorOf(
            TestRecords.session(sessionId, "t1", segmentId, atMillis, completed = false, open = true)
                .copy(mode = ReadingMode.COMFORT),
        ).also { check(it.status == StepStatus.PENDING) }

        fun fragment(
            id: String,
            sessionId: String,
            stepIndex: Int,
        ) = BlockRecord(
            id = id, sessionId = sessionId, orderIndex = 0, kind = BlockKind.RSVP, mode = ReadingMode.RSVP,
            startedAt = Instant.ofEpochMilli(READ_END - HOUR), endedAt = Instant.ofEpochMilli(READ_END),
            nominalWpm = 300, achievedWpm = 290.0, wordsPresented = 10, charsPresented = 50,
            syllablesPresented = 20, itemsPresented = 10, activeMillis = 60_000, nominalMillis = 60_000,
            backtrackCount = 0, timingErrorMeanNanos = 0, timingJitterP95Nanos = 0, timingValid = true,
            timingErrorSignedNanos = 0, timingEventCount = 9, comprehension = null, comprehensionCorrected = null,
            accuracy = null, startWordIndex = 0, endWordIndex = 9, stepIndex = stepIndex,
        )
    }
}
