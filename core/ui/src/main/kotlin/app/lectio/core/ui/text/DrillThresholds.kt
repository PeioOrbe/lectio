package app.lectio.core.ui.text

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.lectio.core.i18n.R
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillType
import app.lectio.domain.DrillProgress
import app.lectio.engine.drills.DrillThreshold
import app.lectio.engine.drills.staircase.Censoring
import app.lectio.engine.drills.staircase.ParameterUnit
import kotlin.math.roundToInt

/*
 * El umbral de un ejercicio escrito en su unidad (docs/04 §8.1): «83 ms», «≤ 17 ms», «6,5 cifras»,
 * «220 ms por salto», «≥ 5,5°» o «sin umbral». Lo enseñan el resumen de una sesión con plan y las
 * estadísticas, así que vive aquí y no en :feature:drills (docs/02 §6). La lista y la pasada de los
 * ejercicios tienen su `ThresholdView`, anterior y con más cosas —el corte de subida, la serie—, que
 * escribe los números igual.
 */

/** Qué mide un umbral, que es lo que decide cómo se escribe. */
enum class DrillThresholdKind(@StringRes val format: Int) {
    /** Una exposición, en milisegundos. */
    EXPOSURE_MS(R.string.drill_threshold_ms),

    /** El ritmo de las columnas, en milisegundos por salto: nunca en WPM (CLAUDE.md, regla 2). */
    JUMP_MS(R.string.drill_threshold_jump_ms),
    DIGITS(R.string.drill_threshold_digits),
    LETTERS(R.string.drill_threshold_letters),

    /** La longitud de la serie del recuento. */
    SERIES(R.string.drill_threshold_series),
    WORDS(R.string.drill_threshold_words),
    DEGREES(R.string.drill_threshold_degrees),
    ;

    /** Los milisegundos van enteros; lo demás, con un decimal. */
    val wholeNumber: Boolean get() = this == EXPOSURE_MS || this == JUMP_MS

    companion object {
        /**
         * La de un umbral de [type] en [unit]. Los fotogramas se enseñan en milisegundos: no se comparan
         * entre pantallas de refresco distinto. Los de las columnas son un ritmo, y van por salto.
         */
        fun of(
            type: DrillType,
            unit: ParameterUnit,
        ): DrillThresholdKind = when (unit) {
            ParameterUnit.FRAMES -> if (type == DrillType.COLUMN_SWITCH) JUMP_MS else EXPOSURE_MS
            ParameterUnit.DIGITS -> DIGITS
            ParameterUnit.LETTERS -> LETTERS
            ParameterUnit.ITEMS -> SERIES
            ParameterUnit.WORDS -> WORDS
            ParameterUnit.DEGREES -> DEGREES
        }
    }
}

/**
 * Si un umbral es un número o un límite (docs/04 §8.1): un umbral contra un extremo de la rejilla no es
 * una medida, y se escribe «≤ suelo» o «≥ tope».
 */
enum class DrillThresholdBound {
    NONE,
    AT_MOST,
    AT_LEAST,
}

/**
 * Un umbral tal como se enseña: su valor en la unidad natural —milisegundos si el parámetro son
 * fotogramas— y si es un límite. [value] null es «sin umbral»: la escalera no dio bastantes reversiones.
 */
data class DrillThresholdLabel(
    val kind: DrillThresholdKind,
    val value: Double?,
    val bound: DrillThresholdBound = DrillThresholdBound.NONE,
) {
    /** Si es un número normal: ni «sin umbral» ni un límite censurado. Solo estos entran en una tendencia. */
    val isMeasure: Boolean get() = value != null && bound == DrillThresholdBound.NONE

    companion object {
        /** El de un umbral de [type], tal como lo dio el motor. */
        fun of(
            type: DrillType,
            threshold: DrillThreshold,
        ): DrillThresholdLabel = DrillThresholdLabel(
            kind = DrillThresholdKind.of(type, threshold.unit),
            value = if (threshold.unit == ParameterUnit.FRAMES) threshold.millis else threshold.value,
            bound = when (threshold.censoring) {
                Censoring.NONE -> DrillThresholdBound.NONE
                Censoring.AT_FLOOR -> DrillThresholdBound.AT_MOST
                Censoring.AT_CEILING -> DrillThresholdBound.AT_LEAST
            },
        )

        /** El de una pasada guardada; null si su unidad no es de esta versión (`DrillProgress.thresholdOf`). */
        fun of(record: DrillResultRecord): DrillThresholdLabel? =
            DrillProgress.thresholdOf(record)?.let { of(record.drillType, it) }
    }
}

/** El umbral escrito: «83 ms», «≤ 17 ms», «6,5 cifras», «220 ms por salto» o «sin umbral». */
@Composable
fun drillThresholdText(label: DrillThresholdLabel): String {
    val value = label.value ?: return stringResource(R.string.drill_threshold_none)
    return drillThresholdValueText(label, value)
}

/** Un valor [value] en la unidad y con el límite de [label]: lo que usa también una tendencia. */
@Composable
fun drillThresholdValueText(
    label: DrillThresholdLabel,
    value: Double,
): String {
    val number = if (label.kind.wholeNumber) {
        stringResource(label.kind.format, value.roundToInt())
    } else {
        stringResource(label.kind.format, value)
    }
    return when (label.bound) {
        DrillThresholdBound.NONE -> number
        DrillThresholdBound.AT_MOST -> stringResource(R.string.drill_threshold_at_most, number)
        DrillThresholdBound.AT_LEAST -> stringResource(R.string.drill_threshold_at_least, number)
    }
}
