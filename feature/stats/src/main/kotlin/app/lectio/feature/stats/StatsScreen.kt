package app.lectio.feature.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.ui.claim.ClaimNote
import app.lectio.core.ui.layout.WIDE_TWO_COLUMN_MAX_WIDTH
import app.lectio.core.ui.layout.WideGrid
import app.lectio.core.ui.layout.contentSideMargin
import app.lectio.core.ui.layout.isWideWindow
import app.lectio.core.ui.text.DrillThresholdBound
import app.lectio.core.ui.text.drillThresholdText
import app.lectio.core.ui.text.drillThresholdValueText
import app.lectio.core.ui.text.drillTypeLabel
import app.lectio.domain.DashboardTrend
import app.lectio.domain.DrillCard
import app.lectio.domain.ReadingCards
import app.lectio.domain.SustainableSeriesCard
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * El **panel** de docs/07 §8.1–8.3 y las **estadísticas por sesión** de la fase 3, en dos pestañas.
 *
 * Es la pantalla donde más fácil sería incumplir la **regla 2** de `CLAUDE.md`, y por eso el reparto de
 * responsabilidades es el que es: **este fichero no fabrica ni una cifra, y no dibuja ninguna**. El gráfico
 * y las nueve tarjetas reciben los tipos sellados de `:domain` tal cual —`BucketCurve`, `SustainableSpeed`,
 * `GenreHeatCell`, `VolumeCard`, `RetentionWindowSeries`, `DashboardTrend`—, que son los que ya distinguen
 * «no se midió» de «cero» y los que no dejan sacar un WPM de resultado sin su comprensión al lado.
 *
 * Lo que el anfitrión aporta son tres cosas, y **ninguna lleva un número medido**: el orden de las
 * tarjetas, qué se dice cuando una sección **no se ha leído** o **no se pudo leer**
 * ([DashboardSection]), y las notas de §8.3. Los dos controles del selector —qué grupo y si se superpone la
 * curva de hace N observaciones— los dibuja `ComprehensionChartSection`, que es sin estado y avisa; el
 * estado es de aquí, y por eso los avisos vuelven como [StatsIntent].
 *
 * Y en la mitad de las sesiones, como desde la fase 3: cada fila enseña su WPM **con** su comprensión al
 * lado, y cuando no se midió lo dice; las medias van solo sobre las lecturas medidas, una por modo, y cada
 * una dice sobre cuántas; las de menos de cuatro preguntas —el par de la completa— van aparte, en recuento y
 * sin WPM (G51).
 */
@Composable
fun StatsScreen(
    state: StatsUiState,
    onIntent: (StatsIntent) -> Unit,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onBack) { Text(stringResource(I18nR.string.common_back)) }
            Text(
                stringResource(R.string.stats_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        // Las dos pestañas están siempre: la mitad de las sesiones puede estar cargando o haber fallado y
        // el panel se sigue viendo, y al revés. Antes un fallo de lectura dejaba la pantalla entera vacía.
        TabRow(selectedTabIndex = state.tab.ordinal) {
            StatsTab.entries.forEach { tab ->
                Tab(
                    selected = tab == state.tab,
                    onClick = { onIntent(StatsIntent.SelectTab(tab)) },
                    text = { Text(stringResource(tab.label())) },
                )
            }
        }
        when (state.tab) {
            StatsTab.DASHBOARD -> DashboardTab(state.dashboard, onIntent)
            StatsTab.SESSIONS -> SessionsTab(state)
        }
    }
}

// --- El panel (docs/07 §8.1–8.3) ---------------------------------------------------------------------

/**
 * El panel: el gráfico de §8.1 con su selector y las nueve tarjetas de §8.2, y al final lo que el panel
 * **no** hace (§8.3), que es tan parte de la pantalla como las tarjetas.
 *
 * El orden es el de la tabla de §8.2 con dos salvedades escritas a propósito: las cuatro tarjetas que salen
 * de la misma agregación de lecturas van seguidas —si no, el panel diría dos veces que se está leyendo lo
 * mismo—, y **«Volumen» va última**, que es lo que el documento pide («deliberadamente en último lugar»).
 *
 * Lo que este composable **no** hace: no oculta ninguna tarjeta por estar vacía. Una tarjeta vacía dice qué
 * le falta, y eso es el dato (§8.3: no se ocultan los resultados incómodos, y lo que no se midió se dice).
 * Lo que no se dibuja es lo que **no se ha leído**, porque dibujarlo vacío afirmaría que no hay nada medido;
 * que el panel se está llenando se dice arriba y una sola vez. Y lo que no se **pudo** leer se dice también
 * una sola vez por lectura: «Volumen» sale de la misma que las cuatro de su grupo, así que su fallo ya está
 * escrito más arriba y su hueco se queda sin tarjeta en vez de repetir la misma frase.
 */
@Composable
private fun DashboardTab(
    state: DashboardUiState,
    onIntent: (StatsIntent) -> Unit,
) {
    val wide = isWideWindow()
    LazyColumn(
        Modifier
            .fillMaxSize()
            .padding(horizontal = contentSideMargin(16.dp, WIDE_TWO_COLUMN_MAX_WIDTH)),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.loading) {
            item { Note(stringResource(R.string.stats_dashboard_loading)) }
        }
        if (state.hasNothingYet) {
            item { NothingYetCard() }
        }
        item {
            // El gráfico **y su selector** son del otro módulo y no tienen estado: reciben el
            // `ComprehensionChart` de `:domain` y avisan de qué ha tocado el lector. Quién decide qué se pide
            // es esto (docs/07 §8.1), y por eso los dos avisos vuelven como intenciones.
            Section(state.chart) { chart ->
                ComprehensionChartSection(
                    chart = chart,
                    previousObservations = state.previousObservations,
                    onSelectBucket = { onIntent(StatsIntent.SelectBucket(it)) },
                    onShowPreviousCurve = { onIntent(StatsIntent.ShowPreviousCurve(it)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        item { Section(state.sustainable) { SustainableSection(it) } }
        // Hasta aquí llega el selector, y de aquí abajo no: se dice **donde se ve la frontera**, entre las
        // dos secciones que siguen al grupo elegido y las siete que van sobre todas las lecturas. Sin esto,
        // con doscientas observaciones de RSVP y tres del modo 1, elegir «Página a tu ritmo · narrativa»
        // cambiaba el gráfico y dejaba el resto igual, sin que nada dijera por qué.
        if (state.chart.readyOrNull?.selected != null) {
            item { Note(stringResource(R.string.stats_dashboard_scope_note)) }
        }
        item { Section(state.heatMap) { CardGenreHeatMap(cells = it, modifier = Modifier.fillMaxWidth()) } }
        item { Section(state.cards) { ReadingCardsColumn(it, wide) } }
        item { Section(state.retention) { CardRetention(card = it, modifier = Modifier.fillMaxWidth()) } }
        item { Section(state.drills) { DrillCardsColumn(it, wide) } }
        // «Volumen» sale de la **misma** lectura que las cuatro de arriba, y va última porque es lo que
        // docs/07 §8.2 pide de ella. Por eso no es otra `Section`: un fallo de esa lectura es uno, y dos
        // secciones lo escribían dos veces en la misma pantalla, como si fueran dos cosas que no se
        // pudieron leer. Ya se dijo arriba, en el hueco de las cuatro; aquí `readyOrNull` sirve solo para
        // no pintar, que es lo único para lo que su nulo vale.
        item { state.cards.readyOrNull?.let { CardVolume(card = it.volume, modifier = Modifier.fillMaxWidth()) } }
        item { DashboardNotes() }
    }
}

/**
 * Una sección del panel: su contenido si se leyó, el aviso si no se pudo leer, y **nada** mientras se lee.
 *
 * Las tres ramas están escritas porque dicen tres cosas distintas y una de ellas es la que P1 vigila por el
 * lado incómodo (G315): una sección que falló no es una sección vacía, y una vacía no es una que no se ha
 * leído. Pintar cualquiera de las dos como «sin datos» afirmaría que no hay nada que medir.
 */
@Composable
private fun <T> Section(
    section: DashboardSection<T>,
    content: @Composable (T) -> Unit,
) {
    when (section) {
        is DashboardSection.Ready -> content(section.value)
        DashboardSection.Loading -> Unit
        DashboardSection.Failed -> Note(stringResource(R.string.stats_dashboard_section_failed))
    }
}

/**
 * La serie de la velocidad sostenible, o que **no hay ningún bucket** del que enseñarla.
 *
 * Los dos casos se dicen distinto a propósito: sin bucket elegido no hay nada de lo que hablar, mientras que
 * `SustainableSeriesCard.NoData` afirma de **un** bucket concreto que ningún cierre suyo dejó sostenible, y
 * eso ya lo dice su tarjeta.
 */
@Composable
private fun SustainableSection(card: SustainableSeriesCard?) {
    if (card == null) {
        Note(stringResource(R.string.stats_dashboard_no_bucket))
    } else {
        CardSustainableSeries(card = card, modifier = Modifier.fillMaxWidth())
    }
}

/**
 * Las cuatro tarjetas que salen de la misma agregación de lecturas (docs/07 §8.2), seguidas y en el orden de
 * la tabla. «Volumen» no está aquí: va última, al final del panel.
 *
 * Debajo, la etiqueta P2 de la **velocidad efectiva**: tres de estas cuatro la enseñan, es una métrica que se
 * inventa esta app (docs/04 §7.2) y va dicho en la pantalla donde sale, no en la documentación.
 *
 * En la tableta van de dos en dos (G900), cada una entera: ninguna separa un WPM de su comprensión (regla 2).
 */
@Composable
private fun ReadingCardsColumn(
    cards: ReadingCards,
    wide: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        WideGrid(ReadingCard.entries, wide) { card ->
            when (card) {
                ReadingCard.MODES -> CardModeComparison(card = cards.modes, modifier = Modifier.fillMaxWidth())
                ReadingCard.FATIGUE -> CardFatigueVsSpeed(card = cards.fatigue, modifier = Modifier.fillMaxWidth())
                ReadingCard.TRANSFER -> CardTransfer(card = cards.transfer, modifier = Modifier.fillMaxWidth())
                ReadingCard.BACKTRACKS -> CardBacktracks(card = cards.backtracks, modifier = Modifier.fillMaxWidth())
            }
        }
        ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(R.string.stats_effective_note))
    }
}

/** Las cuatro tarjetas de [ReadingCardsColumn], en el orden de la tabla de docs/07 §8.2. */
private enum class ReadingCard { MODES, FATIGUE, TRANSFER, BACKTRACKS }

/**
 * La tarjeta «Ejercicios» de cada ejercicio con alguna pasada (docs/07 §8.2). Sin ninguna se dice, y no se
 * deja el hueco: un panel al que le falta una tarjeta no dice que falten datos.
 */
@Composable
private fun DrillCardsColumn(
    cards: List<DrillCard>,
    wide: Boolean,
) {
    if (cards.isEmpty()) {
        Note(stringResource(R.string.stats_dashboard_drills_none))
        return
    }
    WideGrid(cards, wide) { CardDrill(card = it, modifier = Modifier.fillMaxWidth()) }
}

/**
 * Lo que el panel enseña recién instalado: qué falta para que haya algo (docs/07 §8).
 *
 * Solo sale cuando ningún bucket tiene nada que enseñar, y eso solo se sabe cuando el gráfico se ha
 * leído ([DashboardUiState.hasNothingYet]). Lo que afirma es que no hay ninguna lectura que dibujar, no que
 * no se pueda medir nada: decir eso de una app que sí puede medir es el error simétrico de G315, y suena
 * prudente, que es lo que lo hace fácil de colar.
 */
@Composable
private fun NothingYetCard() {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.stats_dashboard_nothing_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.stats_dashboard_nothing_body), style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(R.string.stats_dashboard_nothing_needs, DashboardTrend.MIN_POINTS),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * «Lo que el dashboard no hace» (docs/07 §8.3), escrito en la pantalla y no solo en el documento: es lo que
 * deja leer el resto sin sacar conclusiones que los datos no sostienen.
 *
 * Las cuatro que se pueden decir al lector están aquí. La quinta de la lista —no felicitar por subir el
 * WPM— no es una frase que enseñar: es que no hay ninguna felicitación en toda la pantalla.
 */
@Composable
private fun DashboardNotes() {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.stats_dashboard_notes_title), style = MaterialTheme.typography.titleMedium)
            listOf(
                stringResource(R.string.stats_dashboard_note_wpm),
                stringResource(R.string.stats_dashboard_note_trend, DashboardTrend.MIN_POINTS),
                stringResource(R.string.stats_dashboard_note_alone),
                stringResource(R.string.stats_dashboard_note_nothing_hidden),
            ).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/** Una línea suelta del panel: lo que falta, lo que no se pudo leer, lo que aún no se ha pedido. */
@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

// --- Las estadísticas por sesión (docs/07 §8, fase 3; por pasos desde la fase 6) ----------------------

/**
 * Las medias por modo, «Ejercicios» y la lista de sesiones, tal como estaban. Su carga y su fallo son los de
 * esta mitad: el panel no depende de ellos.
 *
 * Mientras se leen **se dice**, y no se deja el área en blanco: un hueco vacío no distingue «todavía no se
 * ha leído» de «no hay ninguna sesión», que es lo mismo que [DashboardSection] resuelve en el panel. Su
 * espera es corta a propósito —el ViewModel no hace esperar a las sesiones por el panel—, pero corta no es
 * ninguna.
 */
@Composable
private fun SessionsTab(state: StatsUiState) {
    if (state.loading) {
        Text(
            stringResource(R.string.stats_sessions_loading),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        return
    }
    if (state.failed) {
        Text(
            stringResource(R.string.stats_failed),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        return
    }
    LazyColumn(
        Modifier
            .fillMaxSize()
            .padding(horizontal = contentSideMargin(16.dp)),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { SummaryCard(state.summary, state.showsEffectiveWpm) }
        if (state.drills.isNotEmpty()) item { DrillsCard(state.drills) }
        if (state.sessions.isEmpty()) {
            item { Text(stringResource(R.string.stats_empty), style = MaterialTheme.typography.bodyLarge) }
        }
        items(state.sessions, key = { it.id }) { row -> SessionCard(row) }
        item { Text(stringResource(R.string.stats_caveat), style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun SummaryCard(
    summary: StatsSummary,
    showsEffectiveWpm: Boolean,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Los dos recuentos van con su plural: «1 lectura en 1 sesión», no «1 lecturas en 1 sesiones».
            Text(
                stringResource(
                    R.string.stats_sessions,
                    pluralStringResource(R.plurals.stats_sessions_readings, summary.total, summary.total),
                    pluralStringResource(R.plurals.stats_sessions_sessions, summary.sessions, summary.sessions),
                    summary.measured,
                ),
                style = MaterialTheme.typography.titleMedium,
            )
            // P2: la velocidad efectiva es una hipótesis de esta app. Va **antes** del retorno de abajo:
            // sin medias, las filas pueden enseñarla igual (una lectura medida pero fuera del análisis la
            // conserva), y el número salía sin su etiqueta en ninguna parte de la pantalla.
            if (showsEffectiveWpm) ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(R.string.stats_effective_note))
            if (summary.measured == 0) {
                // Sin ninguna sesión medida no hay medias que enseñar, y decirlo es más útil que
                // tres guiones: explica qué falta para que las haya.
                Text(stringResource(R.string.stats_nothing_measured), style = MaterialTheme.typography.bodyMedium)
                CountedNote(summary)
                return@Column
            }
            summary.byMode.forEach { ModeFigures(it) }
            // G331: la velocidad efectiva media sale de una sola fórmula. Se dice cuál y qué se deja fuera solo
            // cuando hay algo fuera: con una sola fórmula no hay nada que avisar y la tarjeta no cambia.
            if (summary.otherScoreFormula + summary.unknownScoreFormula > 0) {
                ScoreFormulaNote(summary.scoreFormulaId, summary.otherScoreFormula, summary.unknownScoreFormula)
            }
            Text(
                stringResource(R.string.stats_by_mode_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (summary.hasPlans) {
                Text(
                    stringResource(R.string.stats_plans_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (summary.unmeasured > 0) {
                Text(
                    stringResource(
                        R.string.stats_unmeasured_note,
                        summary.unmeasured - summary.excluded,
                        summary.excluded,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            CountedNote(summary)
        }
    }
}

/**
 * Las lecturas de menos de cuatro preguntas —las del par de la completa—, fuera de las medias y en
 * recuento por modo (G51): «RSVP, 2 de 3 · RSVP con ORP, 3 de 3». Sin WPM: un recuento no es la
 * comprensión que la regla 2 pide al lado de una velocidad, y la de cada una está en su resumen.
 */
@Composable
private fun CountedNote(summary: StatsSummary) {
    if (summary.counted.isEmpty()) return
    val tallies = summary.counted.map {
        stringResource(R.string.stats_counted_mode, stringResource(it.mode.label(it.inColumns)), it.correct, it.items)
    }
    Text(
        pluralStringResource(
            R.plurals.stats_counted_note,
            summary.fewItems,
            summary.fewItems,
            tallies.joinToString(" · "),
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SessionCard(row: SessionRow) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                listOfNotNull(
                    row.startedAt.asDate(),
                    row.planKind.label()?.let { stringResource(it) },
                    stringResource(row.mode.label(row.inColumns)),
                    row.title.takeIf { it.isNotEmpty() },
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()
            val wpm = row.achievedWpm
            if (wpm == null) {
                // Sin lectura que resuma la fila: ni un «0 WPM» que parezca medida. Cada clase dice su motivo,
                // porque no es el mismo: la línea base y la transferencia no se resumen en una lectura
                // (docs/07 §6.2, docs/08 §4.1); las demás se cerraron antes de leer.
                Text(stringResource(row.planKind.notReadRes()), style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            Figure(I18nR.string.reader_summary_wpm_real, wpm.roundToInt().toString())
            Figure(
                I18nR.string.reader_summary_comprehension,
                row.comprehension?.asPercent() ?: stringResource(I18nR.string.reader_summary_comprehension_unmeasured),
            )
            Figure(
                R.string.stats_effective,
                row.effectiveWpm?.roundToInt()?.toString()
                    ?: stringResource(I18nR.string.reader_summary_comprehension_unmeasured),
            )
            // Solo la completa y la corta tienen un texto del nivel y otras lecturas: el experimento lee un texto y
            // sus números son los de ese, sin más lecturas que repartir.
            if (row.planKind == SessionPlanKind.FULL || row.planKind == SessionPlanKind.SHORT) {
                Text(
                    stringResource(R.string.stats_plan_row_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (row.excluded) {
                Text(
                    stringResource(R.string.stats_excluded),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * «Ejercicios»: de cada uno, sus pasadas, su último umbral con su nivel y, con cinco umbrales comparables
 * o más, la recta ajustada; con menos, que aún no hay datos para una tendencia (docs/07 §8.3). Debajo, el
 * aviso de docs/01 §2.6 con su etiqueta de evidencia: lo que mejora en un ejercicio suele quedarse en él.
 * La relación con la lectura no se enseña aquí: es de la tarjeta «Ejercicios» del panel, en la otra pestaña.
 */
@Composable
private fun DrillsCard(drills: List<DrillStat>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.stats_drills_title), style = MaterialTheme.typography.titleMedium)
            drills.forEach { DrillFigures(it) }
            Text(
                stringResource(R.string.stats_drills_levels),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ClaimNote(ClaimKind.EVIDENCE, stringResource(R.string.stats_drills_evidence))
        }
    }
}

@Composable
private fun DrillFigures(drill: DrillStat) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(top = 4.dp)) {
        Text(
            pluralStringResource(
                R.plurals.stats_drill_heading,
                drill.passes,
                stringResource(drillTypeLabel(drill.type)),
                drill.passes,
            ),
            style = MaterialTheme.typography.titleSmall,
        )
        val last = drill.last
        if (last == null) {
            Text(stringResource(R.string.stats_drill_none_counted), style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        Text(
            stringResource(R.string.stats_drill_last, last.levelName, drillThresholdText(last.label)),
            style = MaterialTheme.typography.bodyMedium,
        )
        val trend = drill.trend
        // la recta va sobre medidas, nunca sobre límites: sus extremos se escriben como números
        val plain = last.label.copy(bound = DrillThresholdBound.NONE)
        Text(
            if (trend == null) {
                stringResource(R.string.stats_drill_no_trend, MIN_TREND_POINTS, drill.measures)
            } else {
                stringResource(
                    R.string.stats_drill_trend,
                    trend.points,
                    last.levelName,
                    drillThresholdValueText(plain, trend.from),
                    drillThresholdValueText(plain, trend.to),
                )
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Las tres medias de un modo, con sobre cuántas sesiones van: en cada modo, no en el total, porque
 * es a cada modo a lo que se refieren.
 */
@Composable
private fun ModeFigures(mode: ModeSummary) {
    Text(
        pluralStringResource(
            R.plurals.stats_mode_heading,
            mode.measured,
            stringResource(mode.mode.label(mode.inColumns)),
            mode.measured,
        ),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 8.dp),
    )
    Figure(R.string.stats_mean_effective, mode.meanEffectiveWpm?.roundToInt()?.toString())
    Figure(R.string.stats_mean_wpm, mode.meanWpm.roundToInt().toString())
    Figure(R.string.stats_mean_comprehension, mode.meanComprehension.asPercent())
}

/** El nombre de cada pestaña. */
private fun StatsTab.label(): Int = when (this) {
    StatsTab.DASHBOARD -> R.string.stats_tab_dashboard
    StatsTab.SESSIONS -> R.string.stats_tab_sessions
}

/**
 * Por qué una fila no tiene números, según su clase (B2). La línea base y la ronda de transferencia no los
 * tienen nunca: ninguna de sus lecturas resume la sesión, y cada una cuenta en las medias de su modo. La
 * frase de la transferencia vale también para una ronda parcial de una sola prueba y **no dice qué prueba es
 * cada una** (docs/10 §134c). Una completa o una corta se cerraron antes de su texto del nivel; una lectura
 * de un texto o un experimento, antes de presentar su texto.
 */
private fun SessionPlanKind.notReadRes(): Int = when (this) {
    SessionPlanKind.BASELINE -> R.string.stats_baseline_row
    SessionPlanKind.TRANSFER -> R.string.stats_transfer_row
    SessionPlanKind.FULL, SessionPlanKind.SHORT -> R.string.stats_plan_row_not_read
    SessionPlanKind.READING, SessionPlanKind.EXPERIMENT -> R.string.stats_row_not_read
}

/** La clase de una sesión con plan; null en una lectura de un texto, que no necesita decirlo. */
private fun SessionPlanKind.label(): Int? = when (this) {
    SessionPlanKind.READING -> null
    SessionPlanKind.FULL -> R.string.stats_plan_full
    SessionPlanKind.SHORT -> R.string.stats_plan_short
    SessionPlanKind.BASELINE -> R.string.stats_plan_baseline
    SessionPlanKind.EXPERIMENT -> R.string.stats_plan_experiment
    SessionPlanKind.TRANSFER -> R.string.stats_plan_transfer
}

/**
 * El nombre de cada modo de docs/07 §3, con el marcapasos aparte (docs/10 §54d) y el modo 1 partido en dos
 * por [inColumns]: el texto continuo en dos columnas se guarda con el modo 1 y no es la condición de
 * control, así que no se llama como ella (docs/10 §119c).
 */
private fun ReadingMode.label(inColumns: Boolean = false): Int = when (this) {
    ReadingMode.CONVENTIONAL ->
        if (inColumns) R.string.stats_mode_conventional_columns else R.string.stats_mode_conventional
    ReadingMode.CONVENTIONAL_PACED -> R.string.stats_mode_conventional_paced
    ReadingMode.RSVP -> R.string.stats_mode_rsvp
    ReadingMode.RSVP_ORP -> R.string.stats_mode_rsvp_orp
    ReadingMode.CHUNKED -> R.string.stats_mode_chunked
    ReadingMode.GUIDED_FIXATIONS -> R.string.stats_mode_guided
    ReadingMode.PERIPHERAL_DRILL -> R.string.stats_mode_peripheral
    ReadingMode.SPEED_TEST -> R.string.stats_mode_speed_test
    ReadingMode.COMPREHENSION_TEST -> R.string.stats_mode_comprehension_test
    ReadingMode.ADAPTIVE -> R.string.stats_mode_adaptive
    ReadingMode.SKIMMING -> R.string.stats_mode_skimming
    // Las sesiones en páginas no llegan a esta pantalla (G578, `StatsViewModel`): el nombre está para que
    // un modo nuevo no compile sin decir cómo se llama, y para que, si llegara una, no se llamara como otra.
    ReadingMode.COMFORT -> R.string.stats_mode_comfort
}

@Composable
private fun Figure(
    label: Int,
    value: String?,
) {
    // la etiqueta se parte en renglones antes que tocar el número: con la letra al 200 % se juntaban
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FIGURE_GAP)) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value.orEmpty(), style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun Double.asPercent(): String = stringResource(R.string.stats_percent, (this * PERCENT).roundToInt())

private fun java.time.Instant.asDate(): String = DATE.format(atZone(ZoneId.systemDefault()))

private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT)

private const val PERCENT = 100

private val FIGURE_GAP = 12.dp
