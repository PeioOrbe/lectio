package app.lectio.domain

import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.EyeDistanceMethod
import app.lectio.engine.drills.DrillConfig
import app.lectio.engine.drills.DrillThreshold
import app.lectio.engine.drills.StopReason
import app.lectio.engine.drills.levels.DrillLevelRule
import app.lectio.engine.drills.levels.DrillLevelVerdict
import app.lectio.engine.drills.levels.DrillLevels
import app.lectio.engine.drills.levels.PassOutcome
import app.lectio.engine.drills.staircase.Censoring
import app.lectio.engine.drills.staircase.ParameterUnit

/**
 * Lo que el historial de un ejercicio dice de él (docs/07 §4 y §5, docs/04 §8.1): su nivel, con la regla
 * de niveles del motor ([DrillLevelRule]) sobre las pasadas guardadas, y la serie de umbrales que se
 * pueden comparar entre sí. Funciones puras sobre `drill_result`: la libre y la de las sesiones cuentan
 * igual, porque las dos miden lo mismo.
 */
object DrillProgress {
    /**
     * El nivel de la próxima pasada de [type], con [history] en orden cronológico (el de
     * [DrillRepository.history]): el más alto al que se llegó —nunca se baja solo—, y lo que la regla dice
     * de sus pasadas. Sin historial, el nivel 1.
     */
    fun verdict(
        type: DrillType,
        history: List<DrillResultRecord>,
    ): DrillLevelVerdict {
        val own = history.filter { it.drillType == type }
        if (own.isEmpty()) return DrillLevelVerdict(level = 1, advanced = false, stalled = false)
        val count = DrillLevels.count(type)
        val current = own.maxOf { it.level }.coerceIn(1, count)
        return DrillLevelRule.evaluate(current, count, own.map(::outcomeOf))
    }

    /**
     * Lo que la regla de niveles lee de una pasada guardada. Si llega al corte de subida no tiene
     * columna: sale del `configJson` congelado y del umbral, como en el motor
     * (`DrillPassResult.reachesAdvance`); una configuración que no se puede leer no sube a nadie. La tasa
     * de la escalera —la que decide la parada— se reconstruye de los dos recuentos de la fila, y es null
     * si ningún ensayo la movió: «sin medir» y no un cero.
     */
    fun outcomeOf(record: DrillResultRecord): PassOutcome = PassOutcome(
        level = record.level,
        accuracy = record.accuracy,
        staircaseAccuracy = record.staircaseTrialCount
            .takeIf { it > 0 }
            ?.let { record.staircaseCorrectCount.toDouble() / it },
        reachesAdvance = reachesAdvance(record),
        timingValid = record.timingValid,
        tooManyFlagged = record.stopReason == StopReason.TOO_MANY_FLAGGED.name,
    )

    /** El umbral de una pasada guardada, como lo dio el motor; null si su unidad no es de esta versión. */
    fun thresholdOf(record: DrillResultRecord): DrillThreshold? {
        val unit = ParameterUnit.entries.firstOrNull { it.name == record.thresholdUnit } ?: return null
        val censoring = Censoring.entries.firstOrNull { it.name == record.thresholdCensoring } ?: Censoring.NONE
        return DrillThreshold(
            value = record.thresholdEstimate,
            unit = unit,
            millis = record.thresholdMillis,
            censoring = censoring,
            censoredAtHardEnd = record.censoredAtHardEnd,
            countedReversals = record.countedReversals,
        )
    }

    /** La configuración congelada de una pasada, o null si no se puede leer. */
    fun configOf(record: DrillResultRecord): DrillConfig? = runCatching { DrillConfig.fromJson(record.configJson) }
        .getOrNull()

    /**
     * Las pasadas de [history] que se comparan con una de [type] en el nivel [level] medida con
     * [method]: los umbrales de niveles distintos miden tareas distintas (docs/04 §8.1), y los grados
     * obtenidos con métodos de distancia distintos no van en la misma serie (docs/04 §8). El método solo
     * parte la serie si el umbral son grados: el de las columnas es un ritmo, en ms por salto, y la
     * distancia solo dice cuántos grados abarca el salto, no cambia lo que se mide. Solo las que cuentan
     * para la regla —con el periodo de fotograma declarado y sin pararse por marcados—: las demás no
     * midieron lo pedido.
     */
    fun series(
        history: List<DrillResultRecord>,
        type: DrillType,
        level: Int,
        method: EyeDistanceMethod?,
    ): List<DrillResultRecord> = history.filter {
        it.drillType == type &&
            it.level == level &&
            outcomeOf(it).counts &&
            (it.thresholdUnit != ParameterUnit.DEGREES.name || it.eyeDistanceMethod == method)
    }

    private fun reachesAdvance(record: DrillResultRecord): Boolean {
        val threshold = thresholdOf(record) ?: return false
        return configOf(record)?.reachesAdvance(threshold) ?: false
    }
}
