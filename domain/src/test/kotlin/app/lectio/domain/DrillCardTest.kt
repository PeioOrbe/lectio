package app.lectio.domain

import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillType
import app.lectio.engine.drills.staircase.Censoring
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest

/**
 * La tarjeta «Ejercicios» del panel (docs/07 §8.2) y **lo que deja fuera**.
 *
 * Era la única tarjeta del panel sin su recuento de excluidas: con doce pasadas hechas con el ahorro de
 * batería activo —el periodo de fotograma no es el declarado y ninguna cuenta— decía «12 pasadas», no
 * enseñaba ni un umbral y no decía por qué, que es el silencio que docs/07 §8.3 prohíbe.
 */
class DrillCardTest : StringSpec({

    "la tarjeta dice cuántas pasadas deja fuera y por qué, y los recuentos cuadran" {
        runTest {
            val base = measured()
            // en orden cronológico: la del nivel anterior, una con el timing no válido, una sin umbral y la
            // última que cuenta, que es la que fija el nivel de la serie
            val history = listOf(
                base.copy(id = "nivel-1", level = 1),
                base.copy(id = "timing", level = 2, timingValid = false),
                base.copy(id = "sin-umbral", level = 2, thresholdEstimate = null),
                base.copy(id = "dibujada", level = 2),
            )

            val card = drillCardOf(DrillType.NUMBER_FLASH, history, readings = emptyList())
            card.level shouldBe 2
            card.passes shouldBe 4
            card.thresholds.size shouldBe 1
            card.leftOut.otherLevel shouldBe 1
            card.leftOut.timingNotValid shouldBe 1
            card.leftOut.withoutThreshold shouldBe 1
            card.leftOut.total shouldBe 3
            // el invariante que hace que los números se puedan restar: cada pasada, en una casilla
            card.passes shouldBe card.thresholds.size + card.leftOut.total
        }
    }

    "doce pasadas que no midieron lo pedido no se enseñan como doce pasadas sin explicación" {
        runTest {
            val base = measured()
            val history = (1..12).map { base.copy(id = "p$it", timingValid = false) }

            val card = drillCardOf(DrillType.NUMBER_FLASH, history, readings = emptyList())
            card.passes shouldBe 12
            card.thresholds.shouldBeEmpty()
            card.leftOut.timingNotValid shouldBe 12
            card.leftOut.isEmpty.shouldBeFalse()
            card.trend shouldBe DashboardTrend.NotEnoughPoints(0)
        }
    }

    "una pasada con el ahorro de batería activo se cuenta aparte y sigue dibujada, y se dice" {
        // `DrillProgress.series` no filtra por el ahorro de batería, aunque `RecordDrillRun` sí deja fuera
        // del análisis el paso de la sesión: la tarjeta no lo tapa, lo cuenta (docs/10 §106d).
        runTest {
            val history = listOf(measured().copy(powerSaveActive = true))

            val card = drillCardOf(DrillType.NUMBER_FLASH, history, readings = emptyList())
            card.passes shouldBe 1
            card.thresholds.size shouldBe 1
            card.leftOut.isEmpty.shouldBeTrue()
            card.passesWithPowerSave shouldBe 1
        }
    }

    "las pasadas de otro ejercicio no son de esta tarjeta" {
        runTest {
            val base = measured()
            val history = listOf(base, base.copy(id = "otra", drillType = DrillType.LETTER_FLASH))

            val card = drillCardOf(DrillType.NUMBER_FLASH, history, readings = emptyList())
            card.passes shouldBe 1
            card.passes shouldBe card.thresholds.size + card.leftOut.total
        }
    }
})

/**
 * Una pasada guardada de verdad —la graba `RecordDrillRun` sobre una del motor— con un umbral que **es una
 * medida**: un número dentro de la rejilla y no un extremo censurado, que es lo que la tarjeta dibuja.
 */
private suspend fun measured(): DrillResultRecord {
    val clock = Clock.fixed(Instant.ofEpochSecond(600), ZoneOffset.UTC)
    val device = DeviceContext("test", 1, 60f, powerSaveActive = false)
    val record = RecordDrillRun(FakeDrillRepository(), FakeSessionRepository(), IdSource { "r1" }, clock)(
        FinishedDrillRun(DrillRuns.run(DrillType.NUMBER_FLASH), Instant.ofEpochSecond(570), 1L, device),
    ).shouldNotBeNull()
    return record.copy(
        thresholdEstimate = THRESHOLD,
        thresholdCensoring = Censoring.NONE.name,
        censoredAtHardEnd = false,
    )
}

/** Un umbral cualquiera dentro de la rejilla: lo que se comprueba es el recuento, no el número. */
private const val THRESHOLD = 4.0
