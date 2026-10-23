package app.lectio.domain

import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillType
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
     * Las pasadas de [history] que se comparan con [reference] —una de ellas o no; al dibujar una serie, la
     * última que cuenta—: las de su ejercicio y su nivel, porque los umbrales de niveles distintos miden
     * tareas distintas (docs/04 §8.1); medidas con su método de distancia si el umbral son grados, porque los
     * grados obtenidos con métodos distintos no van en la misma serie (docs/04 §8), y el de las columnas es
     * un ritmo, en ms por salto, al que la distancia solo le dice cuántos grados abarca el salto; hechas con
     * **los mismos estímulos** ([sameStimuli]); y solo las que cuentan para la regla —con el periodo de
     * fotograma declarado y sin pararse por marcados—, porque las demás no midieron lo pedido.
     */
    fun series(
        history: List<DrillResultRecord>,
        reference: DrillResultRecord,
    ): List<DrillResultRecord> {
        val config = configOf(reference)
        return history.filter {
            it.drillType == reference.drillType &&
                it.level == reference.level &&
                outcomeOf(it).counts &&
                sameDistanceMethod(it, reference) &&
                sameStimuli(it, reference, config)
        }
    }

    /**
     * Si [record] y [reference] enseñaron los mismos estímulos (`DrillConfig.sameStimuliAs`): una versión de
     * los generadores que cambió los de ese ejercicio en ese nivel —la 2 hizo parecidas las falsas del campo
     * visual, las columnas, el grupo, la palabra objetivo y «¿cuál no salió?»— deja a cada lado otra tarea,
     * y sus umbrales no van en la misma serie. Una pasada se compara siempre consigo misma; una cuya
     * configuración no se puede leer, con ninguna otra.
     */
    fun sameStimuli(
        record: DrillResultRecord,
        reference: DrillResultRecord,
        referenceConfig: DrillConfig? = configOf(reference),
    ): Boolean = record.id == reference.id ||
        (referenceConfig != null && configOf(record)?.let(referenceConfig::sameStimuliAs) == true)

    /** El método de distancia solo parte la serie si el umbral son grados. */
    fun sameDistanceMethod(
        record: DrillResultRecord,
        reference: DrillResultRecord,
    ): Boolean = record.thresholdUnit != ParameterUnit.DEGREES.name ||
        record.eyeDistanceMethod == reference.eyeDistanceMethod

    private fun reachesAdvance(record: DrillResultRecord): Boolean {
        val threshold = thresholdOf(record) ?: return false
        return configOf(record)?.reachesAdvance(threshold) ?: false
    }
}
