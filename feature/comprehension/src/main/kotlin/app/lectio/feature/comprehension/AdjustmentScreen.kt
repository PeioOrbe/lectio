package app.lectio.feature.comprehension

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.ui.claim.ClaimNote
import app.lectio.core.ui.text.genreLabel
import app.lectio.engine.adaptive.FatigueAdvice
import app.lectio.feature.comprehension.components.BlockResultCard

/**
 * El resumen de la sesión con «Qué cambia» (docs/07 §7.4). Sin estado: recibe el
 * [AdjustmentUiState] y devuelve intenciones, así que se puede capturar sin inyección.
 *
 * Tres cosas del documento que la pantalla cumple: la velocidad efectiva va junto al WPM, en la
 * misma tarjeta que el cuestionario (docs/10 §123); el ajuste se explica, con su motivo en una
 * frase; y la estimación lleva su incertidumbre, siempre (docs/10 §125b). Y una de este proyecto:
 * ningún WPM de resultado sale sin su comprensión al lado (CLAUDE.md, regla 2).
 */
@Composable
fun AdjustmentScreen(
    state: AdjustmentUiState,
    onIntent: (AdjustmentIntent) -> Unit,
    onDone: () -> Unit,
) {
    Scaffold { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            when (state) {
                AdjustmentUiState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                is AdjustmentUiState.Failed -> FailedBody(state, onDone)
                is AdjustmentUiState.Ready -> ReadyBody(state, onIntent, onDone)
                is AdjustmentUiState.PlanReady -> PlanBody(state, onIntent, onDone)
            }
        }
    }
}

@Composable
private fun FailedBody(
    state: AdjustmentUiState.Failed,
    onDone: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
        Text(stringResource(R.string.adjustment_title), style = MaterialTheme.typography.headlineMedium)
        val message = if (state.blockedByEarlier) R.string.adjustment_failed_earlier else R.string.adjustment_failed
        Text(stringResource(message), style = MaterialTheme.typography.bodyLarge)
        Box(Modifier.weight(1f))
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.adjustment_done))
        }
    }
}

@Composable
private fun ReadyBody(
    state: AdjustmentUiState.Ready,
    onIntent: (AdjustmentIntent) -> Unit,
    onDone: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
        Text(stringResource(R.string.adjustment_title), style = MaterialTheme.typography.headlineMedium)
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Header(state)
            BlockResultCard(state.figures)
            SessionDetails(state)
            Text(stringResource(R.string.adjustment_section_change), style = MaterialTheme.typography.titleMedium)
            val change = state.change
            if (change == null) {
                Text(stringResource(R.string.adjustment_no_adaptive), style = MaterialTheme.typography.bodyLarge)
            } else {
                ChangeSection(change)
            }
            state.level?.let { level ->
                HorizontalDivider()
                LevelSection(level, onIntent)
            }
        }
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.adjustment_done))
        }
    }
}

/** El título del texto y, debajo, el modo, el género y el nivel si la sesión es del programa. */
@Composable
private fun Header(state: AdjustmentUiState.Ready) {
    val mode = stringResource(modeLabel(state.mode))
    val genre = stringResource(genreLabel(state.genre))
    val level = state.levelId
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(state.title, style = MaterialTheme.typography.titleMedium)
        Text(
            text = if (level == null) {
                stringResource(R.string.adjustment_header, mode, genre)
            } else {
                stringResource(R.string.adjustment_header_level, mode, genre, level)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Debajo de los tres números, lo demás de la sesión que docs/07 §7.4 pone ahí: los retrocesos por
 * cada 100 palabras, donde el modo los registra, y la fatiga que se declaró, con las escalas que se
 * preguntaron. La fatiga va aquí, antes de «Qué cambia», porque es una variable de control del
 * ajuste (docs/04 §6.4): se lee el dato antes que lo que el ajuste hizo con él.
 */
@Composable
private fun SessionDetails(state: AdjustmentUiState.Ready) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        backtrackLine(state.backtracks)?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium) }
        Text(declaredFatigueParts(state.fatigue).joined(), style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * «Qué cambia»: el objetivo y su motivo, la velocidad sostenible con su «±» o por qué no la hay,
 * el sondeo si viene, el consejo de fatiga y los de meseta en su orden (docs/04 §6.3–6.5).
 */
@Composable
internal fun ChangeSection(change: TargetChange) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(targetLine(change).text(), style = MaterialTheme.typography.titleSmall)
            Text(reasonLine(change).text(), style = MaterialTheme.typography.bodyMedium)
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                stringResource(R.string.adjustment_sustainable_label),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Con estimación, con su incertidumbre (docs/10 §125b); sin ella, por qué no la hay.
            val estimated = change.sustainable != null
            Text(
                sustainableLine(change).text(),
                style = if (estimated) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            )
        }
        probeLine(change)?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium) }
        fatigueLine(change)?.let { advice ->
            Text(advice.text(), style = MaterialTheme.typography.bodyMedium)
            // docs/04 §6.4: se muestra el dato de Benedetto et al. (2015), con su etiqueta 🟩 (P2).
            if (change.fatigueAdvice == FatigueAdvice.SHORTEN_SESSION) {
                ClaimNote(ClaimKind.EVIDENCE, stringResource(R.string.adjustment_fatigue_evidence))
            }
        }
        val plateau = plateauLines(change)
        if (plateau.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(plateau.first().text(), style = MaterialTheme.typography.bodyMedium)
                plateau.drop(1).forEachIndexed { index, item ->
                    Text("${index + 1}. ${item.text()}", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** El nivel (docs/07 §6) y, si toca, la propuesta de bajar con sus dos botones (docs/10 §91b). */
@Composable
internal fun LevelSection(
    level: LevelStatus,
    onIntent: (AdjustmentIntent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.adjustment_section_level), style = MaterialTheme.typography.titleMedium)
        levelLines(level).forEach { Text(it.text(), style = MaterialTheme.typography.bodyMedium) }
        val proposal = level.demotion ?: return@Column
        demotionLine(level)?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium) }
        if (proposal.choice == DemotionChoice.PENDING && proposal.failed) {
            Text(
                stringResource(R.string.adjustment_demotion_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (proposal.choice == DemotionChoice.PENDING) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { onIntent(AdjustmentIntent.AcceptDemotion) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.adjustment_demotion_accept, proposal.toLevelId))
                }
                OutlinedButton(
                    onClick = { onIntent(AdjustmentIntent.DeclineDemotion) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.adjustment_demotion_decline, level.levelId))
                }
            }
        }
    }
}

/**
 * La cadena resuelta, con sus argumentos; uno que es a su vez un [UiLine] —el nombre de un modo dentro
 * de una frase— se resuelve antes. La copia que hace el spread es de un puñado de valores, una vez por
 * recomposición de un texto.
 */
@Suppress("SpreadOperator")
@Composable
internal fun UiLine.text(): String {
    val resolved = args.map { if (it is UiLine) it.text() else it }
    return stringResource(res, *resolved.toTypedArray())
}

/** Unas partes unidas con el separador del resumen: «320 WPM · 2 de 3». */
@Composable
internal fun List<UiLine>.joined(): String {
    val separator = stringResource(R.string.adjustment_separator)
    return map { it.text() }.joinToString(separator)
}
