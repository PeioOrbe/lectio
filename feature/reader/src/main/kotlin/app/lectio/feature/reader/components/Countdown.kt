package app.lectio.feature.reader.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer

/**
 * 3 · 2 · 1 (docs/10 §38b): al empezar, al cerrar el panel y al volver de segundo plano, para
 * que el lector recoloque la mirada. Por eso la cifra va donde va a salir la palabra, centrada en
 * el ancla y sobre su línea base, con el estilo de la palabra. Va por fotogramas, como todo en el
 * lector: ni `delay` ni animaciones. [key] distingue una cuenta atrás de la siguiente.
 */
@Composable
fun Countdown(
    key: Any,
    style: TextStyle,
    color: Color,
    geometry: ReaderGeometry,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer(cacheSize = SECONDS)
    var remaining by remember(key) { mutableIntStateOf(SECONDS) }
    LaunchedEffect(key) {
        val start = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val left = SECONDS - ((now - start) / NANOS_PER_SECOND).toInt()
            if (left <= 0) {
                onFinished()
                break
            }
            if (left != remaining) remaining = left
        }
    }
    Canvas(modifier.fillMaxSize()) {
        val layout = measurer.measure(remaining.toString(), style)
        val topLeft = Offset(geometry.anchorX - layout.size.width / 2f, geometry.baselineY - layout.firstBaseline)
        drawText(layout, color = color, topLeft = topLeft)
    }
}

/**
 * Punto de fijación durante 1 s (docs/10 §38c) al reanudar tras una pausa: en el ancla, donde va
 * a aparecer la palabra, para que la mirada vuelva sin la cuenta atrás entera.
 */
@Composable
fun FixationHold(
    key: Any,
    color: Color,
    geometry: ReaderGeometry,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
    /** Sin punto en el modo 5: allí la señal de dónde volver es la zona, que ya está en la página. */
    showDot: Boolean = true,
) {
    LaunchedEffect(key) {
        val start = withFrameNanos { it }
        while (withFrameNanos { it } - start < HOLD_NANOS) Unit
        onFinished()
    }
    if (showDot) {
        Canvas(modifier.fillMaxSize()) {
            val center = Offset(geometry.anchorX, geometry.baselineY - geometry.dotRadius * 2)
            drawCircle(color, radius = geometry.dotRadius * 2, center = center)
        }
    }
}

private const val SECONDS = 3
private const val NANOS_PER_SECOND = 1_000_000_000L
private const val HOLD_NANOS = 1_000_000_000L
