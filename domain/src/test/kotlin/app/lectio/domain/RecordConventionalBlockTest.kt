package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.InteractionType
import app.lectio.core.model.ReadingMode
import app.lectio.engine.scheduling.TimingReport
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest

/**
 * El bloque del modo 1 (docs/07 §2.4), que la fase 4 empieza a guardar para que las marcas de
 * relectura de docs/10 §58c tengan de qué colgar. Lo que se comprueba es lo que dice cada columna: las
 * palabras y el tiempo son de quien lee, el timing sin marcapasos no se inventa, y con él es el suyo.
 */
class RecordConventionalBlockTest : StringSpec({
    val clock = Clock.fixed(Instant.ofEpochMilli(90_000), ZoneOffset.UTC)

    fun reading(pacer: PacerOutcome?) = ConventionalReading(
        startedAt = Instant.ofEpochMilli(30_000),
        // 120 palabras en 30 s: 240 WPM
        elapsedNanos = 30_000_000_000L,
        words = 120,
        chars = 600,
        syllables = 240,
        marks = listOf(
            RereadMark(5_000_000_000L, firstWordOfPage = 0),
            RereadMark(20_000_000_000L, firstWordOfPage = 62),
        ),
        pacer = pacer,
    )

    "sin marcapasos: las palabras y el tiempo de quien lee, y ningún timing que no hubo" {
        runTest {
            val sessions = FakeSessionRepository()
            val session = TestRecords.session("s1", "t1", null, 30_000, completed = false, open = true)
                .copy(mode = ReadingMode.CONVENTIONAL)
            sessions.create(session)
            val updated = RecordConventionalBlock(sessions, CountingIds("b"), clock)(
                session,
                reading(pacer = null),
                ReadingMode.CONVENTIONAL,
            )

            val block = sessions.blocks.single()
            block.kind shouldBe BlockKind.REAL_TEXT
            block.mode shouldBe ReadingMode.CONVENTIONAL
            block.wordsPresented shouldBe 120
            block.achievedWpm shouldBe 240.0
            block.activeMillis shouldBe 30_000L
            // lo que no se midió no se hace pasar por medido: sin velocidad pedida ni eventos
            block.nominalWpm shouldBe 0
            block.timingEventCount shouldBe 0
            block.timingValid.shouldBeTrue()
            // las marcas son eventos propios y no suman a los retrocesos
            block.backtrackCount shouldBe 0
            sessions.events.map { it.type } shouldContainExactly
                listOf(InteractionType.REREAD_MARK, InteractionType.REREAD_MARK)
            sessions.events.map { it.wordIndex } shouldContainExactly listOf(0, 62)
            updated.wordsPresented shouldBe 120
            updated.achievedWpm shouldBe 240.0
            // y la sesión dice lo mismo que su bloque: sin velocidad pedida, no el tope de los ajustes
            updated.nominalWpm shouldBe 0
            updated.timingValid.shouldBeTrue()
        }
    }

    "con marcapasos: su velocidad pedida y su timing, pero el WPM sigue siendo el de quien lee" {
        runTest {
            val sessions = FakeSessionRepository()
            val session = TestRecords.session("s1", "t1", null, 30_000, completed = false, open = true)
                .copy(mode = ReadingMode.CONVENTIONAL_PACED)
            sessions.create(session)
            val timing = TimingReport(
                eventCount = 17,
                meanAbsErrorNanos = 2_000_000,
                meanSignedErrorNanos = 500_000,
                p95AbsErrorNanos = 4_000_000,
                maxAbsErrorNanos = 6_000_000,
                frameNanos = 16_666_667,
            )
            val updated = RecordConventionalBlock(sessions, CountingIds("b"), clock)(
                session,
                reading(PacerOutcome(wpm = 300, itemsShown = 18, nominalNanosShown = 24_000_000_000L, timing = timing)),
                ReadingMode.CONVENTIONAL_PACED,
            )

            val block = sessions.blocks.single()
            block.mode shouldBe ReadingMode.CONVENTIONAL_PACED
            block.nominalWpm shouldBe 300
            block.achievedWpm shouldBe 240.0
            block.timingEventCount shouldBe 17
            block.timingJitterP95Nanos shouldBe 4_000_000L
            block.itemsPresented shouldBe 18
            block.nominalMillis shouldBe 24_000L
            updated.nominalWpm shouldBe 300
            updated.nominalMillis shouldBe 24_000L
            updated.timingJitterP95Nanos shouldBe 4_000_000L
        }
    }

    "un marcapasos que fue a saltos deja la sesión con el timing no válido, como su bloque" {
        // Con la sesión a su valor de creación, SessionLifecycle.finish la daba por válida y entraba en
        // el análisis como si el marcapasos hubiera ido a su ritmo (revisión de E).
        runTest {
            val sessions = FakeSessionRepository()
            val session = TestRecords.session("s1", "t1", null, 30_000, completed = false, open = true)
                .copy(mode = ReadingMode.CONVENTIONAL_PACED)
            sessions.create(session)
            // p95 de 40 ms con fotogramas de 16,7 ms: más de 1,5 fotogramas
            val late = TimingReport(
                eventCount = 30,
                meanAbsErrorNanos = 20_000_000,
                meanSignedErrorNanos = 20_000_000,
                p95AbsErrorNanos = 40_000_000,
                maxAbsErrorNanos = 60_000_000,
                frameNanos = 16_666_667,
            )
            val updated = RecordConventionalBlock(sessions, CountingIds("b"), clock)(
                session,
                reading(PacerOutcome(wpm = 300, itemsShown = 30, nominalNanosShown = 24_000_000_000L, timing = late)),
                ReadingMode.CONVENTIONAL_PACED,
            )

            sessions.blocks.single().timingValid.shouldBeFalse()
            updated.timingValid.shouldBeFalse()
            updated.timingJitterP95Nanos shouldBe 40_000_000L
        }
    }
})
