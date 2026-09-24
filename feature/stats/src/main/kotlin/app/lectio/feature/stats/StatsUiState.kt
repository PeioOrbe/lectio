package app.lectio.feature.stats

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.domain.StepQuestionSplit
import java.time.Instant
import kotlin.math.roundToInt

/**
 * Las estadísticas básicas (docs/08 §8, fase 3; por pasos desde la fase 6). El dashboard con la curva de
 * docs/07 §8.1 llega en la fase 7; aquí solo está lo que hace falta para ver lo que ya se mide.
 *
 * @property failed las sesiones o sus pasos no se pudieron leer: se dice, en vez de quedarse cargando
 *   (docs/07 §8).
 * @property drills el apartado «Ejercicios»: un ejercicio por fila, solo los que tienen alguna pasada.
 */
data class StatsUiState(
    val loading: Boolean = true,
    val failed: Boolean = false,
    val sessions: List<SessionRow> = emptyList(),
    val summary: StatsSummary = StatsSummary(),
    val drills: List<DrillStat> = emptyList(),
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
 * su modo.
 */
data class SessionRow(
    val id: String,
    val title: String,
    val startedAt: Instant,
    val mode: ReadingMode,
    /**
     * null: una sesión con plan que se cerró sin llegar a leer su texto del nivel. No hay lectura que
     * resumir, y un «0 WPM» se leería como una medida.
     */
    val achievedWpm: Double?,
    val comprehension: Double?,
    val effectiveWpm: Double?,
    /**
     * Lo que resume la fila no entra en las series que se analizan: quedó a medias, el timing no fue
     * válido, la extracción del texto era mala o el ahorro de batería estaba puesto (docs/03 §2.3). En
     * una sesión con plan, con la exclusión del paso del nivel (docs/fase-6-diseno.md §5): la de la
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
 * Una lectura: un paso que leyó un texto (docs/fase-6-diseno.md §1). Una sesión de un texto tiene una,
 * su paso 0, espejo de la sesión; una completa o una corta, varias, cada una en su modo. Es de lo que
 * salen las medias.
 */
data class ReadingRow(
    val mode: ReadingMode,
    val achievedWpm: Double,
    val comprehension: Double?,
    val effectiveWpm: Double?,
    /** El paso quedó fuera del análisis (docs/fase-6-diseno.md §5): con su propia exclusión, no la de la sesión. */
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
) {
    /**
     * Su comprensión es una medida por sí sola (G51, [StepQuestionSplit.measuresAlone]). La de un paso del
     * par, de tres ítems, no: con tres, un porcentaje finge una resolución que no hay (docs/fase-6-diseno.md
     * §3.4), así que no entra en una media en porcentaje y se cuenta aparte, en recuento ([CountedMode]).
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
 * sesión: «2 de 3», no «67 %» (docs/fase-6-diseno.md §3.4).
 *
 * @property sessions las sesiones cerradas.
 * @property hasPlans alguna es una sesión con plan: entonces las lecturas no son las sesiones, y se dice.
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
    /** Velocidad efectiva media; null si ninguna de sus lecturas la tiene. */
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
                meanEffectiveWpm = rows.mapNotNull { it.effectiveWpm }.averageOrNull(),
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
