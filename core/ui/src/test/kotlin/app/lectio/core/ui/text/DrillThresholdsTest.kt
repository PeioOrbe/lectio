package app.lectio.core.ui.text

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.DrillThreshold
import app.lectio.engine.drills.staircase.Censoring
import app.lectio.engine.drills.staircase.ParameterUnit
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * El umbral de un ejercicio tal como lo escriben el resumen de la sesión y las estadísticas (docs/04
 * §8.1): en su unidad natural y, si toca un extremo de la rejilla, como un límite y no como un número.
 */
class DrillThresholdsTest : StringSpec({

    fun threshold(
        value: Double?,
        unit: ParameterUnit,
        millis: Double? = null,
        censoring: Censoring = Censoring.NONE,
    ) = DrillThreshold(value, unit, millis, censoring, censoredAtHardEnd = false, countedReversals = 6)

    "una exposición se da en milisegundos, no en fotogramas, que cambian con la pantalla" {
        val label = DrillThresholdLabel.of(DrillType.ODD_ONE_OUT, threshold(5.0, ParameterUnit.FRAMES, 83.3))

        label shouldBe DrillThresholdLabel(DrillThresholdKind.EXPOSURE_MS, 83.3)
        label.kind.wholeNumber shouldBe true
    }

    "el ritmo de las columnas va en milisegundos por salto, nunca en WPM (regla 2)" {
        DrillThresholdLabel.of(DrillType.COLUMN_SWITCH, threshold(13.0, ParameterUnit.FRAMES, 216.7)).kind shouldBe
            DrillThresholdKind.JUMP_MS
    }

    "las cantidades y los grados van en su unidad, con un decimal" {
        DrillThresholdLabel.of(DrillType.NUMBER_FLASH, threshold(6.5, ParameterUnit.DIGITS)) shouldBe
            DrillThresholdLabel(DrillThresholdKind.DIGITS, 6.5)
        DrillThresholdLabel.of(DrillType.COUNTING, threshold(9.0, ParameterUnit.ITEMS)).kind shouldBe
            DrillThresholdKind.SERIES
        DrillThresholdLabel.of(DrillType.VISUAL_FIELD, threshold(3.5, ParameterUnit.DEGREES)).kind.wholeNumber shouldBe
            false
    }

    "un umbral contra un extremo es un límite: «≥ tope» o «≤ suelo», y no entra en una tendencia" {
        val top = DrillThresholdLabel.of(
            DrillType.VISUAL_FIELD,
            threshold(5.5, ParameterUnit.DEGREES, censoring = Censoring.AT_CEILING),
        )
        val floor = DrillThresholdLabel.of(
            DrillType.ODD_ONE_OUT,
            threshold(1.0, ParameterUnit.FRAMES, 16.7, Censoring.AT_FLOOR),
        )

        top.bound shouldBe DrillThresholdBound.AT_LEAST
        floor.bound shouldBe DrillThresholdBound.AT_MOST
        top.isMeasure shouldBe false
        floor.isMeasure shouldBe false
    }

    "sin umbral no es un cero: es «sin umbral», y tampoco es una medida" {
        val none = DrillThresholdLabel.of(DrillType.LETTER_FLASH, threshold(null, ParameterUnit.LETTERS))

        none.value shouldBe null
        none.isMeasure shouldBe false
    }
})
