package app.lectio.domain

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillTrialRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * Los ejercicios en memoria, con la semántica del puerto: una pasada entera o nada, y un paso que ya
 * no está pendiente no se vuelve a guardar. El fragmento y el paso de una pasada de sesión van a
 * [sessions], como en Room van a las tablas de la sesión en la misma transacción. Lo que Room comprueba
 * antes de escribir lo comprueba la misma función ([SessionWriteRules.requireDrillRun]).
 */
class FakeDrillRepository(
    private val sessions: FakeSessionRepository? = null,
) : DrillRepository {
    private val results = MutableStateFlow<List<DrillResultRecord>>(emptyList())
    val trials = mutableListOf<DrillTrialRecord>()

    override suspend fun saveRun(
        result: DrillResultRecord,
        trials: List<DrillTrialRecord>,
        block: BlockRecord?,
        step: SessionStepRecord?,
    ): Boolean {
        SessionWriteRules.requireDrillRun(result, trials, block, step)
        // en el orden de Room: un paso que ya no está pendiente devuelve false antes de mirar el id,
        // así que reintentar la misma pasada de un paso no falla
        if (step != null) {
            val stored = checkNotNull(sessions?.step(step.sessionId, step.stepIndex)) { "el paso no existe: $step" }
            if (stored.status != StepStatus.PENDING) return false
        }
        check(results.value.none { it.id == result.id }) { "la pasada ${result.id} ya está guardada" }
        step?.let { sessions?.updateStep(it) }
        block?.let { sessions?.blocks?.add(it) }
        results.value += result
        this.trials += trials
        return true
    }

    override suspend fun get(id: String): DrillResultRecord? = results.value.firstOrNull { it.id == id }

    override suspend fun history(type: DrillType): List<DrillResultRecord> =
        results.value.filter { it.drillType == type }.sortedBy { it.completedAt }

    override fun observeHistory(type: DrillType): Flow<List<DrillResultRecord>> =
        results.map { all -> all.filter { it.drillType == type }.sortedBy { it.completedAt } }

    override suspend fun ofSession(sessionId: String): List<DrillResultRecord> =
        results.value.filter { it.sessionId == sessionId }.sortedBy { it.completedAt }

    override suspend fun trialsOf(resultId: String): List<DrillTrialRecord> =
        trials.filter { it.drillResultId == resultId }.sortedBy { it.trialIndex }
}
