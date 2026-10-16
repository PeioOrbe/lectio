package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepSkipReason
import app.lectio.core.model.StepStatus
import app.lectio.engine.metrics.Comprehension
import app.lectio.engine.metrics.RetentionGroup
import app.lectio.engine.metrics.RetentionTiming
import app.lectio.engine.metrics.RetentionWindows
import app.lectio.engine.metrics.ScoredItem
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.first

/*
 * La tarjeta de retención del panel: la curva de olvido de docs/07 §8.2, con su **denominador**.
 *
 * Lo que esta tarjeta tiene que hacer bien, porque es donde P1 se juega algo (docs/00):
 *
 * - **El eje es el retraso efectivo**, y sale de dos sitios distintos porque los puntos vienen de dos
 *   tablas. En la inmediata y los diez minutos, `answer.answeredAt` menos el `completedAt` del paso de
 *   lectura. En las dos diferidas, `RetentionWindows.effectiveDelay`, porque `retention_probe` **no tiene
 *   `answeredAt`** y la resta sola daría lo que se tardó de más sobre la cita: una sonda de 7 días
 *   respondida puntual daría 0 y todos los puntos diferidos se apilarían en el origen. Los tres retrasos
 *   que los documentos llaman «real» están distinguidos en el KDoc de `RetentionTiming`; esta tarjeta no
 *   vuelve a derivar ninguno.
 * - **Una sonda respondida sin nada que puntuar es «sin medir» y no desaparece** (G303,
 *   `RetentionCurvePoint.Unscored`), y una sonda sin responder no es un cero (docs/06 §7).
 * - **Con omisiones, una curva dibujada solo con los supervivientes está sesgada.** Por eso el tipo no
 *   deja expresar una media sin su censo: [RetentionMean] lleva dentro el [RetentionCensus], y la única
 *   forma de llegar a la media es por [RetentionWindowSeries.Measurable.mean], que la construye con él.
 * - **Dos ventanas vacías no dicen lo mismo**, y por eso [RetentionWindowSeries] es un sellado de tres
 *   casos: se puede medir y aún no hay nada, no se ha pedido nunca, o el reparto de ítems **no llega al
 *   suelo** de G51 y esa ventana no va a dar un punto jamás. «Aún no hay datos» y «con este reparto no
 *   puede haber datos» son cosas distintas, y enseñarlas igual es callar lo segundo (docs/07 §8.3: el
 *   panel no oculta lo incómodo; docs/00 P1).
 * - **Y el error simétrico es el mismo error**: decir «esta ventana no puede medir» de una que sí puede es
 *   igual de falso. Por eso el tercer caso se decide por lo que la ventana **puede recibir** —el reparto,
 *   [itemCeilingOf]— y no por lo que se haya respondido: un paso del par enseña 3 de 6 ítems **a
 *   propósito** (docs/06 §7), y leer esos tres como el techo de la ventana inmediata la declaraba incapaz
 *   de medir cuando una lectura normal le da seis. Los recuentos de una respuesta ya no están en el tipo
 *   con el que se decide ([Answered]), para que la inferencia no se pueda volver a escribir.
 * - **Una sonda respondida tras releer su trozo en páginas no es un punto** (fase 11, G596): la respuesta
 *   mediría también la relectura. Sale de la curva y se queda contada en el censo, que lo dice
 *   ([RetentionCensus.rereadInPages], [rereadInPages]). **Solo las sondas**, las dos ventanas con cita: la
 *   inmediata y los diez minutos no miran relecturas, y por qué está en `LoadRetentionCard.unscheduledWindow`.
 *
 * Lo que **no** hace: corregir por azar. Las comprensiones de aquí son **brutas** (docs/04 §7.1), la misma
 * escala que `session.comprehension` y que `retention_probe.score`.
 */

/**
 * Un punto de la curva de olvido: un retraso **con su comprensión**, que es lo único que se puede dibujar.
 *
 * @property group la ventana y si la respuesta llegó fuera de plazo, juntos: la etiqueta de la ventana sola
 *   miente («24 h» de una respuesta que llegó a las 40 h), y por eso `RetentionGroup` no se puede pedir a
 *   medias.
 * @property effectiveDelay el retraso desde el fin de la lectura hasta la respuesta. **Nunca el nominal de
 *   la ventana** (docs/07 §8.2).
 * @property comprehensionRaw 0..1 brutos.
 * @property probeId la sonda de la que sale, en las dos ventanas con cita; null en las dos sin cita, cuyos
 *   puntos salen de `answer` y no de `retention_probe`.
 */
data class RetentionPoint(
    val group: RetentionGroup,
    val effectiveDelay: Duration,
    val comprehensionRaw: Double,
    val sessionId: String,
    val probeId: String? = null,
)

/**
 * El **denominador** de una ventana: cuántas se pidieron y qué fue de ellas. Sin esto, una media de los
 * supervivientes se lee como la media de todas.
 *
 * **No hay censo de ceros**: [requested] no tiene valor por defecto y el `init` lo exige positivo. Un censo
 * con el denominador a cero no es un denominador —es la ventana que no se ha pedido, y esa es
 * [RetentionWindowSeries.NeverAsked], que no lleva censo—, y mientras se pudo construir, el tipo no cerraba
 * el agujero que su KDoc decía cerrar: [RetentionWindowSeries.Measurable] admitía una media sin
 * denominador.
 *
 * **Qué es de la ventana y qué es de la fila.** Una ventana con cita tiene dos filas —dentro y fuera de
 * plazo— y una cita **no llega tarde**: tarde llega la respuesta. Así que:
 * - de la **ventana**, iguales en las dos filas y por tanto **no se suman**: [requested], [notified],
 *   [elapsedWithoutNotice], [excludedFromAnalysis] y [reach];
 * - de la **fila**: [answered], [inCount], [unscored], [late] y [withoutKnownDelay], que describen
 *   exactamente las respuestas de las que sale su media.
 *
 * @property requested cuántas pruebas se llegaron a pedir. En las dos con cita, las citas **ya cumplidas**
 *   que se le pidieron al lector: respondidas ([ElapsedProbe.Answered]) o avisadas y sin responder
 *   ([ElapsedProbe.Skipped]). Una cita de la semana que viene no es una omisión (docs/10 §96d) y una que
 *   venció sin que nadie avisara **no se le pidió a nadie**: esa va en [elapsedWithoutNotice]. En las dos
 *   sin cita, las que la sesión preguntó o dejó por preguntar ([wasAsked]).
 * @property notified de las pedidas, a cuántas se avisó. **null = esa ventana no se avisa**: la inmediata
 *   la responde el lector al terminar el paso y la de diez minutos la sirve la propia sesión con el
 *   reparto 3 + 3, así que no hay notificación de la que hablar. Hoy es 0 en las dos diferidas, porque de
 *   fábrica no hay hora de aviso (docs/10 §141b) y ninguna fila lleva `notifiedAt`.
 * @property elapsedWithoutNotice citas cumplidas que **nadie avisó y nadie respondió**
 *   ([ElapsedProbe.NeverNotified]): no están en [requested] porque no se le pidieron a nadie, y dicen algo
 *   de la app y no del lector (G302). Hoy son **todas** las de las dos ventanas diferidas, por §141b. **0
 *   en las dos sin cita**: no hay citas que puedan vencer sin aviso.
 * @property answered cuántas se respondieron, **midieran algo o no**.
 * @property inCount de las respondidas, cuántas quedaron por debajo del suelo de cuatro ítems (G51): su
 *   resultado **es el dato** y se enseña como recuento —«2 de 3»— y no como porcentaje, así que no está en
 *   la curva, y **no es «sin medir»**, que es la distinción de [DashboardReading.Counted] y de
 *   [LeftOutReadings.inCount]. Los tres ítems de un paso del par son el caso normal (docs/06 §7). **0 en
 *   las dos con cita**, y no porque no pase: `retention_probe` no guarda cuántos ítems tenía la sonda, así
 *   que una sonda por debajo del suelo llega aquí con su puntuación y se cuenta —y se dibuja— como
 *   cualquier otra. Distinguirla pediría el recuento en la fila, que es un cambio de esquema.
 * @property unscored de las respondidas, cuántas **no midieron nada**: sin puntuación que leer. Es «sin
 *   medir» y **no un cero**; no están en la curva y están aquí.
 * @property late de las respondidas, cuántas llegaron pasada la ventana de gracia
 *   (`RetentionWindows.graceLimit`, el 25 % del nominal). **No se descartan** (docs/10 §95b): van en su
 *   propio grupo, con su retraso real, y por eso en la fila «fuera de plazo» esto vale lo que [answered] y
 *   en la otra 0.
 * @property withoutKnownDelay respondidas y **sin plazo que poner en el eje**: sin `answeredAt` (las filas
 *   anteriores a la v7) o sin `completedAt` de la lectura. Un retraso de cero sería una medida inventada.
 *   0 en las dos con cita: el retraso efectivo de una sonda respondida sale siempre de su cita.
 * @property excludedFromAnalysis pedidas cuya lectura o cuya sesión está fuera del análisis: se midieron y
 *   no entran en la curva (G57). Es de la **ventana** y no de la fila porque una sonda de una sesión
 *   excluida no está en la curva, así que no tiene fila: no se sabe si habría llegado tarde.
 * @property reach **hasta dónde llegan estos recuentos**. En las dos ventanas con cita salen de las citas
 *   cumplidas, y esa consulta va acotada: si se llenó el límite, esto es [CensusReach.Capped] **con el
 *   límite y el corte dentro** y cada recuento es un mínimo. Quien lo enseñe tiene que decirlo, y por eso
 *   no es un `Boolean`: un denominador acotado presentado como el denominador infla la tasa de respuesta, y
 *   «acotado» sin decir desde cuándo no se puede escribir en la pantalla.
 * @property rereadInPages pedidas y respondidas **después de releer su trozo en páginas** ([rereadInPages],
 *   G596): no entran en la curva, porque la respuesta mediría también la relectura, y la tarjeta lo dice.
 *   Como [excludedFromAnalysis], es de la **ventana** y no de la fila —una sonda que no está en la curva no
 *   tiene fila— y se cuenta solo entre las que no están ya fuera del análisis, para que una sonda no salga
 *   dos veces. Siguen en [requested]: se pidieron y se respondieron, y sacarlas del denominador las haría
 *   pasar por no pedidas. 0 en las dos ventanas sin cita, que no son sondas y no miran relecturas: el
 *   porqué, en `LoadRetentionCard.unscheduledWindow`.
 */
@Suppress("LongParameterList") // un recuento por casilla: juntarlos en un tipo escondería cuál falta
data class RetentionCensus(
    val requested: Int,
    val notified: Int? = null,
    val elapsedWithoutNotice: Int = 0,
    val answered: Int = 0,
    val inCount: Int = 0,
    val unscored: Int = 0,
    val late: Int = 0,
    val withoutKnownDelay: Int = 0,
    val excludedFromAnalysis: Int = 0,
    val reach: CensusReach = CensusReach.Complete,
    val rereadInPages: Int = 0,
) {
    init {
        require(requested > 0) {
            "un censo de $requested pedidas no es un denominador: una ventana sin nada pedido es NeverAsked"
        }
        require(elapsedWithoutNotice >= 0) { "citas vencidas sin aviso: $elapsedWithoutNotice" }
        require(answered in 0..requested) { "$answered respondidas de $requested pedidas" }
        // una propiedad nullable no se compara sin ligarla: «esta ventana no se avisa» es null y no un 0
        val avisadas = notified
        require(avisadas == null || avisadas in 0..requested) { "$avisadas avisadas de $requested pedidas" }
        require(excludedFromAnalysis in 0..requested) {
            "$excludedFromAnalysis fuera del análisis de $requested pedidas"
        }
        require(inCount in 0..answered && unscored in 0..answered) {
            "de $answered respondidas, $inCount en recuento y $unscored sin medir"
        }
        require(late in 0..answered && withoutKnownDelay in 0..answered) {
            "de $answered respondidas, $late fuera de plazo y $withoutKnownDelay sin plazo conocido"
        }
        require(rereadInPages in 0..requested) { "$rereadInPages releídas en páginas de $requested pedidas" }
    }
}

/**
 * Hasta dónde llega un [RetentionCensus].
 *
 * Existe porque el censo de las ventanas diferidas sale de una consulta **acotada**
 * ([RetentionRepository.elapsedProbes], que exige un límite positivo), y un recuento acotado que se lee
 * como el total miente en la dirección cómoda: enseña mejor tasa de respuesta de la que hubo. La otra
 * salida —una consulta de recuento sin límite— pedía una función más en el puerto de la retención, y se
 * descarta a favor de que **el tipo lo diga**: quien pinta la tarjeta no puede leer el número sin ver al
 * lado si es un total o un mínimo, y desde cuándo cuenta.
 *
 * Las ventanas **sin** cita cuentan sobre todas las respuestas y todos los pasos, así que su censo es
 * siempre [Complete].
 */
sealed interface CensusReach {
    /** Los recuentos son todo lo que hay: la consulta no llenó su límite, o no había ninguno. */
    data object Complete : CensusReach

    /**
     * La consulta se llenó en [limit] citas cumplidas, las más recientes, así que la fila **entera** —sus
     * recuentos y sus puntos— va sobre las citas desde [from]: cada recuento es **un mínimo**.
     *
     * **Lo dice cada censo de su propia fila y ninguno lo hereda**, que es lo que hay que poder afirmar:
     * el corte es por fecha y es el mismo para todas las ventanas diferidas —una sola consulta las
     * alimenta—, así que una ventana con dos citas tampoco puede demostrar que no perdió una tercera más
     * antigua. Lo que la distingue de «acotado a 2.000» a secas es [from]: lo que la fila afirma es
     * «cuento las citas desde esta fecha», que es cierto de ella y no de otra.
     *
     * @property limit el límite con el que se pidió, para poder decirlo («las últimas 2.000 citas»).
     * @property from la cita **más antigua** que entró: el borde del periodo que la fila describe.
     */
    data class Capped(
        val limit: Int,
        val from: Instant,
    ) : CensusReach {
        init {
            require(limit > 0) { "un censo acotado lo está a un número positivo de citas: $limit" }
        }
    }
}

/**
 * La media de una ventana **con su censo dentro**. No hay forma de construirla sin él, y eso es el punto:
 * una media de retención sin el denominador describe a los supervivientes y se lee como si describiera al
 * lector.
 */
data class RetentionMean(
    val comprehensionRaw: Double,
    val points: Int,
    val census: RetentionCensus,
)

/**
 * Una ventana de la curva de olvido. **Tres casos y no una lista de puntos que puede venir vacía**, porque
 * una ventana sin puntos lo está por tres motivos distintos y quien la pinte no puede enseñarlos igual:
 *
 * - [Measurable]: la prueba se pidió y **puede** puntuar. Sin puntos todavía es «aún no hay nada medido»,
 *   que no es un 0, y su censo dice sobre cuántas pedidas va.
 * - [NeverAsked]: no se ha pedido ni una prueba de esta ventana.
 * - [BelowFloor]: se pide, y **el reparto** no le puede dar los ítems del suelo de G51, así que esa ventana
 *   **no va a dar un punto pase lo que pase**. Callarlo la haría pasar por una que aún no tiene datos
 *   (docs/07 §8.3).
 *
 * El sellado es lo que lo garantiza: [Measurable] es la única con `points` y con [Measurable.mean], así que
 * la pantalla del panel no puede dibujar las otras dos como una curva vacía sin escribir su rama.
 */
sealed interface RetentionWindowSeries {
    /** La ventana y si la respuesta llegó fuera de plazo, juntos (ver [RetentionPoint.group]). */
    val group: RetentionGroup

    /**
     * La ventana que se pidió y **puede** puntuar: sus puntos —los que haya— y su denominador.
     *
     * [mean] es la única puerta a la media, y la devuelve con el censo pegado. `null` sin puntos: eso es
     * «aún no hay nada medido en esta ventana», que no es un 0. **Ni los puntos ni el censo tienen valor
     * por defecto**: con ellos se podía construir una ventana «medible» con un denominador de ceros, que es
     * justo la media sin denominador que este tipo existe para impedir.
     */
    data class Measurable(
        override val group: RetentionGroup,
        val points: List<RetentionPoint>,
        val census: RetentionCensus,
    ) : RetentionWindowSeries {
        val mean: RetentionMean?
            get() = points.takeIf { it.isNotEmpty() }?.let {
                RetentionMean(
                    comprehensionRaw = it.map { point -> point.comprehensionRaw }.average(),
                    points = it.size,
                    census = census,
                )
            }
    }

    /**
     * **No se ha pedido ni una prueba de esta ventana**: ninguna respondida y, en las diferidas, ninguna
     * cita cumplida que se le pidiera al lector —hoy es el caso de las dos, porque nada programa sondas
     * todavía—.
     *
     * La ventana sigue en la tarjeta, porque desaparecer diría que no existe, y **no lleva censo**: lo que
     * hay que decir es «todavía no se ha pedido ninguna», no cuatro ceros con forma de denominador. Una
     * ventana con citas puestas para más adelante también está aquí: una cita que no ha llegado no se ha
     * pedido (docs/10 §96d).
     *
     * @property elapsedWithoutNotice el único número que sí lleva, porque sin él la tarjeta diría lo
     *   contrario de lo que pasó: cuántas citas **vencieron sin que nadie avisara**
     *   ([ElapsedProbe.NeverNotified]). No se le pidieron a nadie —de ahí que la ventana esté aquí— pero no
     *   es que no les tocara: es que la app no avisó (G302), y hoy es el caso de todas (docs/10 §141b).
     *   Como [RetentionCensus.requested], es de la **ventana** y las dos filas de una diferida llevan el
     *   mismo número: no se suman. 0 en las dos ventanas sin cita.
     */
    data class NeverAsked(
        override val group: RetentionGroup,
        val elapsedWithoutNotice: Int = 0,
    ) : RetentionWindowSeries {
        init {
            require(elapsedWithoutNotice >= 0) { "citas vencidas sin aviso: $elapsedWithoutNotice" }
        }
    }

    /**
     * La ventana se pide y **el reparto no le puede dar con qué medir**: lo más que puede recibir son
     * [mostItemsPossible] ítems que puntúan y el suelo de G51 pide [floor].
     *
     * Es el caso real de la ventana de diez minutos: el reparto 3 + 3 de la fase 6 le deja tres ítems
     * (`StepQuestionSplit.DEFAULT_KEPT`), y `StepQuestionSplit.measuresAlone(3)` es `false`, así que esa
     * ventana **no da un punto pase lo que pase**. El suelo es deliberado y no se baja aquí —`StepQuestions`
     * dice que una retención de dos o tres ítems «no es una medida por sí sola»—; lo que no vale es callarlo
     * y dejar que se vea igual que una ventana que simplemente no tiene datos todavía. Las respuestas que
     * hubo están en [census]: se contaron, no se perdieron.
     *
     * **[mostItemsPossible] es un tope del reparto y no el máximo visto** ([itemCeilingOf]): el máximo visto
     * clasificaba aquí a la ventana **inmediata** de cualquier instalación que solo hubiera hecho una sesión
     * completa, porque un paso del par enseña 3 de 6 a propósito, y eso es falso —una lectura normal le da
     * seis y mide—. La inmediata no tiene tope y **no puede caer en este caso**.
     *
     * **No es para siempre**: si un plan declarara para la retención un `questionCount` que llegue al suelo,
     * el tope sube con él y la ventana es [Measurable]. Por eso el tope se deriva del reparto y de lo que el
     * plan pide, nunca de una lista de ventanas escrita a mano.
     */
    data class BelowFloor(
        override val group: RetentionGroup,
        /**
         * Lo que se pidió, **o `null` si no se ha pedido nada todavía**. El hecho que este caso afirma
         * —que el reparto no le puede dar con qué medir— es del reparto y no de los datos, así que vale
         * con la tarjeta vacía; el censo solo dice cuánto se lleva pedido mientras tanto.
         */
        val census: RetentionCensus?,
        val mostItemsPossible: Int,
        val floor: Int = StepQuestionSplit.MIN_SCORING_ITEMS,
    ) : RetentionWindowSeries {
        init {
            require(mostItemsPossible < floor) {
                "$mostItemsPossible ítems llegan al suelo de $floor: esa ventana puede puntuar y es Measurable"
            }
        }
    }
}

/**
 * La tarjeta «Retención» (docs/07 §8.2): la curva de olvido por ventanas.
 *
 * @property windows una entrada por ventana y por dentro/fuera de plazo, en orden de plazo. Están **todas**,
 *   pedidas o no, con puntos o sin ellos: una ventana que desaparece de la tarjeta no dice que no se haya
 *   medido. Cuál es cuál lo dice el tipo de cada entrada ([RetentionWindowSeries]), no su lista de puntos.
 * @property deferredOnOwnTextsOnly **siempre true en la fase 7**: ninguna de las dos ventanas diferidas se
 *   mide sobre texto curado, porque les tocaría la variante C y la C no está escrita (docs/06 §7 y §2.4;
 *   `ScheduleRetention` devuelve `CuratedWithoutVariant` y `QuestionResolver.forRetention` devuelve null).
 *   La inmediata y la de diez minutos sí se miden en los dos. Es un campo y no una constante para que la
 *   pantalla que lo pinte tenga que leerlo.
 */
data class RetentionCard(
    val windows: List<RetentionWindowSeries> = emptyList(),
    val deferredOnOwnTextsOnly: Boolean = true,
)

/**
 * La curva de olvido, con su denominador (docs/07 §8.2).
 *
 * **Es `suspend` y no un `Flow`, a propósito.** El censo de las ventanas diferidas cuenta citas **ya
 * cumplidas** ([RetentionRepository.elapsedProbes]), y eso necesita un instante: un `now` fijado al
 * suscribirse envejecería sin que la consulta se volviera a ejecutar, y las citas de hoy aparecerían como
 * omitidas tarde. Es la misma razón por la que `due` tampoco es un `Flow`. Quien la pinte la vuelve a
 * pedir cuando la pantalla vuelve a primer plano.
 */
class LoadRetentionCard(
    private val dashboard: DashboardRepository,
    private val sessions: SessionRepository,
    private val retention: RetentionRepository,
) {
    /**
     * @param asOf el reloj de pared de quien pregunta: decide qué citas ya vencieron.
     * @param censusLimit cuántas citas cumplidas como máximo entran en las dos ventanas diferidas. Si se
     *   alcanza, [RetentionCensus.reach] queda en [CensusReach.Capped] con ese límite y el corte dentro, y
     *   la fila entera —recuentos y puntos— describe solo ese periodo. Tiene que ser positivo: en SQLite un
     *   `LIMIT -1` son **todas**, y un censo «ilimitado» por accidente no es lo mismo que un censo pedido
     *   entero.
     *
     * **Lo que el límite no puede decir**: con la consulta llena, una ventana diferida sin ninguna cita en
     * el periodo devuelto sale como [RetentionWindowSeries.NeverAsked] y podría tener citas más antiguas.
     * Con el límite de fábrica son unos tres años de dos sondas diarias; saberlo pediría un recuento sin
     * límite, es decir otra función en el puerto.
     */
    suspend operator fun invoke(
        asOf: Instant,
        censusLimit: Int = DEFAULT_CENSUS_LIMIT,
    ): RetentionCard {
        require(censusLimit > 0) { "el censo se pide acotado y con un límite positivo: $censusLimit" }
        val rows = sessions.observeAll().first().filter { !it.isOpen }.associateBy { it.id }
        val allSteps = dashboard.observeSteps().first()
        val steps = allSteps.filter { it.sessionId in rows }
        val answers = dashboard.observeUnscheduledRetentionAnswers().first()
        val curve = retention.observeCurvePoints().first()
        val elapsed = retention.elapsedProbes(asOf = asOf, since = null, limit = censusLimit)
        val unscheduled = UNSCHEDULED.map { bucket -> unscheduledWindow(bucket, rows, steps, answers) }
        // El corte: la cita más antigua que entró, y solo si la consulta llenó su límite (CensusReach).
        val cut = elapsed.takeIf { it.size >= censusLimit }?.minOfOrNull { it.probe.scheduledFor }
        // Las releídas en páginas, con **todos** los pasos: la relectura puede seguir abierta (G596).
        val reread = rereadInPagesAmong(elapsed.map { it.probe }, allSteps, sessions)
        val deferred = deferredWindows(curve, elapsed, rows, reachOf(censusLimit, cut), reread)
        return RetentionCard(windows = unscheduled + deferred)
    }

    // --- las dos ventanas sin cita: la inmediata y los diez minutos ---

    /**
     * La ventana de [bucket] a partir de las respuestas y de los pasos.
     *
     * Trabaja sobre los **pasos** y no sobre [DashboardReading] porque necesita dos cosas que la
     * clasificación no lleva: el `completedAt` de la lectura, que es el origen del retraso, y los pesos por
     * tipo y la *k* que congeló el paso, con los que se puntúa una retención a diez minutos que no está
     * guardada en ninguna columna.
     *
     * **La comprensión de la inmediata se lee, no se recalcula**: es la que el paso guarda y la que enseña
     * el resumen. La de los diez minutos se puntúa aquí, porque `session_step` no guarda ninguna columna
     * para ella —las respuestas sí están, con su `delayBucket`— y `session.retentionImmediate` es una
     * columna muerta desde la v7.
     *
     * Cuál de los tres casos de [RetentionWindowSeries] sale:
     * - nada pedido ([wasAsked], [askedTests]) es [RetentionWindowSeries.NeverAsked], y va **primero**:
     *   con el denominador a cero no hay censo que dar, y lo que hay que decir de una ventana así es que no
     *   se ha pedido;
     * - pedido, y con un tope de ítems por debajo del suelo de G51 ([itemCeilingOf]), es
     *   [RetentionWindowSeries.BelowFloor]: es lo que le pasa a la de diez minutos con el reparto 3 + 3, y
     *   **nunca** a la inmediata, que no tiene tope;
     * - lo demás es [RetentionWindowSeries.Measurable].
     *
     * **Aquí no se miran las relecturas en páginas** (G596), y no porque no puedan pasar. La de diez minutos
     * es un paso de la completa, que se puede dejar y retomar durante 30 minutos, y el par prefiere textos
     * propios, que el lector cómodo deja abrir (`ComfortReading.applies`): el trozo se puede releer en
     * páginas entre su lectura, el paso 3, y sus preguntas a diez minutos, el 10.
     * Pero con el único plan que crea ese paso (`PlanSteps.full`, tres ítems) la ventana no llega al suelo
     * de G51 y **no da ningún punto**: sus respuestas se cuentan como recuento, y la relectura no mueve nada
     * de la curva. Y G596 es una decisión sobre las **sondas**, que el paquete marca en `probes.csv`; estas
     * respuestas viven en `answer`, sin esa marca, y apartarlas solo aquí haría que la tarjeta y el paquete
     * dijeran cosas distintas (P4). El día que un plan le dé a los diez minutos el suelo, sus puntos
     * existirán y G596 tendrá que llegar aquí y a `answers.csv`: lo vigila un test (`RetentionRereadsTest`),
     * que se pone en rojo en cuanto el plan llegue al suelo. La inmediata tampoco las mira: su comprensión
     * es la de la propia lectura, la que usan también el panel y el adaptativo, y si una relectura entre leer
     * y responder debe apartarla no es algo que decida esta tarjeta.
     */
    private fun unscheduledWindow(
        bucket: DelayBucket,
        sessions: Map<String, SessionRecord>,
        steps: List<SessionStepRecord>,
        answers: List<TimedScoringAnswer>,
    ): RetentionWindowSeries {
        val readings = steps
            .filter { it.textId != null && it.startedAt != null }
            .associateBy { it.sessionId to it.stepIndex }
        val asked = answers.filter { it.delayBucket == bucket }.groupBy { it.sessionId to it.stepIndex }
        // Una respuesta cuya lectura no está —un paso borrado, una sesión abierta— no se cuenta como
        // respondida: no se sabe de qué lectura sería el retraso, y contarla movería el denominador.
        val outcomes = asked.mapNotNull { (key, own) -> readings[key]?.let { answeredIn(bucket, it, own) } }
        val tests = askedTests(bucket, sessions, steps)
        val unanswered = tests.filter {
            it.status != StepStatus.DONE && (it.sessionId to (it.aboutStepIndex ?: it.stepIndex)) !in asked.keys
        }
        val group = RetentionGroup(bucket, late = false)
        val requested = outcomes.size + unanswered.size
        // El tope se mira **antes** que el atajo de «nada pedido»: las dos frases serían ciertas con la
        // tarjeta vacía, pero «todavía no se ha pedido ninguna» invita a creer que basta con entrenar, y
        // en una ventana que el reparto no puede llenar no basta. La estructural manda (docs/07 §8.3).
        val ceiling = itemCeilingOf(bucket, tests)?.takeIf { !StepQuestionSplit.measuresAlone(it) }
        if (requested == 0) {
            return if (ceiling != null) {
                RetentionWindowSeries.BelowFloor(group, census = null, mostItemsPossible = ceiling)
            } else {
                RetentionWindowSeries.NeverAsked(group)
            }
        }
        val census = RetentionCensus(
            requested = requested,
            notified = null,
            // no hay citas en estas dos ventanas, así que ninguna puede vencer sin aviso
            elapsedWithoutNotice = 0,
            answered = outcomes.size,
            inCount = outcomes.count { it is Answered.InCount },
            unscored = outcomes.count { it is Answered.Unscored },
            late = 0,
            withoutKnownDelay = outcomes.count { it is Answered.NoKnownDelay },
            excludedFromAnalysis = outcomes.count { it is Answered.Excluded },
            // sobre todas las respuestas y todos los pasos: aquí no hay consulta acotada que declarar
            reach = CensusReach.Complete,
        )
        return if (ceiling != null) {
            RetentionWindowSeries.BelowFloor(group, census, mostItemsPossible = ceiling)
        } else {
            RetentionWindowSeries.Measurable(
                group = group,
                points = outcomes.filterIsInstance<Answered.Point>().map { it.point }.sortedBy { it.effectiveDelay },
                census = census,
            )
        }
    }

    /**
     * Qué salió de una lectura respondida en una ventana sin cita. Sellado por lo mismo que
     * [RetentionCurvePoint]: las maneras de no dar punto son casillas distintas del censo, y un `null` las
     * juntaría en una.
     *
     * **Ninguno lleva el recuento de ítems.** Lo llevaba, y con él se decidía si la ventana podía llegar al
     * suelo de G51: eso es lo que declaraba incapaz de medir a la ventana inmediata de quien solo hubiera
     * hecho una sesión completa. El tope de una ventana es del reparto ([itemCeilingOf]), así que aquí ese
     * número ya no está y la inferencia no se puede volver a escribir.
     */
    private sealed interface Answered {
        data class Point(val point: RetentionPoint) : Answered

        /** Se midió y la lectura está fuera del análisis (G57). */
        data object Excluded : Answered

        /**
         * Se respondió **por debajo del suelo de cuatro** (G51): el resultado es el dato y se enseña como
         * recuento, no como porcentaje. No es «sin medir»: se respondió (`DashboardReading.Counted`).
         */
        data object InCount : Answered

        /** Se respondió con ítems de sobra y no hay puntuación que leer: «sin medir», no un cero. */
        data object Unscored : Answered

        /** Se midió y no hay plazo que poner en el eje: sin `answeredAt` o sin `completedAt`. */
        data object NoKnownDelay : Answered
    }

    /**
     * La casilla de una lectura respondida. El orden de las ramas es el que decide:
     * [Answered.InCount] va **antes** de [Answered.Unscored] porque las dos dejan [rawOf] en null y no son
     * lo mismo —tres ítems respondidos son un recuento; cuatro sin puntuación son «sin medir»—.
     */
    private fun answeredIn(
        bucket: DelayBucket,
        reading: SessionStepRecord,
        answers: List<TimedScoringAnswer>,
    ): Answered {
        val raw = rawOf(bucket, reading, answers)
        val delay = delayOf(reading, answers)
        return when {
            reading.excludedFromAnalysis -> Answered.Excluded
            !StepQuestionSplit.measuresAlone(answers.size) -> Answered.InCount
            raw == null -> Answered.Unscored
            delay == null -> Answered.NoKnownDelay
            else -> Answered.Point(
                RetentionPoint(
                    group = RetentionGroup(bucket, late = false),
                    effectiveDelay = delay,
                    comprehensionRaw = raw,
                    sessionId = reading.sessionId,
                ),
            )
        }
    }

    /**
     * La comprensión bruta de una lectura en [bucket], o null si no midió nada: sin ítems que puntúen, o
     * por debajo del suelo de cuatro de G51, que es el mismo criterio con el que una sonda diferida se
     * cierra **sin** puntuación.
     */
    private fun rawOf(
        bucket: DelayBucket,
        reading: SessionStepRecord,
        answers: List<TimedScoringAnswer>,
    ): Double? = when {
        !StepQuestionSplit.measuresAlone(answers.size) -> null
        bucket == DelayBucket.IMMEDIATE -> reading.comprehension
        else -> Comprehension.of(
            items = answers.map { ScoredItem(it.type, it.isCorrect) },
            // la k de la primera, como en `SessionObservations`: los ítems de un conjunto la comparten
            optionCount = answers.first().optionCount,
            weights = reading.config.questionTypeWeights,
        )?.raw
    }

    /**
     * El retraso de una respuesta sin cita: `answeredAt` menos el `completedAt` de la lectura (docs/03 §5).
     * Se toma el `answeredAt` **más tardío**, que es cuando se entregó el cuestionario; normalmente todas
     * las filas llevan el mismo instante, porque se guardan juntas. null si falta alguno de los dos: eso es
     * «sin plazo conocido» y no un retraso de cero.
     */
    private fun delayOf(
        reading: SessionStepRecord,
        answers: List<TimedScoringAnswer>,
    ): Duration? {
        val readAt = reading.completedAt
        val answeredAt = answers.mapNotNull { it.answeredAt }.maxOrNull()
        return if (readAt != null && answeredAt != null) Duration.between(readAt, answeredAt) else null
    }

    /**
     * Los pasos `TEST` de [bucket] que **se le llegaron a pedir al lector**, respondidos o no. De aquí
     * salen las dos cosas que el censo necesita de los pasos: cuántas se pidieron y no se respondieron, y
     * cuántos ítems declara el plan para esa ventana ([itemCeilingOf]).
     *
     * **Lo que la app no llegó a preguntar no está aquí** ([wasAsked]): un paso que ella misma dejó
     * `SKIPPED` con `NOT_ENOUGH_ITEMS` —al reparto no le quedaban ítems (`StepQuestions`)—, con
     * `NO_QUESTIONS` o con `SOURCE_NOT_DONE` no se le pidió a nadie, ni tampoco uno que se quedó `PENDING`
     * sin que la sesión llegara a él. Contarlos infla el denominador con casos en los que no se preguntó
     * nada: la tasa de respuesta saldría peor de lo que fue, que es exactamente el error que P1 vigila al
     * revés.
     *
     * Una lectura libre sin preguntas no cuenta como pedida: nadie le pidió nada. Y una sesión de un texto
     * no tiene paso `TEST` de la inmediata —sus respuestas cuelgan de su paso 0—, así que lo que aporta a
     * este recuento es 0, que es lo correcto: si respondió, ya está entre las respondidas.
     */
    private fun askedTests(
        bucket: DelayBucket,
        sessions: Map<String, SessionRecord>,
        steps: List<SessionStepRecord>,
    ): List<SessionStepRecord> = steps
        .filter { it.kind == BlockKind.TEST && it.delayBucket == bucket && it.wasAsked() }
        .filter { sessions[it.sessionId]?.planKind != SessionPlanKind.READING }

    // --- las dos ventanas con cita ---

    /**
     * Las ventanas diferidas: sus puntos, de [curve], y su censo, de [elapsed].
     *
     * **Los dos filtran distinto, y por eso los puntos se cruzan con el censo**: `observeCurvePoints` deja
     * fuera las sondas de sesiones excluidas del análisis (G57) y no tiene filtro de tiempo ni límite,
     * mientras `elapsedProbes` cuenta citas ya cumplidas, excluidas incluidas, y va acotada. Una media
     * dibujada con puntos que su denominador no cuenta describe **otro conjunto**, así que aquí solo entran
     * los puntos de sondas que están en [elapsed]: la fila entera —puntos y recuentos— habla del mismo
     * conjunto, y [RetentionCensus.reach] dice desde cuándo. Lo que se pidió y no está en la curva sigue
     * contado: las omitidas en [RetentionCensus.requested] y las de sesiones excluidas en
     * [RetentionCensus.excludedFromAnalysis]. No es un descuadre: es que contar omisiones no es analizar el
     * olvido.
     *
     * **Una ventana sin ninguna cita pedida sale como [RetentionWindowSeries.NeverAsked]** —con las que
     * vencieron sin aviso dentro— y no como dos series vacías: hoy `retention_probe` está vacía y cuatro
     * series vacías en la pantalla se leerían como cuatro medidas que salieron sin datos.
     *
     * **Las releídas en páginas** ([reread], G596) salen de la curva y de las filas, como las de sesiones
     * excluidas, y se quedan en el censo de la ventana con su propio recuento
     * ([RetentionCensus.rereadInPages]): se pidieron y se respondieron, y lo que no vale es su respuesta.
     */
    private fun deferredWindows(
        curve: List<RetentionCurvePoint>,
        elapsed: List<ElapsedProbe>,
        sessions: Map<String, SessionRecord>,
        reach: CensusReach,
        reread: Set<String>,
    ): List<RetentionWindowSeries> {
        val counted = elapsed.mapTo(mutableSetOf()) { it.probe.id }
        val timed = curve
            .filter { it.probe.id in counted && it.probe.id !in reread }
            .mapNotNull { point -> RetentionWindows.classify(point.probe)?.let { timing -> point to timing } }
        return RetentionWindows.nominals.keys.flatMap { bucket ->
            val own = elapsed.filter { it.probe.delayBucket == bucket }
            // Las pedidas: una cita que venció sin que nadie avisara no se le pidió a nadie (G302).
            val requested = own.filterNot { it is ElapsedProbe.NeverNotified }
            val ofBucket = timed.filter { (point, _) -> point.probe.delayBucket == bucket }
            // Las dos filas de la ventana: dentro y fuera de plazo, **cada una con el censo de lo suyo**.
            // Las dos filas de la ventana: dentro y fuera de plazo, **cada una con el censo de lo suyo**.
            // `elapsedWithoutNotice` es de la **ventana** y va igual en las dos: quien pinte no lo suma.
            listOf(false, true).map { late ->
                val group = RetentionGroup(bucket, late)
                val row = ofBucket.filter { (_, timing) -> timing.group == group }
                if (requested.isEmpty()) {
                    RetentionWindowSeries.NeverAsked(group, elapsedWithoutNotice = own.size)
                } else {
                    seriesOf(group, row, censusOf(requested, own.size, row, sessions, reach, reread))
                }
            }
        }
    }

    /**
     * El censo de **una fila** de una ventana con cita: [requested] son sus citas cumplidas que se
     * pidieron, [elapsed] cuántas vencieron en total —la diferencia son las que nadie avisó— y [row] las
     * sondas respondidas y clasificadas **de esa fila**, de donde salen las que no midieron y las que
     * llegaron tarde.
     *
     * Antes se calculaba uno por ventana y se pasaba a las dos filas, y entonces la de «fuera de plazo»
     * enseñaba su media con un `answered` que incluía las de dentro: el denominador describía otro
     * conjunto que la media. Lo que sigue siendo de la ventana —[requested] y las citas— es lo que no tiene
     * fila: una cita no llega tarde (ver [RetentionCensus]).
     *
     * [reach] viaja dentro porque las citas salen de una consulta acotada: ver [RetentionCensus.reach]. Las
     * de [reread] se cuentan aparte solo si no están ya fuera del análisis: una sonda no sale dos veces.
     */
    @Suppress("LongParameterList") // lo que describe la fila y lo que es de la ventana, cada cosa con su nombre
    private fun censusOf(
        requested: List<ElapsedProbe>,
        elapsed: Int,
        row: List<Pair<RetentionCurvePoint, RetentionTiming>>,
        sessions: Map<String, SessionRecord>,
        reach: CensusReach,
        reread: Set<String>,
    ): RetentionCensus {
        val (excluded, inAnalysis) = requested.partition {
            sessions[it.probe.originSessionId]?.excludedFromAnalysis == true
        }
        return RetentionCensus(
            requested = requested.size,
            notified = requested.count { it.probe.notifiedAt != null },
            elapsedWithoutNotice = elapsed - requested.size,
            answered = row.size,
            // `retention_probe` no dice cuántos ítems tenía la sonda: ver RetentionCensus.inCount
            inCount = 0,
            unscored = row.count { (point, _) -> point is RetentionCurvePoint.Unscored },
            late = row.count { (_, timing) -> timing.group.late },
            // el retraso efectivo de una sonda respondida sale siempre de su cita (RetentionWindows)
            withoutKnownDelay = 0,
            excludedFromAnalysis = excluded.size,
            reach = reach,
            rereadInPages = inAnalysis.count { it.probe.id in reread },
        )
    }

    private fun seriesOf(
        group: RetentionGroup,
        row: List<Pair<RetentionCurvePoint, RetentionTiming>>,
        census: RetentionCensus,
    ): RetentionWindowSeries = RetentionWindowSeries.Measurable(
        group = group,
        points = row.mapNotNull { (point, timing) -> pointOf(point, timing) }.sortedBy { it.effectiveDelay },
        census = census,
    )

    /**
     * El punto de una sonda medida; null si no midió. El grupo sale de [timing] y no de la fila que lo
     * pidió: quien clasifica es `RetentionWindows`, y un punto que no lleve su propio dentro/fuera no se
     * puede dibujar (`RetentionPoint.group`).
     */
    private fun pointOf(
        point: RetentionCurvePoint,
        timing: RetentionTiming,
    ): RetentionPoint? {
        val measured = point as? RetentionCurvePoint.Measured ?: return null
        return RetentionPoint(
            group = timing.group,
            effectiveDelay = timing.effectiveDelay,
            comprehensionRaw = measured.score,
            sessionId = measured.probe.originSessionId,
            probeId = measured.probe.id,
        )
    }

    companion object {
        /**
         * Las ventanas que **no** son una cita, en orden de plazo: las que no tienen nominal en
         * `RetentionWindows`, que es quien decide esa distinción (`:engine:metrics`).
         *
         * **Derivada y no escrita a mano**, que es como estaba aquí y también en
         * `RoomDashboardRepository`: tres listas del mismo reparto se separan en cuanto aparezca una ventana
         * nueva, y la ventana nueva no dejaría ningún test rojo —saldría por la puerta de las diferidas,
         * pediría un `scheduledFor` que no tiene y `RetentionWindows.effectiveDelay` fallaría en ejecución—.
         * El orden es el de `DelayBucket`, que está declarado de menos a más plazo.
         */
        private val UNSCHEDULED = DelayBucket.entries.filter { RetentionWindows.nominalOf(it) == null }

        /**
         * Cuántas citas cumplidas entran en el censo por defecto. Con dos sondas por lectura y una lectura
         * al día, cubre unos tres años; pasado eso el censo se declara acotado en vez de mentir
         * ([CensusReach.Capped]).
         */
        const val DEFAULT_CENSUS_LIMIT = 2_000
    }
}

/**
 * Cuántos ítems que puntúan puede recibir **como mucho** una prueba de [bucket], o null si esa ventana no
 * tiene tope. Es la propiedad con la que se decide [RetentionWindowSeries.BelowFloor], y se decide con el
 * reparto (`StepQuestionSplit`) y con lo que el plan declara en [asked], **nunca con lo que se respondió**.
 *
 * - **La inmediata no tiene tope**: una lectura normal le da los `questionsPerBlock` congelados —seis de
 *   fábrica— o la variante curada entera. Los tres ítems de un paso del par son la mitad de un par
 *   (docs/06 §7), no un techo de la ventana, y leerlos como techo es el fallo que esto existe para no
 *   repetir: una instalación con una sola sesión completa veía «esta ventana no puede medir» de la ventana
 *   que mide siempre.
 * - **Los diez minutos sí**: el reparto les guarda su mitad, [StepQuestionSplit.DEFAULT_KEPT], y con el
 *   valor por defecto son tres, por debajo del suelo de cuatro de G51. Es lo único que hace falta saber
 *   para afirmar que esa ventana no da un punto, y se sabe **sin mirar ni una fila**.
 * - Un plan **puede pedir más**: el reparto da a una retención su `questionCount` cuando lo declara y
 *   [StepQuestionSplit.DEFAULT_KEPT] cuando no (`ShareRequest.of`), y lo que se pide al generador no baja
 *   de [StepQuestionSplit.MIN_REQUEST], seis. Hoy el único plan que crea ese paso pide tres
 *   (`PlanSteps.full`, `PAIR_QUESTIONS`), así que el tope es tres; si mañana pidiera cuatro, esa ventana
 *   **podría medir** y decir lo contrario sería el mismo error al revés. Por eso el declarado del plan sube
 *   el tope y no hay ninguna constante duplicada aquí.
 *
 * Las dos ventanas con cita no pasan por aquí —sus puntos salen de `retention_probe`— y tampoco tienen tope
 * que declarar: la sonda sirve el conjunto que le toque.
 */
private fun itemCeilingOf(
    bucket: DelayBucket,
    asked: List<SessionStepRecord>,
): Int? = when (bucket) {
    DelayBucket.IMMEDIATE -> null
    DelayBucket.MIN_10 -> maxOf(
        StepQuestionSplit.DEFAULT_KEPT,
        asked.mapNotNull { it.questionCount }.maxOrNull() ?: 0,
    )
    DelayBucket.HOURS_24, DelayBucket.DAYS_7 -> null
}

/** El alcance de un censo alimentado por una consulta de [limit] citas cortada en [cut] (null = entera). */
private fun reachOf(
    limit: Int,
    cut: Instant?,
): CensusReach = if (cut == null) CensusReach.Complete else CensusReach.Capped(limit, cut)

/**
 * Si este paso de preguntas **se le llegó a pedir al lector**, que es lo que puede estar en el denominador
 * de una ventana. Un `when` exhaustivo sobre [StepStatus] a propósito: un estado nuevo no compila sin
 * decidir de qué lado cae.
 *
 * - `DONE`: se pidió y se respondió.
 * - `PENDING`: se pidió **solo si las preguntas llegaron a ponerse delante**, y eso lo marca su
 *   `startedAt`, que escribe `PrepareStepQuestions` al llegar al paso. Sin él, la sesión se abandonó antes
 *   de llegar (`AbandonTrainingSession` deja los pendientes como están) y nadie vio una pregunta: contarlo
 *   empeora la tasa de respuesta con un caso en el que no se preguntó nada.
 * - `SKIPPED`: cuenta lo que el lector se saltó teniéndolo delante (`SKIPPED_BY_READER`) y no lo que la
 *   propia app no tuvo qué preguntar —`NOT_ENOUGH_ITEMS` cuando al reparto no le quedaban ítems,
 *   `NO_QUESTIONS` cuando el trozo no dio ninguna, `SOURCE_NOT_DONE` cuando la lectura por la que pregunta
 *   no llegó al final—. Sin motivo guardado se mira la misma evidencia que en `PENDING`: si las preguntas
 *   se pusieron delante.
 */
private fun SessionStepRecord.wasAsked(): Boolean {
    // una propiedad pública de :core:model no admite smart cast: se liga antes del when
    val reason = skipReason
    val shown = startedAt != null
    return when (status) {
        StepStatus.DONE -> true
        StepStatus.PENDING -> shown
        StepStatus.SKIPPED -> reason?.wasAskedForReader ?: shown
    }
}

/** Si un paso saltado con este motivo llegó a ponerse delante del lector. Ver [wasAsked]. */
private val StepSkipReason.wasAskedForReader: Boolean
    get() = when (this) {
        StepSkipReason.SKIPPED_BY_READER -> true
        StepSkipReason.NOT_ENOUGH_ITEMS, StepSkipReason.NO_QUESTIONS, StepSkipReason.SOURCE_NOT_DONE -> false
    }
