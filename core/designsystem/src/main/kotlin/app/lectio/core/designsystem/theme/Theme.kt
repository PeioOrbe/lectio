package app.lectio.core.designsystem.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import app.lectio.core.model.ReaderTheme

private val DarkColorScheme = darkColorScheme(
    primary = ReaderTheme.DARK.colors().anchor,
    background = ReaderTheme.DARK.colors().background,
    onBackground = ReaderTheme.DARK.colors().onBackground,
    surface = ReaderTheme.DARK.colors().background,
    onSurface = ReaderTheme.DARK.colors().onBackground,
)

private val LightColorScheme = lightColorScheme(
    primary = ReaderTheme.LIGHT.colors().anchor,
    background = ReaderTheme.LIGHT.colors().background,
    onBackground = ReaderTheme.LIGHT.colors().onBackground,
    surface = ReaderTheme.LIGHT.colors().background,
    onSurface = ReaderTheme.LIGHT.colors().onBackground,
)

/** Colores de lectura vigentes. Fuera del lector nadie los mira. */
val LocalReaderColors = staticCompositionLocalOf { ReaderTheme.DARK.colors() }

/**
 * Tema de la app **fuera** del lector: sigue al del sistema (docs/10 §108c) y admite el
 * color dinámico de Material You a partir de Android 12 (docs/10 §113b).
 */
@Composable
fun LectioTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = LectioTypography,
        content = content,
    )
}

/**
 * Tema de la pantalla de lectura.
 *
 * Nunca usa color dinámico: dentro del lector el color es una variable experimental y no una
 * preferencia estética (docs/10 §113b). Por defecto es oscuro aunque el sistema esté en
 * claro, porque en sesiones largas fatiga menos (docs/10 §108c).
 */
@Composable
fun LectioReaderTheme(
    readerTheme: ReaderTheme = ReaderTheme.DARK,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalReaderColors provides readerTheme.colors()) {
        MaterialTheme(
            colorScheme = readerColorScheme(readerTheme),
            typography = LectioTypography,
            content = content,
        )
    }
}

/**
 * El esquema de Material del lector, sacado de los colores de [readerTheme]: el acento es el ancla del
 * tema, y el fondo y el texto son los suyos.
 *
 * **`onPrimary` es el fondo del tema.** Sin fijarlo, Material pone el suyo —un morado oscuro en el
 * esquema oscuro— y el texto de un botón relleno salía morado sobre el ancla naranja, por debajo del
 * 4,5:1 de WCAG AA (lo encontró la fase 6 en los ejercicios). El fondo sobre el ancla es el mismo par
 * que el ancla sobre el fondo, que `ReaderColorsTest` exige por encima de 4,5:1 en todos los temas.
 */
fun readerColorScheme(readerTheme: ReaderTheme): ColorScheme {
    val readerColors = readerTheme.colors()
    return when (readerTheme) {
        ReaderTheme.LIGHT, ReaderTheme.SEPIA -> lightColorScheme(
            primary = readerColors.anchor,
            onPrimary = readerColors.background,
            background = readerColors.background,
            onBackground = readerColors.onBackground,
            surface = readerColors.background,
            onSurface = readerColors.onBackground,
        )

        ReaderTheme.DARK, ReaderTheme.HIGH_CONTRAST -> darkColorScheme(
            primary = readerColors.anchor,
            onPrimary = readerColors.background,
            background = readerColors.background,
            onBackground = readerColors.onBackground,
            surface = readerColors.background,
            onSurface = readerColors.onBackground,
        )
    }
}
