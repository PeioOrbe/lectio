package app.lectio.feature.stats

import app.lectio.core.model.ReadingMode
import java.time.Instant

/**
 * Las estadísticas básicas de la fase 3 (docs/08 §8). El dashboard con la curva de docs/07 §8.1
 * llega en la fase 7; aquí solo está lo que hace falta para ver lo que ya se mide.
 */
data class StatsUiState(
    val loading: Boolean = true,
    val sessions: List<SessionRow> = emptyList(),
    val summary: StatsSummary = StatsSummary(),
)

/**
 * Una sesión en la lista. [comprehension] nulo es **«sin medir»**, y no un cero: la pantalla tiene
 * que poder decir la diferencia, porque un cero significaría que no se entendió nada.
 */
data class SessionRow(
    val id: String,
    val title: String,
    val startedAt: Instant,
    val mode: ReadingMode,
    val achievedWpm: Double,
    val comprehension: Double?,
    val effectiveWpm: Double?,
    /**
     * La sesión no entra en las series que se analizan: quedó a medias, el timing no fue válido,
     * la extracción del texto era mala o el ahorro de batería estaba puesto (docs/03 §2.3).
     */
    val excluded: Boolean,
)

/**
 * El resumen de arriba. **Ningún promedio de WPM sale sin decir sobre cuántas sesiones medidas se
 * calculó** (CLAUDE.md, regla 2): una media de velocidad sobre sesiones sin comprensión es el
 * número decorativo que el proyecto no enseña.
 *
 * Y las medias van **por modo** ([byMode]). Leer palabra a palabra, en grupos, con zonas sobre una
 * página o una página sin ritmo impuesto son condiciones distintas —las que comparan los
 * experimentos de docs/08 §3—, y una media que las mezclara no describiría ninguna: subiría o
 * bajaría con la proporción de sesiones de cada modo, no con cómo se lee. Desde la fase 4 hay cinco.
 */
data class StatsSummary(
    val total: Int = 0,
    /**
     * Las que entran en las medias: con comprensión medida **y** dentro del análisis. Son las
     * únicas de las que se puede decir algo.
     */
    val measured: Int = 0,
    /** Medidas pero fuera del análisis (docs/03 §2.3). Se enseñan en la lista y no en las medias. */
    val excluded: Int = 0,
    /** Las medias de cada modo con alguna sesión medida, en el orden de [ReadingMode]. */
    val byMode: List<ModeSummary> = emptyList(),
) {
    /** Las que no entran en las medias, por lo que sea. Se dicen: son parte de lo que pasó. */
    val unmeasured: Int get() = total - measured
}

/** Las medias de un modo, sobre sus sesiones medidas y dentro del análisis. */
data class ModeSummary(
    val mode: ReadingMode,
    /** Sobre cuántas sesiones se calcularon: nunca cero, o el modo no saldría. */
    val measured: Int,
    val meanWpm: Double,
    /** Comprensión bruta media. */
    val meanComprehension: Double,
    /** Velocidad efectiva media; null si ninguna de sus sesiones la tiene. */
    val meanEffectiveWpm: Double?,
)

/**
 * Construye el resumen. Está fuera del ViewModel para poder probarlo en la JVM, y sobre todo para
 * que la regla del promedio esté en un sitio y no repartida por la pantalla.
 */
fun summaryOf(sessions: List<SessionRow>): StatsSummary {
    val measured = sessions.filter { it.comprehension != null && !it.excluded }
    return StatsSummary(
        total = sessions.size,
        measured = measured.size,
        excluded = sessions.count { it.comprehension != null && it.excluded },
        // Las medias van **solo** sobre las medidas y dentro del análisis. Mezclar una sesión sin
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
    )
}

private fun List<Double>.averageOrNull(): Double? = if (isEmpty()) null else average()
