package app.lectio.engine.strength

/**
 * Las series del directo, a medida que llegan las reps (G758): la regla de [SetSegmentation] —una pausa igual o mayor
 * que la congelada cierra la serie, medida desde el `end` de la última rep que entró— aplicada rep a rep, para que la
 * serie se cierre durante la sesión y su descanso pueda preguntar lo dudoso. Uno por sesión y no por conexión: una
 * reconexión sigue con la serie abierta.
 *
 * Una serie sale **en cuanto se sabe cerrada**, y no antes: cuando llega la primera rep de la siguiente, o cuando el
 * PC promete con un `progress` que ya lo ha analizado todo hasta un instante que deja la pausa atrás. **La promesa**
 * (G756, `pc/fuerza/protocol.md` §3.4): las reps llegan en orden de inicio no decreciente, también de una conexión a
 * la siguiente, y después de un `progress` X ninguna empieza antes de X. Con ella, lo que sale de aquí es exactamente
 * lo que daría [SetSegmentation] con todas las reps de la sesión, y una serie que salió ya no cambia: ninguna rep que
 * la cumpla podría haber entrado en ella. Una rep que la rompe se rechaza y se cuenta ([violations]), sin entrar en
 * nada: meterla cambiaría una serie que ya salió, y quizá ya se preguntó. Que con alguna la sesión no pueda ser
 * definitiva lo decide quien lo lee (G759).
 *
 * Lo que **no** hace: no juzga la serie que sale —el ejercicio, las reps y la carga son de [SetJudge]—, no mira la
 * hora de llegada, solo los instantes del vídeo, y no es seguro entre hilos: tiene un solo dueño, el que escribe las
 * series de la sesión.
 *
 * @param pauseMicros la pausa que cierra una serie, en micros del vídeo (`setClosingPauseMillis · 1000`).
 */
class LiveSegmenter(private val pauseMicros: Long) {
    init {
        require(pauseMicros > 0) { "la pausa que cierra una serie tiene que durar algo: $pauseMicros µs" }
    }

    private val open = ArrayList<RepObservation>()

    /** Lo más pronto que puede empezar la rep siguiente sin romper la promesa: la última aceptada o el `progress`. */
    private var earliestStartMicros = Long.MIN_VALUE

    private var finished = false

    /** La serie abierta, en orden de llegada; vacía si no hay ninguna. Es una copia: no cambia con lo que llegue. */
    val openSet: List<RepObservation>
        get() = open.toList()

    /** El mayor `progress` recibido; null si ninguno. */
    var analyzedUpToMicros: Long? = null
        private set

    /** Cuántas reps rompieron la promesa y se rechazaron. */
    var violations: Int = 0
        private set

    /**
     * Una rep que el PC acaba de mandar. Si empieza antes que la última aceptada o antes del último `progress`,
     * rompe la promesa: [RepArrival.Rejected], y no cambia nada más que [violations]. Si no, entra: en la serie
     * abierta si su pausa desde la última que entró es menor que la congelada, y si no, cerrándola y abriendo otra.
     */
    fun onRep(rep: RepObservation): RepArrival {
        checkRunning()
        if (rep.startMicros < earliestStartMicros) {
            violations++
            return RepArrival.Rejected
        }
        earliestStartMicros = rep.startMicros
        val last = open.lastOrNull()
        val closed = if (last != null && rep.startMicros - last.endMicros >= pauseMicros) close() else null
        open.add(rep)
        return RepArrival.Accepted(closed = closed)
    }

    /**
     * Un `progress`: el PC ya no mandará ninguna rep que empiece antes de [analyzedUpToMicros]. Cierra la serie
     * abierta, y la devuelve, si ese instante queda a la pausa o más del `end` de su última rep: ninguna que llegue
     * después puede ser de ella. Uno que no sube del que ya hay no cambia nada, y no es una violación: la promesa la
     * sigue cumpliendo el mayor.
     */
    fun onProgress(analyzedUpToMicros: Long): List<RepObservation>? {
        checkRunning()
        val previous = this.analyzedUpToMicros
        if (previous != null && analyzedUpToMicros <= previous) return null
        this.analyzedUpToMicros = analyzedUpToMicros
        earliestStartMicros = maxOf(earliestStartMicros, analyzedUpToMicros)
        val last = open.lastOrNull()
        return if (last != null && analyzedUpToMicros - last.endMicros >= pauseMicros) close() else null
    }

    /**
     * La sesión paró: cierra la serie abierta y la devuelve, o null si no había ninguna. Después no entra nada más:
     * cualquier otra llamada es un error de quien lo usa ([IllegalStateException]).
     */
    fun finish(): List<RepObservation>? {
        checkRunning()
        finished = true
        return if (open.isEmpty()) null else close()
    }

    private fun checkRunning() {
        check(!finished) { "la sesión ya paró: después de finish() no entra nada" }
    }

    /** La serie abierta, ya cerrada: una copia que nadie vuelve a tocar. */
    private fun close(): List<RepObservation> = open.toList().also { open.clear() }
}

/** Lo que pasó con una rep que llegó al [LiveSegmenter]. */
sealed interface RepArrival {
    /** Entró: en la abierta o abriendo una nueva. [closed] es la serie que su llegada cerró, si cerró alguna. */
    data class Accepted(val closed: List<RepObservation>?) : RepArrival

    /** Rompe la promesa: empieza antes que la última rep aceptada o antes del último progress. No entra en nada. */
    data object Rejected : RepArrival
}
