package app.lectio.feature.reader.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.core.ui.text.bookPlaceText
import app.lectio.feature.reader.R
import app.lectio.feature.reader.ReaderIntent
import app.lectio.feature.reader.SittingChapterQuiz
import app.lectio.feature.reader.SittingSummary
import java.text.NumberFormat
import kotlin.math.roundToInt

/**
 * El resumen de una tanda de lectura de corrido (fase 9): en un texto propio leído de corrido sustituye al
 * resumen tras cada trozo de docs/07 §7.4. Sale al parar —«¿Parar aquí?» confirmado— y al llegar al final
 * del libro, y es lo único que se enseña entre que se empieza a leer y se sale: entre dos trozos no hay nada.
 *
 * Arriba, dónde ha quedado la lectura en el libro. Debajo, las filas de [BlockSummaryScreen] sumadas sobre
 * la tanda —el WPM real sale de las sumas de palabras y de tiempo, no es la media de los trozos—, y el WPM
 * va **siempre** con «Comprensión: sin medir» justo debajo (CLAUDE.md, regla 2): leyendo de corrido no hay
 * preguntas, y la nota lo dice y dice cómo medirla. Una tanda que no llegó a presentar ninguna palabra —se
 * paró en la cuenta atrás— no tiene WPM, y en su sitio se dice eso, en vez de un «WPM real 0» que se leería
 * como una medida (docs/00 P1).
 *
 * **Terminado solo si lo está** (H13): quien llega al último trozo con alguno anterior sin terminar ha
 * llegado al final del libro pero no lo ha leído entero. Entonces el lugar es el real y se dice cuántos
 * trozos faltan, sin «Terminado», y se ofrece seguir leyendo en vez del cuestionario del libro.
 *
 * El cuestionario del libro se ofrece con la misma regla que la tarjeta de la ficha
 * (`BookQuizOffer.visible`), y solo al terminar el libro. Con la función apagada en un texto que podría
 * ir al PC se dice dónde se enciende en lugar de ofrecer un botón que no llevaría a ninguna pregunta (P1);
 * en un texto que no va al PC —curado o reservado— no se dice nada, porque encenderla no cambiaría nada.
 *
 * El del último capítulo que la tanda dejó leído entero (fase 11, G609) sale al parar y al final, debajo de
 * todo y solo con sus preguntas listas ([ChapterQuizOffer]); sin ellas no se dice nada del capítulo.
 *
 * Sin estado propio (docs/02 §3.1), salvo lo que rueda; cabe en un teléfono y rueda con la letra grande.
 */
@Composable
fun SittingSummaryScreen(
    summary: SittingSummary,
    onIntent: (ReaderIntent) -> Unit,
) {
    Scaffold { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                // con la letra grande no cabe entero: rueda en vez de cortarse (docs/07 §10)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val title = if (summary.reachedBookEnd) {
                R.string.reader_sitting_title_book_end
            } else {
                R.string.reader_sitting_title_stopped
            }
            Text(stringResource(title), style = MaterialTheme.typography.headlineMedium)
            summary.place?.let { place ->
                Text(bookPlaceText(honest(place, summary.bookFinished)), style = MaterialTheme.typography.titleMedium)
            }
            // al final con trozos sin terminar: cuántos faltan, en lugar del «Terminado» que no es (H13)
            if (!summary.bookFinished && summary.chunksLeft > 0) {
                Text(
                    pluralStringResource(R.plurals.reader_sitting_chunks_left, summary.chunksLeft, summary.chunksLeft),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            val wpm = summary.achievedWpm
            if (wpm != null) {
                SittingRow(I18nR.string.reader_summary_wpm_real, wpm.roundToInt().toString())
            } else {
                Text(stringResource(R.string.reader_sitting_nothing_read), style = MaterialTheme.typography.bodyLarge)
            }
            // justo debajo del WPM y no al final: un WPM sin su comprensión es un número decorativo (regla 2)
            SittingRow(
                I18nR.string.reader_summary_comprehension,
                stringResource(I18nR.string.reader_summary_comprehension_unmeasured),
            )
            // «5.712» y «5,712»: los números llevan el separador de miles de su idioma (docs/07 §10)
            val integers = NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0])
            SittingRow(I18nR.string.reader_summary_words, integers.format(summary.wordsPresented))
            SittingRow(I18nR.string.reader_summary_time, formatMinutes(summary.activeMillis))
            Text(
                pluralStringResource(R.plurals.reader_sitting_chunks, summary.chunksFinished, summary.chunksFinished),
                style = MaterialTheme.typography.bodyLarge,
            )
            // sin ninguna palabra no hay velocidad, y decir que «esta velocidad» va sin comprensión la contradiría
            if (wpm != null) {
                Text(
                    stringResource(R.string.reader_sitting_unmeasured_note),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (summary.bookFinished) BookEndActions(summary, onIntent) else StoppedActions(onIntent)
            // llega tarde, como la oferta del libro: debajo de los botones, para no moverlos (ChapterQuizOffer)
            summary.chapterQuiz?.let { ChapterQuizOffer(it, withNote = !summary.offerBookQuiz, onIntent) }
        }
    }
}

/** Paró, o llegó al final con trozos sin terminar: seguir por la palabra guardada, o salir. */
@Composable
private fun StoppedActions(onIntent: (ReaderIntent) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Button(onClick = { onIntent(ReaderIntent.ContinueReading) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.reader_sitting_continue))
        }
        OutlinedButton(onClick = { onIntent(ReaderIntent.Leave) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(I18nR.string.reader_summary_finish))
        }
    }
}

/**
 * El libro está leído entero: el cuestionario del libro si se ofrece, «Terminar», y debajo la nota de que
 * las preguntas no son una medida o, si no se ofrecen porque la función está apagada, dónde se enciende.
 *
 * Si se ofrece se sabe **después** de pintar el resumen, que no lo espera (`SittingSummary.offerBookQuiz`),
 * así que el hueco del botón se reserva desde el principio, como el de «Siguiente trozo» en
 * [BlockSummaryScreen]: un botón que apareciera encima empujaría «Terminar» justo cuando el dedo ya va
 * hacia él. Por lo mismo, lo que llega tarde —la nota o la línea de apagado— va debajo de los botones, y
 * «Terminar» no cambia de aspecto al llegar.
 */
@Composable
private fun BookEndActions(
    summary: SittingSummary,
    onIntent: (ReaderIntent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        val offer = summary.offerBookQuiz
        Button(
            onClick = { onIntent(ReaderIntent.OpenBookQuiz) },
            enabled = offer,
            // sin oferta el hueco se queda vacío: ni se ve, ni se toca, ni lo lee TalkBack
            modifier = Modifier
                .fillMaxWidth()
                .then(if (offer) Modifier else Modifier.alpha(0f).clearAndSetSemantics {}),
        ) {
            Text(stringResource(R.string.reader_sitting_book_questions))
        }
        OutlinedButton(onClick = { onIntent(ReaderIntent.Leave) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(I18nR.string.reader_summary_finish))
        }
        val note = when {
            offer -> R.string.reader_sitting_book_questions_note
            summary.bookQuizTurnedOff -> R.string.reader_sitting_book_questions_off
            else -> null
        }
        note?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
    }
}

/**
 * El cuestionario del último capítulo que la tanda dejó leído entero (fase 11, G609 y G633). Solo llega con sus
 * preguntas listas (G632), así que aquí no hay función apagada ni espera que explicar: qué capítulo es —uno sin
 * título es lo que va antes del primero, como en el cuestionario—, de cuántas preguntas sería el cuestionario
 * si se empieza ahora (sin número si lo que se abre es uno empezado), el botón y que no son una medida (regla 8),
 * con la nota del libro, que vale igual; [withNote] es falso si esa nota ya está encima, junto al botón del
 * libro, para no decir lo mismo dos veces.
 *
 * Va **debajo** de los botones de siempre y no encima, porque llega un momento después de pintarse el resumen:
 * encima empujaría «Seguir leyendo» o «Terminar» justo cuando el dedo ya va hacia ellos. Y no se le reserva el
 * hueco, como al botón del libro, porque casi nunca sale en el momento (G632): el hueco se quedaría vacío en
 * casi todos los resúmenes. Con TalkBack se lee entero, en este orden.
 */
@Composable
private fun ChapterQuizOffer(
    quiz: SittingChapterQuiz,
    withNote: Boolean,
    onIntent: (ReaderIntent) -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
    ) {
        Text(
            if (quiz.label.isBlank()) {
                stringResource(R.string.reader_sitting_chapter_read_untitled)
            } else {
                stringResource(R.string.reader_sitting_chapter_read, quiz.label)
            },
            style = MaterialTheme.typography.titleMedium,
        )
        if (quiz.questions > 0) {
            Text(
                pluralStringResource(R.plurals.reader_sitting_chapter_quiz_size, quiz.questions, quiz.questions),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        OutlinedButton(onClick = { onIntent(ReaderIntent.OpenChapterQuiz) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.reader_sitting_chapter_questions))
        }
        if (withNote) {
            Text(
                stringResource(R.string.reader_sitting_book_questions_note),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/**
 * El lugar tal como se puede decir: «Terminado» y el 100 % solo con el libro leído entero (H13; D13 del
 * contrato de la fase 9: el 100 % solo al terminar). `BookContext.placeAt` en el final del último trozo da
 * los dos aunque falten trozos anteriores, porque solo mira la palabra. El resumen ya llega corregido
 * (`SittingSummary.place`), y la pantalla lo vuelve a asegurar porque es ella la que escribe «Terminado»:
 * es el defecto que aparece cuando dos piezas creen que la otra se ocupa.
 */
private fun honest(
    place: BookPlaceLabel,
    bookFinished: Boolean,
): BookPlaceLabel = if (bookFinished) {
    place
} else {
    place.copy(finished = false, percent = place.percent.coerceAtMost(ALMOST_ALL_PERCENT))
}

/** Las filas de [BlockSummaryScreen], con su misma forma: la etiqueta a la izquierda y la cifra a la derecha. */
@Composable
private fun SittingRow(
    label: Int,
    value: String,
) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(label), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

/** «m:ss», como el tiempo activo de [BlockSummaryScreen]; una tanda larga pasa de 60 minutos sin horas. */
private fun formatMinutes(millis: Long): String {
    val totalSeconds = millis / MILLIS_PER_SECOND
    return "%d:%02d".format(totalSeconds / SECONDS_PER_MINUTE, totalSeconds % SECONDS_PER_MINUTE)
}

/** Lo más alto que se puede decir sin el libro terminado: el 100 % es terminarlo (D13). */
private const val ALMOST_ALL_PERCENT = 99
private const val MILLIS_PER_SECOND = 1_000L
private const val SECONDS_PER_MINUTE = 60L
