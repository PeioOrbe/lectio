package app.lectio.feature.comprehension

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/**
 * El tamaño de letra del sistema, emulado para una captura (el patrón de `LibraryScreenshotTest`): la
 * escala de fuente no es un cualificador de recursos, y así la captura no depende del entorno.
 */
@Composable
internal fun WithFontScale(
    fontScale: Float,
    content: @Composable () -> Unit,
) {
    val base = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale * base.fontScale)) { content() }
}

/** El tamaño de letra grande de Android (200 %), el mayor que ofrece el sistema sin accesibilidad (docs/07 §10). */
internal const val LARGE_FONT_SCALE = 2f
