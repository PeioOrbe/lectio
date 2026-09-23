package app.lectio.domain

import app.lectio.core.model.LevelProgressRecord
import app.lectio.core.model.UserProfileRecord
import app.lectio.engine.adaptive.DemotionRule
import app.lectio.engine.adaptive.LevelDefinition
import app.lectio.engine.adaptive.LevelProgression
import app.lectio.engine.adaptive.LevelTable
import app.lectio.engine.adaptive.LevelVerdict
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/*
 * Los nueve niveles tal como los ve la pantalla de perfil (docs/07 §6, docs/02 §3 `feature/profile`):
 * la fila de cada uno, el veredicto de su criterio y cuál es el vigente.
 */

/**
 * Hasta la fase 8 no hay prueba de transferencia que superar (docs/08 §4): el nivel 7 la pide y
 * entra siempre como no superada, y el veredicto lo dice (`LevelVerdict.transferMissing`). Lo
 * comparten `ApplySessionOutcome` y [ObserveLevelStatus], para que el cierre de una sesión y la
 * pantalla no discrepen sobre si el nivel 8 se abre.
 */
internal const val TRANSFER_TEST_PASSED = false

/**
 * Un nivel con lo que se sabe de él: su definición (la palanca y el criterio), su fila (cuándo se
 * abrió y se superó) y el veredicto del criterio sobre las sesiones que cuentan ([countsForLevelIn]).
 *
 * @property current si es el nivel vigente del perfil. Uno solo lo es.
 */
data class LevelStatus(
    val definition: LevelDefinition,
    val progress: LevelProgressRecord,
    val verdict: LevelVerdict,
    val current: Boolean,
) {
    val unlocked: Boolean get() = progress.unlockedAt != null
    val completed: Boolean get() = progress.completedAt != null
}

/**
 * El perfil y sus nueve niveles, por número.
 *
 * @property demotion cuándo se propone bajar (docs/10 §91b): la racha y el umbral de la tabla, para
 *   que la pantalla diga los números de la regla que decidió y no unos escritos en la cadena.
 */
data class LevelOverview(
    val profile: UserProfileRecord,
    val levels: List<LevelStatus>,
    val demotion: DemotionRule,
) {
    val current: LevelStatus get() = levels.first { it.current }
}

/**
 * Los nueve niveles al día, con el veredicto de cada uno calculado **con el mismo filtro** que
 * `ApplySessionOutcome` aplica al cerrar una sesión ([countsForLevelIn]): si la pantalla contara
 * sesiones distintas, diría «llevas 2» de un nivel cuyo cierre acaba de decir «llevas 3». Los
 * veredictos no se guardan: se recalculan sobre los pasos `forLevel` de las sesiones —su comprensión y
 * el género de su texto (docs/fase-6-diseno.md §5)—, que es lo que los hace verdad. Se cruzan los pasos
 * con sus sesiones (el nivel, el origen, si está cerrada) y se vuelve a calcular con cualquier cambio
 * en unos o en otras.
 *
 * Emite `null` mientras el perfil no tiene fila; una fila de nivel que falte es una base sin
 * sembrar y falla, como en el resto del dominio (docs/03 §2.8).
 */
class ObserveLevelStatus(
    private val sessions: SessionRepository,
    private val levels: LevelRepository,
    private val profiles: ProfileRepository,
    private val table: LevelTable = LevelTable(),
) {
    private val progression = LevelProgression(table)

    operator fun invoke(): Flow<LevelOverview?> = combine(
        levels.observeAll(),
        profiles.observe(SessionLifecycle.LOCAL_PROFILE),
        sessions.observeAll(),
        sessions.observeForLevelSteps(),
    ) { rows, profile, all, forLevel ->
        if (profile == null) return@combine null
        val byId = all.associateBy { it.id }
        val counting = forLevel
            .mapNotNull { step -> byId[step.sessionId]?.let { LevelStep(it, step) } }
            .filter { it.counts }
            .groupBy { requireNotNull(it.session.levelId) }
        LevelOverview(
            profile = profile,
            levels = table.levels.map { definition ->
                val row = rows.firstOrNull { it.levelId == definition.id }
                    ?: error("el nivel ${definition.id} no tiene fila: la base no se sembró (docs/03 §2.8)")
                val verdict = progression.evaluate(
                    levelId = definition.id,
                    sessions = counting[definition.id].orEmpty().toLevelSessions(),
                    transferTestPassed = TRANSFER_TEST_PASSED,
                )
                LevelStatus(definition, row, verdict, current = profile.currentLevel == definition.id)
            },
            demotion = table.demotion,
        )
    }
}
