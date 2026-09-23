package app.lectio.domain

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillTrialRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.SessionStepRecord
import kotlinx.coroutines.flow.Flow

/**
 * Los ejercicios independientes del texto (docs/07 §4–§5, docs/fase-6-diseno.md §6): `drill_result`
 * y `drill_trial` (v7). Lo implementa `:data:sessions` sobre Room.
 *
 * Una pasada se guarda **una vez, entera, al terminar** ([saveRun]): un ejercicio interrumpido no deja
 * nada y se repite. Después no se toca: es el registro de lo que se midió.
 */
interface DrillRepository {
    /**
     * Guarda una pasada entera en una transacción: [result], sus [trials] —los marcados también— y, si
     * es un paso de una sesión con plan, su fragmento [block] y el paso [step] ya `DONE`, con su
     * resultado (`accuracy`, `completedAt`…). O todo o nada.
     *
     * [block] y [step] van juntos, y solo si `result.sessionId` no es nulo: entonces los tres son de la
     * misma sesión y del mismo paso (`result.stepIndex`, `block.stepIndex`, `step.stepIndex`). Los
     * ensayos son de [result] y sus recuentos cuadran con ellos: `trialCount`, todos, marcados incluidos;
     * `flaggedCount`, los marcados; `correctCount`, los aciertos de los que cuentan. Si no se cumple
     * ([SessionWriteRules.requireDrillRun]), falla sin escribir nada; también si el paso no existe.
     *
     * Devuelve false sin escribir nada si el paso ya no estaba `PENDING`: guardarlo otra vez —la app
     * murió antes de seguir— dejaría dos resultados de un solo ejercicio. En la práctica libre devuelve
     * true, y una pasada con un `id` que ya existe falla.
     */
    suspend fun saveRun(
        result: DrillResultRecord,
        trials: List<DrillTrialRecord>,
        block: BlockRecord? = null,
        step: SessionStepRecord? = null,
    ): Boolean

    /** Una pasada, o null si no existe. */
    suspend fun get(id: String): DrillResultRecord?

    /**
     * El historial de un ejercicio, libre y de sesiones, del más antiguo al más reciente por
     * `completedAt`: la serie de su gráfico (docs/07 §5). Quien lo dibuja separa por
     * `eyeDistanceMethod`, que no se compara entre métodos (docs/04 §8).
     */
    suspend fun history(type: DrillType): List<DrillResultRecord>

    /** [history], al día: vuelve a emitir con cada pasada guardada. */
    fun observeHistory(type: DrillType): Flow<List<DrillResultRecord>>

    /** Las pasadas de una sesión con plan, en el orden en que se terminaron: lo que enseña su resumen. */
    suspend fun ofSession(sessionId: String): List<DrillResultRecord>

    /** Los ensayos de una pasada, por `trialIndex`, marcados incluidos. */
    suspend fun trialsOf(resultId: String): List<DrillTrialRecord>
}
