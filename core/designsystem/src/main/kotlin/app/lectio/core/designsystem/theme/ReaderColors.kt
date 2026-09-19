package app.lectio.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import app.lectio.core.model.ReaderTheme

// Paleta de docs/07 §1.1. Los valores viven en `ReaderTheme`, en :core:model, porque cada sesión
// los congela (docs/03 §2.3); aquí solo se envuelven en `Color` para Compose.

/**
 * Colores de la pantalla de lectura. Son pocos a propósito: durante un bloque, la pantalla
 * es texto sobre fondo y nada más.
 *
 * [anchor] se usa **solo** para el marcador del ORP y [guide] para las guías de fijación.
 * ReaderColorsTest vigila los umbrales de contraste.
 */
@Immutable
data class ReaderColors(
    val background: Color,
    val onBackground: Color,
    val anchor: Color,
    val guide: Color,
)

fun ReaderTheme.colors(): ReaderColors = ReaderColors(
    background = Color(backgroundArgb),
    onBackground = Color(textArgb),
    anchor = Color(anchorArgb),
    guide = Color(guideArgb),
)
