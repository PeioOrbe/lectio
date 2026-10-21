package app.lectio.feature.strength

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.LectioReaderTheme
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.strength.BatteryGuard
import app.lectio.domain.strength.PcState
import app.lectio.domain.strength.UploadErrors

/**
 * «Sesión terminada», sin estado (fase 12, G807 y G817; maqueta «Al parar»), en oscuro como la de grabación, que es la
 * que sustituye: lo que duró el vídeo con lo que se contó en vivo —«41 min · 9 series · sentadilla, banca y
 * dominadas»— o «sin analizar» si no hubo análisis; por qué paró si no fue a mano; «poco fiable» si lo es; las
 * preguntas que quedan, con «Contestarlas ahora», que las pregunta una a una con los mismos botones que el descanso; si
 * el registro quedó definitivo o es provisional y por qué, con la subida si falta; y hasta cuándo se queda la grabación
 * en la tableta: hasta que el registro sea definitivo y el PC tenga el clip de cada serie (capa E, G825), que es cuando
 * `TidyDefinitiveSessions` la borra. Una definitiva sin ninguna serie no se ordena nunca (L1-3), y lo dice; y una sin
 * ningún fotograma no tiene grabación de la que hablar (L2-8).
 *
 * Lo que la maqueta decía de lo que vendrá —que lo que el PC saque de la grabación sustituirá a lo que se vio en vivo—
 * se dice en condicional (capa C): el PC analiza la grabación subida entera si su servicio analiza, y entonces su
 * análisis da el registro. El registro de la sesión se abre desde Fuerza, en su fila, y no desde aquí: «Ver el
 * registro» de la maqueta no está.
 *
 * Debajo de las preguntas que queden, **«Las cargas de hoy»** (capa C2a, [LoadReviewCard]): una fila por serie de
 * barra, «Están bien» para confirmarlas todas de un toque y «Corregir» o «Poner la carga» en cada una, que abre aquí
 * mismo el selector de cargas de «Corregir esta serie». Es lo que hace medible el criterio 1 de la fase.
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
                val question = state.question
                val correction = state.correction
                when {
                    question != null -> Answering(question, state, onIntent)
                    correction != null -> Fixing(correction, state, onIntent)
                    else -> when (val content = state.content) {
                        StoppedContent.Loading -> Unit
                        StoppedContent.Missing -> Text(
                            stringResource(R.string.strength_stopped_missing),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        is StoppedContent.Ready -> ReadyContent(content, state, onIntent)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadyContent(
    content: StoppedContent.Ready,
    state: StoppedUiState,
    onIntent: (StoppedIntent) -> Unit,
) {
    val live = content.live
    Text(summaryText(content), style = MaterialTheme.typography.headlineSmall)
    endReasonText(content.endReason)?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
    if (live.analyzed && live.unreliable) {
        Text(
            stringResource(R.string.strength_stopped_unreliable, live.maxRestDoubts),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
    // en el orden de la maqueta: primero el registro, y después lo que queda por contestar; debajo, las cargas
    PcCard(content, state.upload, onIntent)
    if (live.pending > 0) QuestionsCard(live.pending, onIntent)
    state.review?.let { review ->
        LoadReviewCard(
            title = stringResource(R.string.strength_review_title),
            review = review,
            enabled = !state.reviewSaving,
            failed = state.reviewFailed,
            onConfirm = { onIntent(StoppedIntent.ConfirmLoads) },
            onFix = { onIntent(StoppedIntent.FixLoad(it)) },
        )
    }
    if (!live.analyzed) Note(stringResource(R.string.strength_not_analyzed_note))
    KeptNote(content)
}

/**
 * «Corregir» o «Poner la carga» de «Las cargas de hoy»: el selector de cargas de «Corregir esta serie», ya en la carga,
 * con las series que cambian con ella; «Volver» lo cierra. Sus botones no responden mientras se guarda (L6-1).
 */
@Composable
private fun Fixing(
    correction: Question.Correction,
    state: StoppedUiState,
    onIntent: (StoppedIntent) -> Unit,
) {
    QuestionPanel(
        question = correction,
        enabled = !state.saving,
        failed = state.answerFailed,
        onIntent = { onIntent(StoppedIntent.Ask(it)) },
    )
}

/**
 * «Las cargas de hoy» (capa C2a; contrato §6.4), la misma tarjeta en «Sesión terminada» y, como «Las cargas de esta
 * sesión», en el registro: por qué revisarlas —en una sesión del modo de prueba, que revisarlas no comprueba el
 * detector—; una fila por serie de barra con su número, su ejercicio, su carga y de dónde sale —«confirmado por ti» si
 * lo está—, con «Corregir» o, sin número, «Poner la carga»; y «Están bien», que confirma de un toque las que se pueden
 * confirmar, y que no sale si no queda ninguna. Sus botones no aceptan toques hasta un instante después de aparecer
 * (L6-1), como «Contestarlas ahora», ni mientras se guarda ([enabled]).
 */
@Composable
internal fun LoadReviewCard(
    title: String,
    review: LoadReview,
    enabled: Boolean,
    failed: Boolean,
    onConfirm: () -> Unit,
    onFix: (setId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val armed = rememberArmed(Unit)
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            // del modo de prueba, sin pedir que se revisen para comprobar el detector: lo que dio fue un guion
            val text = if (review.replay) R.string.strength_review_text_replay else R.string.strength_review_text
            Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
            review.rows.forEachIndexed { index, row ->
                if (index > 0) HorizontalDivider()
                ReviewRowItem(row, enabled) { if (armed) onFix(row.setId) }
            }
            if (review.confirmable.isNotEmpty()) {
                Button(
                    onClick = { if (armed) onConfirm() },
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
                ) { Text(stringResource(R.string.strength_review_ok)) }
            }
            if (failed) {
                Text(
                    stringResource(R.string.strength_question_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/**
 * Una fila de «Las cargas de hoy»: «Serie 2 · Banca», la carga con su origen —«80 kg», «los mismos discos que en la
 * serie 1 · confirmado por ti»— o, sin número, la línea que lo dice, y su botón.
 */
@Composable
private fun ReviewRowItem(
    row: ReviewRow,
    enabled: Boolean,
    onFix: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            setLabel(row.number, row.exercise)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            val kg = loadKg(row.load)?.takeIf { row.hasLoad }
            if (kg != null) {
                Text(
                    kgText(kg),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                    ),
                )
                // «confirmado por ti» aparte solo si su origen no lo dice ya: el de una arrastrada que se confirmó
                val confirmed = stringResource(R.string.strength_review_confirmed)
                val origin = listOfNotNull(
                    loadOrigin(row.load),
                    confirmed.takeIf { row.confirmedByYou && row.load !is LoadView.Confirmed },
                )
                if (origin.isNotEmpty()) Note(origin.joinToString(ORIGIN_SEPARATOR))
            } else {
                Text(loadLine(row.load).capitalized(), style = MaterialTheme.typography.bodyLarge)
            }
        }
        OutlinedButton(
            onClick = onFix,
            enabled = enabled,
            modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
        ) {
            Text(stringResource(if (row.hasLoad) R.string.strength_review_fix else R.string.strength_review_set))
        }
    }
}

/** Qué pasa con la grabación de la tableta: si se queda, si se borrará o si ya se borró. */
@Composable
private fun KeptNote(content: StoppedContent.Ready) {
    val live = content.live
    when {
        content.videoDeleted -> Note(stringResource(R.string.strength_stopped_video_deleted))
        // una perdida no tiene grabación en la tableta que quedarse, y una sin ningún fotograma no la tiene (L2-8)
        content.uploadState == StrengthUploadState.LOST || content.nothingRecorded -> Unit
        // la del modo de prueba no se hace definitiva nunca: decir «hasta que sea definitivo» prometería un borrado
        live.replay -> Note(stringResource(R.string.strength_stopped_kept_replay))
        // la de un detector sin calibrar no se hace definitiva, y su motivo, en la tarjeta del PC, ya dice que se queda
        live.uncalibrated && !live.definitive -> Unit
        // una definitiva sin ninguna serie no se ordena (TidyDefinitiveSessions, L1-3): no hay clips que guardar, y su
        // grabación es lo único que queda de ella, así que no se borra
        live.definitive && live.allSets == 0 -> Note(stringResource(R.string.strength_kept_no_sets))
        else -> Note(stringResource(R.string.strength_stopped_kept))
    }
}

/**
 * Las preguntas del final: cuántas, cuáles se preguntan aquí y qué pasa con las que no se contestan. «Contestarlas
 * ahora» no acepta toques hasta un instante después de aparecer (L6-1), como los botones de una pregunta: la tarjeta
 * sale en el sitio de lo que había —«Volver al resumen» la trae—, y el segundo toque de un doble toque no puede volver
 * a abrir las preguntas.
 */
@Composable
private fun QuestionsCard(
    pending: Int,
    onIntent: (StoppedIntent) -> Unit,
) {
    val armed = rememberArmed(Unit)
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                pluralStringResource(R.plurals.strength_questions_title, pending, pending),
                style = MaterialTheme.typography.titleLarge,
            )
            Body(stringResource(R.string.strength_questions_which))
            Body(stringResource(R.string.strength_questions_unconfirmed))
            Button(
                onClick = { if (armed) onIntent(StoppedIntent.AnswerNow) },
                modifier = Modifier.heightIn(min = BUTTON_HEIGHT_DP.dp),
            ) { Text(stringResource(R.string.strength_questions_answer_now), style = buttonStyle()) }
        }
    }
}

/**
 * Una pregunta del final, con los mismos botones que en el descanso; debajo, cuántas quedan y volver al resumen. Sus
 * botones no responden mientras se guarda una respuesta (L6-1).
 */
@Composable
private fun Answering(
    question: Question.Doubt,
    state: StoppedUiState,
    onIntent: (StoppedIntent) -> Unit,
) {
    QuestionPanel(
        question = question,
        enabled = !state.saving,
        failed = state.answerFailed,
        onIntent = { onIntent(StoppedIntent.Ask(it)) },
    )
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            pluralStringResource(R.plurals.strength_questions_remaining, state.remaining, state.remaining),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(
            onClick = { onIntent(StoppedIntent.StopAnswering) },
            modifier = Modifier.heightIn(min = BUTTON_HEIGHT_DP.dp),
        ) { Text(stringResource(R.string.strength_questions_back), style = buttonStyle()) }
    }
    Note(stringResource(R.string.strength_questions_unconfirmed))
}

/**
 * Con análisis en vivo, si el registro quedó definitivo o es provisional y por qué, con la subida si falta; sin él, si
 * el PC tiene la grabación entera o falta subirla y cómo va, o que se perdió.
 */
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
            val live = content.live
            val title = when {
                !live.analyzed -> R.string.strength_stopped_pc_title
                live.definitive -> R.string.strength_registry_definitive
                else -> R.string.strength_registry_provisional
            }
            Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
            when {
                !live.analyzed -> RecordingBody(content, upload, onIntent)
                live.definitive -> Body(stringResource(R.string.strength_registry_definitive_detail))
                else -> ProvisionalBody(content, upload, onIntent)
            }
        }
    }
}

/**
 * Sin análisis en vivo, como en la capa B: dónde está la grabación. `NOT_NEEDED` sin ningún fotograma no es que el PC
 * la tenga entera: es que no se grabó nada (L2-8).
 */
@Composable
private fun RecordingBody(
    content: StoppedContent.Ready,
    upload: UploadLine,
    onIntent: (StoppedIntent) -> Unit,
) {
    when (content.uploadState) {
        StrengthUploadState.NOT_NEEDED -> Body(
            stringResource(
                if (content.nothingRecorded) {
                    R.string.strength_stopped_nothing_recorded
                } else {
                    R.string.strength_stopped_not_needed
                },
            ),
        )
        StrengthUploadState.DONE -> Body(stringResource(R.string.strength_stopped_done))
        StrengthUploadState.LOST -> Body(stringResource(R.string.strength_stopped_lost))
        StrengthUploadState.PENDING -> PendingBody(content, upload, onIntent)
    }
}

/**
 * Por qué el registro es provisional, con lo que se sabe: lo contó el modo de prueba o un detector todavía sin
 * calibrar (capa C1), el PC cambió de análisis, falta
 * subir la grabación —y por qué—, ya está subida y el registro espera su análisis (capa C), no se grabó nada (L2-8), o
 * algo de lo que mandó el PC en vivo no se pudo usar.
 */
@Composable
private fun ProvisionalBody(
    content: StoppedContent.Ready,
    upload: UploadLine,
    onIntent: (StoppedIntent) -> Unit,
) {
    val live = content.live
    if (live.replay) Body(stringResource(R.string.strength_registry_replay))
    if (live.uncalibrated) Body(stringResource(R.string.strength_registry_uncalibrated))
    if (live.detectorChanged) Body(stringResource(R.string.strength_registry_detector_changed))
    when (content.uploadState) {
        StrengthUploadState.PENDING -> PendingBody(content, upload, onIntent)
        StrengthUploadState.DONE -> Body(stringResource(R.string.strength_registry_uploaded))
        StrengthUploadState.LOST -> Body(stringResource(R.string.strength_stopped_lost))
        StrengthUploadState.NOT_NEEDED -> when {
            content.nothingRecorded -> Body(stringResource(R.string.strength_stopped_nothing_recorded))
            !live.replay && !live.detectorChanged && !live.uncalibrated ->
                Body(stringResource(R.string.strength_registry_incomplete))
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
            // el modo de prueba responde, pero a él no se le sube nada (L4-2): «con el PC respondiendo» no bastaría
            val needs = if (upload.pc == PcState.Replay) {
                R.string.strength_stopped_needs_real_pc
            } else {
                R.string.strength_stopped_needs_pc
            }
            Body(stringResource(needs))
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

/**
 * «41 min · 9 series · sentadilla, banca y dominadas»; sin análisis en vivo, «41 min · sin analizar», y con análisis y
 * ninguna serie, que en vivo no se contó ninguna. Los ejercicios, sin los que están «sin confirmar».
 */
@Composable
private fun summaryText(content: StoppedContent.Ready): String {
    val duration = durationText(content.durationMicros)
    val live = content.live
    val exercises = exerciseList(live.exercises)
    return when {
        !live.analyzed -> stringResource(R.string.strength_row_not_analyzed, duration)
        live.sets == 0 -> stringResource(
            R.string.strength_stopped_summary,
            duration,
            stringResource(R.string.strength_stopped_no_sets),
        )
        exercises == null -> stringResource(
            R.string.strength_stopped_summary,
            duration,
            pluralStringResource(R.plurals.strength_stopped_sets, live.sets, live.sets),
        )
        else -> stringResource(
            R.string.strength_stopped_summary_exercises,
            duration,
            pluralStringResource(R.plurals.strength_stopped_sets, live.sets, live.sets),
            exercises,
        )
    }
}

/** «sentadilla, banca y dominadas»; null sin ninguno. */
@Composable
internal fun exerciseList(exercises: List<StrengthExercise>): String? {
    val locale = screenLocale()
    val names = exercises.map { exerciseName(it).lowercase(locale) }
    return if (names.isEmpty()) null else listText(names)
}

/** Por qué paró, si no fue a mano; null si se paró a mano. Lo dicen igual «Sesión terminada» y el registro. */
@Composable
internal fun endReasonText(reason: StrengthEndReason?): String? = when (reason) {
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
private const val ORIGIN_SEPARATOR = " · "
