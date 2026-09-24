package app.lectio.trainer.navigation

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.UserPreferences
import app.lectio.domain.StepDestination
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * De cada paso pendiente a la pantalla que lo hace (docs/fase-6-diseno.md §4): todas las rutas llevan la
 * sesión y el paso, y cada lectura va a la pantalla de su modo.
 */
class StepRoutesTest : StringSpec({
    "el calentamiento, con sus minutos del plan: dos en la completa, uno en la corta" {
        route(step(0, BlockKind.WARMUP, ReadingMode.PERIPHERAL_DRILL, minutes = 2.0)) shouldBe
            Warmup(sessionId = SESSION, stepIndex = 0, minutes = 2)
        route(step(0, BlockKind.WARMUP, ReadingMode.PERIPHERAL_DRILL, minutes = 1.0)) shouldBe
            Warmup(sessionId = SESSION, stepIndex = 0, minutes = 1)
    }

    "un calentamiento sin minutos, de un paso migrado, hace el de un minuto: la pantalla no admite cero" {
        warmup(minutes = 0.0) shouldBe Warmup(sessionId = SESSION, stepIndex = 0, minutes = 1)
        warmup(minutes = 20 / 60.0) shouldBe Warmup(sessionId = SESSION, stepIndex = 0, minutes = 1)
        warmup(minutes = 2.5) shouldBe Warmup(sessionId = SESSION, stepIndex = 0, minutes = 3)
    }

    "un ejercicio, por su tipo" {
        val field = step(
            2,
            BlockKind.VISUAL_FIELD,
            ReadingMode.PERIPHERAL_DRILL,
        ).copy(drillType = DrillType.VISUAL_FIELD)
        route(field) shouldBe DrillRun(drillType = "VISUAL_FIELD", sessionId = SESSION, stepIndex = 2)
        val counting = step(1, BlockKind.DRILL, ReadingMode.PERIPHERAL_DRILL).copy(drillType = DrillType.COUNTING)
        route(counting) shouldBe DrillRun(drillType = "COUNTING", sessionId = SESSION, stepIndex = 1)
    }

    "unas preguntas, inmediatas o de retención, van al cuestionario sobre ese paso" {
        val immediate = step(4, BlockKind.TEST, ReadingMode.COMPREHENSION_TEST)
            .copy(aboutStepIndex = 3, delayBucket = DelayBucket.IMMEDIATE, questionCount = 3)
        route(immediate) shouldBe Comprehension(sessionId = SESSION, stepIndex = 4)
        val retention = immediate.copy(stepIndex = 10, delayBucket = DelayBucket.MIN_10)
        route(retention) shouldBe Comprehension(sessionId = SESSION, stepIndex = 10)
    }

    "las lecturas palabra a palabra y por grupos van al lector, y el modo 5 como guiado" {
        route(reading(3, BlockKind.RSVP, ReadingMode.RSVP)) shouldBe
            Reader(textId = "t1", segmentId = "k3", sessionId = SESSION, stepIndex = 3)
        route(reading(5, BlockKind.RSVP_ORP, ReadingMode.RSVP_ORP)) shouldBe
            Reader(textId = "t1", segmentId = "k5", sessionId = SESSION, stepIndex = 5)
        route(reading(7, BlockKind.CHUNKED, ReadingMode.CHUNKED)) shouldBe
            Reader(textId = "t1", segmentId = "k7", sessionId = SESSION, stepIndex = 7)
        route(reading(1, BlockKind.FIXATION, ReadingMode.GUIDED_FIXATIONS)) shouldBe
            Reader(textId = "t1", segmentId = "k1", sessionId = SESSION, guided = true, stepIndex = 1)
        route(reading(8, BlockKind.REAL_TEXT, ReadingMode.GUIDED_FIXATIONS)) shouldBe
            Reader(textId = "t1", segmentId = "k8", sessionId = SESSION, guided = true, stepIndex = 8)
    }

    "el modo 1 va a la lectura convencional, con marcapasos si lo lleva y en dos columnas si es de columnas" {
        route(reading(0, BlockKind.REAL_TEXT, ReadingMode.CONVENTIONAL)) shouldBe
            Conventional(textId = "t1", segmentId = "k0", sessionId = SESSION, stepIndex = 0)
        route(reading(2, BlockKind.REAL_TEXT, ReadingMode.CONVENTIONAL_PACED)) shouldBe
            Conventional(textId = "t1", segmentId = "k2", paced = true, sessionId = SESSION, stepIndex = 2)
        route(reading(4, BlockKind.COLUMNS, ReadingMode.CONVENTIONAL)) shouldBe
            Conventional(textId = "t1", segmentId = "k4", sessionId = SESSION, stepIndex = 4, columns = 2)
    }
})

private const val SESSION = "s1"
private val CONFIG = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null)

private fun step(
    index: Int,
    kind: BlockKind,
    mode: ReadingMode,
    minutes: Double = 3.0,
) = SessionStepRecord(
    sessionId = SESSION,
    stepIndex = index,
    kind = kind,
    mode = mode,
    plannedMillis = (minutes * 60_000).toLong(),
    config = CONFIG,
)

private fun reading(
    index: Int,
    kind: BlockKind,
    mode: ReadingMode,
) = step(index, kind, mode).copy(textId = "t1", segmentId = "k$index", targetWpm = 300)

private fun warmup(minutes: Double) = route(step(0, BlockKind.WARMUP, ReadingMode.PERIPHERAL_DRILL, minutes))

private fun route(step: SessionStepRecord): Any = StepRoutes.of(StepDestination.of(step, total = 11))
