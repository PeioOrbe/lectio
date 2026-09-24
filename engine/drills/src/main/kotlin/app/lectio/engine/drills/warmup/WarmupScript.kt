package app.lectio.engine.drills.warmup

import kotlin.math.PI
import kotlin.math.sin

/** Las tres partes del calentamiento (docs/10 §121d), en su orden. */
enum class WarmupPart {
    /** Seguir con la mirada un punto que se mueve despacio. */
    SMOOTH_PURSUIT,

    /** Mirar lejos y volver a la pantalla, alternando. */
    FOCUS_SHIFT,

    /** Cerrar los ojos despacio y abrirlos, a conciencia. */
    BLINKING,
}

/** La consigna que la pantalla enseña en cada momento. */
enum class WarmupCue {
    FOLLOW_DOT,
    LOOK_FAR,
    LOOK_NEAR,
    CLOSE_EYES,
    OPEN_EYES,
}

/** Una posición en el rectángulo normalizado [0, 1] × [0, 1]; la pantalla la lleva a su superficie. */
data class DotPosition(
    val x: Double,
    val y: Double,
)

/**
 * Los números del calentamiento. Todos 🟦 salvo la duración total (docs/10 §120 b+d: 2 min en la
 * sesión completa, 1 en la corta).
 *
 * @property pursuitShare, [focusShare] la parte de la duración de cada tramo; el parpadeo se queda
 *   con el resto. La mitad para el seguimiento, que es lo único que se mueve, y el resto repartido.
 * @property pursuitPeriodXMillis, [pursuitPeriodYMillis] los periodos de la figura de Lissajous
 *   (8 s y 6 s, razón 4:3). Con [pursuitAmplitude] 0,4 del rectángulo, la velocidad máxima es de
 *   0,31 anchos por segundo en horizontal y 0,42 altos en vertical: en una superficie de 65 × 140 mm
 *   a 35 cm, unos 3,3 °/s y 9,5 °/s, por debajo de los ≈ 30 °/s que el seguimiento suave sigue sin
 *   sacadas.
 * @property focusSwitchMillis cada cuánto cambia la consigna de lejos a cerca (6 s).
 * @property blinkClosedMillis, [blinkCycleMillis] un parpadeo consciente: 1 s con los ojos
 *   cerrados de cada 4.
 */
data class WarmupConfig(
    val totalMillis: Long,
    val pursuitShare: Double = 0.5,
    val focusShare: Double = 0.3,
    val pursuitPeriodXMillis: Long = 8_000,
    val pursuitPeriodYMillis: Long = 6_000,
    val pursuitAmplitude: Double = 0.4,
    val focusSwitchMillis: Long = 6_000,
    val blinkClosedMillis: Long = 1_000,
    val blinkCycleMillis: Long = 4_000,
) {
    init {
        require(totalMillis > 0) { "un calentamiento sin duración" }
        require(pursuitShare > 0.0 && focusShare > 0.0 && pursuitShare + focusShare < 1.0) { "reparto no válido" }
        require(pursuitAmplitude > 0.0 && pursuitAmplitude <= MAX_AMPLITUDE) { "el punto se saldría del rectángulo" }
        require(pursuitPeriodXMillis > 0 && pursuitPeriodYMillis > 0) { "periodos no válidos" }
        require(focusSwitchMillis > 0) { "turno de foco no válido" }
        require(blinkClosedMillis in 1 until blinkCycleMillis) { "parpadeo no válido" }
    }

    private companion object {
        const val MAX_AMPLITUDE = 0.5
    }
}

/**
 * El guion del calentamiento visual (docs/07 §7.1 bloque 1, docs/10 §120 b+d y §121d): seguimiento
 * suave de un punto, cambios de foco cerca/lejos y parpadeo consciente, en ese orden. Es higiene
 * visual antes de forzar la vista, y así se presenta: **no se mide nada** y no se dice que mejore
 * nada. Todo es función pura del tiempo transcurrido en nanosegundos (el de los fotogramas), sin
 * estado: la pantalla pregunta en cada fotograma qué toca.
 *
 * Las lecturas que la pantalla hace en cada fotograma —[partAt], [cueAt], [dotX] y [dotY]— no
 * asignan memoria (.claude/rules/engine.md); [dotAt] devuelve un objeto y es para lo demás.
 */
class WarmupScript(val config: WarmupConfig) {
    /** La duración total, en nanosegundos. */
    val totalNanos: Long = config.totalMillis * NANOS_PER_MILLI

    /** Dónde termina cada parte, en el orden de [WarmupPart], desde el comienzo del calentamiento. */
    private val ends = LongArray(PARTS.size).also { ends ->
        val pursuit = (totalNanos * config.pursuitShare).toLong()
        val focus = (totalNanos * config.focusShare).toLong()
        ends[WarmupPart.SMOOTH_PURSUIT.ordinal] = pursuit
        ends[WarmupPart.FOCUS_SHIFT.ordinal] = pursuit + focus
        ends[WarmupPart.BLINKING.ordinal] = totalNanos
    }

    /** Duración de cada parte, en nanosegundos, en el orden de [WarmupPart]. Suman [totalNanos]. */
    val partNanos: List<Long> = PARTS.map { part -> ends[part.ordinal] - startOf(part) }

    /** Dónde empieza cada parte, desde el comienzo del calentamiento. */
    fun startOf(part: WarmupPart): Long = if (part.ordinal == 0) 0L else ends[part.ordinal - 1]

    /** La parte en curso en [elapsedNanos]; null antes de empezar o al terminar. */
    fun partAt(elapsedNanos: Long): WarmupPart? {
        val index = if (elapsedNanos < 0) -1 else ends.indexOfFirst { elapsedNanos < it }
        return PARTS.getOrNull(index)
    }

    /** Si el calentamiento ya terminó en [elapsedNanos]. */
    fun isFinished(elapsedNanos: Long): Boolean = elapsedNanos >= totalNanos

    /** La consigna en [elapsedNanos]; null fuera del calentamiento. */
    fun cueAt(elapsedNanos: Long): WarmupCue? {
        val part = partAt(elapsedNanos) ?: return null
        val local = elapsedNanos - startOf(part)
        return when (part) {
            WarmupPart.SMOOTH_PURSUIT -> WarmupCue.FOLLOW_DOT
            WarmupPart.FOCUS_SHIFT -> focusCue(local)
            WarmupPart.BLINKING -> blinkCue(local)
        }
    }

    /** Lejos y cerca por turnos de `focusSwitchMillis`, empezando por lejos: ya se está mirando cerca. */
    private fun focusCue(local: Long): WarmupCue {
        val turn = local / (config.focusSwitchMillis * NANOS_PER_MILLI)
        return if (turn % 2 == 0L) WarmupCue.LOOK_FAR else WarmupCue.LOOK_NEAR
    }

    /** Ojos cerrados al principio de cada ciclo, abiertos el resto. */
    private fun blinkCue(local: Long): WarmupCue {
        val inCycle = local % (config.blinkCycleMillis * NANOS_PER_MILLI)
        return if (inCycle < config.blinkClosedMillis * NANOS_PER_MILLI) WarmupCue.CLOSE_EYES else WarmupCue.OPEN_EYES
    }

    /**
     * Dónde está el punto en [elapsedNanos]: una figura de Lissajous centrada en (0,5; 0,5), que
     * empieza en el centro y no salta nunca (es continua y derivable). Null fuera del seguimiento.
     */
    fun dotAt(elapsedNanos: Long): DotPosition? {
        if (partAt(elapsedNanos) != WarmupPart.SMOOTH_PURSUIT) return null
        return DotPosition(dotX(elapsedNanos), dotY(elapsedNanos))
    }

    /**
     * La coordenada x del punto en [elapsedNanos], en [0, 1], sin asignar memoria. Como [dotY], está
     * definida para cualquier instante: la parte en curso la dice [partAt].
     */
    fun dotX(elapsedNanos: Long): Double = wave(elapsedNanos, config.pursuitPeriodXMillis)

    /** La coordenada y del punto en [elapsedNanos], en [0, 1]; sin asignar memoria. */
    fun dotY(elapsedNanos: Long): Double = wave(elapsedNanos, config.pursuitPeriodYMillis)

    private fun wave(
        elapsedNanos: Long,
        periodMillis: Long,
    ): Double {
        val seconds = elapsedNanos / NANOS_PER_SECOND
        return CENTER + config.pursuitAmplitude * sin(2 * PI * seconds * MILLIS_PER_SECOND / periodMillis)
    }

    companion object {
        /** 2 min: el bloque 1 de la sesión completa (docs/07 §7.1, docs/10 §120b). */
        const val FULL_MILLIS = 120_000L

        /** 1 min: la sesión corta (docs/07 §7.2). */
        const val SHORT_MILLIS = 60_000L

        private val PARTS = WarmupPart.entries
        private const val NANOS_PER_MILLI = 1_000_000L
        private const val NANOS_PER_SECOND = 1e9
        private const val MILLIS_PER_SECOND = 1_000.0
        private const val CENTER = 0.5

        /** El de la sesión completa. */
        fun full(): WarmupScript = WarmupScript(WarmupConfig(FULL_MILLIS))

        /** El de la sesión corta. */
        fun short(): WarmupScript = WarmupScript(WarmupConfig(SHORT_MILLIS))
    }
}
