package app.lectio.feature.drills.run

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.model.DrillType
import app.lectio.core.model.EyeDistanceLimits
import app.lectio.core.ui.claim.ClaimNote
import app.lectio.feature.drills.DrillFamily
import app.lectio.feature.drills.R
import app.lectio.feature.drills.TOUCH_TARGET_DP

/**
 * La introducción de una pasada: cómo va, los avisos obligatorios de su familia con su etiqueta de P2, la
 * distancia a la pantalla en el campo visual, el tiempo del bloque y «Empezar».
 *
 * Con [screenReaderActive], justo antes de «Empezar», la nota de que el lector de pantalla no puede decir
 * los estímulos (docs/07 §10). Dice la incompatibilidad y nada más: no impide empezar, como el aviso previo del lector.
 */
@Composable
internal fun IntroContent(
    state: DrillRunUiState.Intro,
    onIntent: (DrillRunIntent) -> Unit,
    screenReaderActive: Boolean = false,
) {
    Text(
        stringResource(R.string.drills_level, state.levelName, state.levelCount),
        style = MaterialTheme.typography.titleMedium,
    )
    Text(stringResource(R.string.drills_how), style = MaterialTheme.typography.bodyLarge)
    if (state.type == DrillType.TARGET_DETECTION) {
        Text(stringResource(R.string.drills_how_target), style = MaterialTheme.typography.bodyLarge)
    }
    FamilyNotes(state.family)
    TypeNotes(state.type)
    when (state.family) {
        DrillFamily.VISUAL_FIELD -> FieldDistance(state, onIntent)
        DrillFamily.COLUMNS -> state.columnsDeg?.let { degrees ->
            Text(
                stringResource(R.string.drills_columns_degrees, state.eyeDistanceCm, degrees),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        DrillFamily.PROCESSING -> Unit
    }
    Text(
        state.timeLimitMinutes?.let { stringResource(R.string.drills_time_limit, it) }
            ?: stringResource(R.string.drills_no_time_limit),
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        stringResource(R.string.drills_leaving_note),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (screenReaderActive) {
        Text(stringResource(R.string.drills_screen_reader), style = MaterialTheme.typography.bodyMedium)
    }
    Button(
        onClick = { onIntent(DrillRunIntent.Start) },
        enabled = state.canStart,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Text(stringResource(R.string.drills_start))
    }
}

/**
 * Los avisos de cada familia (P2, docs/00 §3). Cada 🟩 dice solo lo que respalda la literatura, con su
 * referencia consultable:
 * - en el campo visual, el literal de docs/07 §4 partido en dos: que el ejercicio entrena el aprovechamiento
 *   de lo que queda fuera del centro de la mirada es lo que la app supone y mide (🟦), y que el campo visual
 *   no se amplía es lo que respalda docs/01 §2.3 (🟩, Rayner et al., 2010);
 * - en las columnas, solo la negación: ahí la palabra se lee en la fijación, en la casilla guiada, y la
 *   frase afirmativa describiría un entrenamiento que el ejercicio no hace. El ejercicio va como 🟨;
 * - en los de procesamiento, que la mejora puede ser específica de la tarea (docs/01 §2.6, 🟩 con Simons et
 *   al., 2016) y la hipótesis de la app como 🟦, sin prometer la correlación, que es del dashboard.
 */
@Composable
internal fun FamilyNotes(family: DrillFamily) {
    when (family) {
        DrillFamily.VISUAL_FIELD -> {
            ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(R.string.drills_field_hypothesis))
            ClaimNote(ClaimKind.EVIDENCE, stringResource(R.string.drills_field_evidence))
        }
        DrillFamily.COLUMNS -> {
            ClaimNote(ClaimKind.EVIDENCE, stringResource(R.string.drills_field_evidence))
            ClaimNote(ClaimKind.CAMPAYO_PROPOSAL, stringResource(R.string.drills_columns_proposal))
            Text(stringResource(R.string.drills_columns_narrow), style = MaterialTheme.typography.bodyMedium)
        }
        DrillFamily.PROCESSING -> {
            ClaimNote(ClaimKind.EVIDENCE, stringResource(R.string.drills_processing_evidence))
            ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(R.string.drills_processing_hypothesis))
        }
    }
}

/**
 * Lo que un ejercicio dice además de lo de su familia: de dónde viene (🟨) y, en la concordancia, la
 * sospecha propia de su transferencia (🟦, docs/04 §8.2).
 */
@Composable
internal fun TypeNotes(type: DrillType) {
    when (type) {
        DrillType.AGREEMENT -> {
            ClaimNote(ClaimKind.CAMPAYO_PROPOSAL, stringResource(R.string.drills_agreement_proposal))
            ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(R.string.drills_agreement_caveat))
        }
        DrillType.SCATTERED_SERIES ->
            ClaimNote(ClaimKind.CAMPAYO_PROPOSAL, stringResource(R.string.drills_scattered_proposal))
        else -> Unit
    }
}

/**
 * La distancia ojo-pantalla del campo visual (docs/10 §115: a mano en la fase 6): se pide si no está —y se
 * guarda en Ajustes—, y si está, se recuerda y se dice cuántos grados caben con esta pantalla.
 */
@Composable
private fun FieldDistance(
    state: DrillRunUiState.Intro,
    onIntent: (DrillRunIntent) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.drills_distance_title), style = MaterialTheme.typography.titleMedium)
            if (state.asksDistance) {
                DistanceInput(state.eyeDistanceCm, onIntent)
            } else {
                Text(
                    stringResource(R.string.drills_distance_reminder, state.eyeDistanceCm),
                    style = MaterialTheme.typography.bodyLarge,
                )
                when {
                    state.tooNarrow -> Text(
                        stringResource(R.string.drills_field_too_narrow, state.levelName),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    state.fieldMaxDeg != null -> Text(
                        stringResource(R.string.drills_field_fits, state.fieldMaxDeg),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                TextButton(
                    onClick = { onIntent(DrillRunIntent.EditDistance) },
                    modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
                ) {
                    Text(stringResource(R.string.drills_distance_change))
                }
            }
        }
    }
}

/** El número de centímetros, sin valor inicial: una distancia por defecto sería inventada. */
@Composable
private fun DistanceInput(
    current: Int,
    onIntent: (DrillRunIntent) -> Unit,
) {
    var text by rememberSaveable { mutableTextOf(current) }
    val value = text.toIntOrNull()?.takeIf { it in EyeDistanceLimits.MIN_CM..EyeDistanceLimits.MAX_CM }
    Text(stringResource(R.string.drills_distance_ask), style = MaterialTheme.typography.bodyMedium)
    OutlinedTextField(
        value = text,
        onValueChange = { new -> text = new.filter(Char::isDigit).take(MAX_DIGITS) },
        label = {
            Text(stringResource(R.string.drills_distance_field, EyeDistanceLimits.MIN_CM, EyeDistanceLimits.MAX_CM))
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(
        onClick = { value?.let { onIntent(DrillRunIntent.SaveDistance(it)) } },
        enabled = value != null,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Text(stringResource(R.string.drills_distance_save))
    }
}

/** El texto con que empieza el campo: vacío sin distancia guardada; la guardada, al cambiarla. */
private fun mutableTextOf(current: Int) = mutableStateOf(
    if (current == DrillRunUiState.NO_DISTANCE) "" else current.toString(),
)

private const val MAX_DIGITS = 2
