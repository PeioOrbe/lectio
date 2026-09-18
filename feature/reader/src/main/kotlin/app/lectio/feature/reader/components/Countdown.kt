package app.lectio.feature.reader.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle

/**
 * 3 · 2 · 1 (docs/10 §38b): al empezar, al cerrar el panel y al volver de segundo plano, para
 * que el lector recoloque la mirada. Va por fotogramas, como todo en el lector: ni `delay` ni
 * animaciones. [key] distingue una cuenta atrás de la siguiente.
 */
@Composable
fun Countdown(
    key: Any,
    style: TextStyle,
    color: Color,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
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
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text = remaining.toString(), style = style, color = color)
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
) {
    LaunchedEffect(key) {
        val start = withFrameNanos { it }
        while (withFrameNanos { it } - start < HOLD_NANOS) Unit
        onFinished()
    }
    Canvas(modifier.fillMaxSize()) {
        val center = Offset(geometry.anchorX, geometry.baselineY - geometry.dotRadius * 2)
        drawCircle(color, radius = geometry.dotRadius * 2, center = center)
    }
}

private const val SECONDS = 3
private const val NANOS_PER_SECOND = 1_000_000_000L
private const val HOLD_NANOS = 1_000_000_000L
