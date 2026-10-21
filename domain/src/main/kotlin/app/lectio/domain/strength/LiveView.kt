package app.lectio.domain.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.StrengthConfigSnapshot
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.engine.strength.LoadDoubt
import app.lectio.engine.strength.LoadHints
import app.lectio.engine.strength.RepObservation

/**
 * Lo que enseña la pantalla de una sesión de fuerza mientras se graba y al terminar (fase 12, contrato de la capa D,
 * §4.2; G816): la fase en que está y todo lo que hace falta para decirla **sin decidir nada en la pantalla**. Lo
 * escribe solo la sesión en vivo ([LiveSession.view]), después de cada cosa que le llega.
 *
 * @property phase en qué está: sin análisis, esperando la primera serie, en una serie, en un descanso o terminada.
 * @property config el congelado de la sesión: la pausa que cierra una serie —«la serie se cerró tras N s sin
 *   repeticiones» se dice con la de **esta** sesión, no con la de los ajustes—, el tope de preguntas de los
 *   descansos, la barra y los discos.
 * @property unreliable las dudas del detector de la sesión pasaron del tope: «poco fiable», en la duda y al terminar.
 * @property bodyWeight el peso corporal vigente al empezar (`BodyWeights.validFor`, leído una vez), que es la carga de
 *   las dominadas; null si no hay ninguno en el plazo congelado —«peso corporal sin introducir»— o si no se pudo leer,
 *   que para la tableta es lo mismo: no sabe ninguno.
 * @property linkDown el enlace con el PC está cortado ahora mismo, o no lo hubo nunca: mientras, no llega nada que
 *   contar, y el recuento sigue desde donde vuelva.
 * @property detectorChanged otra conexión, o la misma, trajo otro analizador: desde ahí no se usa nada de lo que llega,
 *   y lo que había se queda como estaba hasta parar. El registro sale de la pasada del fichero.
 */
data class LiveView(
    val phase: LivePhase,
    val config: StrengthConfigSnapshot,
    val unreliable: Boolean,
    val bodyWeight: BodyWeightRecord?,
    val linkDown: Boolean,
    val detectorChanged: Boolean,
)

/** En qué está una sesión en vivo ([LiveView.phase]). */
sealed interface LivePhase {
    /**
     * Sin PC, o con un PC que no analiza: todavía no llegó ningún analizador. No hay recuento en vivo, y se graba
     * igual.
     */
    data object NoDetection : LivePhase

    /** El PC analiza, y todavía no hay ninguna serie, ni abierta ni cerrada. */
    data object Waiting : LivePhase

    /**
     * Una serie abierta. El recuento es **en curso** y no un resultado, como el WPM del lector (G783).
     *
     * @property orderIndex su puesto en la sesión: 0 la primera.
     * @property reps las que lleva, en orden de llegada; el recuento es cuántas.
     * @property provisional la fila que tendría si se cerrara ahora, **sin escribir nada**: el ejercicio por el voto
     *   de sus reps y la carga por la lectura de su ventana, con las mismas reglas que al cerrarla (`SetJudge`). Una
     *   carga dudosa sale `UNMEASURED` —«carga por confirmar», nunca «leído en los discos»—, con lo que se propone en
     *   `detectedLoadKg`; una leída, `DETECTED`; una con los mismos discos que la serie de barra anterior, `CARRIED`,
     *   con su carga o sin ella; la de las dominadas, `BODY_WEIGHT`, que es [LiveView.bodyWeight].
     * @property loadReasons por qué es dudosa esa carga provisional; vacía si no lo es.
     */
    data class InSet(
        val orderIndex: Int,
        val reps: List<RepObservation>,
        val provisional: StrengthSetRecord,
        val loadReasons: Set<LoadDoubt>,
    ) : LivePhase

    /**
     * Un descanso: el de la última serie cerrada que **era** una serie —una que el usuario dijo que no lo era no corta
     * ningún descanso (`StrengthTotals.isNotASet`)—, que corre hasta que empieza la siguiente.
     *
     * @property set esa serie, con sus reps y con lo que ya se contestó de ella.
     * @property restStartMicros el instante del vídeo en que empezó el descanso: el final de su última rep.
     * @property doubt la que toca enseñar: la primera pendiente **del descanso de esa serie**, en el orden ejercicio,
     *   reps y carga; o, si no tiene ninguna y lleva los mismos discos que una serie anterior sin carga todavía, la de
     *   la carga de esa raíz, si se puso en un descanso; null si no queda ninguna. Las que no cupieron en el tope se
     *   preguntan al terminar.
     */
    data class Rest(
        val set: LiveSet,
        val restStartMicros: Long,
        val doubt: LiveDoubt?,
    ) : LivePhase

    /**
     * La sesión paró: «Sesión terminada».
     *
     * @property sets las series que salieron del directo, en su orden, con sus reps y con lo contestado.
     * @property pending las dudas que quedan por contestar, todas del final, en el orden en que se preguntan: por serie
     *   y, en cada una, ejercicio, reps y carga.
     * @property analyzed si hubo análisis en vivo. Sin él —sin PC, o con uno que no analiza— no hay series que enseñar
     *   y no es que no se hiciera ninguna: «sin analizar».
     */
    data class Ended(
        val sets: List<LiveSet>,
        val pending: List<LiveDoubt>,
        val analyzed: Boolean,
    ) : LivePhase
}

/** Una serie cerrada con sus reps, tal como están escritas: con las respuestas aplicadas a la serie. */
data class LiveSet(
    val set: StrengthSetRecord,
    val reps: List<StrengthRepRecord>,
)

/**
 * Una duda, como se enseña.
 *
 * @property loadReasons por qué es dudosa la carga (`DoubtDraft.loadReasons`), para decirlo al preguntar; vacía en las
 *   que no son de la carga. No se guardan: una sesión en vivo las sabe de las dudas que abrió ella.
 * @property restOrdinal su puesto entre las del detector preguntadas en los descansos de la sesión, de 1 a
 *   `maxRestDoubts`, para decir «pregunta k de N»; null en las del final.
 * @property loadHints lo que se propone en una de la carga además de lo detectado (capa C2a): las alternativas del PC
 *   y la carga de la serie de barra anterior. null sin pistas —en las que no son de la carga, tras la pasada del
 *   fichero o con la sesión leída de la base—, y entonces la pregunta lleva los botones de siempre.
 * @property alsoForSetNumbers en una de la carga, los números en la sesión de las series arrastradas sin carga de su
 *   tramo (`LoadRuns.followers`), que toman lo que se conteste: «Series 2 y 3». Vacía en las demás.
 * @property setNumber el número en la sesión de la serie de la duda, para rotularla aunque no sea la del descanso en
 *   que se enseña (la raíz de un tramo que se vuelve a preguntar); null si la serie ya no está.
 */
data class LiveDoubt(
    val doubt: StrengthDoubtRecord,
    val loadReasons: Set<LoadDoubt>,
    val restOrdinal: Int?,
    val loadHints: LoadHints? = null,
    val alsoForSetNumbers: List<Int> = emptyList(),
    val setNumber: Int? = null,
)

/**
 * Lo que suena ([LiveSession.signals]). Los instantes son **del vídeo**, no de la hora de llegada: quien toca el
 * pitido decide si ya es tarde —una reconexión o el vaciado del final traen varios de golpe—, y no hay que tocarlo.
 */
sealed interface LiveSignal {
    /** Una rep aceptada; [endMicros] es su fin. */
    data class RepCounted(val endMicros: Long) : LiveSignal

    /**
     * Una serie cerrada por su pausa: [atMicros] es el fin de su última rep más la pausa congelada, que es cuando se
     * supo cerrada. La que cierra la parada no suena: no la cerró la pausa, y detrás no hay descanso.
     */
    data class SetClosed(val atMicros: Long) : LiveSignal
}

/** Lo que hizo una respuesta ([AnswerStrengthDoubt]). */
sealed interface DoubtAnswer {
    /**
     * Aplicada, con `AnswerRules`.
     *
     * @property set la serie como queda.
     * @property doubt la duda contestada: la que se preguntaba, o la que abrió el usuario al corregir la serie.
     * @property moot las de la misma serie que dejaron de tener sentido (`MOOT`): las reps y la carga de lo que «no era
     *   una serie», o la carga de lo que resultó ser de dominadas.
     * @property opened las que abrió la respuesta: la de la carga de unas dominadas que eran de barra. Del detector con
     *   la sesión en vivo, y del usuario sin ella, que no tiene las lecturas (`LiveCore`, L2-3).
     */
    data class Applied(
        val set: StrengthSetRecord,
        val doubt: StrengthDoubtRecord,
        val moot: List<StrengthDoubtRecord>,
        val opened: List<StrengthDoubtRecord>,
    ) : DoubtAnswer

    /** La duda ya no estaba pendiente, o no es de esa sesión: un segundo toque, o una que ya se cerró. No hizo nada. */
    data object NotPending : DoubtAnswer

    /** La serie no es de esa sesión: no hizo nada. */
    data object NoSuchSet : DoubtAnswer
}
