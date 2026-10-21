package app.lectio.domain.strength

import app.lectio.engine.strength.LiveSegmenter
import app.lectio.engine.strength.LoadReading
import app.lectio.engine.strength.RepArrival
import app.lectio.engine.strength.RepObservation

/**
 * Lo que hace cada evento del PC con lo detectado de una sesión, **el mismo para el directo y para la pasada del
 * fichero** (capa C, contrato de la capa C1 §3.3; G758): qué analizador manda ([gate]), qué rep entra y qué serie
 * cierra ([segmenter]) y qué lectura de los discos se usa. Antes vivía dentro de [LiveMachine]; salió de ahí, sin
 * cambiar lo que hace, para que `ApplyFilePass` pase los eventos de la grabación entera por las mismas reglas y no por
 * una copia de ellas, que con el tiempo se separaría.
 *
 * - **El analizador**: el primero de la sesión es el suyo, y quien llama lo apunta si llegó antes de parar
 *   ([FeedStep.adopt]); otro es un conflicto, y desde ahí no se usa nada ([DetectionGate]).
 * - **Una rep**, por el segmentador, uno para toda la sesión: si entra, cuenta ([FeedStep.counted]), y la que abre una
 *   serie nueva cierra la anterior ([FeedStep.closed]); la que rompe la promesa del `progress` no entra en nada, y la
 *   cuenta el segmentador.
 * - **Una lectura de los discos**: a [readings] si no es de antes del último `progress`; si lo es, rompe la promesa
 *   igual que una rep, y se cuenta en [lateReadings].
 * - **Un `progress`** cierra la serie abierta si deja la pausa atrás.
 * - Un mensaje malformado se cuenta; el `ack` final no dice nada de lo detectado.
 *
 * **Lo que no hace**: no juzga ni escribe ninguna serie —eso es de quien la usa, con `SetJudge`—, y no es segura entre
 * hilos: tiene un solo dueño, el actor de la sesión en vivo o la pasada del fichero.
 *
 * @param readings donde van las lecturas que se usan, en orden de llegada: en el directo, las de [LiveCore], que son
 *   con las que juzga y contesta.
 */
internal class DetectionFeed(
    pauseMicros: Long,
    private val readings: MutableList<LoadReading>,
) {
    val segmenter = LiveSegmenter(pauseMicros)
    val gate = DetectionGate()

    /** Las lecturas que rompieron la promesa del `progress`: las reps que la rompen las cuenta el segmentador. */
    var lateReadings = 0
        private set

    /** Lo que rompió la promesa del PC: reps y lecturas de antes del último `progress`. */
    val violations: Int
        get() = segmenter.violations + lateReadings

    /**
     * [event], llegado por [connection]. Con la sesión ya parada ([finished]), un evento de detección no entra en nada
     * —un vaciado tardío— y el analizador no se apunta, aunque el de una conexión se siga anotando.
     */
    fun onEvent(
        connection: Int,
        event: PcEvent,
        finished: Boolean,
    ): FeedStep = when (event) {
        is PcEvent.Analyzer -> FeedStep(adopt = event.takeIf { gate.analyzer(connection, event) && !finished })
        is PcEvent.Malformed -> NOTHING.also { gate.countMalformed() }
        is PcEvent.FinalAck -> NOTHING
        is PcEvent.Rep, is PcEvent.Load, is PcEvent.Progress ->
            if (!finished && gate.admits(connection)) detect(event) else NOTHING
    }

    private fun detect(event: PcEvent): FeedStep = when (event) {
        is PcEvent.Rep -> when (val arrival = segmenter.onRep(event.rep)) {
            is RepArrival.Accepted -> FeedStep(closed = arrival.closed, counted = event.rep)
            RepArrival.Rejected -> NOTHING
        }
        is PcEvent.Load -> NOTHING.also {
            if (segmenter.promisedPast(event.reading)) lateReadings++ else readings += event.reading
        }
        is PcEvent.Progress -> FeedStep(closed = segmenter.onProgress(event.analyzedUpToMicros))
        else -> NOTHING
    }

    private companion object {
        val NOTHING = FeedStep()
    }
}

/**
 * Lo que pasó con un evento en [DetectionFeed], en el orden en que hay que hacerlo: apuntar el analizador, cerrar la
 * serie y contar la rep.
 *
 * @property adopt el primer analizador de la sesión, llegado antes de parar: hay que apuntarlo en su fila.
 * @property closed la serie que este evento cerró, con sus reps en orden de inicio.
 * @property counted la rep que entró.
 */
internal class FeedStep(
    val adopt: PcEvent.Analyzer? = null,
    val closed: List<RepObservation>? = null,
    val counted: RepObservation? = null,
)

/**
 * Si [reading] es de antes del último `progress`, que rompe la promesa (`protocol.md` §3.4) igual que una rep: podría
 * ser la de una serie ya juzgada, y meterla cambiaría lo que esa serie tendría que haber leído. No entra en nada, como
 * la rep que la rompe; una justo en el `progress` la cumple.
 */
private fun LiveSegmenter.promisedPast(reading: LoadReading): Boolean =
    analyzedUpToMicros?.let { reading.atMicros < it } == true
