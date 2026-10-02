package app.lectio.feature.stats

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.domain.ComprehensionChart
import app.lectio.domain.ComprehensionChartRequest
import app.lectio.domain.DrillCard
import app.lectio.domain.GenreHeatCell
import app.lectio.domain.ReadingCards
import app.lectio.domain.RetentionCard
import app.lectio.domain.StepQuestionSplit
import app.lectio.domain.SustainableSeriesCard
import app.lectio.engine.metrics.ScoreFormula
import java.time.Instant
import kotlin.math.roundToInt

/**
 * Lo que enseña `:feature:stats`: el **panel** de docs/07 §8.1–8.3 (fase 7) y las **estadísticas por
 * sesión** de la fase 3 —por modo desde la 4 y por pasos desde la 6—, en dos pestañas ([tab]).
 *
 * **Por qué dos pestañas y no un solo desplazamiento.** El panel son un gráfico con selector y nueve
 * tarjetas; las estadísticas por sesión son una lista que crece con los meses. Una detrás de otra, o el
 * panel queda debajo de un historial de cien sesiones o el historial queda a diez pantallazos del
 * principio, y docs/07 §8 pide que las dos se lean, no que una sobreviva a la otra. Con pestañas ninguna
 * se pierde ni se estira, y el estado de cuál está abierta vive aquí —y no en un `remember`— para que una
 * rotación no devuelva al lector a la otra.
 *
 * **Las dos mitades fallan por separado.** [failed] es de las sesiones y sus pasos; cada sección del
 * panel lleva su propio [DashboardSection]. Antes un fallo de lectura vaciaba la pantalla entera; ahora
 * lo que no se pudo leer lo dice su mitad y la otra se sigue viendo, que es lo que docs/07 §8 pide de
 * cada parte («se dice en vez de quedarse cargando»).
 *
 * @property loading las sesiones y sus pasos, todavía sin leer. **No gobierna el panel**: sus secciones
 *   dicen cada una por dónde van.
 * @property failed las sesiones o sus pasos no se pudieron leer: se dice, en vez de quedarse cargando
 *   (docs/07 §8).
 * @property drills el apartado «Ejercicios» de la pestaña de sesiones: un ejercicio por fila, solo los
 *   que tienen alguna pasada. No es la tarjeta «Ejercicios» del panel (docs/07 §8.2), que cruza los
 *   umbrales con la velocidad efectiva de las lecturas del mismo periodo y vive en [dashboard].
 * @property tab la pestaña abierta. **La de partida la dice el destino que abre la pantalla**
 *   ([StatsTab] en `StatsRoute`), no este valor por defecto: «Ver detalle» del resumen pide el detalle de
 *   **esa** sesión y tiene que abrir la de sesiones, mientras que la entrada del inicio abre el panel.
 *   Abrir las dos en la misma mitad contestaba una de las dos preguntas con la otra.
 */
data class StatsUiState(
    val loading: Boolean = true,
    val failed: Boolean = false,
    val sessions: List<SessionRow> = emptyList(),
    val summary: StatsSummary = StatsSummary(),
    val drills: List<DrillStat> = emptyList(),
    val tab: StatsTab = StatsTab.DASHBOARD,
    val dashboard: DashboardUiState = DashboardUiState(),
) {
    /**
     * La pantalla va a pintar alguna **velocidad efectiva**, así que su etiqueta 🟦 tiene que salir (P2):
     * es una métrica que se inventa esta app. Con las medias es evidente, pero una fila la enseña también
     * cuando su lectura quedó fuera del análisis y no hay ninguna media —la exclusión no borra la efectiva
     * que se calculó al cerrar—, y entonces el número salía sin decir de dónde viene.
     */
    val showsEffectiveWpm: Boolean
        get() = summary.byMode.any { it.meanEffectiveWpm != null } || sessions.any { it.effectiveWpm != null }
}

/**
 * Una sesión en la lista. [comprehension] nulo es **«sin medir»**, y no un cero: la pantalla tiene
 * que poder decir la diferencia, porque un cero significaría que no se entendió nada.
 *
 * En una sesión con plan ([planKind] distinto de `READING`) los números, [mode], [title] y [excluded]
 * son los de su texto del nivel, el paso que la fila de la sesión resume (`closedWithSteps`): así el WPM
 * va con la comprensión de la misma lectura (regla 2). Sus demás lecturas medidas cuentan en las medias de
 * su modo. Un experimento no tiene texto del nivel y lee un solo texto: la fila lleva el de esa lectura.
 */
data class SessionRow(
    val id: String,
    val title: String,
    val startedAt: Instant,
    val mode: ReadingMode,
    /**
     * null: no hay lectura que resumir, y un «0 WPM» se leería como una medida. Pasa con una sesión con plan
     * que se cerró sin llegar a leer su texto del nivel (o su texto, en un experimento), con una sesión de un
     * texto que no presentó ninguna palabra, y siempre con la línea base y con una ronda de transferencia,
     * que ninguna de sus lecturas resume, aunque la ronda tenga una sola prueba.
     */
    val achievedWpm: Double?,
    val comprehension: Double?,
    val effectiveWpm: Double?,
    /**
     * Lo que resume la fila no entra en las series que se analizan: quedó a medias, el timing no fue
     * válido, la extracción del texto era mala o el ahorro de batería estaba puesto (docs/03 §2.3). En
     * una sesión con plan, con la exclusión del paso del nivel (docs/04 §6.6): la de la
     * sesión dice solo que algún paso quedó a medias, y los medidos cuentan igual.
     */
    val excluded: Boolean,
    val planKind: SessionPlanKind = SessionPlanKind.READING,
    /**
     * Leyó el texto continuo en dos columnas (docs/10 §119c): el modo 1, pero no la condición de control
     * ([ReadingRow.inColumns]). La fila lo dice en su modo, para no llamarla «lectura convencional».
     */
    val inColumns: Boolean = false,
)

/**
 * Una lectura: un paso que leyó un texto (docs/03 §2.4). Una sesión de un texto tiene una,
 * su paso 0, espejo de la sesión; una completa o una corta, varias, cada una en su modo. Es de lo que
 * salen las medias.
 */
data class ReadingRow(
    val mode: ReadingMode,
    val achievedWpm: Double,
    val comprehension: Double?,
    val effectiveWpm: Double?,
    /** El paso quedó fuera del análisis (docs/04 §6.6): con su propia exclusión, no la de la sesión. */
    val excluded: Boolean,
    /**
     * Es el **texto continuo en dos columnas** (docs/10 §119c, `readsInColumns`): el modo 1, pero no la
     * condición de control. Va en su propia media ([ModeSummary.inColumns]) y no en la del modo 1: con
     * renglones de unos 18 caracteres su velocidad no es la de la página entera, que es por lo mismo que
     * no alimenta la curva del adaptativo (`feedsCurve`). Lo dice la configuración congelada de la
     * lectura, sin `ReadingMode` propio: lo que se presentó fue el modo 1.
     */
    val inColumns: Boolean = false,
    /**
     * Cuántos ítems puntuaron en sus preguntas inmediatas: el `questionCount` de su paso de preguntas, que
     * guarda los que puntúan de verdad (`PrepareStepQuestions`). null si no se sabe: una sesión de un texto
     * no lo guarda, y su comprensión solo existe con cuatro o más (el suelo del generador y de Ajustes, G51).
     */
    val items: Int? = null,
    /**
     * La fórmula de su velocidad efectiva (`session_step.scoreFormulaId`, docs/10 §122d), o
     * [ScoreFormula.NONE] si la fila no la dice. Dos fórmulas dan números distintos del mismo par de velocidad
     * y comprensión, así que la media efectiva solo junta las de una (G331, [summaryOf]).
     */
    val scoreFormulaId: String = ScoreFormula.NONE,
) {
    /**
     * Su comprensión es una medida por sí sola (G51, [StepQuestionSplit.measuresAlone]). La de un paso del
     * par, de tres ítems, no: con tres, un porcentaje finge una resolución que no hay (docs/06
     * §7), así que no entra en una media en porcentaje y se cuenta aparte, en recuento ([CountedMode]).
     */
    val measuresAlone: Boolean get() = items == null || StepQuestionSplit.measuresAlone(items)
}

/**
 * El resumen de arriba. **Ningún promedio de WPM sale sin decir sobre cuántas lecturas medidas se
 * calculó** (CLAUDE.md, regla 2): una media de velocidad sobre lecturas sin comprensión es el
 * número decorativo que el proyecto no enseña.
 *
 * Y las medias van **por modo** ([byMode]). Leer palabra a palabra, en grupos, con zonas sobre una
 * página o una página sin ritmo impuesto son condiciones distintas —las que comparan los
 * experimentos de docs/08 §3—, y una media que las mezclara no describiría ninguna: subiría o
 * bajaría con la proporción de sesiones de cada modo, no con cómo se lee. Desde la fase 6 las medias
 * salen de las **lecturas** ([ReadingRow]) y no de las sesiones: una completa lee en cuatro modos, y
 * cada lectura cuenta en el suyo.
 *
 * **Una lectura con menos de cuatro ítems no entra en ellas** (G51): las del par de la completa, de tres
 * preguntas cada una, se cuentan aparte, en recuento y por modo ([counted]), como en el resumen de la
 * sesión: «2 de 3», no «67 %» (docs/06 §7).
 *
 * **La velocidad efectiva media sale de una sola fórmula** (G331, docs/10 §122d): las dos que se pueden
 * elegir en Ajustes dan números distintos de la misma lectura, y una media que las mezclara subiría o
 * bajaría por un ajuste y no por el lector. Se elige como en el panel (`SameScoreFormula`): la conocida con
 * más lecturas medidas y, a igualdad, la primera vista. Las demás se cuentan aparte y se dicen. El WPM y la
 * comprensión medios no dependen de la fórmula y van sobre todas las medidas.
 *
 * @property sessions las sesiones cerradas.
 * @property hasPlans alguna es una sesión con plan: entonces las lecturas no son las sesiones, y se dice.
 * @property scoreFormulaId la fórmula de las velocidades efectivas medias, o null si ninguna lectura medida
 *   dice la suya. **Nunca el centinela** [ScoreFormula.NONE].
 * @property otherScoreFormula las lecturas medidas con otra fórmula conocida: fuera de la media efectiva.
 * @property unknownScoreFormula las lecturas medidas cuya fila no dice la fórmula: fuera de la media efectiva,
 *   porque no se sabe en qué escala están.
 */
data class StatsSummary(
    val sessions: Int = 0,
    /** Las lecturas de esas sesiones: las que empezaron. */
    val total: Int = 0,
    /**
     * Las que entran en las medias: con comprensión medida, con ítems bastantes para medir por sí solas
     * **y** dentro del análisis. Son las únicas de las que se puede decir algo en porcentaje.
     */
    val measured: Int = 0,
    /** Medidas pero fuera del análisis (docs/03 §2.3). No entran en las medias. */
    val excluded: Int = 0,
    /** Las medias de cada modo con alguna lectura medida, en el orden de [ReadingMode]. */
    val byMode: List<ModeSummary> = emptyList(),
    /**
     * Las lecturas dentro del análisis con menos de cuatro ítems, por modo y en recuento (G51), en el orden
     * de [ReadingMode]. No entran en [byMode] ni en [measured].
     */
    val counted: List<CountedMode> = emptyList(),
    val hasPlans: Boolean = false,
    val scoreFormulaId: String? = null,
    val otherScoreFormula: Int = 0,
    val unknownScoreFormula: Int = 0,
) {
    /** Las de [counted]: dentro del análisis, pero con muy pocos ítems para un porcentaje. */
    val fewItems: Int get() = counted.sumOf { it.readings }

    /**
     * Las que no entran ni en las medias ni en el recuento, por lo que sea: sin medir o excluidas. Se
     * dicen: son parte de lo que pasó.
     */
    val unmeasured: Int get() = total - measured - fewItems
}

/**
 * Las medias de una **condición**, sobre sus lecturas medidas y dentro del análisis: un modo, y el modo 1
 * partido en dos por [inColumns] (docs/10 §119c). Las dos columnas se guardan con el modo 1 y no son la
 * condición de control, así que no se promedian con ella.
 */
data class ModeSummary(
    val mode: ReadingMode,
    /** Sobre cuántas lecturas se calcularon: nunca cero, o el modo no saldría. */
    val measured: Int,
    val meanWpm: Double,
    /** Comprensión bruta media. */
    val meanComprehension: Double,
    /**
     * Velocidad efectiva media, solo de sus lecturas con la fórmula del resumen ([StatsSummary.scoreFormulaId]);
     * null si ninguna de ellas la tiene.
     */
    val meanEffectiveWpm: Double?,
    /** El texto continuo en dos columnas, aparte del modo 1 ([ReadingRow.inColumns]). */
    val inColumns: Boolean = false,
)

/**
 * Las lecturas de un modo con menos de cuatro ítems cada una, juntas en recuento (G51): los aciertos y los
 * ítems de todas, nunca un porcentaje.
 */
data class CountedMode(
    val mode: ReadingMode,
    /** Cuántas lecturas: nunca cero, o el modo no saldría. */
    val readings: Int,
    val correct: Int,
    val items: Int,
    /** El texto continuo en dos columnas, aparte del modo 1 ([ReadingRow.inColumns]). */
    val inColumns: Boolean = false,
)

/**
 * Construye el resumen. Está fuera del ViewModel para poder probarlo en la JVM, y sobre todo para
 * que la regla del promedio esté en un sitio y no repartida por la pantalla.
 */
fun summaryOf(
    readings: List<ReadingRow>,
    sessions: Int = readings.size,
    hasPlans: Boolean = false,
): StatsSummary {
    val (measured, few) = readings.filter { it.comprehension != null && !it.excluded }.partition { it.measuresAlone }
    val (known, unknown) = measured.partition { it.scoreFormulaId != ScoreFormula.NONE }
    // La fórmula con más lecturas medidas; a igualdad, la primera vista (`eachCount` guarda el orden de
    // llegada y `maxByOrNull` se queda con el primer máximo), igual que `SameScoreFormula.of` en el panel.
    val formula = known.groupingBy { it.scoreFormulaId }.eachCount().maxByOrNull { it.value }?.key
    return StatsSummary(
        sessions = sessions,
        total = readings.size,
        measured = measured.size,
        excluded = readings.count { it.comprehension != null && it.excluded },
        // Las medias van **solo** sobre las medidas y dentro del análisis. Mezclar una lectura sin
        // comprensión subiría la media de WPM sin que nada la respalde, que es el número que la
        // regla 2 prohíbe; y mezclar una excluida contradiría lo que `excludedFromAnalysis`
        // significa, que es exactamente «esta no entra en las series que se analizan».
        byMode = measured.byCondition().map { (condition, rows) ->
            ModeSummary(
                mode = condition.mode,
                measured = rows.size,
                meanWpm = rows.map { it.achievedWpm }.average(),
                meanComprehension = rows.mapNotNull { it.comprehension }.average(),
                // Solo las de la fórmula elegida (G331): dos fórmulas no se promedian.
                meanEffectiveWpm = rows.filter { it.scoreFormulaId == formula }
                    .mapNotNull { it.effectiveWpm }
                    .averageOrNull(),
                inColumns = condition.inColumns,
            )
        },
        // Con menos de cuatro ítems el porcentaje es el ruido (G51): se cuentan aciertos e ítems, y así
        // se enseñan. La bruta guardada es aciertos entre ítems, así que los aciertos salen de ella.
        counted = few.byCondition().map { (condition, rows) ->
            CountedMode(
                mode = condition.mode,
                readings = rows.size,
                correct = rows.sumOf { (checkNotNull(it.comprehension) * checkNotNull(it.items)).roundToInt() },
                items = rows.sumOf { checkNotNull(it.items) },
                inColumns = condition.inColumns,
            )
        },
        hasPlans = hasPlans,
        scoreFormulaId = formula,
        otherScoreFormula = known.count { it.scoreFormulaId != formula },
        unknownScoreFormula = unknown.size,
    )
}

private fun List<Double>.averageOrNull(): Double? = if (isEmpty()) null else average()

/**
 * La condición de una lectura: su modo y, dentro del modo 1, si leyó en dos columnas. Es la clave con que
 * se agrupa lo que se promedia y lo que se cuenta: el texto continuo en columnas se guarda con el modo 1 y
 * con renglones de unos 18 caracteres su velocidad no es la de la condición de control (`readsInColumns`,
 * `feedsCurve`), así que una media que los juntara no describiría ninguno de los dos, que es lo que G90
 * prohíbe. No hace falta un `ReadingMode` nuevo: lo que se presentó fue el modo 1, y lo dice su
 * configuración congelada.
 */
private data class ReadingCondition(
    val mode: ReadingMode,
    val inColumns: Boolean,
)

/** Por condición, en el orden de [ReadingMode] y, en el modo 1, la página entera antes de las columnas. */
private fun List<ReadingRow>.byCondition(): List<Pair<ReadingCondition, List<ReadingRow>>> =
    groupBy { ReadingCondition(it.mode, it.inColumns) }
        .entries
        .sortedWith(compareBy({ it.key.mode }, { it.key.inColumns }))
        .map { it.key to it.value }

// --- El panel de docs/07 §8.1–8.3 (fase 7) -----------------------------------------------------------

/** Las dos mitades de la pantalla. El panel es la de partida: es lo que esta pantalla es desde la fase 7. */
enum class StatsTab {
    /** El gráfico de docs/07 §8.1 y las tarjetas de §8.2. */
    DASHBOARD,

    /** Las medias por modo, «Ejercicios» y la lista de sesiones de docs/07 §8. */
    SESSIONS,
}

/**
 * Una sección del panel: **leyéndose, leída, o que no se pudo leer**. Tres casos y no un contenido que
 * puede venir vacío, porque «vacío» ya significa algo en este panel —«sin medir», «aún no hay datos
 * suficientes»— y las otras dos cosas no son eso.
 *
 * Es el sitio donde P1 se juega algo por los **dos** lados (docs/00; G315): pintar una sección que no se
 * ha leído como si estuviera vacía afirma que no hay nada medido, y pintar una que falló como vacía afirma
 * que no hay nada que medir. Las dos son falsas y las dos suenan prudentes. El sellado obliga a escribir
 * las tres ramas: lo que no se ha leído se dice, y lo que falló se dice distinto.
 */
sealed interface DashboardSection<out T> {
    /**
     * El contenido, o **null si no se ha leído**. Un null de aquí **no es «vacío»**: no se puede usar
     * para decir que no hay datos, solo para no pintar.
     */
    val readyOrNull: T?

    /** Todavía se está leyendo. */
    data object Loading : DashboardSection<Nothing> {
        override val readyOrNull: Nothing? get() = null
    }

    /** Leída. [value] puede estar vacío, y entonces **el vacío es el dato** y la tarjeta dice por qué. */
    data class Ready<out T>(val value: T) : DashboardSection<T> {
        override val readyOrNull: T get() = value
    }

    /** No se pudo leer. No es «no hay nada»: es que no se sabe (docs/07 §8). */
    data object Failed : DashboardSection<Nothing> {
        override val readyOrNull: Nothing? get() = null
    }
}

/**
 * El mismo caso con otro contenido: [DashboardSection.Loading] y [DashboardSection.Failed] pasan tal cual.
 * Sirve para derivar un dato de una sección **sin perder** que no se ha leído, que es el error de G315.
 */
fun <T, R> DashboardSection<T>.map(transform: (T) -> R): DashboardSection<R> = when (this) {
    is DashboardSection.Ready -> DashboardSection.Ready(transform(value))
    DashboardSection.Loading -> DashboardSection.Loading
    DashboardSection.Failed -> DashboardSection.Failed
}

/**
 * El panel entero (docs/07 §8.1–8.2). Cada tarjeta recibe el tipo de `:domain` **tal cual**: los sellados
 * de `DashboardCards`, `DashboardChart` y `DashboardRetention` ya llevan dentro lo que hay que enseñar y lo
 * que hay que callar, y volver a mapearlos aquí solo daría ocasión de perder un caso.
 *
 * @property chart el gráfico de §8.1 con su nube, su curva, su objetivo y sus opciones de bucket.
 * @property sustainable la serie de la velocidad sostenible **del bucket que dice el selector de §8.1**.
 *   `Ready(null)` es **«no hay ningún bucket elegido»** —el selector no ofrece ninguno— y no «ese bucket no
 *   dejó serie», que es `SustainableSeriesCard.NoData` y afirma algo de **un** bucket concreto.
 * @property heatMap las dieciséis celdas de docs/10 §92b, llenas o vacías, siempre las dieciséis.
 * @property cards «Comparación de modos», «Fatiga vs. velocidad», «Transferencia», «Retrocesos» y
 *   «Volumen», que salen de la misma agregación.
 * @property drills una tarjeta por ejercicio con alguna pasada; vacía si no hay ninguna.
 * @property retention la curva de olvido. Va aparte porque **no es un flujo**: su censo cuenta citas ya
 *   vencidas y eso necesita un instante, así que se vuelve a pedir cuando la pantalla pasa a primer plano
 *   (`LoadRetentionCard`).
 * @property previousObservations si se pide la curva superpuesta de hace N observaciones del **mismo**
 *   bucket (§8.1); null, ninguna.
 */
data class DashboardUiState(
    val chart: DashboardSection<ComprehensionChart> = DashboardSection.Loading,
    val sustainable: DashboardSection<SustainableSeriesCard?> = DashboardSection.Loading,
    val heatMap: DashboardSection<List<GenreHeatCell>> = DashboardSection.Loading,
    val cards: DashboardSection<ReadingCards> = DashboardSection.Loading,
    val drills: DashboardSection<List<DrillCard>> = DashboardSection.Loading,
    val retention: DashboardSection<RetentionCard> = DashboardSection.Loading,
    val previousObservations: Int? = null,
) {
    /**
     * Alguna sección sigue sin leerse, así que el panel se está llenando. **Se dice una vez y arriba**, y no
     * en el hueco de cada tarjeta: una sección que no se ha leído no se dibuja, porque dibujarla vacía
     * afirmaría que no hay nada medido, y seis avisos de «cargando» en cadena no dicen nada más que uno.
     */
    val loading: Boolean get() = sections.any { it is DashboardSection.Loading }

    /**
     * **Ningún bucket tiene todavía nada que enseñar**: ni una lectura dibujable ni una observación. Es el
     * caso de una instalación nueva, y entonces el panel dice qué falta para que haya algo (docs/07 §8:
     * «recién instalada, la app no enseña ningún WPM»), porque dieciséis celdas vacías y nueve tarjetas que
     * dicen «sin medir» no explican por dónde se empieza.
     *
     * **No basta con que la lista de opciones esté vacía.** `optionsOf` ofrece un bucket en cuanto hay una
     * lectura suya, medida o no, y con estado del adaptativo o sin él: importar un texto, leer un trozo y
     * salir sin responder el cuestionario deja un bucket con cero puntos y cero observaciones. Con la lista
     * vacía como condición, esa lectura apagaba la única tarjeta que explica por dónde se empieza y dejaba
     * el panel vacío y mudo, que es justo lo que esta tarjeta existe para evitar. Por eso mira **los dos
     * recuentos de cada opción** —sus puntos y sus observaciones, que `BucketOption` trae separados—: sin
     * opciones ninguna los incumple, así que el caso de la instalación nueva sigue saliendo.
     *
     * **Solo cuando el gráfico se ha leído.** Mientras carga o si falló no se sabe, y decir «todavía no
     * has medido nada» sería el error simétrico de G315: afirmar que no hay nada que medir es tan falso
     * como esconder que sí lo hay.
     *
     * Y lo que afirma es exactamente eso, que no hay nada que dibujar. **No dice nada de las demás
     * tarjetas**: cada una explica por su cuenta qué le falta, y una lectura sin familia de modo —la
     * exploración, la sesión compuesta— no tiene bucket y sí puede estar en algunas.
     */
    val hasNothingYet: Boolean
        get() = chart.readyOrNull?.options?.all { it.points == 0 && it.observations == 0 } == true

    /**
     * Las seis secciones. Existe para que [loading] no se olvide de una al añadir la séptima: una sección
     * nueva que no entre aquí dejaría el panel diciendo que ya está leído cuando no lo está.
     */
    private val sections: List<DashboardSection<Any?>>
        get() = listOf(chart, sustainable, heatMap, cards, drills, retention)
}

/** Lo que el lector puede hacer en la pantalla. */
sealed interface StatsIntent {
    /** Cambiar de pestaña. Va al estado, no a un `remember`: una rotación no cambia de mitad. */
    data class SelectTab(val tab: StatsTab) : StatsIntent

    /**
     * Elegir el bucket del gráfico y de la serie de la sostenible (docs/07 §8.1). Sin ninguno elegido, el
     * dominio abre **el que más observaciones tiene**, con un criterio determinista (G308): esto solo hace
     * falta para cambiarlo.
     */
    data class SelectBucket(val bucket: AdaptiveBucket) : StatsIntent

    /**
     * Superponer la curva de hace [observations] observaciones del **mismo** bucket, o quitarla con null
     * (docs/07 §8.1: «dos buckets no son dos momentos de lo mismo»).
     */
    data class ShowPreviousCurve(val observations: Int?) : StatsIntent
}

/**
 * La petición del gráfico después de [intent] (`ComprehensionChartRequest`). Pura, para poder probar el
 * selector sin base y sin ViewModel.
 *
 * **Cambiar de bucket no quita la curva superpuesta**: la superposición es del mismo bucket que se esté
 * mirando, así que sigue teniendo sentido en el nuevo. Lo que **no** se hace es recordar una selección por
 * bucket: hay una petición y una sola, como hay un selector.
 */
fun ComprehensionChartRequest.after(intent: StatsIntent): ComprehensionChartRequest = when (intent) {
    is StatsIntent.SelectBucket -> copy(bucket = intent.bucket)
    is StatsIntent.ShowPreviousCurve -> copy(previousObservations = intent.observations)
    is StatsIntent.SelectTab -> this
}
