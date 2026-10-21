package app.lectio.feature.drills

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.lectio.core.model.DrillType
import app.lectio.engine.drills.DrillConfig
import app.lectio.engine.drills.DrillThreshold
import app.lectio.engine.drills.staircase.Censoring
import app.lectio.engine.drills.staircase.HarderWhen
import app.lectio.engine.drills.staircase.ParameterUnit
import kotlin.math.roundToInt

/** A qué familia de docs/07 pertenece un ejercicio: decide sus avisos (P2) y lo que pide antes de empezar. */
enum class DrillFamily {
    /** El campo visual (docs/07 §4): grados, con la distancia a la pantalla. */
    VISUAL_FIELD,

    /** Las columnas de palabras sueltas (docs/07 §4.1): un ritmo, con la separación en grados si se sabe. */
    COLUMNS,

    /** Los de velocidad de procesamiento (docs/07 §5): los seis de la fase 6, la concordancia y la serie dispersa. */
    PROCESSING,
    ;

    companion object {
        fun of(type: DrillType): DrillFamily = when (type) {
            DrillType.VISUAL_FIELD -> VISUAL_FIELD
            DrillType.COLUMN_SWITCH -> COLUMNS
            else -> PROCESSING
        }

        /** El orden de la lista: el campo visual y las columnas primero, y los de docs/07 §5 en su orden. */
        val ORDER: List<DrillType> = listOf(
            DrillType.VISUAL_FIELD,
            DrillType.COLUMN_SWITCH,
            DrillType.ODD_ONE_OUT,
            DrillType.TARGET_DETECTION,
            DrillType.NUMBER_FLASH,
            DrillType.LETTER_FLASH,
            DrillType.COUNTING,
            DrillType.WORD_GROUP_FLASH,
            DrillType.AGREEMENT,
            DrillType.SCATTERED_SERIES,
        )
    }
}

/** Qué mide un umbral, que es lo que decide cómo se escribe. */
enum class ThresholdKind(@StringRes val format: Int) {
    /** Una exposición, en milisegundos. */
    EXPOSURE_MS(R.string.drills_threshold_ms),

    /** El ritmo de las columnas, en milisegundos por salto: nunca en WPM (CLAUDE.md, regla 2). */
    JUMP_MS(R.string.drills_threshold_jump_ms),
    DIGITS(R.string.drills_threshold_digits),
    LETTERS(R.string.drills_threshold_letters),

    /** La longitud de la serie del recuento. */
    SERIES(R.string.drills_threshold_series),
    WORDS(R.string.drills_threshold_words),
    DEGREES(R.string.drills_threshold_degrees),
    ;

    /** Los milisegundos van enteros; lo demás, con un decimal. */
    val wholeNumber: Boolean get() = this == EXPOSURE_MS || this == JUMP_MS

    /** Mejorar es bajar: una exposición más corta o un salto más rápido. En lo demás, mejorar es subir. */
    val lowerIsBetter: Boolean get() = this == EXPOSURE_MS || this == JUMP_MS

    companion object {
        fun of(
            type: DrillType,
            unit: ParameterUnit,
        ): ThresholdKind = when (unit) {
            ParameterUnit.FRAMES -> if (type == DrillType.COLUMN_SWITCH) JUMP_MS else EXPOSURE_MS
            ParameterUnit.DIGITS -> DIGITS
            ParameterUnit.LETTERS -> LETTERS
            ParameterUnit.ITEMS -> SERIES
            ParameterUnit.WORDS -> WORDS
            ParameterUnit.DEGREES -> DEGREES
        }
    }
}

/** Si un valor es un número normal o un límite: «≤ suelo», «≥ tope» (docs/04 §8.1). */
enum class Bound {
    NONE,
    AT_MOST,
    AT_LEAST,
}

/**
 * Un umbral tal como se enseña (docs/04 §8.1): su valor en la unidad natural —milisegundos si el parámetro
 * son fotogramas, porque los fotogramas no se comparan entre pantallas—, si es un límite censurado, y en
 * qué extremo. [value] null es «sin umbral».
 *
 * @property censoredAtHardEnd el límite es el extremo difícil: el nivel se quedó corto.
 */
data class ThresholdView(
    val kind: ThresholdKind,
    val value: Double?,
    val bound: Bound = Bound.NONE,
    val censoredAtHardEnd: Boolean = false,
    val countedReversals: Int = 0,
) {
    companion object {
        /** El umbral de una pasada de [type]. */
        fun of(
            type: DrillType,
            threshold: DrillThreshold,
        ): ThresholdView {
            val kind = ThresholdKind.of(type, threshold.unit)
            val natural = if (threshold.unit == ParameterUnit.FRAMES) threshold.millis else threshold.value
            return ThresholdView(
                kind = kind,
                value = natural,
                bound = when (threshold.censoring) {
                    Censoring.NONE -> Bound.NONE
                    Censoring.AT_FLOOR -> Bound.AT_MOST
                    Censoring.AT_CEILING -> Bound.AT_LEAST
                },
                censoredAtHardEnd = threshold.censoredAtHardEnd,
                countedReversals = threshold.countedReversals,
            )
        }

        /**
         * El corte de subida de nivel de [config] (docs/04 §8.1) como un límite: «≤ 70 ms» si endurecer es
         * bajar, «≥ 6,5 cifras» si es subir. Null si la configuración no tiene corte.
         */
        fun cutOf(config: DrillConfig): ThresholdView? {
            val cut = config.advanceAt ?: return null
            return ThresholdView(
                kind = ThresholdKind.of(config.drillType, config.staircase.unit),
                value = cut,
                bound = if (config.staircase.harderWhen == HarderWhen.LOWER) Bound.AT_MOST else Bound.AT_LEAST,
            )
        }
    }
}

/** El umbral escrito: «83 ms», «≤ 17 ms», «6,5 cifras», «220 ms por salto» o «sin umbral». */
@Composable
fun thresholdText(view: ThresholdView): String {
    val value = view.value ?: return stringResource(R.string.drills_threshold_none)
    val number = if (view.kind.wholeNumber) {
        stringResource(view.kind.format, value.roundToInt())
    } else {
        stringResource(view.kind.format, value)
    }
    return when (view.bound) {
        Bound.NONE -> number
        Bound.AT_MOST -> stringResource(R.string.drills_at_most, number)
        Bound.AT_LEAST -> stringResource(R.string.drills_at_least, number)
    }
}
