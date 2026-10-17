package app.lectio.domain.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.StrengthLimits
import app.lectio.domain.IdSource
import java.time.Clock

/**
 * Apuntar el peso corporal (fase 12, capa E, G767; encargo §3): la carga de las dominadas y la de su tonelaje en las
 * sesiones que empiezan a `bodyWeightValidityDays` días de él o menos, antes o después (G716).
 *
 * - Dentro de [StrengthLimits.BODY_WEIGHT_KG] 🟦, se apunta con la hora de pared de ahora.
 * - Fuera —o sin ser un número—, **no se apunta nada** y se dice ([BodyWeightOutcome.OutOfRange]). **Nunca se acota**:
 *   un peso es una medida, y uno acotado sería un peso inventado que nadie se ha puesto.
 * - **Nunca reescribe uno anterior**: cada uno es una fila nueva, y el que vale para cada sesión lo elige el motor
 *   (`BodyWeights.validFor`). Corregir uno mal apuntado es apuntar otro.
 */
class RecordBodyWeight(
    private val log: BodyWeightLog,
    private val clock: Clock,
    private val ids: IdSource,
) {
    suspend operator fun invoke(kg: Double): BodyWeightOutcome = if (kg in StrengthLimits.BODY_WEIGHT_KG) {
        val entry = BodyWeightRecord(id = ids.newId(), recordedAt = clock.instant(), kg = kg)
        log.record(entry)
        BodyWeightOutcome.Recorded(entry)
    } else {
        BodyWeightOutcome.OutOfRange(allowedKg = StrengthLimits.BODY_WEIGHT_KG)
    }
}

/** Lo que pasó al apuntar un peso corporal ([RecordBodyWeight]). */
sealed interface BodyWeightOutcome {
    /** Apuntado tal cual, con su hora. */
    data class Recorded(val entry: BodyWeightRecord) : BodyWeightOutcome

    /** Fuera de [allowedKg]: no se apuntó nada, y la pantalla lo dice con ese rango. */
    data class OutOfRange(val allowedKg: ClosedFloatingPointRange<Double>) : BodyWeightOutcome
}
