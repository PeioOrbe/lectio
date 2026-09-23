package app.lectio.engine.drills.levels

/**
 * Lo que la regla de niveles lee de una pasada (`DrillPassResult.levelOutcome`; de una fila de
 * `drill_result`, con su `configJson`).
 *
 * @property accuracy la tasa de acierto de los ensayos que cuentan, todos los no marcados (de los dos
 *   lados en el campo visual): `drill_result.accuracy`.
 * @property reachesAdvance su umbral alcanza el de subir de nivel (`DrillConfig.reachesAdvance`).
 * @property timingValid el periodo de fotograma medido es el declarado (`drill_result.timingValid`).
 * @property tooManyFlagged la pasada se paró por ensayos marcados (`flaggedCount` llegó a
 *   `maxFlaggedTrials` de su configuración): el display no presentaba lo pedido.
 */
data class PassOutcome(
    val level: Int,
    val accuracy: Double,
    val reachesAdvance: Boolean,
    val timingValid: Boolean,
    val tooManyFlagged: Boolean,
) {
    /** La pasada cuenta para la regla: su timing vale y no se paró por marcados. */
    val counts: Boolean get() = timingValid && !tooManyFlagged
}

/**
 * Los umbrales de la regla (docs/07 §4): [stallAccuracy] y [stallPasses] son la lectura de «por
 * debajo del 70 % de forma sostenida», dos pasadas seguidas 🟦 (una sola puede ser un mal día; tres
 * alargarían la espera sin necesidad).
 */
data class LevelRuleConfig(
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
 * Cuándo se sube de nivel un ejercicio (docs/07 §4 y docs/04 §8.1). El umbral se mide **dentro** de
 * un nivel, y el nivel sube cuando el umbral llega al corte de su ejercicio:
 * - se sube uno cuando la última pasada que cuenta en el nivel alcanzó el umbral de subida
 *   ([PassOutcome.reachesAdvance]): un número al menos tan difícil como el corte 🟦 de su
 *   configuración, o censurado en el extremo difícil —la escalera pedía más de lo que el nivel
 *   permite—. El acierto de la pasada no entra: con una escalera al 80 % es el 80 % por
 *   construcción, y lo que cambia con la práctica es el umbral;
 * - no se sube mientras las dos últimas pasadas que cuentan en el nivel estén por debajo del 70 %
 *   («la progresión se detiene cuando los aciertos caen por debajo del 70 % de forma sostenida»);
 * - nunca se baja solo, y nunca pasa del último;
 * - no cuentan las pasadas con el timing no válido ni las paradas por marcados
 *   ([PassOutcome.counts]): sus exposiciones no fueron las pedidas.
 *
 * El corte no es el extremo de la rejilla: la rejilla está hecha para medir —de un fotograma a
 * medio segundo, de dos a doce cifras— y su extremo difícil no lo alcanza nadie al 80 %.
 *
 * Con esta lectura, la segunda condición casi nunca bloquea a la primera —una escalera por debajo
 * del 70 % está atascada en su extremo fácil, lejos del corte—: su efecto es
 * [DrillLevelVerdict.stalled], que la pantalla enseña.
 */
object DrillLevelRule {
    /**
     * El veredicto para un ejercicio en [currentLevel] (de [levelCount]) con sus pasadas [passes],
     * en orden cronológico. Solo se leen las del nivel actual, y de ellas las que cuentan
     * ([PassOutcome.counts]).
     */
    fun evaluate(
        currentLevel: Int,
        levelCount: Int,
        passes: List<PassOutcome>,
        config: LevelRuleConfig = LevelRuleConfig(),
    ): DrillLevelVerdict {
        require(currentLevel in 1..levelCount) { "nivel $currentLevel fuera de 1..$levelCount" }
        val here = passes.filter { it.level == currentLevel && it.counts }
        val recent = here.takeLast(config.stallPasses)
        val stalled = recent.size == config.stallPasses && recent.all { it.accuracy < config.stallAccuracy }
        val last = here.lastOrNull()
        val advances = !stalled &&
            currentLevel < levelCount &&
            last != null &&
            last.reachesAdvance
        return DrillLevelVerdict(
            level = if (advances) currentLevel + 1 else currentLevel,
            advanced = advances,
            stalled = stalled,
        )
    }
}
