package app.lectio.engine.adaptive

import app.lectio.core.model.TextGenre

/** La única palanca que cambia un nivel respecto al anterior (docs/07 §6, docs/10 §178a). */
enum class LevelLever {
    /** El nivel 1: el punto de partida, con todas las ayudas. */
    START,
    WORDS_PER_FIXATION,
    GUIDE_LEVEL,
    TEXT_LENGTH,
    TEXT_DIFFICULTY,
}

/**
 * Cómo se presenta el material en un nivel. Cada nivel acumula las palancas de los anteriores:
 * el 5 lee con tres palabras por fijación **y** guía 1. El WPM no está aquí: lo gobierna el
 * adaptativo (docs/04 §6), y ningún nivel se desbloquea por velocidad.
 *
 * @property chunkWordsMax `null` es «sin tope»: los textos largos del nivel 8 son 1.500 palabras o más.
 * @property minDifficulty la dificultad mínima del texto (docs/04 §5); `null`, cualquiera.
 * @property requiresGenreVariety si el nivel pide alternar géneros.
 */
data class LevelPresentation(
    val wordsPerFixation: Int,
    val guideLevel: Int,
    val chunkWordsMin: Int,
    val chunkWordsMax: Int?,
    val minDifficulty: Double?,
    val requiresGenreVariety: Boolean,
)

/**
 * Lo que hace falta para desbloquear el nivel siguiente. **Acumulado dentro del nivel**, no
 * seguido (docs/09 §12, G101, decisión de la fase 5): con el adaptativo apuntando al 85 %, una
 * sesión de seis ítems llega al 85 % bruto solo con 6 de 6, que a ese ritmo sale con 0,85⁶ ≈ 0,38,
 * y exigir cuatro seguidas —el máximo al 85 % de la tabla— costaría de media unas 78 sesiones.
 *
 * @property sessions sesiones del programa con comprensión bruta ≥ [minComprehensionRaw].
 * @property minDistinctGenres géneros distintos entre las sesiones que cuentan (el nivel 6 pide dos).
 * @property requiresTransferTest el nivel 7 pide además una prueba de transferencia superada.
 */
data class UnlockCriterion(
    val sessions: Int,
    val minComprehensionRaw: Double,
    val minDistinctGenres: Int = 1,
    val requiresTransferTest: Boolean = false,
)

/** Una fila de la tabla de docs/07 §6. [criterion] es `null` en el nivel 9, que no tiene final. */
data class LevelDefinition(
    val id: Int,
    val lever: LevelLever,
    val presentation: LevelPresentation,
    val criterion: UnlockCriterion?,
)

/**
 * Cuándo se propone bajar (docs/07 §6, docs/10 §91b): comprensión bruta por debajo de
 * [thresholdRaw] en [streak] sesiones del nivel actual **seguidas en el programa** (docs/10 §91 ✅,
 * docs/07 §6 «Bajar»). Propone; no obliga. 🟦 Que sean **seguidas** es decisión de la fase 5, no del
 * documento de origen, que dice «en tres sesiones del nivel actual» sin más; docs/10 §91 lo deja
 * marcado así.
 *
 * Seguidas en el programa, no solo dentro del nivel: **una sesión del programa en otro nivel corta la
 * racha**. Con la racha mirada solo entre las sesiones del nivel, quien bajó del 3 al 2 tras dos
 * sesiones malas, entrenó diez en el 2 y volvió al 3 veía la propuesta de bajar con la primera mala del
 * 3, sumada a las dos de antes de la bajada, que no son «seguidas» de nada. Quien llama pasa esa racha
 * aparte (`LevelProgression.evaluate`, parámetro `streak`); las acumuladas para subir siguen siendo
 * las del nivel. Acumuladas en vez de seguidas, tres sesiones malas en todo un nivel de cuarenta
 * propondrían bajar a casi cualquiera, y la propuesta perdería su sentido de aviso.
 */
data class DemotionRule(
    val thresholdRaw: Double = 0.70,
    val streak: Int = 3,
)

/**
 * Los nueve niveles de docs/07 §6, como datos. Cada nivel cambia una sola palanca, nunca el WPM,
 * y el criterio es siempre comprensión: no hay ningún nivel que se desbloquee por velocidad.
 */
data class LevelTable(
    val levels: List<LevelDefinition> = DEFAULT_LEVELS,
    val demotion: DemotionRule = DemotionRule(),
) {
    init {
        require(levels.isNotEmpty()) { "una tabla sin niveles no es un programa" }
        val ordered = levels.map { it.id } == (1..levels.size).toList()
        require(ordered) { "los niveles van del 1 al ${levels.size}, en orden" }
        require(levels.last().criterion == null) { "el último nivel no tiene final: se mantiene y se mide" }
        val everyOtherUnlocks = levels.dropLast(1).all { it.criterion != null }
        require(everyOtherUnlocks) { "todo nivel salvo el último dice cómo se desbloquea el siguiente" }
    }

    operator fun get(levelId: Int): LevelDefinition = levels.getOrNull(levelId - 1)
        ?: throw IllegalArgumentException("no hay nivel $levelId: van del 1 al ${levels.size}")

    companion object {
        private val SHORT = 400 to 600
        private val FULL = 600 to 900
        private const val LONG_MIN = 1_500
        private const val COMPLEX_DIFFICULTY = 0.65

        private fun presentation(
            words: Int,
            guide: Int,
            chunk: Pair<Int, Int?>,
            difficulty: Double? = null,
            variety: Boolean = false,
        ) = LevelPresentation(words, guide, chunk.first, chunk.second, difficulty, variety)

        @Suppress("MagicNumber") // la tabla de docs/07 §6, fila a fila
        val DEFAULT_LEVELS: List<LevelDefinition> = listOf(
            LevelDefinition(1, LevelLever.START, presentation(1, 3, SHORT), UnlockCriterion(3, 0.85)),
            LevelDefinition(2, LevelLever.WORDS_PER_FIXATION, presentation(2, 3, SHORT), UnlockCriterion(3, 0.85)),
            LevelDefinition(3, LevelLever.GUIDE_LEVEL, presentation(2, 2, SHORT), UnlockCriterion(3, 0.85)),
            LevelDefinition(4, LevelLever.WORDS_PER_FIXATION, presentation(3, 2, SHORT), UnlockCriterion(4, 0.85)),
            LevelDefinition(5, LevelLever.GUIDE_LEVEL, presentation(3, 1, SHORT), UnlockCriterion(4, 0.82)),
            LevelDefinition(
                6,
                LevelLever.TEXT_LENGTH,
                presentation(3, 1, FULL, variety = true),
                UnlockCriterion(5, 0.82, minDistinctGenres = 2),
            ),
            LevelDefinition(
                7,
                LevelLever.GUIDE_LEVEL,
                presentation(3, 0, FULL, variety = true),
                UnlockCriterion(5, 0.80, requiresTransferTest = true),
            ),
            LevelDefinition(
                8,
                LevelLever.TEXT_LENGTH,
                presentation(3, 0, LONG_MIN to null, variety = true),
                UnlockCriterion(5, 0.80),
            ),
            LevelDefinition(
                9,
                LevelLever.TEXT_DIFFICULTY,
                presentation(3, 0, LONG_MIN to null, COMPLEX_DIFFICULTY, true),
                null,
            ),
        )
    }
}

/**
 * Una sesión del programa que cuenta para el nivel: **medida y no excluida del análisis**, y de
 * lectura, no un ejercicio (docs/10 §118b). Quien llama filtra; aquí solo se cuenta. En orden, la
 * más reciente al final.
 */
data class LevelSession(
    val comprehensionRaw: Double,
    val genre: TextGenre,
)

/**
 * Dónde está el lector respecto al nivel siguiente. Todo son datos para que la pantalla de niveles
 * diga «3 de 4 sesiones, falta un género» en vez de un porcentaje.
 *
 * @property qualifying sesiones del nivel con comprensión ≥ umbral, acumuladas.
 * @property needed las que pide el criterio; 0 en el nivel sin final.
 * @property distinctGenres géneros distintos entre las que cuentan.
 * @property transferMissing el nivel pide una prueba de transferencia y no está superada. En la v1
 *   la prueba no existe: el veredicto lo dice y **no se salta**.
 * @property proposeDemotion tres sesiones del programa seguidas en este nivel por debajo del 70 %
 *   ([DemotionRule]): se propone volver al anterior.
 */
data class LevelVerdict(
    val qualifying: Int,
    val needed: Int,
    val distinctGenres: Int,
    val genresNeeded: Int,
    val transferMissing: Boolean,
    val unlockNext: Boolean,
    val proposeDemotion: Boolean,
)

/** El sistema de niveles de docs/07 §6: acumulado para subir, seguido para proponer bajar. */
class LevelProgression(private val table: LevelTable = LevelTable()) {
    /**
     * El veredicto de [levelId].
     *
     * @param sessions las sesiones del programa en este nivel que cuentan, en orden: de ellas sale el
     *   acumulado para subir.
     * @param streak la cola de sesiones del programa **seguidas** en este nivel ([DemotionRule]): las
     *   últimas que cuentan, de todos los niveles, mientras sean de este; la primera de otro nivel la
     *   corta. De ella sale la propuesta de bajar. Por defecto [sessions], que es lo mismo cuando no se ha
     *   leído en otro nivel entre medias, y es la conducta del simulador y de los tests del motor.
     */
    fun evaluate(
        levelId: Int,
        sessions: List<LevelSession>,
        transferTestPassed: Boolean,
        streak: List<LevelSession> = sessions,
    ): LevelVerdict {
        val level = table[levelId]
        val criterion = level.criterion
        val qualifying = criterion?.let { c ->
            sessions.filter { it.comprehensionRaw >= c.minComprehensionRaw }
        }.orEmpty()
        val distinctGenres = qualifying.map { it.genre }.distinct().size
        val transferMissing = criterion?.requiresTransferTest == true && !transferTestPassed
        val unlockNext = criterion != null &&
            qualifying.size >= criterion.sessions &&
            distinctGenres >= criterion.minDistinctGenres &&
            !transferMissing
        val demotion = table.demotion
        val proposeDemotion = streak.size >= demotion.streak &&
            streak.takeLast(demotion.streak).all { it.comprehensionRaw < demotion.thresholdRaw }
        return LevelVerdict(
            qualifying = qualifying.size,
            needed = criterion?.sessions ?: 0,
            distinctGenres = distinctGenres,
            genresNeeded = criterion?.minDistinctGenres ?: 0,
            transferMissing = transferMissing,
            unlockNext = unlockNext,
            proposeDemotion = proposeDemotion,
        )
    }
}
