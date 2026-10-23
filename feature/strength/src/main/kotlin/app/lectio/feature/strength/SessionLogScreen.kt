package app.lectio.feature.strength

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.DoubtKind
import app.lectio.engine.strength.DiscsNote
import app.lectio.engine.strength.DoubtValue
import java.io.File

/**
 * El registro de una sesión, sin estado (fase 12, capa E, G825; maqueta «Registro»): el día, lo que duró, las series y
 * la hora; cómo está su registro y sus dudas; y las series, agrupadas por ejercicio —«barra de 20 kg» o «con tu peso,
 * 72,5 kg (apuntado el …)»— con su resultado, el tempo y la velocidad o «N completas», de dónde sale cada una, el
 * descanso que la sigue, «Ver clip» si tiene, «Corregir esta serie» y, desde la C2 (segunda entrega), «Reps», que
 * despliega las suyas: una línea por rep con su tempo, su velocidad y su recorrido y sus dos marcas, y «sin medir» en
 * lo que falte. Abajo, qué mide cada marca y lo que no sale: la profundidad de la sentadilla y la barra al pecho, que
 * no se miden de frente.
 *
 * Lo que no entra en el panel —sin confirmar, sin reconocer, «no era una serie»— **se pinta atenuado**, como en la
 * maqueta, y dice por qué (docs/00 P1): una serie dudosa no se ve igual que una confirmada. Sus botones no se atenúan,
 * que se siguen pudiendo tocar.
 *
 * Lo que la maqueta enseñaba y aquí **no**: una razón de una carga sin medir que no se guarda («la tarjeta de colores
 * no se veía»). Lo que se dice de ella es lo que dicen los discos leídos (G823).
 *
 * Con un clip abierto, el clip ocupa la pantalla, con [player] —un `VideoView` en la ruta, nada en las capturas—; con
 * «Corregir esta serie», la misma pregunta que en el descanso (`QuestionPanel`).
 *
 * **Las preguntas que quedan** (capa C) —las de la pasada del fichero, que llegan al terminar y no en un descanso, y
 * las que abre una corrección— salen debajo de la cabecera, con cuántas son, por qué se preguntan aquí y
 * «Contestarlas ahora», que las pregunta una a una con los mismos botones que «Sesión terminada».
 *
 * Debajo, **«Las cargas de esta sesión»** (capa C2a): la tarjeta de «Las cargas de hoy», con la cuenta de lo revisado
 * encima. Una carga arrastrada dice de qué serie viene: «Los mismos discos que en la serie 2».
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionLogScreen(
    state: SessionLogUiState,
    onIntent: (LogIntent) -> Unit,
    player: @Composable (File, Modifier) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    val content = state.content
                    Text(
                        if (content is LogContent.Ready) {
                            longDateText(content.view.startedAt.toLocalDate())
                        } else {
                            stringResource(R.string.strength_log_title)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    TextButton(onClick = { onIntent(LogIntent.Back) }) {
                        Text(stringResource(I18nR.string.common_back))
                    }
                },
            )
        },
    ) { padding ->
        val clip = state.clip
        val question = state.question
        val doubt = state.doubt
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when {
                clip is ClipState.Showing -> ClipPane(clip, onIntent, player)
                question != null -> CorrectionPane(question, state, onIntent)
                doubt != null -> PendingPane(doubt, state, onIntent)
                else -> LogPane(state, onIntent)
            }
        }
    }
}

@Composable
private fun LogPane(
    state: SessionLogUiState,
    onIntent: (LogIntent) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        when (val content = state.content) {
            LogContent.Loading -> Unit
            LogContent.NotFound -> Text(
                stringResource(R.string.strength_log_not_found),
                style = MaterialTheme.typography.bodyLarge,
            )
            LogContent.Unreadable -> Text(
                stringResource(R.string.strength_log_unreadable),
                style = MaterialTheme.typography.bodyLarge,
            )
            is LogContent.Ready -> {
                Header(content.view)
                if (state.pending > 0) PendingCard(state.pending, onIntent)
                state.review?.let { review -> Review(review, state, onIntent) }
                Groups(content.view, state.clip, state.expanded, onIntent)
                if (content.view.otherAnswers.isNotEmpty()) OtherAnswers(content.view.otherAnswers)
                // sin series, ni el descanso ni los clips tienen de qué hablar
                if (content.view.groups.isNotEmpty()) Notes(content.view)
            }
        }
    }
}

/**
 * «41 min · 9 series · 18:02 a 18:43», y debajo cómo está el registro con sus dudas y lo que haya que decir de la
 * sesión: por qué paró, si la contó el modo de prueba, si es poco fiable y si la grabación ya se borró.
 */
@Composable
private fun Header(view: LogView) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(summaryText(view), style = MaterialTheme.typography.titleMedium)
        registryText(view)?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        endReasonText(view.endReason)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        if (view.replay) Text(stringResource(R.string.strength_log_replay), style = MaterialTheme.typography.bodyMedium)
        if (view.uncalibrated && view.registry != RowRegistry.DEFINITIVE) {
            Text(stringResource(R.string.strength_log_uncalibrated), style = MaterialTheme.typography.bodyMedium)
        }
        if (view.unreliable) {
            Text(
                stringResource(R.string.strength_log_unreliable, view.maxRestDoubts),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (view.videoDeleted) {
            Text(stringResource(R.string.strength_log_video_deleted), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/**
 * Los grupos de series; sin ninguna, por qué. Una definitiva sin ninguna serie no se ordena (`TidyDefinitiveSessions`,
 * L1-3): no tiene clips que pedir, y su grabación se queda en la tableta, que es lo que se dice en lugar de la nota de
 * los clips, que no sale sin series.
 */
@Composable
private fun Groups(
    view: LogView,
    clip: ClipState,
    expanded: Set<String>,
    onIntent: (LogIntent) -> Unit,
) {
    if (view.groups.isEmpty()) {
        Text(
            if (view.registry == RowRegistry.NOT_ANALYZED) {
                stringResource(R.string.strength_not_analyzed_note)
            } else {
                // del directo o de la pasada del fichero: el registro no dice cuál, y «en vivo» sería falso en la otra
                stringResource(R.string.strength_log_no_sets_found)
            },
            style = MaterialTheme.typography.bodyLarge,
        )
        // la de antes de L1-3 que ya se borró, o una perdida, no tienen grabación que quedarse
        if (view.registry == RowRegistry.DEFINITIVE && !view.videoDeleted && !view.uploadLost) {
            Text(
                stringResource(R.string.strength_kept_no_sets),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    view.groups.forEach { group -> GroupCard(group, clip, expanded, onIntent) }
}

/** Un grupo, como en la maqueta: el ejercicio con su nota, y una fila por serie. */
@Composable
private fun GroupCard(
    group: GroupView,
    clip: ClipState,
    expanded: Set<String>,
    onIntent: (LogIntent) -> Unit,
) {
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(CARD_CORNER_DP.dp)) {
        Row(
            Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                groupTitle(group),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            )
            groupNoteText(group.note)?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
        group.sets.forEach { line ->
            HorizontalDivider()
            SetRow(line, clip, expanded = line.setId in expanded, onIntent)
        }
    }
}

/**
 * Una serie: su número, el resultado con lo que se resume de sus reps, de dónde sale, el descanso que la sigue y sus
 * botones. Debajo, si es la del clip que se pide o que no se pudo ver, lo que pasa; y, [expanded], sus reps.
 */
@Composable
private fun SetRow(
    line: SetLine,
    clip: ClipState,
    expanded: Boolean,
    onIntent: (LogIntent) -> Unit,
) {
    val alpha = if (line.dimmed) DIMMED_ALPHA else 1f
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                line.number.toString(),
                style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .width(NUMBER_WIDTH_DP.dp)
                    .alpha(alpha),
            )
            Column(
                Modifier
                    .weight(RESULT_WEIGHT)
                    .alpha(alpha),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    resultText(line.result),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                    ),
                )
                detailText(line)?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Column(
                Modifier
                    .weight(ORIGIN_WEIGHT)
                    .alpha(alpha),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                line.origins.forEach { Origin(it) }
            }
            RestText(line.restAfterMicros, Modifier.weight(REST_WEIGHT).alpha(alpha))
            SetButtons(line, clip, expanded, onIntent)
        }
        ClipLine(line.setId, clip)
        if (expanded && line.reps.isNotEmpty()) RepLines(line, alpha)
    }
}

/** Las reps de una serie desplegada: una línea por rep, con lo medido y «sin medir» en lo que falte. */
@Composable
private fun RepLines(
    line: SetLine,
    alpha: Float,
) {
    Column(
        Modifier
            .padding(start = (NUMBER_WIDTH_DP + 14).dp)
            .alpha(alpha),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        line.reps.forEach { rep ->
            Text(
                repText(rep),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** El descanso que sigue a la serie, «2:10», o una raya si no hay ninguno detrás: la última, o no era una serie. */
@Composable
private fun RestText(
    micros: Long?,
    modifier: Modifier,
) {
    val description = micros?.let { stringResource(R.string.strength_log_rest_after, elapsedClock(it)) }
        ?: stringResource(R.string.strength_log_no_rest_after)
    Text(
        micros?.let { elapsedClock(it) } ?: NO_REST,
        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.End,
        modifier = modifier.semantics { contentDescription = description },
    )
}

/**
 * «Ver clip» si la serie tiene, «Reps» si las tiene —que las despliega, o las pliega si ya lo están— y «Corregir»: uno
 * al lado del otro, como el botón de la maqueta, y uno encima del otro con la letra grande, que no caben. Mientras se
 * pide un clip, ningún «Ver clip» se puede tocar.
 */
@Composable
private fun SetButtons(
    line: SetLine,
    clip: ClipState,
    expanded: Boolean,
    onIntent: (LogIntent) -> Unit,
) {
    val buttons = @Composable {
        if (line.reps.isNotEmpty()) {
            TextButton(
                onClick = { onIntent(LogIntent.ToggleReps(line.setId)) },
                modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
            ) {
                Text(stringResource(if (expanded) R.string.strength_log_hide_reps else R.string.strength_log_show_reps))
            }
        }
        if (line.hasClip) {
            OutlinedButton(
                onClick = { onIntent(LogIntent.ShowClip(line.setId)) },
                enabled = clip !is ClipState.Fetching,
                modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
            ) {
                Text(stringResource(R.string.strength_log_show_clip))
            }
        }
        TextButton(
            onClick = { onIntent(LogIntent.Correct(line.setId)) },
            modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
        ) {
            Text(stringResource(R.string.strength_log_correct))
        }
    }
    if (LocalDensity.current.fontScale > STACK_BUTTONS_ABOVE) {
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) { buttons() }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            buttons()
        }
    }
}

/** Lo que pasa con el clip de [setId], si es el que se pide o el que no se pudo ver. */
@Composable
private fun ClipLine(
    setId: String,
    clip: ClipState,
) {
    val text = when {
        clip is ClipState.Fetching && clip.setId == setId -> stringResource(R.string.strength_clip_fetching)
        clip is ClipState.Problem && clip.setId == setId -> stringResource(clipProblemText(clip.problem))
        else -> return
    }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (clip is ClipState.Problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(start = (NUMBER_WIDTH_DP + 14).dp),
    )
}

/** Una línea de dónde sale lo que dice la serie; la carga sin medir lleva debajo lo que dicen sus discos. */
@Composable
private fun Origin(origin: OriginLine) {
    Text(originText(origin), style = MaterialTheme.typography.bodyMedium)
    if (origin is OriginLine.LoadUnmeasured) {
        discsText(origin.discs)?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Lo que se contestó de series que ya no están: no se pierde (G771). */
@Composable
private fun OtherAnswers(answers: List<OriginLine.Answered>) {
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(CARD_CORNER_DP.dp)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.strength_log_other_answers), style = MaterialTheme.typography.titleMedium)
            answers.forEach { Text(answeredText(it), style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

/** La nota de la maqueta: el descanso, lo que no se mide de frente y dónde están los clips. */
@Composable
private fun Notes(view: LogView) {
    val clips = when {
        view.anyClip -> R.string.strength_log_note_clips
        view.replay -> R.string.strength_log_note_clips_replay
        view.uncalibrated && view.registry != RowRegistry.DEFINITIVE -> R.string.strength_log_note_clips_uncalibrated
        view.registry == RowRegistry.DEFINITIVE && view.uploadLost -> R.string.strength_log_note_clips_lost
        view.registry == RowRegistry.DEFINITIVE -> R.string.strength_log_note_clips_pending
        else -> R.string.strength_log_note_clips_definitive
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(NOTE_CORNER_DP.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(R.string.strength_log_note_rest, R.string.strength_log_note_front, clips).forEach {
                Text(stringResource(it), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** El clip de una serie, a pantalla completa: su rótulo, el vídeo, que vive en el PC, y «Cerrar el clip». */
@Composable
private fun ClipPane(
    clip: ClipState.Showing,
    onIntent: (LogIntent) -> Unit,
    player: @Composable (File, Modifier) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        setLabel(clip.label.number, clip.label.exercise)?.let {
            Text(it, style = MaterialTheme.typography.titleLarge)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(CARD_CORNER_DP.dp))
                .background(MaterialTheme.colorScheme.inverseSurface),
        ) {
            player(clip.file, Modifier.fillMaxSize())
        }
        Text(stringResource(R.string.strength_clip_note), style = MaterialTheme.typography.bodyMedium)
        Button(
            onClick = { onIntent(LogIntent.CloseClip) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = BUTTON_HEIGHT_DP.dp),
        ) {
            Text(stringResource(R.string.strength_clip_close))
        }
    }
}

/** «Corregir esta serie», con la pregunta del descanso, y lo que queda de lo que detectó el PC. */
@Composable
private fun CorrectionPane(
    question: Question.Correction,
    state: SessionLogUiState,
    onIntent: (LogIntent) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        QuestionPanel(
            question = question,
            enabled = !state.answering,
            failed = state.answerFailed,
            onIntent = { onIntent(LogIntent.Ask(it)) },
        )
        Text(
            stringResource(R.string.strength_log_correct_note),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Las preguntas que quedan: cuántas, por qué se preguntan aquí y no en un descanso, qué pasa con las que no se
 * contestan, y «Contestarlas ahora». El botón no acepta toques hasta un instante después de aparecer (L6-1), como en
 * «Sesión terminada»: la tarjeta vuelve al sitio de lo que había con «Volver al registro».
 */
@Composable
private fun PendingCard(
    pending: Int,
    onIntent: (LogIntent) -> Unit,
) {
    val armed = rememberArmed(Unit)
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(CARD_CORNER_DP.dp)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                pluralStringResource(R.plurals.strength_questions_title, pending, pending),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(stringResource(R.string.strength_log_questions_which), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.strength_questions_unconfirmed), style = MaterialTheme.typography.bodyMedium)
            Button(
                onClick = { if (armed) onIntent(LogIntent.AnswerPending) },
                modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
            ) {
                Text(stringResource(R.string.strength_questions_answer_now))
            }
        }
    }
}

/**
 * «Las cargas de esta sesión» (capa C2a): la misma tarjeta que «Las cargas de hoy» de «Sesión terminada»
 * ([LoadReviewCard]), con la cuenta de esta sesión encima —cuántas dio el detector por seguras, cuántas revisó el
 * usuario y cuántas no eran (`SessionLog.loadAudit`)—, que no sale si no dio ninguna por segura.
 */
@Composable
private fun Review(
    review: LoadReview,
    state: SessionLogUiState,
    onIntent: (LogIntent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        state.audit?.let { audit ->
            Text(
                stringResource(R.string.strength_review_audit, audit.safe, audit.reviewed, audit.wrong),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LoadReviewCard(
            title = stringResource(R.string.strength_review_title_log),
            review = review,
            enabled = !state.reviewSaving && !state.answering,
            failed = state.reviewFailed,
            onConfirm = { onIntent(LogIntent.ConfirmLoads) },
            onFix = { onIntent(LogIntent.FixLoad(it)) },
        )
    }
}

/**
 * Una pregunta que queda, con los mismos botones que en «Sesión terminada»; debajo, cuántas quedan y volver al
 * registro. Sus botones no responden mientras se guarda una respuesta (L6-1).
 */
@Composable
private fun PendingPane(
    doubt: Question.Doubt,
    state: SessionLogUiState,
    onIntent: (LogIntent) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        QuestionPanel(
            question = doubt,
            enabled = !state.answering,
            failed = state.answerFailed,
            onIntent = { onIntent(LogIntent.Ask(it)) },
        )
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                pluralStringResource(R.plurals.strength_questions_remaining, state.pending, state.pending),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                onClick = { onIntent(LogIntent.StopAnswering) },
                modifier = Modifier.heightIn(min = BUTTON_HEIGHT_DP.dp),
            ) {
                Text(stringResource(R.string.strength_log_questions_back))
            }
        }
        Text(
            stringResource(R.string.strength_questions_unconfirmed),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** «41 min · 9 series · 18:02 a 18:43»; sin análisis, «sin analizar» en lugar de las series. */
@Composable
private fun summaryText(view: LogView): String {
    val start = timeText(view.startedAt)
    val sets = when {
        view.registry == RowRegistry.NOT_ANALYZED -> stringResource(R.string.strength_log_not_analyzed_short)
        view.sets == 0 -> stringResource(R.string.strength_log_no_sets)
        else -> pluralStringResource(R.plurals.strength_stopped_sets, view.sets, view.sets)
    }
    val time = view.endedAt?.let { stringResource(R.string.strength_log_time_range, start, timeText(it)) }
        ?: stringResource(R.string.strength_log_time_from, start)
    return listOf(durationText(view.durationMicros), sets, time).joinToString(SEPARATOR)
}

/**
 * «Registro definitivo · 3 dudas del PC · 1 sin contestar». Sin análisis no hay línea: el resumen de arriba ya dice
 * «sin analizar», y debajo se dice por qué no hay series.
 */
@Composable
private fun registryText(view: LogView): String? {
    val registry = when (view.registry) {
        RowRegistry.DEFINITIVE -> stringResource(R.string.strength_log_definitive)
        RowRegistry.PROVISIONAL -> stringResource(R.string.strength_log_provisional)
        RowRegistry.NOT_ANALYZED -> return null
    }
    val doubts = view.doubts
    return listOfNotNull(
        registry,
        if (doubts.total == 0) {
            stringResource(R.string.strength_log_no_doubts)
        } else {
            pluralStringResource(R.plurals.strength_log_doubts, doubts.total, doubts.total)
        },
        doubts.unanswered.takeIf { it > 0 }?.let {
            pluralStringResource(R.plurals.strength_log_doubts_unanswered, it, it)
        },
        doubts.pending.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.strength_log_doubts_pending, it, it) },
    ).joinToString(SEPARATOR)
}

/** «Sentadilla», «Sentadilla, sin confirmar», «Ejercicio sin reconocer» o, si solo hay lo que no eran series, eso. */
@Composable
private fun groupTitle(group: GroupView): String {
    val exercise = group.exercise
    return when {
        exercise != null -> exerciseLabel(exercise)
        group.onlyNotASets -> stringResource(R.string.strength_log_group_not_sets)
        else -> stringResource(R.string.strength_exercise_unknown).capitalized()
    }
}

/** «barra de 20 kg», «con tu peso, 72,5 kg (apuntado el 12 oct 2026)», «peso corporal sin introducir». */
@Composable
private fun groupNoteText(note: GroupNote): String? = when (note) {
    is GroupNote.Bar -> stringResource(R.string.strength_log_bar, kgText(note.kg))
    is GroupNote.BodyWeight -> stringResource(
        R.string.strength_log_body_weight,
        kgText(note.kg),
        dateText(note.recordedOn),
    )
    GroupNote.NoBodyWeight -> stringResource(R.string.strength_load_body_weight_unknown)
    GroupNote.None -> null
}

/** «60 kg × 5», «sin medir × 7», «8 reps», «No era una serie». */
@Composable
private fun resultText(result: SetResult): String = when (result) {
    is SetResult.Load -> stringResource(R.string.strength_log_result_load, kgText(result.kg), result.reps)
    is SetResult.Unmeasured -> stringResource(R.string.strength_log_result_unmeasured, result.reps)
    is SetResult.Reps -> pluralStringResource(R.plurals.strength_log_result_reps, result.reps, result.reps)
    SetResult.NotASet -> stringResource(R.string.strength_log_result_not_a_set)
}

/**
 * «bajada 1,8 s · subida 0,9 s · 46 cm/s · recorrido 52 cm · 4 completas»: solo lo que el motor da de esta serie, y
 * null si no da nada. Sin «N completas», lo que se pueda decir de cada marca —«arriba 5 de 5», «abajo sin medir»— y,
 * con el tempo pero sin ninguna marca medida, que las dos están sin medir.
 */
@Composable
private fun detailText(line: SetLine): String? {
    val locale = screenLocale()
    val marks = when {
        line.fullRange != null ->
            listOf(pluralStringResource(R.plurals.strength_full_range, line.fullRange, line.fullRange))
        line.tempo == null -> emptyList()
        line.topReachedCount == null && line.bottomReachedCount == null ->
            listOf(stringResource(R.string.strength_log_marks_unmeasured))
        else -> listOf(
            line.topReachedCount?.let { stringResource(R.string.strength_log_top_count, it, line.reps.size) }
                ?: stringResource(R.string.strength_log_top_unmeasured),
            line.bottomReachedCount?.let { stringResource(R.string.strength_log_bottom_count, it, line.reps.size) }
                ?: stringResource(R.string.strength_log_bottom_unmeasured),
        )
    }
    val parts = listOfNotNull(
        line.tempo?.let {
            stringResource(
                R.string.strength_log_tempo,
                secondsText(millisOf(it.descentMicros)),
                secondsText(millisOf(it.ascentMicros)),
            )
        },
        line.velocityCmPerS?.let { stringResource(R.string.strength_log_velocity, wholeAmount(it, locale)) },
        line.rangeOfMotionCm?.let { stringResource(R.string.strength_log_range, wholeAmount(it, locale)) },
    ) + marks
    return parts.takeIf { it.isNotEmpty() }?.joinToString(SEPARATOR)
}

/**
 * Una rep desplegada: «Rep 3 · bajada 1,2 s · subida 0,8 s · 41 cm/s · recorrido 52 cm · arriba sí · abajo sin medir».
 * Lo que no se midió lo dice: la velocidad y el recorrido juntos cuando faltan los dos, que dependen de la misma
 * escala, y cada marca por su lado. Sin tempo —el ejercicio sin confirmar—, no se dice cuál fase es la bajada.
 */
@Composable
private fun repText(rep: RepLine): String {
    val locale = screenLocale()
    val velocity = rep.velocityCmPerS
    val range = rep.rangeOfMotionCm
    val motion = listOf(
        velocity?.let { stringResource(R.string.strength_log_velocity, wholeAmount(it, locale)) },
        range?.let { stringResource(R.string.strength_log_range, wholeAmount(it, locale)) },
    )
    val motionText = when {
        velocity == null && range == null -> listOf(stringResource(R.string.strength_log_velocity_range_unmeasured))
        velocity == null -> listOf(stringResource(R.string.strength_log_velocity_unmeasured), motion[1])
        range == null -> listOf(motion[0], stringResource(R.string.strength_log_range_unmeasured))
        else -> motion
    }
    val parts = listOfNotNull(
        stringResource(R.string.strength_log_rep, rep.number),
        rep.tempo?.let {
            stringResource(
                R.string.strength_log_tempo,
                secondsText(millisOf(it.descentMicros)),
                secondsText(millisOf(it.ascentMicros)),
            )
        },
    ) + motionText.filterNotNull() +
        listOf(
            stringResource(markText(rep.topReached, top = true)),
            stringResource(markText(rep.bottomReached, top = false)),
        )
    return parts.joinToString(SEPARATOR)
}

/** La cadena de una marca: sí, no o sin medir, de arriba ([top]) o de abajo. */
private fun markText(
    mark: Boolean?,
    top: Boolean,
): Int = when (mark) {
    true -> if (top) R.string.strength_log_top_yes else R.string.strength_log_bottom_yes
    false -> if (top) R.string.strength_log_top_no else R.string.strength_log_bottom_no
    null -> if (top) R.string.strength_log_top_unmeasured else R.string.strength_log_bottom_unmeasured
}

@Composable
private fun originText(origin: OriginLine): String = when (origin) {
    OriginLine.ReadByPc -> stringResource(R.string.strength_log_read)
    is OriginLine.Answered -> answeredText(origin)
    is OriginLine.Unconfirmed -> stringResource(
        when {
            origin.exercise && origin.reps -> R.string.strength_log_unconfirmed_both
            origin.exercise -> R.string.strength_log_unconfirmed_exercise
            else -> R.string.strength_log_unconfirmed_reps
        },
    )
    OriginLine.UnknownExercise -> stringResource(R.string.strength_log_unknown_exercise)
    is OriginLine.LoadUnmeasured -> stringResource(R.string.strength_log_load_unmeasured)
    // «Los mismos discos que en la serie 2», o sin carga, por confirmar o sin medir según la duda de esa serie
    is OriginLine.Carried -> if (origin.known) {
        carriedFrom(origin.fromSetNumber).capitalized()
    } else {
        carriedWithoutLoad(origin.fromSetNumber, final = !origin.rootPending).capitalized()
    }
    OriginLine.NotASet -> stringResource(R.string.strength_log_not_a_set)
}

/**
 * «Reps corregidas en el descanso: 6 → 5», «Carga confirmada al terminar: 100 kg», «Ejercicio corregido en el
 * registro: banca → sentadilla».
 */
@Composable
private fun answeredText(answer: OriginLine.Answered): String {
    val what = stringResource(answerSubject(answer.kind, answer.corrected))
    val moment = stringResource(
        when (answer.moment) {
            AnswerMoment.REST -> R.string.strength_log_moment_rest
            AnswerMoment.END -> R.string.strength_log_moment_end
            AnswerMoment.LOG -> R.string.strength_log_moment_log
        },
    )
    val now = valueText(answer.answer, answer.kind)
    val value = if (answer.corrected) {
        stringResource(R.string.strength_log_change, valueText(answer.detected, answer.kind), now)
    } else {
        now
    }
    return stringResource(R.string.strength_log_answer, what, moment, value)
}

/** Un valor de una duda: «5», «100 kg», «sin medir», «sentadilla», «no era una serie»; o lo que había sin valor. */
@Composable
private fun valueText(
    value: DoubtValue?,
    kind: DoubtKind,
): String = when (value) {
    is DoubtValue.Reps -> value.count.toString()
    is DoubtValue.Load -> kgText(value.kg)
    DoubtValue.LoadUnmeasured -> stringResource(R.string.strength_log_value_unmeasured)
    is DoubtValue.Exercise -> exerciseName(value.exercise).lowercase(screenLocale())
    DoubtValue.NotASet -> stringResource(R.string.strength_log_value_not_a_set)
    null -> stringResource(
        when (kind) {
            DoubtKind.REPS -> R.string.strength_log_value_no_count
            DoubtKind.LOAD -> R.string.strength_log_value_no_reading
            DoubtKind.EXERCISE -> R.string.strength_log_value_unrecognised
        },
    )
}

/** Lo que dicen los discos leídos de una carga sin medir, y nada más (G823); null si no dicen nada. */
@Composable
private fun discsText(note: DiscsNote): String? = when (note) {
    DiscsNote.NoReading -> stringResource(R.string.strength_log_discs_no_reading)
    DiscsNote.NoSideRead -> stringResource(R.string.strength_log_discs_no_side)
    is DiscsNote.OneSideUnread -> stringResource(R.string.strength_log_discs_one_side, platesText(note.readKg))
    is DiscsNote.SidesDiffer -> stringResource(
        R.string.strength_log_discs_differ,
        platesText(note.leftKg),
        platesText(note.rightKg),
    )
    is DiscsNote.SidesMatch -> stringResource(R.string.strength_log_discs_match, platesText(note.sideKg))
    DiscsNote.Unreadable -> null
}

/** Los discos de un lado, de dentro afuera: «20 + 10 kg», o «ningún disco» con la barra sola. */
@Composable
private fun platesText(kgs: List<Double>): String {
    if (kgs.isEmpty()) return stringResource(R.string.strength_log_discs_none)
    val locale = screenLocale()
    return stringResource(R.string.strength_kg, kgs.joinToString(PLATE_SEPARATOR) { kgAmount(it, locale) })
}

/** «Reps corregidas», «Carga confirmada», «Ejercicio corregido»: qué se contestó, y si cambió lo que había. */
private fun answerSubject(
    kind: DoubtKind,
    corrected: Boolean,
): Int = when (kind) {
    DoubtKind.REPS -> if (corrected) R.string.strength_log_reps_corrected else R.string.strength_log_reps_confirmed
    DoubtKind.LOAD -> if (corrected) R.string.strength_log_load_corrected else R.string.strength_log_load_confirmed
    DoubtKind.EXERCISE ->
        if (corrected) R.string.strength_log_exercise_corrected else R.string.strength_log_exercise_confirmed
}

/** Por qué no se ve un clip: cada resultado por lo que es, y sin PC, «el PC no responde», nunca «no hay clip». */
private fun clipProblemText(problem: ClipProblem): Int = when (problem) {
    ClipProblem.NO_CLIP -> R.string.strength_clip_none
    ClipProblem.NOT_ON_PC -> R.string.strength_clip_not_on_pc
    ClipProblem.UNAUTHORIZED -> R.string.strength_clip_unauthorized
    ClipProblem.PC_UNREACHABLE -> R.string.strength_clip_unreachable
    ClipProblem.CORRUPT -> R.string.strength_clip_corrupt
    ClipProblem.NOT_PAIRED -> R.string.strength_clip_not_paired
    ClipProblem.FAILED -> R.string.strength_clip_failed
}

/** Los micros del vídeo en milisegundos, hacia abajo: lo que pide `secondsText`. */
private fun millisOf(micros: Long): Int = (micros.coerceAtLeast(0) / MICROS_PER_MILLI).toInt()

private const val SEPARATOR = " · "
private const val PLATE_SEPARATOR = " + "
private const val NO_REST = "—"
private const val MICROS_PER_MILLI = 1_000L
private const val DIMMED_ALPHA = 0.55f
private const val NUMBER_WIDTH_DP = 28
private const val RESULT_WEIGHT = 0.4f
private const val ORIGIN_WEIGHT = 0.4f
private const val REST_WEIGHT = 0.1f
private const val CARD_CORNER_DP = 16
private const val NOTE_CORNER_DP = 12
private const val BUTTON_HEIGHT_DP = 56

/** Por encima de esta escala de la letra, los botones de una serie van uno encima del otro. */
private const val STACK_BUTTONS_ABOVE = 1.3f
