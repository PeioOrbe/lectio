package app.lectio.engine.drills.levels

/**
 * Lo que la regla de niveles lee de una pasada (`DrillPassResult.levelOutcome`; de una fila de
 * `drill_result`, con su `configJson`).
 *
 * @property accuracy la tasa de acierto de los ensayos que cuentan, todos los no marcados (de los dos
 *   lados en el campo visual): `drill_result.accuracy`. Es el acierto de la pasada, el que se guarda y se
 *   enseña; **la regla no lo lee** (ver [staircaseAccuracy]).
 * @property staircaseAccuracy la tasa de los ensayos que cuentan **y** mueven la escalera
 *   (`staircaseCorrectCount / staircaseTrialCount`): la que decide [DrillLevelVerdict.stalled]. null si
 *   no hubo ninguno —«sin medir», no un cero—, y entonces la pasada queda fuera de esa ventana: ni
 *   detiene ni tapa la parada de las anteriores. En los siete
 *   ejercicios en que todos los ensayos que cuentan mueven la escalera es igual a [accuracy].
 * @property reachesAdvance su umbral alcanza el de subir de nivel (`DrillConfig.reachesAdvance`).
 * @property timingValid el periodo de fotograma medido es el declarado (`drill_result.timingValid`).
 * @property tooManyFlagged la pasada se paró por ensayos marcados (`flaggedCount` llegó a
 *   `maxFlaggedTrials` de su configuración): el display no presentaba lo pedido.
 */
data class PassOutcome(
    val level: Int,
    val accuracy: Double,
    val staircaseAccuracy: Double?,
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
 *
 * [stallAccuracy] se compara con [PassOutcome.staircaseAccuracy] y **no** con [PassOutcome.accuracy]:
 * el 70 % está calibrado contra la tasa de una escalera que converge al 80 % por construcción
 * (docs/04 §8), no contra una media de dos condiciones distintas. En el campo visual, tres de cada
 * cuatro ensayos van a la derecha y mueven la escalera, y el cuarto va a la izquierda con la atención
 * puesta a la derecha, así que **se conjetura** que se acierta cerca del azar 🟦: con esa conjetura la
 * media de los dos lados ronda el 0,69 🟦 en una pasada que fue exactamente como se esperaba, y con ella
 * la regla no dejaría subir nunca. La cifra es de simulación y no de este lector —su guarda está en
 * `LevelProgressionTest`, con la izquierda respondida al azar; el `Observer` de los tests no mira el lado
 * y da más de 0,80—, y medir los dos lados de verdad puede moverla (docs/01 🟦).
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
 * - no se sube mientras las dos últimas pasadas que cuentan en el nivel **y dejaron tasa** estén por
 *   debajo del 70 % («la progresión se detiene cuando los aciertos caen por debajo del 70 % de forma
 *   sostenida»), y ese 70 % se lee en la tasa de los ensayos que mueven la escalera
 *   ([PassOutcome.staircaseAccuracy]), no en el acierto de la pasada entera;
 * - nunca se baja solo, y nunca pasa del último;
 * - no cuentan las pasadas con el timing no válido ni las paradas por marcados
 *   ([PassOutcome.counts]): sus exposiciones no fueron las pedidas.
 *
 * El corte no es el extremo de la rejilla: la rejilla está hecha para medir —de un fotograma a
 * medio segundo, de dos a doce cifras— y su extremo difícil no lo alcanza nadie al 80 %.
 *
 * **Por qué la segunda condición se lee en la escalera.** Leída en el acierto de la pasada, en el campo
 * visual bloqueaba siempre a la primera: los ensayos de la derecha mueven la escalera y convergen al
 * 80 %, y el cuarto de la izquierda se conjetura cerca del azar 🟦, así que la media queda alrededor del
 * 0,69 🟦 —por debajo del corte— en una pasada normal, y el nivel no subía aunque el umbral llegara. Leída
 * en la tasa de la escalera, una pasada por debajo del 70 % está atascada en el extremo fácil, lejos del
 * corte, y no subiría de todos modos: la condición casi nunca bloquea a la primera, y su efecto es
 * [DrillLevelVerdict.stalled], que la pantalla enseña con esa cifra y no con la de la pasada.
 *
 * Una pasada **sin ninguna** tasa de escalera no entra en la ventana de la parada: no detiene, y tampoco
 * borra la parada que dejaron las anteriores. Lo que no se midió no pesa en el veredicto en ningún
 * sentido (docs/00 P1).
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
        // la ventana de la parada son las dos últimas pasadas **medidas**: una sin ningún ensayo que mueva
        // la escalera no tiene tasa, así que ni detiene ni tapa la parada que dejaron las anteriores
        val rates = here.mapNotNull { it.staircaseAccuracy }.takeLast(config.stallPasses)
        val stalled = rates.size == config.stallPasses && rates.all { it < config.stallAccuracy }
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
