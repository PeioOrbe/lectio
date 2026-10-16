package app.lectio.feature.strength

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.LectioReaderTheme
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.strength.BatteryGuard
import app.lectio.domain.strength.UploadErrors

/**
 * «Sesión terminada», sin estado (fase 12, G750; maqueta «Al parar»), en oscuro como la de grabación, que es la que
 * sustituye: lo que duró el vídeo con «sin analizar», por qué paró si no fue a mano, si el PC tiene la grabación entera
 * o falta subirla —con la barra de la subida—, que **todavía no se analiza** y que la grabación se queda en la tableta.
 *
 * Lo que la maqueta decía del registro («provisional», «lo que el PC saque de ella sustituirá a lo que viste en vivo»)
 * y de las preguntas que no cupieron en los descansos no se dice: en esta capa no hay registro, ni nada en vivo, ni
 * preguntas. Y no se promete nada sobre el análisis: se dice que todavía no lo hay.
 */
@Composable
fun StoppedScreen(
    state: StoppedUiState,
    onIntent: (StoppedIntent) -> Unit,
) {
    LectioReaderTheme {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                OutlinedButton(
                    onClick = { onIntent(StoppedIntent.BackToStrength) },
                    modifier = Modifier
                        .navigationBarsPadding()
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 16.dp)
                        .heightIn(min = BUTTON_HEIGHT_DP.dp),
                ) {
                    Text(
                        stringResource(R.string.strength_back_to_strength),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            },
        ) { padding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(stringResource(R.string.strength_stopped_title), style = MaterialTheme.typography.displaySmall)
                when (val content = state.content) {
                    StoppedContent.Loading -> Unit
                    StoppedContent.Missing -> Text(
                        stringResource(R.string.strength_stopped_missing),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    is StoppedContent.Ready -> ReadyContent(content, state.upload, onIntent)
                }
            }
        }
    }
}

@Composable
private fun ReadyContent(
    content: StoppedContent.Ready,
    upload: UploadLine,
    onIntent: (StoppedIntent) -> Unit,
) {
    Text(
        stringResource(R.string.strength_row_not_analyzed, durationText(content.durationMicros)),
        style = MaterialTheme.typography.headlineSmall,
    )
    endReasonText(content.endReason)?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
    PcCard(content, upload, onIntent)
    Note(stringResource(R.string.strength_not_analyzed_note))
    // una perdida no tiene grabación en la tableta que quedarse
    if (content.uploadState != StrengthUploadState.LOST) Note(stringResource(R.string.strength_stopped_kept))
}

/** Si el PC tiene la grabación entera, si falta subirla y cómo va, o que se perdió. */
@Composable
private fun PcCard(
    content: StoppedContent.Ready,
    upload: UploadLine,
    onIntent: (StoppedIntent) -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.strength_stopped_pc_title), style = MaterialTheme.typography.titleLarge)
            when (content.uploadState) {
                StrengthUploadState.NOT_NEEDED -> Body(stringResource(R.string.strength_stopped_not_needed))
                StrengthUploadState.DONE -> Body(stringResource(R.string.strength_stopped_done))
                StrengthUploadState.LOST -> Body(stringResource(R.string.strength_stopped_lost))
                StrengthUploadState.PENDING -> PendingBody(content, upload, onIntent)
            }
        }
    }
}

@Composable
private fun PendingBody(
    content: StoppedContent.Ready,
    upload: UploadLine,
    onIntent: (StoppedIntent) -> Unit,
) {
    val size = content.fileBytes
    Body(
        if (size != null) {
            stringResource(R.string.strength_stopped_pending_size, sizeText(size))
        } else {
            stringResource(R.string.strength_stopped_pending)
        },
    )
    Body(pendingReasonText(content))
    when (upload) {
        is UploadLine.Uploading -> {
            LinearProgressIndicator(
                progress = { if (upload.totalBytes > 0) upload.sentBytes.toFloat() / upload.totalBytes else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
            Body(
                stringResource(
                    R.string.strength_stopped_uploading,
                    sizeText(upload.sentBytes),
                    sizeText(upload.totalBytes),
                ),
            )
        }
        UploadLine.Preparing -> Body(stringResource(R.string.strength_stopped_preparing))
        UploadLine.Queued -> Body(stringResource(R.string.strength_stopped_queued))
        UploadLine.CheckingPc -> Body(stringResource(R.string.strength_pc_checking))
        is UploadLine.NoPc -> {
            Body(stringResource(pcTitle(upload.pc)))
            Body(stringResource(R.string.strength_stopped_needs_pc))
            Retry(onIntent)
        }
        UploadLine.Idle -> {
            lastErrorText(content.lastError)?.let { Body(stringResource(R.string.strength_stopped_last_error, it)) }
            Retry(onIntent)
        }
    }
}

@Composable
private fun Retry(onIntent: (StoppedIntent) -> Unit) {
    OutlinedButton(
        onClick = { onIntent(StoppedIntent.RetryUpload) },
        modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Text(stringResource(R.string.strength_retry))
    }
}

@Composable
private fun Body(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onBackground.copy(alpha = NOTE_ALPHA),
    )
}

/** Por qué paró, si no fue a mano; null si se paró a mano. */
@Composable
private fun endReasonText(reason: StrengthEndReason?): String? = when (reason) {
    null, StrengthEndReason.USER_STOPPED -> null
    StrengthEndReason.INTERRUPTED_BATTERY ->
        stringResource(R.string.strength_stopped_reason_battery, BatteryGuard.CRITICAL_PERCENT)
    StrengthEndReason.INTERRUPTED_CAMERA -> stringResource(R.string.strength_stopped_reason_camera)
    StrengthEndReason.INTERRUPTED_STORAGE -> stringResource(R.string.strength_stopped_reason_storage)
    StrengthEndReason.INTERRUPTED_PROCESS -> stringResource(R.string.strength_stopped_reason_process)
}

/** Por qué el PC no la tiene entera (§4.3). */
@Composable
private fun pendingReasonText(content: StoppedContent.Ready): String = when (StoppedMapping.pendingReason(content)) {
    PendingReason.OFFLINE -> stringResource(R.string.strength_stopped_reason_offline)
    PendingReason.GAPS -> pluralStringResource(
        R.plurals.strength_stopped_reason_gaps,
        content.liveGapCount,
        content.liveGapCount,
    )
    PendingReason.UNCLOSED -> stringResource(R.string.strength_stopped_reason_unclosed)
    PendingReason.UNCONFIRMED -> stringResource(R.string.strength_stopped_reason_unconfirmed)
}

/** El último intento que no acabó, por su código (`UploadErrors`); null sin intento fallido. */
@Composable
private fun lastErrorText(code: String?): String? = when (code) {
    null -> null
    UploadErrors.NETWORK -> stringResource(R.string.strength_upload_error_network)
    UploadErrors.CONFLICT -> stringResource(R.string.strength_upload_error_conflict)
    UploadErrors.MISMATCH -> stringResource(R.string.strength_upload_error_mismatch)
    UploadErrors.NO_FILE -> stringResource(R.string.strength_upload_error_no_file)
    else -> stringResource(R.string.strength_upload_error_other)
}

private const val BUTTON_HEIGHT_DP = 64
private const val NOTE_ALPHA = 0.8f
