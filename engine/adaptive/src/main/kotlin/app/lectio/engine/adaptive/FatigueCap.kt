package app.lectio.engine.adaptive

import kotlin.math.roundToInt

/** Las dos escalas de fatiga que entran al motor (docs/03 §2.6), 0..10. */
data class FatigueSample(
    val visualFatigue: Int,
    val mentalFatigue: Int,
) {
    init {
        require(visualFatigue in SCALE && mentalFatigue in SCALE) { "la fatiga va de 0 a 10: $this" }
    }

    private companion object {
        val SCALE = 0..10
    }
}

/** Lo que la fatiga hace con la propuesta (docs/04 §6.4). */
enum class FatigueLimit {
    /** Vía libre. */
    NONE,

    /** No subir: la propuesta no pasa de la velocidad actual. */
    HOLD,

    /** Frenar: la propuesta no pasa del 90 % de la velocidad actual. */
    BRAKE,
}

/**
 * El resultado de modular por fatiga: el WPM que queda y el tope que había, si había. Que el tope
 * recortara de verdad la propuesta lo sabe quien la hizo, comparando [wpm] con ella.
 */
data class FatigueDecision(
    val wpm: Int,
    val limit: FatigueLimit,
    /** El tope en WPM cuando [limit] no es [FatigueLimit.NONE]; es lo que guarda `AdaptiveState.fatigueCap`. */
    val cap: Int?,
)

/** Lo que la racha de fatiga visual propone (docs/10 §137, c escalando a d). Propone; no bloquea. */
enum class FatigueAdvice {
    NONE,

    /** Tres sesiones seguidas con fatiga visual por encima de 7: acortar la sesión antes que bajar la velocidad. */
    SHORTEN_SESSION,

    /** Seis (🟦: §137 dice «si continúa», sin cifra): dos días sin entrenar. */
    REST_TWO_DAYS,
}

/**
 * Modulación por fatiga de docs/04 §6.4. La fatiga no es un adorno del cuestionario: es una
 * variable de control.
 */
object FatigueCap {

    /**
     * La propuesta [proposedWpm] pasada por la media de las tres últimas muestras. **Las dos ramas
     * limitantes se miden contra la velocidad actual, no contra la propuesta**: sin [currentWpm],
     * «no subir» devolvía la propuesta tal cual, igual que «vía libre», y «frenar» dejaba pasar una
     * subida si la propuesta superaba en más de un 11 % a la actual.
     *
     * @param recent las muestras recientes, la más nueva al final. Vacía, vía libre: la media de
     *   una lista vacía es NaN, y NaN no es «sin fatiga».
     */
    fun apply(
        recent: List<FatigueSample>,
        currentWpm: Int,
        proposedWpm: Int,
        config: AdaptiveConfig,
    ): FatigueDecision {
        if (recent.isEmpty()) return FatigueDecision(proposedWpm, FatigueLimit.NONE, null)
        val last3 = recent.takeLast(RECENT_SESSIONS)
        val visual = last3.map { it.visualFatigue }.average()
        val mental = last3.map { it.mentalFatigue }.average()
        return when {
            visual >= config.fatigueBrakeAt || mental >= config.fatigueBrakeAt -> {
                val cap = (currentWpm * config.fatigueBrakeFactor).roundToInt()
                FatigueDecision(minOf(proposedWpm, cap), FatigueLimit.BRAKE, cap)
            }
            visual >= config.fatigueHoldAt || mental >= config.fatigueHoldAt ->
                FatigueDecision(minOf(proposedWpm, currentWpm), FatigueLimit.HOLD, currentWpm)
            else -> FatigueDecision(proposedWpm, FatigueLimit.NONE, null)
        }
    }

    /**
     * La racha de sesiones seguidas cuya fatiga visual **supera** `fatigueStreakAbove` tras
     * [sample] (docs/10 §137: «supera 7», así que un 7 no cuenta). Una sesión sin muestra la
     * corta: tres sesiones seguidas con fatiga alta tienen que estar medidas, no supuestas.
     */
    fun nextStreak(
        previousStreak: Int,
        sample: FatigueSample?,
        config: AdaptiveConfig,
    ): Int = if (sample != null && sample.visualFatigue > config.fatigueStreakAbove) previousStreak + 1 else 0

    /** docs/10 §137: a las tres, acortar; a las seis, descansar. */
    fun advice(
        streak: Int,
        config: AdaptiveConfig,
    ): FatigueAdvice = when {
        streak >= config.fatigueRestStreak -> FatigueAdvice.REST_TWO_DAYS
        streak >= config.fatigueShortenStreak -> FatigueAdvice.SHORTEN_SESSION
        else -> FatigueAdvice.NONE
    }

    /**
     * Si la fatiga sube (docs/04 §6.5, punto 4): la media visual **o** la mental de las tres
     * últimas por encima de la de las tres anteriores. Con menos de seis muestras no se sabe.
     */
    fun rising(recent: List<FatigueSample>): Boolean {
        if (recent.size < 2 * RECENT_SESSIONS) return false
        val last = recent.takeLast(RECENT_SESSIONS)
        val before = recent.dropLast(RECENT_SESSIONS).takeLast(RECENT_SESSIONS)
        return last.map { it.visualFatigue }.average() > before.map { it.visualFatigue }.average() ||
            last.map { it.mentalFatigue }.average() > before.map { it.mentalFatigue }.average()
    }

    /** Las «tres últimas» de §6.4. */
    const val RECENT_SESSIONS = 3
}
