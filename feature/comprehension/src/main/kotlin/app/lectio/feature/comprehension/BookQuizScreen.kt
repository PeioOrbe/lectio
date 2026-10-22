package app.lectio.feature.comprehension

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.unit.dp
import app.lectio.core.ui.layout.contentSideMargin
import app.lectio.domain.BookGeneration
import app.lectio.domain.BookQuizSelection
import app.lectio.domain.BookQuizUnavailable
import app.lectio.domain.ChapterQuizSelection
import app.lectio.domain.QueueProblem
import app.lectio.domain.RemoteModelAccess
import app.lectio.feature.comprehension.components.QuestionCard
import app.lectio.feature.comprehension.components.ReviewList
import app.lectio.feature.comprehension.components.TallyCard

/**
 * El cuestionario del libro (fase 9). Sin estado: recibe el [BookQuizUiState] y devuelve intenciones, así que
 * se puede previsualizar y capturar sin inyección.
 *
 * Lo que dice siempre, en todos los estados: **que no son una medida**. Lo que no dice nunca: ningún
 * porcentaje y ningún WPM (CLAUDE.md, regla 2). El resultado va en recuento, en total y por capítulo, con el
 * capítulo por su título tal como vino (D12). Tampoco pide la seguridad 1-4: aquí no hay medida que filtrar.
 *
 * Y lo que no promete: que lo pendiente espere a tu PC cuando espera a Ajustes (arreglo 14), a un modelo que
 * tu PC no tiene, a una dirección que no responde como Ollama o al texto que falta en el móvil (R1). La espera
 * solo dice «esperan a que tu PC los procese» si lo pendiente puede llegar solo; si no, dice a qué espera y,
 * cuando se arregla en Ajustes o en el PC, ofrece abrir Ajustes.
 *
 * El de un capítulo (fase 11, G595) es la misma pantalla con su [subject]: se titula «Preguntas del capítulo
 * «X»», dice lo leído **del capítulo** y no del libro, y los motivos que hablan de lo leído lo dicen del
 * capítulo. Lo pendiente sigue siendo el del libro: la cola no lo cuenta por capítulos.
 */
@Composable
fun BookQuizScreen(
    state: BookQuizUiState,
    onIntent: (BookQuizIntent) -> Unit,
    onDone: () -> Unit,
    onOpenSettings: () -> Unit,
    subject: BookQuizSubject = BookQuizSubject.Book,
) {
    Scaffold { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = contentSideMargin(24.dp), vertical = 16.dp),
        ) {
            when (state) {
                BookQuizUiState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                is BookQuizUiState.Waiting -> WaitingBody(state, subject, onIntent, onDone, onOpenSettings)
                is BookQuizUiState.Unavailable -> UnavailableBody(state, subject, onDone, onOpenSettings)
                is BookQuizUiState.Answering -> AnsweringBody(state, subject, onIntent)
                is BookQuizUiState.Reviewed -> ReviewedBody(state, subject, onDone)
                is BookQuizUiState.Failed -> FailedBody(state.failure, subject, onDone)
            }
        }
    }
}

/**
 * El esqueleto de todos los estados: [content] rueda, con la cabecera arriba, y [actions] se quedan abajo a la
 * vista. Con la letra al 200 % la cabecera ocupa media pantalla, y por eso rueda con lo demás en vez de
 * comerse el sitio de la pregunta.
 */
@Composable
private fun BookQuizLayout(
    subject: BookQuizSubject,
    content: @Composable ColumnScope.() -> Unit,
    actions: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Header(subject)
            content()
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
            content = actions,
        )
    }
}

/** El título y la etiqueta honesta, que va en todos los estados: no son una medida. */
@Composable
private fun Header(subject: BookQuizSubject) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(titleText(subject), style = MaterialTheme.typography.headlineSmall)
        Note(stringResource(R.string.book_quiz_not_a_measure))
    }
}

/**
 * El título: «Preguntas del libro», o el del capítulo por su título tal como vino; si no lo tiene, lo de antes
 * del primer título (D12); y sin saber cuál, «Preguntas del capítulo» sin nombrarlo.
 */
@Composable
private fun titleText(subject: BookQuizSubject): String = when (subject) {
    BookQuizSubject.Book -> stringResource(R.string.book_quiz_title)
    is BookQuizSubject.Chapter -> when (val label = subject.label) {
        is BookQuizGroupLabel.Chapter -> stringResource(R.string.book_quiz_title_chapter, label.label)
        BookQuizGroupLabel.UntitledStart -> stringResource(R.string.book_quiz_title_chapter_untitled)
        BookQuizGroupLabel.WholeText,
        BookQuizGroupLabel.WholeBook,
        null,
        -> stringResource(R.string.book_quiz_title_chapter_unnamed)
    }
}

/**
 * Sobre qué se pregunta: el libro entero o lo leído hasta ahora, con cuántos trozos de cuántos. En uno de
 * capítulo, el capítulo entero o lo leído de él (G631): si el libro está terminado no es lo que se pregunta.
 */
@Composable
private fun ScopeLine(
    scope: BookQuizScope,
    subject: BookQuizSubject,
) {
    val chapter = subject is BookQuizSubject.Chapter
    val read = scope.chunksRead
    val count = scope.chunkCount
    val text = when {
        chapter && count > 0 && read >= count -> stringResource(R.string.book_quiz_scope_chapter)
        chapter -> pluralStringResource(R.plurals.book_quiz_scope_chapter_read, count, read, count)
        scope.bookFinished -> stringResource(R.string.book_quiz_scope_book)
        else -> pluralStringResource(R.plurals.book_quiz_scope_read, count, read, count)
    }
    Text(text, style = MaterialTheme.typography.bodyMedium)
}

/** Una línea en letra pequeña. */
@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun WaitingBody(
    state: BookQuizUiState.Waiting,
    subject: BookQuizSubject,
    onIntent: (BookQuizIntent) -> Unit,
    onDone: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    BookQuizLayout(
        subject = subject,
        content = {
            ScopeLine(state.scope, subject)
            ReadyLines(state, subject)
            GenerationLines(state)
        },
        actions = {
            // sin ninguna lista no hay nada que empezar: la salida es esperar o volver, no un botón apagado
            if (state.canStart) {
                Button(onClick = { onIntent(BookQuizIntent.Start) }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (state.resumable) {
                            stringResource(R.string.book_quiz_resume)
                        } else {
                            pluralStringResource(R.plurals.book_quiz_start_with, state.quizSize, state.quizSize)
                        },
                    )
                }
            }
            if (state.offersSettings) {
                OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.book_quiz_open_settings))
                }
            }
            OutlinedButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.book_quiz_back))
            }
        },
    )
}

/**
 * Cuántas hay listas y, si el cuestionario va a tener menos, por qué: los topes de la selección —los del
 * capítulo en uno de capítulo—. Así «Empezar con 15» debajo de «40 listas» no parece un error.
 */
@Composable
private fun ReadyLines(
    state: BookQuizUiState.Waiting,
    subject: BookQuizSubject,
) {
    Text(
        if (state.ready > 0) {
            pluralStringResource(R.plurals.book_quiz_ready, state.ready, state.ready)
        } else {
            stringResource(R.string.book_quiz_none_ready)
        },
        style = MaterialTheme.typography.titleMedium,
    )
    if (state.quizSize in 1 until state.ready) {
        Note(
            if (subject is BookQuizSubject.Chapter) {
                stringResource(
                    R.string.book_quiz_pick_note_chapter,
                    ChapterQuizSelection.TARGET,
                    ChapterQuizSelection.MAX_CHAPTER_LEVEL,
                )
            } else {
                stringResource(
                    R.string.book_quiz_pick_note,
                    BookQuizSelection.TARGET,
                    BookQuizSelection.MAX_CHAPTER_LEVEL,
                    BookQuizSelection.MAX_BOOK,
                )
            },
        )
    }
}

/**
 * Lo que falta y a qué espera. Si puede llegar solo, espera a tu PC, al día, con cómo acabó el último intento:
 * sin conexión o con un error del PC, que se reintentan solos. Si los ajustes no dejan enviar, espera a Ajustes;
 * si al PC le falta el modelo o lo que contesta no entiende la petición, espera a que se arregle, y se dice qué
 * (R1). Y si ya no falta nada, se dice: la espera se quedó sin motivo y lo que queda es empezar.
 *
 * Los trozos cuyo texto falta en el móvil van aparte en todos los casos: no esperan a nada de lo anterior, sino
 * a que se vuelva a importar el original.
 */
@Composable
private fun GenerationLines(state: BookQuizUiState.Waiting) {
    val generation = state.generation
    val stalled = state.stalledBy
    when {
        state.waitingForPc -> {
            PendingLines(generation)
            lastAttemptRes(generation.lastProblem)?.let {
                Text(stringResource(it), style = MaterialTheme.typography.bodyMedium)
            }
            ContentMissingLine(state)
            Note(
                stringResource(
                    if (state.ready > 0) R.string.book_quiz_waiting_note else R.string.book_quiz_waiting_note_empty,
                ),
            )
        }

        state.blockedBySettings ->
            Text(stringResource(R.string.book_quiz_waiting_settings), style = MaterialTheme.typography.bodyMedium)

        stalled != null -> {
            Text(
                reasonText(stalled, generation.access, state.model, chapter = false),
                style = MaterialTheme.typography.bodyMedium,
            )
            ContentMissingLine(state)
        }

        else -> {
            ContentMissingLine(state)
            Note(stringResource(R.string.book_quiz_all_processed))
        }
    }
}

/** Los trozos leídos cuyo texto falta en el móvil, si los hay: no los va a procesar nadie hasta reimportarlo. */
@Composable
private fun ContentMissingLine(state: BookQuizUiState.Waiting) {
    if (state.bodyMissing) {
        Text(
            stringResource(R.string.book_quiz_unavailable_content_missing),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** Trozos, capítulos y el libro que esperan a tu PC, cada uno solo si falta algo. */
@Composable
private fun PendingLines(generation: BookGeneration) {
    if (generation.chunksPending > 0) {
        Text(
            pluralStringResource(
                R.plurals.book_quiz_waiting_chunks,
                generation.chunksPending,
                generation.chunksPending,
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    if (generation.chaptersPending > 0) {
        Text(
            pluralStringResource(
                R.plurals.book_quiz_waiting_chapters,
                generation.chaptersPending,
                generation.chaptersPending,
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    if (generation.bookPending) {
        Text(stringResource(R.string.book_quiz_waiting_book), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun UnavailableBody(
    state: BookQuizUiState.Unavailable,
    subject: BookQuizSubject,
    onDone: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val settings = state.reason.fixedInSettings
    BookQuizLayout(
        subject = subject,
        content = {
            Text(stringResource(R.string.book_quiz_unavailable_title), style = MaterialTheme.typography.titleMedium)
            Text(
                reasonText(state.reason, state.generation?.access, state.model, subject is BookQuizSubject.Chapter),
                style = MaterialTheme.typography.bodyLarge,
            )
        },
        actions = {
            if (settings) {
                Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.book_quiz_open_settings))
                }
                OutlinedButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.book_quiz_back))
                }
            } else {
                Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.book_quiz_back))
                }
            }
        },
    )
}

@Composable
private fun AnsweringBody(
    state: BookQuizUiState.Answering,
    subject: BookQuizSubject,
    onIntent: (BookQuizIntent) -> Unit,
) {
    BookQuizLayout(
        subject = subject,
        content = {
            ScopeLine(state.scope, subject)
            if (state.resumed) Note(stringResource(R.string.book_quiz_resumed))
            Text(
                stringResource(R.string.comprehension_question_of, state.index + 1, state.total),
                style = MaterialTheme.typography.labelLarge,
            )
            LinearProgressIndicator(
                progress = { (state.index + 1).toFloat() / state.total },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                stringResource(R.string.book_quiz_about, groupLabelText(state.currentGroup)),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            QuestionCard(
                question = state.current,
                selected = state.currentSelection,
                onSelect = { onIntent(BookQuizIntent.Select(it)) },
            )
            Note(stringResource(R.string.comprehension_skip_hint))
        },
        actions = {
            Button(onClick = { onIntent(BookQuizIntent.Next) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (state.isLast) R.string.comprehension_finish else R.string.comprehension_next))
            }
            if (state.index > 0) {
                OutlinedButton(onClick = { onIntent(BookQuizIntent.Previous) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.comprehension_previous))
                }
            }
        },
    )
}

/**
 * La corrección: el total en recuento, y por grupo su recuento y sus preguntas con la evidencia que haya.
 * Nunca un porcentaje (D11): con una a tres preguntas por capítulo fingiría una resolución que no hay.
 */
@Composable
private fun ReviewedBody(
    state: BookQuizUiState.Reviewed,
    subject: BookQuizSubject,
    onDone: () -> Unit,
) {
    BookQuizLayout(
        subject = subject,
        content = {
            ScopeLine(state.scope, subject)
            TallyCard(
                tally = Tally(correct = state.correct, scoring = state.asked),
                achievedWpm = null,
                label = stringResource(R.string.book_quiz_result_total),
                notes = listOf(stringResource(R.string.book_quiz_result_counts_note)),
            )
            Text(stringResource(R.string.book_quiz_result_title), style = MaterialTheme.typography.titleMedium)
            if (state.fromSummaries) Note(stringResource(R.string.book_quiz_no_passage_note))
            state.groups.forEach { GroupResult(it) }
        },
        actions = {
            Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.comprehension_done))
            }
        },
    )
}

/** Un grupo del resultado: su título, su recuento («4 de 5») y sus preguntas corregidas. */
@Composable
private fun GroupResult(group: ReviewedGroup) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                groupLabelText(group.label),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            Text(
                stringResource(R.string.comprehension_step_tally, group.correct, group.asked),
                style = MaterialTheme.typography.titleSmall,
            )
        }
        ReviewList(group.items)
    }
}

@Composable
private fun FailedBody(
    failure: StepFailure,
    subject: BookQuizSubject,
    onDone: () -> Unit,
) {
    val text = when (failure) {
        StepFailure.PREPARE -> R.string.book_quiz_failed_prepare
        StepFailure.SAVE -> R.string.book_quiz_failed_save
    }
    BookQuizLayout(
        subject = subject,
        content = { Text(stringResource(text), style = MaterialTheme.typography.bodyLarge) },
        actions = {
            Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.book_quiz_back))
            }
        },
    )
}

/** El título de un grupo: el del capítulo tal como vino, o lo que dice cuando no lo hay (D12). */
@Composable
private fun groupLabelText(label: BookQuizGroupLabel): String = when (label) {
    is BookQuizGroupLabel.Chapter -> label.label
    BookQuizGroupLabel.UntitledStart -> stringResource(R.string.book_quiz_group_untitled_start)
    BookQuizGroupLabel.WholeText -> stringResource(R.string.book_quiz_group_whole_text)
    BookQuizGroupLabel.WholeBook -> stringResource(R.string.book_quiz_group_book)
}

/**
 * La frase de un motivo. Solo la del modelo lleva argumento: el modelo de Ajustes, que se nombra dos veces (el
 * modelo que falta y el `ollama pull` que lo trae). Con [chapter], las que hablan de lo leído lo dicen del
 * capítulo ([unavailableRes]).
 */
@Composable
private fun reasonText(
    reason: BookQuizUnavailable,
    access: RemoteModelAccess?,
    model: String,
    chapter: Boolean,
): String {
    val res = unavailableRes(reason, access, chapter)
    return if (reason == BookQuizUnavailable.MODEL_MISSING) stringResource(res, model) else stringResource(res)
}

/**
 * Los motivos que se arreglan en Ajustes —o en el PC, con lo que se escribe en Ajustes—, y por eso ofrecen
 * abrirlos: la función apagada, los ajustes que no dejan enviar, una dirección que no responde como Ollama y
 * un modelo que tu PC no tiene (R1).
 */
internal val BookQuizUnavailable.fixedInSettings: Boolean
    get() = this in SETTINGS_REASONS

private val SETTINGS_REASONS = setOf(
    BookQuizUnavailable.DISABLED,
    BookQuizUnavailable.NEEDS_SETTINGS,
    BookQuizUnavailable.SERVER_INCOMPATIBLE,
    BookQuizUnavailable.MODEL_MISSING,
)

/**
 * La línea de cómo acabó el último intento, en la espera: sin conexión, o el PC contestó con un error (R1). Los
 * dos se reintentan solos. Los demás problemas no dejan esperar a tu PC —la espera no llega a esta línea— o no
 * dicen nada de lo que queda en la cola: el móvil cerró sin enviar una unidad que no se podía mandar.
 */
@StringRes
internal fun lastAttemptRes(problem: QueueProblem?): Int? = when (problem) {
    QueueProblem.UNREACHABLE -> R.string.book_quiz_unreachable
    QueueProblem.SERVER_ERROR -> R.string.book_quiz_server_error
    QueueProblem.SERVER_INCOMPATIBLE,
    QueueProblem.MODEL_MISSING,
    QueueProblem.NOT_SENDABLE,
    null,
    -> null
}

/**
 * La frase de cada motivo. Son causas distintas que se arreglan en sitios distintos, y cada una se dice con la
 * suya (P1): «esperan a tu PC» es falso si esperan a que confirmes el aviso, y «tu PC no dejó ninguna» lo es si
 * nunca se le envió nada. Con [BookQuizUnavailable.NEEDS_SETTINGS], la frase la decide [access]: sin dirección,
 * dirección sin cifrar fuera de la red local o aviso sin confirmar.
 *
 * «Tu PC procesó lo leído y no quedó ninguna pregunta utilizable» es **solo** [BookQuizUnavailable.NO_QUESTIONS]
 * (R1): con el móvil cerrando sin enviar lo que no cabía, con el texto sin estar en el móvil, con el modelo que
 * falta o con una dirección que no responde como Ollama, el PC no procesó nada. La de
 * [BookQuizUnavailable.MODEL_MISSING] lleva el modelo como argumento.
 *
 * Con [chapter] —el cuestionario de un capítulo (G595)—, las dos que hablan de lo leído lo dicen del capítulo
 * ([CHAPTER_REASONS]); las demás hablan del texto, de la cola del libro o de Ajustes, y valen igual.
 */
@StringRes
internal fun unavailableRes(
    reason: BookQuizUnavailable,
    access: RemoteModelAccess?,
    chapter: Boolean = false,
): Int = CHAPTER_REASONS[reason]?.takeIf { chapter } ?: bookReasonRes(reason, access)

/**
 * Las frases que cambian en el cuestionario de un capítulo: «ningún trozo de este libro» sería falso con otros
 * capítulos leídos, y «no quedó ninguna pregunta utilizable» lo es con preguntas de otros capítulos.
 */
private val CHAPTER_REASONS: Map<BookQuizUnavailable, Int> = mapOf(
    BookQuizUnavailable.NOTHING_READ to R.string.book_quiz_unavailable_nothing_read_chapter,
    BookQuizUnavailable.NO_QUESTIONS to R.string.book_quiz_unavailable_none_chapter,
)

/** La frase de cada motivo en el cuestionario del libro (ver [unavailableRes]). */
@StringRes
private fun bookReasonRes(
    reason: BookQuizUnavailable,
    access: RemoteModelAccess?,
): Int = when (reason) {
    BookQuizUnavailable.TEXT_MISSING -> R.string.book_quiz_unavailable_missing
    BookQuizUnavailable.NOTHING_READ -> R.string.book_quiz_unavailable_nothing_read
    BookQuizUnavailable.NOT_ELIGIBLE -> R.string.book_quiz_unavailable_not_eligible
    BookQuizUnavailable.DISABLED -> R.string.book_quiz_unavailable_disabled
    BookQuizUnavailable.NEEDS_SETTINGS -> needsSettingsRes(access)
    BookQuizUnavailable.SERVER_INCOMPATIBLE -> R.string.book_quiz_unavailable_server_incompatible
    BookQuizUnavailable.MODEL_MISSING -> R.string.book_quiz_unavailable_model_missing
    BookQuizUnavailable.WAITING_FOR_PC -> R.string.book_quiz_unavailable_waiting
    BookQuizUnavailable.CONTENT_MISSING -> R.string.book_quiz_unavailable_content_missing
    BookQuizUnavailable.HELD -> R.string.book_quiz_unavailable_held
    BookQuizUnavailable.NOT_SENDABLE -> R.string.book_quiz_unavailable_not_sendable
    BookQuizUnavailable.NOT_SENT -> R.string.book_quiz_unavailable_not_sent
    BookQuizUnavailable.NO_QUESTIONS -> R.string.book_quiz_unavailable_none
}

/**
 * Qué falta en Ajustes. `BookQuizUnavailable.withoutQuestions` solo da NEEDS_SETTINGS con la función encendida
 * y sin poder enviar, así que [RemoteModelAccess.OFF] y [RemoteModelAccess.READY] no llegan aquí; si llegaran,
 * la apagada dice que está apagada y la otra lo dice sin concretar, que es lo único que se sabría.
 */
@StringRes
private fun needsSettingsRes(access: RemoteModelAccess?): Int = when (access) {
    RemoteModelAccess.NO_SERVER -> R.string.book_quiz_unavailable_no_server
    RemoteModelAccess.CLEARTEXT_REFUSED -> R.string.book_quiz_unavailable_cleartext
    RemoteModelAccess.NOT_CONFIRMED -> R.string.book_quiz_unavailable_not_confirmed
    RemoteModelAccess.OFF -> R.string.book_quiz_unavailable_disabled
    RemoteModelAccess.READY, null -> R.string.book_quiz_unavailable_settings
}
