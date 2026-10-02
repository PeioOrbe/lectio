package app.lectio.feature.library

import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.domain.BookQuizOffer
import app.lectio.domain.BookQuizSelection
import app.lectio.domain.BookQuizUnavailable
import app.lectio.domain.QueueProblem
import app.lectio.domain.RemoteModelAccess

/*
 * La tarjeta «Preguntas del libro» de la ficha (fase 9, docs/08 §8): cuántas preguntas del modelo del PC
 * hay listas sobre lo leído, qué falta y a qué espera, el último resultado y la entrada al cuestionario.
 *
 * **No es una medida**, y la tarjeta lo dice siempre. El resultado va en recuento —«11 de 15»—, nunca en
 * porcentaje, y sin ningún WPM: con una a tres preguntas por capítulo un porcentaje fingiría una resolución
 * que no hay y se leería como la comprensión medida (docs/00 P1, CLAUDE.md regla 2).
 *
 * Qué decir sale de una sola casa, [BookQuizOffer], la misma que mira el cuestionario: si la tarjeta sale
 * ([BookQuizOffer.visible]), si lo pendiente espera a tu PC ([BookQuizOffer.waitingForPc]) o a Ajustes
 * ([RemoteModelAccess]), por qué no avanza la cola (`BookGeneration.lastProblem`) y por qué no hay
 * preguntas ([BookQuizOffer.unavailable]). Así la ficha no dice «esperan a tu PC» con un dato y el
 * cuestionario «falta confirmar el aviso» con otro. Lo único que viene de fuera es el nombre del modelo, el
 * de Ajustes, que es el que envía la cola: la oferta dice que falta, no cuál.
 */

/**
 * La tarjeta tal como se pinta: valores de presentación, sin objetos del dominio (docs/02 §3.1).
 *
 * @property ready las preguntas que se pueden preguntar hoy, sobre lo leído.
 * @property quizSize cuántas tendría un cuestionario empezado ahora, con los topes de la selección.
 * @property chunksPending trozos leídos que esperan a tu PC; 0 si lo pendiente no espera a tu PC sino a
 *   Ajustes (entonces lo dice [settingsProblem]) o la función está apagada.
 * @property chaptersPending capítulos que esperan su resumen, con la misma condición.
 * @property bookPending faltan las preguntas del libro entero, con la misma condición.
 * @property lastAttempt cómo acabó el último intento cuando lo pendiente espera a tu PC y se reintenta solo:
 *   no se pudo conectar, o tu PC contestó con un error. null en otro caso.
 * @property serverIncompatible la dirección de Ajustes no responde como un Ollama que entienda la petición:
 *   lo pendiente no espera a tu PC sino a que cambies la dirección o actualices Ollama.
 * @property missingModel el modelo de Ajustes que tu PC no tiene, si ese fue el último problema; null si no.
 *   Tampoco espera a tu PC: espera a un `ollama pull` o a otro modelo.
 * @property bodyMissing hay trozos leídos cuyo texto falta en el móvil (una restauración no lo trae): no
 *   esperan a tu PC, que no los recibirá nunca, sino a que se vuelva a importar el original.
 * @property enabled la función está encendida en Ajustes, deje o no enviar todavía.
 * @property settingsProblem encendida y sin poder enviar, qué falta en Ajustes; null en otro caso.
 * @property emptyReason sin preguntas listas ni cuestionario empezado, por qué, cuando no lo dice ya otra
 *   línea de la tarjeta: nada leído, nada enviado todavía o nada que preguntar.
 * @property bookFinished el libro está leído entero: el botón responde «las del libro».
 * @property resume hay un cuestionario empezado y sin entregar con el alcance de hoy: se sigue con él.
 * @property last el último entregado, en recuento.
 */
data class BookQuizCardUi(
    val ready: Int,
    val quizSize: Int,
    val chunksPending: Int,
    val chaptersPending: Int,
    val bookPending: Boolean,
    @StringRes val lastAttempt: Int?,
    val serverIncompatible: Boolean,
    val missingModel: String?,
    val bodyMissing: Boolean,
    val enabled: Boolean,
    @StringRes val settingsProblem: Int?,
    @StringRes val emptyReason: Int?,
    val bookFinished: Boolean,
    val resume: Boolean,
    val last: BookQuizTallyUi?,
) {
    /**
     * Si el botón lleva al cuestionario: con preguntas listas o con uno empezado. Sin ninguna de las dos,
     * al tocarlo no habría nada que responder.
     */
    val canOpen: Boolean
        get() = ready > 0 || resume

    /**
     * La nota de los topes, cuando un cuestionario tendría menos preguntas de las que hay listas: sin ella,
     * «Empezar con 15» después de «40 listas» parecería un error. La lleva también el cuestionario.
     *
     * **No con uno empezado** ([resume], R6): el botón retoma ese, con las preguntas que se congelaron al
     * crearlo, y «un cuestionario empezado ahora tendría 15» prometería una cifra que ningún toque da.
     */
    val showsPickNote: Boolean
        get() = !resume && quizSize in 1 until ready

    /** Lo que dice el botón: seguir el empezado, las del libro entero o las de lo leído hasta ahora. */
    @get:StringRes
    val action: Int
        get() = when {
            resume -> R.string.library_book_quiz_resume
            bookFinished -> R.string.library_book_quiz_answer_book
            else -> R.string.library_book_quiz_answer_read
        }
}

/** Un cuestionario entregado, en recuento: aciertos de preguntas. Nunca un porcentaje. */
data class BookQuizTallyUi(
    val correct: Int,
    val asked: Int,
)

/**
 * La tarjeta de la oferta, o null si no sale ([BookQuizOffer.visible]): un texto del corpus o reservado
 * no la tiene nunca, y con la función apagada solo sale si hay algo que enseñar.
 *
 * Lo pendiente solo se cuenta si espera a tu PC ([BookQuizOffer.waitingForPc]): con la dirección sin
 * escribir o el aviso sin confirmar, «faltan 3 trozos por procesar en tu PC» sería falso —no esperan al
 * PC, esperan a Ajustes— y lo que se dice es qué falta en Ajustes. Lo mismo con una dirección que no
 * responde como Ollama o un modelo que el PC no tiene (R1): la oferta ya no lo cuenta como espera, y la
 * tarjeta dice qué pasa. Esas dos líneas y la del texto que falta solo salen con los ajustes dejando enviar:
 * si no, lo primero que hay que arreglar está en Ajustes, y es lo que se dice (el orden de
 * `BookQuizUnavailable`).
 *
 * [model] es el de Ajustes (`UserPreferences.remoteLlmModel`), el que la cola envía.
 */
internal fun BookQuizOffer.toCard(model: String): BookQuizCardUi? {
    if (!visible) return null
    val waiting = waitingForPc
    val sends = generation.access.sends
    val problem = generation.lastProblem
    return BookQuizCardUi(
        ready = eligible,
        quizSize = quizSize,
        chunksPending = if (waiting) generation.chunksPending else 0,
        chaptersPending = if (waiting) generation.chaptersPending else 0,
        bookPending = waiting && generation.bookPending,
        lastAttempt = if (waiting) lastAttemptOf(problem) else null,
        serverIncompatible = sends && problem == QueueProblem.SERVER_INCOMPATIBLE,
        missingModel = model.takeIf { sends && problem == QueueProblem.MODEL_MISSING },
        bodyMissing = sends && generation.chunksWithoutBody > 0,
        enabled = enabled,
        settingsProblem = settingsProblemOf(generation.access),
        emptyReason = unavailable?.let(::emptyReasonOf),
        bookFinished = bookFinished,
        resume = openQuiz != null,
        last = lastCompleted?.let { BookQuizTallyUi(correct = it.correct, asked = it.asked) },
    )
}

/**
 * Cómo acabó el último intento, cuando lo pendiente espera a tu PC: sin conexión o con un error del PC, y
 * los dos se reintentan solos. Con los demás problemas lo pendiente no espera a tu PC
 * ([BookQuizOffer.waitingForPc]), o el problema no dice nada de lo que queda en la cola: el móvil cerró sin
 * enviar una unidad que no se podía mandar.
 */
@StringRes
private fun lastAttemptOf(problem: QueueProblem?): Int? = when (problem) {
    QueueProblem.UNREACHABLE -> R.string.library_book_quiz_unreachable
    QueueProblem.SERVER_ERROR -> R.string.library_book_quiz_server_error
    QueueProblem.SERVER_INCOMPATIBLE,
    QueueProblem.MODEL_MISSING,
    QueueProblem.NOT_SENDABLE,
    null,
    -> null
}

/**
 * Qué falta en Ajustes para poder enviar, con la función encendida. Apagada lo dice su propia línea, y
 * lista para enviar no falta nada.
 */
@StringRes
private fun settingsProblemOf(access: RemoteModelAccess): Int? = when (access) {
    RemoteModelAccess.NO_SERVER -> R.string.library_book_quiz_no_server
    RemoteModelAccess.CLEARTEXT_REFUSED -> R.string.library_book_quiz_cleartext
    RemoteModelAccess.NOT_CONFIRMED -> R.string.library_book_quiz_not_confirmed
    RemoteModelAccess.OFF,
    RemoteModelAccess.READY,
    -> null
}

/**
 * Por qué no hay nada que responder, cuando ninguna otra línea de la tarjeta lo dice. Cada motivo tiene
 * su frase en algún sitio (P1): los que se arreglan en Ajustes los dicen la línea de apagado y
 * [settingsProblemOf]; el que se arregla esperando, las líneas de lo pendiente; los que la cola no arregla
 * sola —la dirección, el modelo y el texto que falta en el móvil—, sus propias líneas; y los que no llegan a
 * la ficha no tienen tarjeta.
 */
@StringRes
private fun emptyReasonOf(reason: BookQuizUnavailable): Int? = when (reason) {
    BookQuizUnavailable.NOTHING_READ -> R.string.library_book_quiz_nothing_read
    BookQuizUnavailable.NOT_SENT -> R.string.library_book_quiz_not_sent
    // lo leído antes de confirmar el aviso: ni «procesó» ni «no se envió nada» serían verdad (docs/10 §147)
    BookQuizUnavailable.HELD -> R.string.library_book_quiz_held
    BookQuizUnavailable.NO_QUESTIONS -> R.string.library_book_quiz_no_questions
    // el móvil cerró sin enviar: «tu PC procesó lo leído» sería falso (R1)
    BookQuizUnavailable.NOT_SENDABLE -> R.string.library_book_quiz_not_sendable
    // lo dice la línea de apagado
    BookQuizUnavailable.DISABLED -> null
    // lo dice la línea de Ajustes, redactada según el acceso
    BookQuizUnavailable.NEEDS_SETTINGS -> null
    // lo dicen las líneas de lo pendiente
    BookQuizUnavailable.WAITING_FOR_PC -> null
    // lo dicen las líneas de la dirección, del modelo y del texto que falta, que salen también con preguntas
    BookQuizUnavailable.SERVER_INCOMPATIBLE,
    BookQuizUnavailable.MODEL_MISSING,
    BookQuizUnavailable.CONTENT_MISSING,
    -> null
    // sin tarjeta: un texto que no va al PC no la tiene, y uno que no existe no tiene ficha
    BookQuizUnavailable.NOT_ELIGIBLE -> null
    BookQuizUnavailable.TEXT_MISSING -> null
}

/**
 * La tarjeta: qué es y que no es una medida, cuántas hay listas, qué falta y a qué espera, el último
 * resultado y el botón. Sin estado: todo sale de [card].
 */
@Composable
internal fun BookQuizCard(
    card: BookQuizCardUi,
    onIntent: (TextDetailIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(R.string.library_book_quiz_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.library_book_quiz_label),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                if (card.ready > 0) {
                    pluralStringResource(R.plurals.library_book_quiz_ready, card.ready, card.ready)
                } else {
                    stringResource(R.string.library_book_quiz_none_ready)
                },
                style = MaterialTheme.typography.bodyLarge,
            )
            if (card.showsPickNote) {
                Note(
                    stringResource(
                        R.string.library_book_quiz_pick_note,
                        card.quizSize,
                        BookQuizSelection.TARGET,
                        BookQuizSelection.MAX_CHAPTER_LEVEL,
                        BookQuizSelection.MAX_BOOK,
                    ),
                )
            }
            PendingLines(card)
            ProblemLines(card)
            card.settingsProblem?.let { Line(stringResource(it)) }
            if (!card.enabled) Line(stringResource(R.string.library_book_quiz_disabled))
            card.emptyReason?.let { Line(stringResource(it)) }
            card.last?.let { tally ->
                Line(stringResource(R.string.library_book_quiz_last, tally.correct, tally.asked))
            }
            OutlinedButton(
                onClick = { onIntent(TextDetailIntent.OpenBookQuiz) },
                enabled = card.canOpen,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(card.action)) }
        }
    }
}

/** Trozos, capítulos y libro que esperan a tu PC, cada uno solo si falta algo, y si no se pudo conectar. */
@Composable
private fun PendingLines(card: BookQuizCardUi) {
    if (card.chunksPending > 0) {
        Line(
            pluralStringResource(
                R.plurals.library_book_quiz_pending_chunks,
                card.chunksPending,
                card.chunksPending,
            ),
        )
    }
    if (card.chaptersPending > 0) {
        Line(
            pluralStringResource(
                R.plurals.library_book_quiz_pending_chapters,
                card.chaptersPending,
                card.chaptersPending,
            ),
        )
    }
    if (card.bookPending) Line(stringResource(R.string.library_book_quiz_pending_book))
    card.lastAttempt?.let { Line(stringResource(it)) }
}

/**
 * Lo que la cola no puede arreglar sola: una dirección que no responde como Ollama, un modelo que tu PC no
 * tiene y el texto que falta en el móvil. Salen aunque haya preguntas listas: lo que falta no va a llegar.
 */
@Composable
private fun ProblemLines(card: BookQuizCardUi) {
    if (card.serverIncompatible) Line(stringResource(R.string.library_book_quiz_server_incompatible))
    card.missingModel?.let { Line(stringResource(R.string.library_book_quiz_model_missing, it)) }
    if (card.bodyMissing) Line(stringResource(R.string.library_book_quiz_content_missing))
}

@Composable
private fun Line(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Preview(name = "es", locale = "es", showBackground = true)
@Preview(name = "en, oscuro", locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun BookQuizCardPreview() {
    LectioTheme(dynamicColor = false) {
        BookQuizCard(
            card = BookQuizCardUi(
                ready = 18,
                quizSize = 15,
                chunksPending = 3,
                chaptersPending = 1,
                bookPending = false,
                lastAttempt = R.string.library_book_quiz_unreachable,
                serverIncompatible = false,
                missingModel = null,
                bodyMissing = false,
                enabled = true,
                settingsProblem = null,
                emptyReason = null,
                bookFinished = false,
                resume = false,
                last = BookQuizTallyUi(correct = 11, asked = 15),
            ),
            onIntent = {},
        )
    }
}
