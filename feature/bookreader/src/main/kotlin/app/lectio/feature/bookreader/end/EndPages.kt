package app.lectio.feature.bookreader.end

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lectio.core.designsystem.theme.LiterataFontFamily
import app.lectio.feature.bookreader.R
import app.lectio.feature.bookreader.bars.ComfortChrome
import app.lectio.feature.bookreader.bars.TOUCH_TARGET
import app.lectio.feature.bookreader.bars.comfortChrome

// Las dos páginas sin palabras del lector cómodo (§3 y §5): «Fin del capítulo» y «Fin». Ocupan el sitio de una página
// —se llega a ellas pasando página, y desde ellas se vuelve atrás igual— y no tienen texto del libro, así que la
// máquina de la sesión no cuenta nada en ellas (`first == end`). Van sobre el fondo de la página, sin pintarlo, y
// en el tema que haya alrededor (`LectioReaderTheme`), como las maquetas «Fin de capítulo» y «Fin del libro»: los
// títulos en Literata, como un libro, y lo que se puede hacer en una tarjeta.

/**
 * «Fin del capítulo» (G609 y G632): el capítulo [label] ha terminado y tiene [questions] preguntas **listas**. Dice
 * cuántas son, que las escribe el modelo de tu PC y que no son una medida, y ofrece responderlas ([onQuiz]) o seguir
 * leyendo ([onContinue], que pasa a la página siguiente).
 *
 * Solo sale con preguntas listas (quien la pone mira `unavailable == null`, nunca `visible`); si aun así llega con 0,
 * no promete nada y solo ofrece seguir. Sin [label] (un capítulo sin título) dice solo «Fin del capítulo».
 *
 * [headingActions] son las acciones de TalkBack de la página (anterior, siguiente, mostrar los controles), que van en
 * el rótulo «Fin del capítulo»: es el nodo de la página que TalkBack enfoca.
 */
@Composable
fun ChapterEndPage(
    label: String,
    questions: Int,
    onQuiz: () -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
    headingActions: List<CustomAccessibilityAction> = emptyList(),
) {
    val chrome = comfortChrome()
    EndLayout(modifier) {
        Text(
            stringResource(R.string.bookreader_end_asterism),
            color = chrome.content,
            fontFamily = LiterataFontFamily,
            fontSize = 22.sp,
            letterSpacing = 0.3.em,
            // un adorno, no texto: TalkBack no lo lee
            modifier = Modifier
                .alpha(ORNAMENT_ALPHA)
                .clearAndSetSemantics {},
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Kicker(stringResource(R.string.bookreader_end_chapter), chrome, headingActions)
            if (label.isNotBlank()) {
                Text(
                    label,
                    color = chrome.content,
                    fontFamily = LiterataFontFamily,
                    fontStyle = FontStyle.Italic,
                    fontSize = 17.sp,
                    lineHeight = 24.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
        EndCard(chrome) {
            if (questions > 0) {
                CardTitle(
                    pluralStringResource(R.plurals.bookreader_end_chapter_questions, questions, questions),
                    chrome,
                )
                CardNote(stringResource(R.string.bookreader_end_not_a_measure), chrome)
                PrimaryButton(stringResource(R.string.bookreader_end_chapter_quiz), chrome, onQuiz)
            }
            SecondaryButton(stringResource(R.string.bookreader_end_keep_reading), chrome, onContinue)
        }
    }
}

/**
 * «Fin» (G583 y G630): la última página del libro [title], que se ve siempre al pasar de la última página de texto.
 *
 * - Con el libro leído entero ([finished]): «Has leído el libro entero», que leer en páginas no es una medida, y
 *   «Responder las preguntas del libro» si [bookQuiz].
 * - Si no: «Has llegado al final», cuántos trozos quedan sin leer ([chunksLeft]) y que el libro no está terminado
 *   hasta leerlos, con «Ir al primero sin leer» ([onFirstUnread], que aterriza en la palabra exacta), y también
 *   «Responder las preguntas del libro» si [bookQuiz]: el cuestionario puede salir de lo leído (G606).
 * - Siempre, «Cerrar el libro» ([onClose]), el «Volver a la ficha» de la maqueta: **sale del lector**, como el atrás
 *   de la barra, sin pasar por el orden de «Atrás» de §5.
 *
 * [bookQuiz] es la regla de `withBookQuiz` (`visible`), como el resumen del RSVP: la pantalla del cuestionario ya
 * explica la espera. El tiempo leído en páginas que pinta la maqueta no está: el lector no lo tiene (es de la ficha,
 * `ObserveTimeReadInPages`), y lo que no se tiene no se inventa.
 *
 * [headingActions] son las acciones de TalkBack de la página, que van en el rótulo «Fin», como en [ChapterEndPage]:
 * un libro terminado se abre aquí (G630), y sin ellas no habría manera de volver a la última página ni de sacar las
 * barras.
 */
@Composable
fun BookEndPage(
    title: String,
    finished: Boolean,
    chunksLeft: Int,
    bookQuiz: Boolean,
    onFirstUnread: () -> Unit,
    onBookQuiz: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    headingActions: List<CustomAccessibilityAction> = emptyList(),
) {
    val chrome = comfortChrome()
    val gaps = !finished && chunksLeft > 0
    EndLayout(modifier) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Kicker(stringResource(R.string.bookreader_end_book), chrome, headingActions)
            if (title.isNotBlank()) {
                Text(
                    title,
                    color = chrome.content,
                    fontFamily = LiterataFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 26.sp,
                    lineHeight = 31.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
        EndCard(chrome) {
            if (finished) {
                CardTitle(stringResource(R.string.bookreader_end_book_finished), chrome)
                CardNote(stringResource(R.string.bookreader_end_book_finished_note), chrome)
            } else {
                CardTitle(stringResource(R.string.bookreader_end_book_reached), chrome)
                if (gaps) {
                    CardNote(pluralStringResource(R.plurals.bookreader_end_chunks_left, chunksLeft, chunksLeft), chrome)
                }
            }
            if (gaps) PrimaryButton(stringResource(R.string.bookreader_end_first_unread), chrome, onFirstUnread)
            if (bookQuiz) {
                val quiz = stringResource(R.string.bookreader_end_book_quiz)
                // el botón principal es el primero que se ofrece: sin trozos por leer, el de las preguntas
                if (gaps) SecondaryButton(quiz, chrome, onBookQuiz) else PrimaryButton(quiz, chrome, onBookQuiz)
            }
            SecondaryButton(stringResource(R.string.bookreader_end_close), chrome, onClose)
        }
    }
}

/**
 * El esqueleto de las dos: el contenido centrado en el alto de la página y, si no cabe (la letra grande en un móvil
 * pequeño), rodando; en la tableta, no más ancho que [MAX_WIDTH].
 */
@Composable
private fun EndLayout(
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        // centrado en el alto de la página; en un sitio sin alto (una lista que rueda), arriba
        val pageHeight = if (constraints.hasBoundedHeight) maxHeight else 0.dp
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterVertically),
            modifier = Modifier
                .widthIn(max = MAX_WIDTH)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = pageHeight)
                .padding(horizontal = 28.dp, vertical = 24.dp),
            content = content,
        )
    }
}

/**
 * El rótulo de arriba, «Fin del capítulo» o «Fin», en mayúsculas espaciadas; para TalkBack, un encabezado con las
 * acciones de la página ([actions]). Es un nodo que habla y no tiene hijos: TalkBack lo enfoca y ofrece sus acciones.
 */
@Composable
private fun Kicker(
    text: String,
    chrome: ComfortChrome,
    actions: List<CustomAccessibilityAction> = emptyList(),
) {
    Text(
        text.uppercase(),
        color = chrome.muted,
        fontFamily = LiterataFontFamily,
        fontSize = 15.sp,
        letterSpacing = 0.12.em,
        textAlign = TextAlign.Center,
        // TalkBack lee el rótulo tal cual y no letra a letra
        modifier = Modifier.clearAndSetSemantics {
            contentDescription = text
            heading()
            if (actions.isNotEmpty()) customActions = actions
        },
    )
}

/** La tarjeta de lo que se puede hacer, en el color de los paneles y con un borde fino. */
@Composable
private fun EndCard(
    chrome: ComfortChrome,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .background(chrome.sheet, CARD_SHAPE)
            .border(1.dp, chrome.outline, CARD_SHAPE)
            .padding(18.dp),
        content = content,
    )
}

/** El titular de la tarjeta, en negrita. */
@Composable
private fun CardTitle(
    text: String,
    chrome: ComfortChrome,
) {
    Text(
        text,
        color = chrome.content,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.semantics { heading() },
    )
}

/** La explicación de la tarjeta, en el color secundario. */
@Composable
private fun CardNote(
    text: String,
    chrome: ComfortChrome,
) {
    Text(text, color = chrome.muted, style = MaterialTheme.typography.bodyMedium)
}

/** El botón principal: relleno del acento, con el fondo de la página encima. */
@Composable
private fun PrimaryButton(
    text: String,
    chrome: ComfortChrome,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = chrome.accent, contentColor = chrome.onAccent),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = BUTTON_HEIGHT),
    ) {
        Text(text, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

/** Un botón perfilado en el acento, sobre la tarjeta. */
@Composable
private fun SecondaryButton(
    text: String,
    chrome: ComfortChrome,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = chrome.accent),
        border = BorderStroke(1.5.dp, chrome.accent),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = BUTTON_HEIGHT),
    ) {
        Text(text, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

/** Lo más ancha que se pone una página de fin, en la tableta. */
private val MAX_WIDTH = 520.dp

/** Los botones de las páginas de fin, como en la maqueta: más que el objetivo táctil. */
private val BUTTON_HEIGHT = TOUCH_TARGET + 2.dp

/** La forma de la tarjeta. */
private val CARD_SHAPE = RoundedCornerShape(14.dp)

/** La opacidad del adorno de «Fin del capítulo», como en la maqueta. */
private const val ORNAMENT_ALPHA = 0.7f
