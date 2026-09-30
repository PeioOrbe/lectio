package app.lectio.feature.reader.components

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.core.ui.text.bookPlaceText
import kotlin.math.roundToInt

/**
 * El título del capítulo que abre el trozo, en grande sobre la cuenta atrás (fase 9, leer de corrido):
 * entre dos trozos no hay resumen, y esta es la única señal de que empieza otro capítulo. Es la etiqueta
 * del segmento CHAPTER tal como la guardó el libro, no una cadena de la app, y solo sale en el primer trozo
 * del capítulo y empezándolo por su primera palabra (`ContinuousReading.chapterCard`).
 *
 * Va centrado en el ancho y **encima del ancla**: termina un poco por encima de donde la cuenta atrás pinta
 * su cifra ([wordStyle] es el de la palabra, que es el de la cifra), para que la mirada ya esté donde va a
 * salir la primera palabra. Como todo lo de antes de empezar, no se mueve ni se anima (docs/07 §2.1 y §10):
 * se pinta una vez con la cuenta atrás y desaparece con ella.
 */
@Composable
fun ChapterCard(
    title: String,
    color: Color,
    geometry: ReaderGeometry,
    wordStyle: TextStyle,
    modifier: Modifier = Modifier,
) {
    Layout(
        content = {
            Text(
                title,
                color = color,
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
                // un título larguísimo no empuja nada: se corta con puntos suspensivos
                maxLines = MAX_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = SIDE_PADDING_DP.dp),
            )
        },
        modifier = modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val placeable = measurables.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
        // el borde de abajo, a una línea de palabra por encima de la línea base de la cifra y con aire
        val bottom = geometry.baselineY - wordStyle.fontSize.toPx() - GAP_DP.dp.toPx()
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable.place(
                x = (constraints.maxWidth - placeable.width) / 2,
                y = (bottom - placeable.height).roundToInt().coerceAtLeast(0),
            )
        }
    }
}

/**
 * Dónde está la lectura en el libro, en una línea: «La memoria · página 132 de 300 · 44 %». Leyendo de
 * corrido ocupa el sitio de la línea del trozo ([ChunkPositionLabel]) antes de empezar cada trozo, con el
 * mismo estilo tenue, y encabeza el panel. Es un lugar y no un resultado: no lleva WPM (regla 2).
 */
@Composable
fun BookPlaceLine(
    place: BookPlaceLabel,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Text(
        bookPlaceText(place),
        color = color.copy(alpha = LABEL_ALPHA),
        style = MaterialTheme.typography.labelLarge,
        modifier = modifier
            .systemBarsPadding()
            .padding(horizontal = SIDE_PADDING_DP.dp, vertical = TOP_PADDING_DP.dp),
    )
}

private const val MAX_LINES = 3
private const val SIDE_PADDING_DP = 24
private const val TOP_PADDING_DP = 20
private const val GAP_DP = 24

/** El mismo que [ChunkPositionLabel]: está, y no compite con la cifra. */
private const val LABEL_ALPHA = 0.6f
