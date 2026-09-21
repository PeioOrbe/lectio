package app.lectio.engine.adaptive

import app.lectio.core.model.SessionConfigSnapshot
import kotlin.math.roundToInt

/**
 * Por qué el objetivo cambió, o no. Es lo que el resumen explica al usuario («440 porque llevas
 * tres sesiones por encima del 85 %», docs/07 §7.4): datos, y la interfaz pone las palabras.
 */
enum class AdjustmentReason {
    /** Sin comprensión medida no hay base para mover nada (docs/04 §6.3); solo se actualiza la fatiga. */
    NOT_MEASURED,

    /**
     * Reglas de §6.3: comprensión alta en `sessionsBeforeIncrease` sesiones seguidas. La subida
     * consume la racha: la cuarta sesión alta seguida vuelve a contar desde una.
     */
    RULE_INCREASE,

    /** Reglas de §6.3: entre los dos umbrales. */
    RULE_HOLD,

    /** Reglas de §6.3: por debajo del umbral de bajar. */
    RULE_DECREASE,

    /** La curva psicométrica manda (§6.2): el objetivo es la velocidad sostenible. */
    CURVE,

    /** La curva propuso más del tope entre sesiones (docs/10 §88b) y se recortó. */
    CURVE_CAPPED,

    /**
     * La curva gobierna, pero no ha visto leer más deprisa y el lector lleva `sessionsBeforeIncrease`
     * sesiones con comprensión bruta por encima del umbral de subida: el objetivo sube el
     * `increasePercent` de §6.3 por encima de lo que la curva propone, para que la curva vea esa
     * velocidad y pueda moverse (`AdaptiveConfig.exploreOnHighStreak`). Como [RULE_INCREASE],
     * consume la racha. Sigue bajo el tope entre sesiones, el de fatiga y `maxWpm`. 🟦 No es un
     * motivo de docs/04 §6.3 sino un añadido de la app, y con el interruptor apagado, como está, el
     * controlador no lo produce.
     */
    CURVE_EXPLORE,

    /** La fatiga impidió subir (§6.4). */
    FATIGUE_HOLD,

    /** La fatiga frenó (§6.4). */
    FATIGUE_BRAKE,

    /** Tras un sondeo, el objetivo vuelve a la velocidad sostenible (§6.5). */
    PROBE_RESULT,

    /**
     * La curva gobierna pero su asíntota queda por debajo del objetivo: ninguna velocidad lo
     * alcanza (`sustainableWpm` = 0, docs/04 §6.2), y leer más despacio tampoco. El objetivo lo
     * mueven las reglas de §6.3 con la comprensión bruta de la sesión —`targetBefore` y
     * `targetAfter` dicen qué hicieron— y, tras un sondeo, se mantiene. No hay velocidad
     * sostenible que enseñar.
     */
    TARGET_UNREACHABLE,

    /**
     * El controlador **nunca** lo produce. Es lo que el dominio enseña cuando relee un ajuste
     * guardado cuyo motivo, escrito por su nombre como `scoreFormulaId` guarda un id, esta versión
     * no conoce: una fase que renombre un motivo deja las filas antiguas con el nombre viejo, y un
     * resumen que no se puede volver a abrir es peor que uno que dice «esto no se interpreta». Lo
     * que sí se entiende de esa fila, `targetBefore → targetAfter`, se enseña igual.
     */
    UNKNOWN,
}

/** Lo que proponen las reglas: el objetivo y su motivo. */
data class RuleDecision(
    val targetWpm: Int,
    val reason: AdjustmentReason,
)

/**
 * Las reglas sencillas de docs/04 §6.3, la red de seguridad hasta que el bucket tiene las
 * observaciones que la curva necesita (docs/10 §87b). Los umbrales se leen del snapshot de la
 * sesión que acaba de terminar, no de los ajustes actuales: así el ajuste es reproducible después.
 */
object FallbackRules {

    /**
     * El objetivo siguiente a partir de [state], que ya lleva la sesión recién terminada en
     * [AdaptiveState.lastComprehension] y en las rachas. Sin ninguna comprensión medida en el
     * bucket, no hay base para mover nada. Es una función pura: quien aplica una subida pone la
     * racha alta a cero ([AdaptiveController]), porque el fragmento de docs/04 §6.3 devuelve un
     * entero y no puede consumirla, y sin consumirla «≥ 90 % en 3 sesiones» subiría un 5 % en
     * cada sesión a partir de la tercera.
     */
    fun adjust(
        state: AdaptiveState,
        snapshot: SessionConfigSnapshot,
    ): RuleDecision {
        val current = state.currentTargetWpm
        val last = state.lastComprehension ?: return RuleDecision(current, AdjustmentReason.NOT_MEASURED)
        return when {
            highStreakReached(state, snapshot) ->
                RuleDecision(increased(current, snapshot), AdjustmentReason.RULE_INCREASE)
            last >= snapshot.comprehensionDecreaseThreshold ->
                RuleDecision(current, AdjustmentReason.RULE_HOLD)
            else ->
                RuleDecision((current * (1 - snapshot.decreasePercent)).roundToInt(), AdjustmentReason.RULE_DECREASE)
        }
    }

    /**
     * El disparador de la subida de §6.3: la racha de sesiones con comprensión **bruta** ≥
     * `comprehensionIncreaseThreshold` —que es lo que [AdaptiveState.consecutiveHighComprehension]
     * cuenta— ha llegado a `sessionsBeforeIncrease`. Es el mismo disparador de la exploración con
     * la curva activa ([AdjustmentReason.CURVE_EXPLORE]): una sola definición, para que las dos
     * capas lean la misma racha con el mismo umbral.
     */
    fun highStreakReached(
        state: AdaptiveState,
        snapshot: SessionConfigSnapshot,
    ): Boolean = state.consecutiveHighComprehension >= snapshot.sessionsBeforeIncrease

    /** La subida de §6.3, `actual · (1 + increasePercent)`, redondeada y sin llevar al paso. */
    fun increased(
        current: Int,
        snapshot: SessionConfigSnapshot,
    ): Int = (current * (1 + snapshot.increasePercent)).roundToInt()
}
