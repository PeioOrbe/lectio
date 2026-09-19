package app.lectio.feature.reader.components

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.feature.reader.ChunkLabel
import app.lectio.feature.reader.R

/**
 * Qué trozo se va a leer, en una línea: «Capítulo 3 · trozo 2 de 5» o «Trozo 2 de 12» (docs/05 §5,
 * docs/10 §68d). Solo antes de empezar, sobre la cuenta atrás: dentro del bloque no hay «ni título,
 * ni menú» (docs/07 §2.1), y saber por dónde vas es justo lo que hace falta antes de mirar al ancla.
 */
@Composable
fun ChunkPositionLabel(
    chunk: ChunkLabel,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val text = if (chunk.chapter.isBlank()) {
        stringResource(R.string.reader_chunk_position, chunk.number, chunk.of)
    } else {
        stringResource(R.string.reader_chunk_position_chapter, chunk.chapter, chunk.number, chunk.of)
    }
    Text(
        text,
        color = color.copy(alpha = LABEL_ALPHA),
        style = MaterialTheme.typography.labelLarge,
        modifier = modifier
            .systemBarsPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp),
    )
}

/** Tan tenue como el marcador atenuado del lector (docs/07 §2.1): está, y no compite con la cifra. */
private const val LABEL_ALPHA = 0.6f
