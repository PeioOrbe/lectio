package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.finishedChunk
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Tokenizer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import java.time.Instant

/** Las palabras del trozo de prueba, y la última. */
private const val WORDS = 200
private const val LAST = WORDS - 1

/**
 * Las continuaciones (fase 9, D9 y D10 del área 1): una sesión que empieza en la palabra N > 0 de su
 * trozo, siguiendo otra lectura. Al retomarla dentro de los 30 minutos hereda como vistas las palabras
 * de antes sin contarlas, para poder terminar el trozo; y al terminarlo se cierra con `continuedToEnd`,
 * que deja el trozo leído y nunca la hace completa.
 */
class ContinuationProgressTest : StringSpec({
    // 200 palabras en 20 frases: el trozo de una continuación que empieza en la 120
    val text = (1..WORDS).joinToString(" ") { if (it % 10 == 0) "final." else "palabra" }
    val snapshot = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null)
    val tokens = Tokenizer(SpanishProfile()).tokenize(text)
    val items = RsvpItems.layout(tokens, snapshot.timingMode(), snapshot.naturalParams())

    fun progress() = SessionProgress(tokens, items, text)

    /** Un fragmento de la sesión «s1» que vio las palabras [from]..[to]; -1 y -1 es uno que no vio ninguna. */
    fun fragment(
        orderIndex: Int,
        from: Int,
        to: Int,
    ) = BlockRecord(
        id = "b$orderIndex", sessionId = "s1", orderIndex = orderIndex, kind = BlockKind.RSVP, mode = ReadingMode.RSVP,
        startedAt = Instant.ofEpochMilli(1_000L * orderIndex),
        endedAt = Instant.ofEpochMilli(1_000L * orderIndex + 500),
        nominalWpm = 300, achievedWpm = 290.0, wordsPresented = if (from < 0) 0 else to - from + 1,
        charsPresented = 0, syllablesPresented = 0, itemsPresented = 0, activeMillis = 500, nominalMillis = 500,
        backtrackCount = 0, timingErrorMeanNanos = 0, timingJitterP95Nanos = 0, timingValid = true,
        timingErrorSignedNanos = 0, timingEventCount = 0, comprehension = null, comprehensionCorrected = null,
        accuracy = null, startWordIndex = from, endWordIndex = to,
    )

    /** La sesión abierta, con las palabras que sus fragmentos contaron: las heredadas no están. */
    fun session(fragments: List<BlockRecord>): SessionRecord =
        TestRecords.session("s1", "t1", "k1", startedAtMillis = 0, completed = false, open = true)
            .copy(wordsPresented = fragments.sumOf { it.wordsPresented })

    // --- retomar una continuación: el prefijo heredado ---

    "una continuación desde la palabra 120 que llega a la última, retomada, lo tiene todo visto" {
        val blocks = listOf(fragment(0, 120, LAST))
        val restored = progress()
        restored.restore(session(blocks), blocks) shouldBe LAST
        restored.firstUnseenWord shouldBe -1
        // lo heredado no se cuenta: las palabras de la sesión son las 80 que vio ella
        restored.wordsPresented shouldBe WORDS - 120
    }

    "retomada a medias, sigue por la palabra siguiente y lo anterior a 120 ya no falta" {
        val blocks = listOf(fragment(0, 120, 150))
        val restored = progress()
        restored.restore(session(blocks), blocks) shouldBe 151
        restored.firstUnseenWord shouldBe 151
        restored.lastSeenWord shouldBe 150
    }

    "una sesión normal, que empezó en 0, queda igual que antes: sin prefijo ni huecos rellenos" {
        val half = listOf(fragment(0, 0, 99))
        progress().let {
            it.restore(session(half), half) shouldBe 100
            it.firstUnseenWord shouldBe 100
        }
        // un salto hacia delante deja su hueco: solo se hereda lo que hay antes del primer fragmento
        val skipped = listOf(fragment(0, 0, 50), fragment(1, 120, LAST))
        progress().let {
            it.restore(session(skipped), skipped) shouldBe LAST
            it.firstUnseenWord shouldBe 51
        }
    }

    "los fragmentos que no vieron ninguna palabra no dicen dónde empezó la sesión" {
        // el primero se cortó antes de la primera palabra: la continuación la dice el segundo
        val continued = listOf(fragment(0, -1, -1), fragment(1, 120, LAST))
        progress().let {
            it.restore(session(continued), continued) shouldBe LAST
            it.firstUnseenWord shouldBe -1
        }
        val normal = listOf(fragment(0, -1, -1), fragment(1, 0, 99))
        progress().let {
            it.restore(session(normal), normal) shouldBe 100
            it.firstUnseenWord shouldBe 100
        }
        // ninguno vio nada: se sigue por la primera, sin heredar
        val none = listOf(fragment(0, -1, -1))
        progress().let {
            it.restore(session(none), none) shouldBe 0
            it.firstUnseenWord shouldBe 0
        }
    }

    "dónde empezó lo dice el primer fragmento por su orden, no el primero de la lista" {
        continuationStartOf(listOf(fragment(1, 30, 60), fragment(0, 120, 150))) shouldBe 120
        continuationStartOf(listOf(fragment(1, 120, 150), fragment(0, 0, 60))).shouldBeNull()
        continuationStartOf(listOf(fragment(0, -1, -1), fragment(1, 7, 9))) shouldBe 7
        continuationStartOf(listOf(fragment(0, -1, -1))).shouldBeNull()
        continuationStartOf(emptyList()).shouldBeNull()
    }

    "para toda continuación, retomarla deja vistas justo las palabras de 0 a la última que vio" {
        checkAll(PropTestConfig(iterations = 300), Arb.int(1..LAST), Arb.int(0..LAST)) { start, length ->
            val end = (start + length).coerceAtMost(LAST)
            val blocks = listOf(fragment(0, start, end))
            val restored = progress()
            restored.restore(session(blocks), blocks)
            restored.firstUnseenWord shouldBe if (end == LAST) -1 else end + 1
            restored.lastSeenWord shouldBe end
            restored.wordsPresented shouldBe end - start + 1
        }
    }

    // --- cerrar una continuación ---

    "cerrar una continuación que llegó al final deja el trozo leído, sin completarla y fuera del análisis" {
        val sessions = FakeSessionRepository()
        val open = TestRecords.session("s1", "t1", "k1", startedAtMillis = 0, completed = false, open = true)
        sessions.create(open)
        val closed = SessionLifecycle(sessions, fixedClock(60_000), CountingIds("s"), installedVersionCode = 1)
            .finish(open, completed = false, continuedToEnd = true)

        closed.continuedToEnd.shouldBeTrue()
        closed.completed.shouldBeFalse()
        closed.excludedFromAnalysis.shouldBeTrue()
        closed.finishedChunk.shouldBeTrue()
        closed.endedAt shouldBe Instant.ofEpochMilli(60_000)
        sessions.get("s1").shouldNotBeNull().continuedToEnd.shouldBeTrue()
        // y su paso 0, que es su espejo y lo que leen las consultas del progreso
        sessions.stepsOf("s1").single { it.stepIndex == SessionStepRecord.MIRROR_STEP }.continuedToEnd.shouldBeTrue()
    }

    "una continuación no puede ser completa: las dos a la vez se rechazan" {
        val sessions = FakeSessionRepository()
        val open = TestRecords.session("s1", "t1", "k1", startedAtMillis = 0, completed = false, open = true)
        sessions.create(open)
        val lifecycle = SessionLifecycle(sessions, fixedClock(60_000), CountingIds("s"), installedVersionCode = 1)
        shouldThrow<IllegalArgumentException> { lifecycle.finish(open, completed = true, continuedToEnd = true) }
        // y no se cerró nada
        sessions.get("s1").shouldNotBeNull().isOpen.shouldBeTrue()
    }

    "sin continuedToEnd, cerrar sigue igual que antes" {
        val sessions = FakeSessionRepository()
        val a = TestRecords.session("s1", "t1", "k1", startedAtMillis = 0, completed = false, open = true)
        val b = TestRecords.session("s2", "t1", "k2", startedAtMillis = 0, completed = false, open = true)
        sessions.create(a)
        sessions.create(b)
        val lifecycle = SessionLifecycle(sessions, fixedClock(60_000), CountingIds("s"), installedVersionCode = 1)

        with(lifecycle.finish(a, true)) {
            completed.shouldBeTrue()
            continuedToEnd.shouldBeFalse()
            excludedFromAnalysis.shouldBeFalse()
        }
        with(lifecycle.finish(b, false)) {
            completed.shouldBeFalse()
            continuedToEnd.shouldBeFalse()
            finishedChunk.shouldBeFalse()
            excludedFromAnalysis.shouldBeTrue()
        }
    }

    "un paso de una sesión con plan no continúa otra lectura: continuedToEnd se rechaza en vez de perderse" {
        val planned = TestRecords.session("s1", "t1", null, startedAtMillis = 0, completed = false, open = true)
            .copy(textId = null, planKind = SessionPlanKind.FULL, mode = ReadingMode.ADAPTIVE)
        val lifecycle =
            SessionLifecycle(FakeSessionRepository(), fixedClock(60_000), CountingIds("s"), installedVersionCode = 1)
        shouldThrow<IllegalArgumentException> { lifecycle.finish(planned, completed = false, continuedToEnd = true) }
    }
})
