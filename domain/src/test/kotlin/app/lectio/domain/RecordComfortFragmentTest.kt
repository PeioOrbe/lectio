package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionRecord
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant

/**
 * El fragmento del lector cómodo (G584): lo que dice cada columna —lo leído en páginas, sin velocidad pedida ni
 * timing—, lo que suma a su sesión, y que una sesión que ya no está abierta **no se escribe**, porque la fila sale de
 * la que se lee y una copia vieja la reabriría.
 */
class RecordComfortFragmentTest : StringSpec({

    val start = Instant.parse("2026-10-17T09:00:00Z")

    /** Una sesión cómoda abierta del trozo «k0», recién empezada en [start], como la abre `ComfortSitting`. */
    fun comfortSession(id: String = "c1"): SessionRecord =
        TestRecords.session(id, "t1", "k0", start.toEpochMilli(), completed = false, open = true).copy(
            mode = ReadingMode.COMFORT,
            nominalWpm = 0,
        )

    class Fixture {
        val sessions = FakeSessionRepository()
        val clock = SteppingClock(start)
        val record = RecordComfortFragment(sessions, CountingIds("b"), clock)
    }

    "el fragmento dice lo leído en páginas: modo cómodo, sin velocidad pedida, sin timing y con su tramo" {
        val f = Fixture()
        f.sessions.create(comfortSession())
        f.clock.advance(Duration.ofSeconds(30))

        val fragment = ComfortFragment(3, 12, WordCounts(words = 10, chars = 52, syllables = 21), 4_000_000_000L)
        f.record("c1", fragment).shouldNotBeNull()

        val block = f.sessions.blocks.single()
        block.sessionId shouldBe "c1"
        block.mode shouldBe ReadingMode.COMFORT
        block.kind shouldBe BlockKind.REAL_TEXT
        block.stepIndex shouldBe 0
        block.orderIndex shouldBe 0
        block.startWordIndex shouldBe 3
        block.endWordIndex shouldBe 12
        block.wordsPresented shouldBe 10
        block.charsPresented shouldBe 52
        block.syllablesPresented shouldBe 21
        block.activeMillis shouldBe 4_000L
        block.endedAt shouldBe start.plusSeconds(30)
        withClue("el fragmento empezó lo que lleva de tiempo activo antes de su cierre") {
            block.startedAt shouldBe start.plusSeconds(26)
        }
        withClue("palabras entre tiempo: diez en cuatro segundos son 150 por minuto, un hecho que no se enseña") {
            block.achievedWpm shouldBe 150.0
        }
        withClue("nadie pidió un ritmo ni hubo presentación que pudiera salir mal") {
            block.nominalWpm shouldBe 0
            block.nominalMillis shouldBe 0L
            block.itemsPresented shouldBe 0
            block.timingValid shouldBe true
            block.timingEventCount shouldBe 0
            block.timingErrorMeanNanos shouldBe 0L
            block.timingJitterP95Nanos shouldBe 0L
            block.framePeriodNanos.shouldBeNull()
            block.comprehension.shouldBeNull()
        }
        withClue("un segmento, el 0, con lo mismo que el fragmento; ni muestras ni eventos") {
            f.sessions.segments shouldContainExactly listOf(
                BlockSegmentRecord(
                    blockId = block.id,
                    segmentIndex = 0,
                    nominalWpm = 0,
                    startItem = 0,
                    wordsPresented = 10,
                    activeMillis = 4_000L,
                    nominalMillis = 0L,
                    timingErrorMeanNanos = 0L,
                    timingJitterP95Nanos = 0L,
                ),
            )
            f.sessions.samples.shouldBeEmpty()
            f.sessions.events.shouldBeEmpty()
        }
    }

    "un fragmento no empieza antes que su sesión: la primera página se leyó antes de abrirla (G580)" {
        val f = Fixture()
        f.sessions.create(comfortSession())
        f.clock.advance(Duration.ofSeconds(1))

        f.record("c1", ComfortFragment(0, 40, WordCounts(41, 200, 80), 9_000_000_000L))

        f.sessions.blocks.single().startedAt shouldBe start
    }

    "la sesión suma palabras, letras, sílabas y tiempo, y su ritmo sale de las sumas; sigue abierta" {
        val f = Fixture()
        f.sessions.create(comfortSession())

        f.clock.advance(Duration.ofSeconds(10))
        f.record("c1", ComfortFragment(0, 9, WordCounts(10, 50, 20), 4_000_000_000L))
        f.clock.advance(Duration.ofSeconds(10))
        val updated = f.record("c1", ComfortFragment(10, 14, WordCounts(5, 21, 9), 2_000_000_000L)).shouldNotBeNull()

        updated shouldBe f.sessions.get("c1")
        updated.wordsPresented shouldBe 15
        updated.charsPresented shouldBe 71
        updated.syllablesPresented shouldBe 29
        updated.activeMillis shouldBe 6_000L
        withClue("quince palabras en seis segundos: 150 por minuto") { updated.achievedWpm shouldBe 150.0 }
        updated.nominalWpm shouldBe 0
        updated.isOpen shouldBe true
        withClue("cada fragmento sigue al anterior") {
            f.sessions.blocks.map { it.orderIndex } shouldContainExactly listOf(0, 1)
        }
    }

    "el orden sigue al mayor que haya, aunque haya huecos" {
        val f = Fixture()
        f.sessions.create(comfortSession())
        f.record("c1", ComfortFragment(0, 0, WordCounts(1, 3, 1), 1_000_000L))
        f.sessions.blocks[0] = f.sessions.blocks[0].copy(orderIndex = 4)

        f.record("c1", ComfortFragment(1, 1, WordCounts(1, 3, 1), 1_000_000L))

        f.sessions.blocks.map { it.orderIndex } shouldContainExactly listOf(4, 5)
    }

    "el marcador lo ve: la última palabra leída del trozo es la última del fragmento" {
        val f = Fixture()
        f.sessions.create(comfortSession())

        f.record("c1", ComfortFragment(3, 12, WordCounts(10, 52, 21), 4_000_000_000L))

        f.sessions.lastWordReadIn("k0") shouldBe 12
    }

    "una sesión que ya no está abierta no se escribe: null, y ni fragmento ni fila nueva" {
        val f = Fixture()
        val closed = comfortSession().copy(endedAt = start.plusSeconds(5))
        f.sessions.create(closed)

        f.record("c1", ComfortFragment(0, 9, WordCounts(10, 50, 20), 4_000_000_000L)).shouldBeNull()
        f.record("no-existe", ComfortFragment(0, 9, WordCounts(10, 50, 20), 4_000_000_000L)).shouldBeNull()

        f.sessions.blocks.shouldBeEmpty()
        f.sessions.get("c1") shouldBe closed
    }

    "un fragmento en páginas no va a una sesión de otro modo" {
        val f = Fixture()
        f.sessions.create(comfortSession().copy(mode = ReadingMode.RSVP))

        shouldThrow<IllegalArgumentException> {
            f.record("c1", ComfortFragment(0, 9, WordCounts(10, 50, 20), 4_000_000_000L))
        }
        f.sessions.blocks.shouldBeEmpty()
    }

    "un fragmento tiene al menos una palabra y su tiempo no es negativo" {
        shouldThrow<IllegalArgumentException> { ComfortFragment(5, 4, WordCounts(0, 0, 0), 0L) }
        shouldThrow<IllegalArgumentException> { ComfortFragment(-1, 4, WordCounts(6, 20, 9), 0L) }
        shouldThrow<IllegalArgumentException> { ComfortFragment(0, 4, WordCounts(5, 20, 9), -1L) }
    }
})
