package app.lectio.feature.strength

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.designsystem.theme.claimColors
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.StrengthDefinitions
import app.lectio.core.model.StrengthExercise
import app.lectio.engine.strength.ExercisePanel
import app.lectio.engine.strength.OneRepMaxEstimate
import app.lectio.engine.strength.Tonnage
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

/**
 * El panel de la fuerza, sin estado (fase 12, capa E, G768; maqueta «Panel A»): una pestaña por ejercicio, con la mejor
 * serie de cada día y el tonelaje de cada sesión en dos gráficos, el descanso medio, la duración media y el 1RM
 * estimado; y debajo, qué entra en cada cosa.
 *
 * Lo que manda sobre todo lo de aquí (CLAUDE.md regla 2, docs/00 P1):
 * - **El 1RM es una hipótesis**, en el color de 🟦 (`ClaimKind.APP_HYPOTHESIS`) y con «estimado», su fórmula y la serie
 *   de la que sale, y «no es una medida». Cuando la fórmula no estima con esas reps, «sin estimar» y por qué, nunca
 *   otro número.
 * - **Un tonelaje incompleto no es una barra baja** ([TonnageChart]).
 * - **Sin datos no es cero**: una cifra que no tiene de dónde salir dice «sin datos» y qué le falta.
 * - **Sin sesiones definitivas** —hoy no hay ninguna, porque no hay detector—, se dice arriba, antes que nada: la
 *   mejor serie, el 1RM, el descanso y la duración salen solo de ellas.
 *
 * La maqueta enseñaba «Últimas 8 semanas» como un botón; aquí es el subtítulo, sin selector: el motor sabe calcular
 * otro periodo, y elegirlo no lo pide nadie todavía.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StrengthPanelScreen(
    state: StrengthPanelUiState,
    onIntent: (PanelIntent) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.strength_panel_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    TextButton(onClick = { onIntent(PanelIntent.Back) }) {
                        Text(stringResource(I18nR.string.common_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val selected = state.exercise
            PrimaryTabRow(selectedTabIndex = StrengthExercise.entries.indexOf(selected)) {
                StrengthExercise.entries.forEach { exercise ->
                    Tab(
                        selected = exercise == selected,
                        onClick = { onIntent(PanelIntent.Select(exercise)) },
                        text = { Text(exerciseName(exercise), style = MaterialTheme.typography.titleMedium) },
                        selectedContentColor = MaterialTheme.colorScheme.primary,
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (val content = state.content) {
                    PanelContent.Loading -> Unit
                    PanelContent.Failed -> Text(
                        stringResource(R.string.strength_panel_error),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    is PanelContent.Ready -> PanelBody(content, selected, state.weeks)
                }
            }
        }
    }
}

@Composable
private fun PanelBody(
    content: PanelContent.Ready,
    exercise: StrengthExercise,
    weeks: Int,
) {
    val panel = content.panel
    Text(
        stringResource(R.string.strength_panel_period, weeks, dateText(content.fromDate), dateText(content.untilDate)),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (panel.definitiveSessions == 0) Notice(stringResource(R.string.strength_panel_no_definitive))
    val data = panel[exercise]
    val name = exerciseName(exercise).lowercase(screenLocale())
    BestCard(data, name)
    TonnageCard(data, name)
    Figures(data, name)
    Text(
        stringResource(R.string.strength_panel_note),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * «Mejor serie de cada día», con su gráfico y la etiqueta de la mejor del periodo, que es la del 1RM. Sin ninguna
 * sesión definitiva del ejercicio, lo dice; y **solo entonces** (L2-7): con días de definitivas sin ninguna serie que
 * se pueda comparar, decir «ninguna sesión definitiva» sería falso, y se dice solo lo de esos días. Esos días —sin la
 * carga medida, sin ninguna rep o con algo «sin confirmar»— no tienen punto, y se dice cuántos, sin culpar a la carga,
 * que no siempre es lo que falta (L2-1).
 */
@Composable
private fun BestCard(
    data: ExercisePanel,
    name: String,
) {
    ChartCard(
        title = stringResource(R.string.strength_panel_best_title),
        subtitle = stringResource(R.string.strength_panel_best_subtitle),
    ) {
        val known = data.bestByDay.count { it.best != null }
        val unknown = data.bestByDay.size - known
        val locale = screenLocale()
        val best = data.oneRepMax?.from
        when {
            data.bestByDay.isEmpty() -> Body(stringResource(R.string.strength_panel_best_empty, name))
            // con días de definitivas y ninguno con punto, no hay gráfico, y lo dice la frase de debajo
            known > 0 -> BestByDayChart(
                days = data.bestByDay,
                highlight = best?.date,
                highlightLabel = best?.let {
                    stringResource(R.string.strength_panel_best_label, kgAmount(it.loadKg, locale), it.set.repCount)
                },
                description = pluralStringResource(R.plurals.strength_panel_best_description, known, known, name),
            )
        }
        if (unknown > 0) {
            Body(pluralStringResource(R.plurals.strength_panel_best_unknown_days, unknown, unknown, name))
        }
    }
}

/** «Tonelaje por sesión», con su gráfico y su leyenda si hay alguno incompleto. */
@Composable
private fun TonnageCard(
    data: ExercisePanel,
    name: String,
) {
    ChartCard(
        title = stringResource(R.string.strength_panel_tonnage_title),
        subtitle = stringResource(R.string.strength_panel_tonnage_subtitle),
    ) {
        val sessions = data.tonnageBySession
        if (sessions.isEmpty()) {
            Body(stringResource(R.string.strength_panel_tonnage_empty, name))
        } else {
            val incomplete = sessions.count { it.tonnage !is Tonnage.Complete }
            TonnageChart(
                sessions = sessions,
                incompleteLabel = stringResource(R.string.strength_panel_incomplete),
                description = pluralStringResource(
                    R.plurals.strength_panel_tonnage_description,
                    sessions.size,
                    sessions.size,
                    name,
                    incomplete,
                ),
            )
            if (incomplete > 0) Body(stringResource(R.string.strength_panel_tonnage_legend))
        }
    }
}

/** El descanso medio, la duración media y el 1RM estimado: lado a lado en la tableta, y si no caben, en columna. */
@Composable
private fun Figures(
    data: ExercisePanel,
    name: String,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val figures = listOf<@Composable (Modifier) -> Unit>(
            { RestFigure(data, name, it) },
            { DurationFigure(data, name, it) },
            { OneRepMaxFigure(data.oneRepMax, it) },
        )
        if (maxWidth >= FIGURES_IN_A_ROW_DP.dp) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                figures.forEach { it(Modifier.weight(1f).fillMaxHeight()) }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                figures.forEach { it(Modifier.fillMaxWidth()) }
            }
        }
    }
}

@Composable
private fun RestFigure(
    data: ExercisePanel,
    name: String,
    modifier: Modifier,
) {
    val micros = data.meanRestMicros
    Figure(
        title = stringResource(R.string.strength_panel_rest_title),
        value = micros?.let { elapsedClock(it) },
        detail = if (micros != null) {
            stringResource(R.string.strength_panel_rest_detail, name)
        } else {
            stringResource(R.string.strength_panel_rest_empty, name)
        },
        modifier = modifier,
    )
}

@Composable
private fun DurationFigure(
    data: ExercisePanel,
    name: String,
    modifier: Modifier,
) {
    val micros = data.meanDurationMicros
    Figure(
        title = stringResource(R.string.strength_panel_duration_title),
        value = micros?.let { durationText(it) },
        detail = if (micros != null) {
            stringResource(R.string.strength_panel_duration_detail)
        } else {
            stringResource(R.string.strength_panel_duration_empty, name)
        },
        modifier = modifier,
    )
}

/**
 * «Hipótesis · 1RM estimado», en el color de 🟦: la cifra, en kilos enteros y hacia abajo, con su fórmula y la serie de
 * la que sale; sin estimación, por qué, y sin mejor serie, qué falta.
 */
@Composable
private fun OneRepMaxFigure(
    estimate: OneRepMaxEstimate?,
    modifier: Modifier,
) {
    val locale = screenLocale()
    val kg = estimate?.kg
    Figure(
        title = stringResource(R.string.strength_panel_one_rm_title),
        value = when {
            kg != null -> stringResource(R.string.strength_kg, wholeKg(kg, locale))
            estimate != null -> stringResource(R.string.strength_panel_one_rm_not_estimated)
            else -> null
        },
        detail = estimate?.let { oneRepMaxDetail(it) } ?: stringResource(R.string.strength_panel_one_rm_empty),
        hypothesis = true,
        modifier = modifier,
    )
}

/**
 * De dónde sale el 1RM: la fórmula y la serie, y que no es una medida; sin estimación, por qué —la fórmula no estima
 * con esas reps, o esta versión no la conoce—.
 */
@Composable
private fun oneRepMaxDetail(estimate: OneRepMaxEstimate): String {
    val from = estimate.from
    return when {
        estimate.kg != null -> stringResource(
            R.string.strength_panel_one_rm_detail,
            formulaName(estimate.formulaId),
            kgText(from.loadKg),
            from.set.repCount,
            dateText(from.date),
        )
        estimate.formulaId == StrengthDefinitions.EPLEY_V1 -> stringResource(
            R.string.strength_panel_one_rm_reps,
            formulaName(estimate.formulaId),
            from.set.repCount,
            kgText(from.loadKg),
            dateText(from.date),
        )
        else -> stringResource(R.string.strength_panel_one_rm_unknown_formula, estimate.formulaId)
    }
}

/**
 * Una de las tres cifras: su título, la cifra —o «sin datos», que no es un cero— y lo que la explica. La del 1RM, con
 * los colores de 🟦 ([hypothesis]), los mismos de la etiqueta de P2 (`ClaimLabel`).
 */
@Composable
private fun Figure(
    title: String,
    value: String?,
    detail: String,
    modifier: Modifier,
    hypothesis: Boolean = false,
) {
    val claim = ClaimKind.APP_HYPOTHESIS.claimColors(dark = MaterialTheme.colorScheme.surface.luminance() < DARK_BELOW)
    val ink = if (hypothesis) claim.onContainer else MaterialTheme.colorScheme.onSurface
    OutlinedCard(
        modifier = modifier,
        shape = RoundedCornerShape(FIGURE_CORNER_DP.dp),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (hypothesis) claim.container else MaterialTheme.colorScheme.surface,
        ),
        border = if (hypothesis) {
            BorderStroke(1.dp, claim.onContainer.copy(alpha = HYPOTHESIS_BORDER_ALPHA))
        } else {
            CardDefaults.outlinedCardBorder()
        },
    ) {
        Column(
            Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = if (hypothesis) ink else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                value ?: stringResource(R.string.strength_panel_no_data),
                style = if (value != null) figureStyle() else MaterialTheme.typography.titleLarge,
                color = ink,
            )
            Text(detail, style = MaterialTheme.typography.bodySmall, color = ink)
        }
    }
}

@Composable
private fun figureStyle() =
    MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum")

/** Una tarjeta de gráfico: su título, lo que mide, y el gráfico o lo que falta. */
@Composable
private fun ChartCard(
    title: String,
    subtitle: String,
    content: @Composable () -> Unit,
) {
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(CHART_CORNER_DP.dp)) {
        Column(
            Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            content()
        }
    }
}

/** Un aviso arriba del todo: hoy, que no hay ninguna sesión definitiva. */
@Composable
private fun Notice(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(NOTICE_CORNER_DP.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(16.dp))
    }
}

@Composable
private fun Body(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium)
}

/** El nombre de una fórmula del 1RM: «Epley»; una que esta versión no conoce, por su identificador. */
@Composable
private fun formulaName(id: String): String = when (id) {
    StrengthDefinitions.EPLEY_V1 -> stringResource(R.string.strength_panel_formula_epley)
    else -> id
}

/** Un 1RM estimado en kilos enteros y hacia abajo: es una estimación, y sus decimales no dirían nada. */
private fun wholeKg(
    kg: Double,
    locale: Locale,
): String = NumberFormat.getIntegerInstance(locale).apply { roundingMode = RoundingMode.DOWN }.format(kg)

/** Desde este ancho, las tres cifras van lado a lado, como en la maqueta. */
private const val FIGURES_IN_A_ROW_DP = 600
private const val FIGURE_CORNER_DP = 14
private const val CHART_CORNER_DP = 16
private const val NOTICE_CORNER_DP = 12

/** Por debajo de esta luminancia, el fondo es oscuro y los colores de 🟦 son los oscuros, como en `ClaimLabel`. */
private const val DARK_BELOW = 0.5f
private const val HYPOTHESIS_BORDER_ALPHA = 0.45f
