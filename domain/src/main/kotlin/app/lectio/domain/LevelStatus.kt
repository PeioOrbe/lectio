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
 * Si el nivel 7 tiene su prueba de transferencia superada (docs/07 §6), que es lo único que le falta
 * cuando ya lleva sus cinco sesiones. La regla es la de [TransferTests.levelSevenPassed] —una prueba
 * **número 2**, medida y dentro del análisis, con comprensión bruta ≥ 0,80— y aquí solo se decide **a
 * quién preguntarla**: la comparten `ApplySessionOutcome` y [ObserveLevelStatus], para que el cierre de
 * una sesión y la pantalla no discrepen sobre si el nivel 8 se abre.
 *
 * [tests] es null mientras nadie implemente `TransferRepository`, y entonces el veredicto es
 * [TRANSFER_TEST_PASSED]: sin implementación no hay ninguna fila de `transfer_test` guardada, así que el
 * false es el hecho y no un centinela. Cuando la capa C de la fase 8 lo implemente, los dos módulos de
 * Hilt que construyen a los dos tienen que pasarlo, y **ninguna guarda automática lo comprueba** —es la
 * misma forma del defecto que la fase 6 pagó caro (informe de la capa B)—.
 */
internal suspend fun levelSevenTransferPassed(tests: TransferTestPassed?): Boolean =
    tests?.levelSeven() ?: TRANSFER_TEST_PASSED

/**
 * Lo que vale la prueba del nivel 7 cuando no hay a quién preguntarla: **no superada**. Darla por
 * superada abriría el nivel 8 sin haber medido nada (CLAUDE.md, regla 2), y el veredicto lo dice con sus
 * palabras (`LevelVerdict.transferMissing`).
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
 * el género de su texto (docs/04 §6.6)—, que es lo que los hace verdad. Se cruzan los pasos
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
    /**
     * Las pruebas de transferencia, para el criterio del nivel 7 ([levelSevenTransferPassed]); null
     * mientras nadie implemente el puerto, y entonces entra como no superada. Va al final y con valor por
     * defecto para no romper a quien ya construye esto.
     *
     * **No entra en el `combine`**, así que el veredicto se recalcula cuando cambia alguna de sus cuatro
     * fuentes y no en cuanto se escribe una fila de `transfer_test`. Hoy eso no se puede notar: una prueba
     * se anota en el paso de lectura de su sesión, y esa sesión se cierra después (docs/08 §4). Si algún
     * día se anotara una prueba sin tocar ninguna sesión, aquí haría falta `TransferRepository.observeAll`.
     */
    transfers: TransferRepository? = null,
) {
    private val progression = LevelProgression(table)
    private val transferTests = transfers?.let { TransferTestPassed(sessions, it) }

    operator fun invoke(): Flow<LevelOverview?> = combine(
        levels.observeAll(),
        profiles.observe(SessionLifecycle.LOCAL_PROFILE),
        sessions.observeAll(),
        sessions.observeForLevelSteps(),
    ) { rows, profile, all, forLevel ->
        if (profile == null) return@combine null
        val byId = all.associateBy { it.id }
        // todos los pasos que cuentan, de todos los niveles: la racha para bajar los necesita juntos,
        // porque una sesión del programa en otro nivel la corta (docs/10 §91 ✅, `demotionStreakOf`)
        val everyLevel = forLevel
            .mapNotNull { step -> byId[step.sessionId]?.let { LevelStep(it, step) } }
            .filter { it.counts }
        val counting = everyLevel.groupBy { requireNotNull(it.session.levelId) }
        // una vez y no una por nivel: solo el 7 la pide, y la regla lee las pruebas y sus pasos
        val transfer = levelSevenTransferPassed(transferTests)
        LevelOverview(
            profile = profile,
            levels = table.levels.map { definition ->
                val row = rows.firstOrNull { it.levelId == definition.id }
                    ?: error("el nivel ${definition.id} no tiene fila: la base no se sembró (docs/03 §2.8)")
                val verdict = progression.evaluate(
                    levelId = definition.id,
                    sessions = counting[definition.id].orEmpty().toLevelSessions(),
                    transferTestPassed = transfer,
                    streak = everyLevel.demotionStreakOf(definition.id).toLevelSessions(),
                )
                LevelStatus(definition, row, verdict, current = profile.currentLevel == definition.id)
            },
            demotion = table.demotion,
        )
    }
}
