package app.lectio.feature.stats

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import java.time.Instant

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
)

/**
 * Una sesión en la lista. [comprehension] nulo es **«sin medir»**, y no un cero: la pantalla tiene
 * que poder decir la diferencia, porque un cero significaría que no se entendió nada.
 *
 * En una sesión con plan ([planKind] distinto de `READING`) los números, [mode], [title] y [excluded]
 * son los de su texto del nivel, el paso que la fila de la sesión resume (`closedWithSteps`): así el WPM
 * va con la comprensión de la misma lectura (regla 2). Sus demás lecturas cuentan en las medias de su modo.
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
)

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
 * @property sessions las sesiones cerradas.
 * @property hasPlans alguna es una sesión con plan: entonces las lecturas no son las sesiones, y se dice.
 */
data class StatsSummary(
    val sessions: Int = 0,
    /** Las lecturas de esas sesiones: las que empezaron. */
    val total: Int = 0,
    /**
     * Las que entran en las medias: con comprensión medida **y** dentro del análisis. Son las
     * únicas de las que se puede decir algo.
     */
    val measured: Int = 0,
    /** Medidas pero fuera del análisis (docs/03 §2.3). No entran en las medias. */
    val excluded: Int = 0,
    /** Las medias de cada modo con alguna lectura medida, en el orden de [ReadingMode]. */
    val byMode: List<ModeSummary> = emptyList(),
    val hasPlans: Boolean = false,
) {
    /** Las que no entran en las medias, por lo que sea. Se dicen: son parte de lo que pasó. */
    val unmeasured: Int get() = total - measured
}

/** Las medias de un modo, sobre sus lecturas medidas y dentro del análisis. */
data class ModeSummary(
    val mode: ReadingMode,
    /** Sobre cuántas lecturas se calcularon: nunca cero, o el modo no saldría. */
    val measured: Int,
    val meanWpm: Double,
    /** Comprensión bruta media. */
    val meanComprehension: Double,
    /** Velocidad efectiva media; null si ninguna de sus lecturas la tiene. */
    val meanEffectiveWpm: Double?,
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
    val measured = readings.filter { it.comprehension != null && !it.excluded }
    return StatsSummary(
        sessions = sessions,
        total = readings.size,
        measured = measured.size,
        excluded = readings.count { it.comprehension != null && it.excluded },
        // Las medias van **solo** sobre las medidas y dentro del análisis. Mezclar una lectura sin
        // comprensión subiría la media de WPM sin que nada la respalde, que es el número que la
        // regla 2 prohíbe; y mezclar una excluida contradiría lo que `excludedFromAnalysis`
        // significa, que es exactamente «esta no entra en las series que se analizan».
        byMode = measured.groupBy { it.mode }.toSortedMap().map { (mode, rows) ->
            ModeSummary(
                mode = mode,
                measured = rows.size,
                meanWpm = rows.map { it.achievedWpm }.average(),
                meanComprehension = rows.mapNotNull { it.comprehension }.average(),
                meanEffectiveWpm = rows.mapNotNull { it.effectiveWpm }.averageOrNull(),
            )
        },
        hasPlans = hasPlans,
    )
}

private fun List<Double>.averageOrNull(): Double? = if (isEmpty()) null else average()
