package app.lectio.engine.drills.levels

/**
 * Lo que la regla de niveles lee de una pasada: su nivel, su tasa de acierto (de los ensayos que
 * cuentan) y si su umbral quedó censurado en el extremo difícil de la rejilla.
 */
data class PassOutcome(
    val level: Int,
    val accuracy: Double,
    val censoredAtHardEnd: Boolean,
)

/**
 * Los umbrales de la regla (docs/07 §4). [advanceAccuracy] es el objetivo de la escalera; [stallAccuracy]
 * y [stallPasses] son la lectura de «por debajo del 70 % de forma sostenida»: dos pasadas seguidas 🟦
 * (una sola puede ser un mal día; tres alargarían la espera sin necesidad).
 */
data class LevelRuleConfig(
    val advanceAccuracy: Double = 0.80,
    val stallAccuracy: Double = 0.70,
    val stallPasses: Int = 2,
)

/**
 * El veredicto: el nivel de la próxima pasada, si acaba de subir, y si la progresión está detenida.
 * [stalled] no baja el nivel —nunca se baja solo— pero la pantalla lo dice.
 */
data class DrillLevelVerdict(
    val level: Int,
    val advanced: Boolean,
    val stalled: Boolean,
)

/**
 * Cuándo se sube de nivel un ejercicio (docs/07 §4). El umbral se mide **dentro** de un nivel; el
 * nivel solo sube cuando se le queda corto:
 * - se sube uno cuando la última pasada en el nivel dejó el umbral censurado en el extremo difícil
 *   —la escalera pedía más de lo que el nivel permite— con un acierto de al menos el 80 %;
 * - no se sube mientras las dos últimas pasadas en el nivel estén por debajo del 70 % («la
 *   progresión se detiene cuando los aciertos caen por debajo del 70 % de forma sostenida»);
 * - nunca se baja solo, y nunca pasa del último.
 *
 * Con esta lectura, la segunda condición no bloquea nunca a la primera —una pasada con el 80 % no
 * está por debajo del 70 %—: su efecto es [DrillLevelVerdict.stalled], que la pantalla enseña.
 */
object DrillLevelRule {
    /**
     * El veredicto para un ejercicio en [currentLevel] (de [levelCount]) con sus pasadas [passes],
     * en orden cronológico. Solo cuentan las del nivel actual.
     */
    fun evaluate(
        currentLevel: Int,
        levelCount: Int,
        passes: List<PassOutcome>,
        config: LevelRuleConfig = LevelRuleConfig(),
    ): DrillLevelVerdict {
        require(currentLevel in 1..levelCount) { "nivel $currentLevel fuera de 1..$levelCount" }
        val here = passes.filter { it.level == currentLevel }
        val recent = here.takeLast(config.stallPasses)
        val stalled = recent.size == config.stallPasses && recent.all { it.accuracy < config.stallAccuracy }
        val last = here.lastOrNull()
        val advances = !stalled &&
            currentLevel < levelCount &&
            last != null &&
            last.censoredAtHardEnd &&
            last.accuracy >= config.advanceAccuracy
        return DrillLevelVerdict(
            level = if (advances) currentLevel + 1 else currentLevel,
            advanced = advances,
            stalled = stalled,
        )
    }
}
