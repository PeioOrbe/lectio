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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import app.lectio.core.model.ReaderTheme

/*
 * La paleta de la app fuera de los lectores (G638, docs/10 §113c): la de las maquetas aprobadas, con papel
 * #F4F2ED, tinta #1A1A1E y teja #C0432A. Los tres esquemas se definen enteros, papel por papel, para que ningún
 * componente de Material caiga en sus morados por defecto; `AppColorsTest` mide los pares de texto sobre fondo.
 *
 * Tres cosas que no se ven en la tabla de capa E y que deciden los papeles que la tabla no nombra:
 * - Una tarjeta de Material sin colores propios usa `surfaceContainerHighest`, y un diálogo,
 *   `surfaceContainerHigh`. En el claro los dos son el papel de las tarjetas de la maqueta (#FBFAF7) y no un tono
 *   más oscuro que el fondo: la teja solo pasa del 4,5:1 sobre un fondo tan claro como el papel o más (sobre
 *   #E9E4D8 da 4,06:1), y una tarjeta lleva a menudo un botón de texto en teja.
 * - `tertiary` es texto de avisos en Ajustes y la segunda serie de los gráficos: un azul pizarra de la paleta
 *   de las portadas, que se distingue de la teja sin parecer un error.
 * - `error` es un carmesí más oscuro que la teja, para que un error no se lea como un acento.
 * - `secondaryContainer` es la tinta del chip elegido en el claro, y casi blanco en el oscuro y en alto contraste:
 *   el texto de una tarjeta de ese color va en `onSecondaryContainer`, nunca en `onSurfaceVariant` (sobre la
 *   tinta da 2,5:1; en alto contraste, blanco sobre blanco). Igual con los demás contenedores en alto contraste.
 *
 * Los oscuros y el alto contraste son 🟦 (docs/01): conjeturas sobre qué se lee bien de noche, no medidas.
 */

// Los papeles «fijos» de Material son los mismos en claro y en oscuro por definición. Ningún componente de la app
// los usa hoy; se dan para que tampoco ellos caigan en los morados por defecto.
private val PrimaryFixed = Color(0xFFF6DED6)
private val PrimaryFixedDim = Color(0xFFEFBFAF)
private val OnPrimaryFixed = Color(0xFF3B0F06)
private val OnPrimaryFixedVariant = Color(0xFF5A1B0E)
private val SecondaryFixed = Color(0xFFE9E4D8)
private val SecondaryFixedDim = Color(0xFFCFC9BC)
private val OnSecondaryFixed = Color(0xFF1A1A1E)
private val OnSecondaryFixedVariant = Color(0xFF46443F)
private val TertiaryFixed = Color(0xFFDCE4EA)
private val TertiaryFixedDim = Color(0xFFB3C6D4)
private val OnTertiaryFixed = Color(0xFF0F1D27)
private val OnTertiaryFixedVariant = Color(0xFF2F4858)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFFC0432A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFF6DED6),
    onPrimaryContainer = Color(0xFF5A1B0E),
    inversePrimary = Color(0xFFE8806A),
    secondary = Color(0xFF5C5A55),
    onSecondary = Color(0xFFFFFFFF),
    // el chip elegido de la maqueta: tinta con letra de papel
    secondaryContainer = Color(0xFF1A1A1E),
    onSecondaryContainer = Color(0xFFF4F2ED),
    tertiary = Color(0xFF2F4858),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDCE4EA),
    onTertiaryContainer = Color(0xFF1C2C37),
    background = Color(0xFFF4F2ED),
    onBackground = Color(0xFF1A1A1E),
    surface = Color(0xFFF4F2ED),
    onSurface = Color(0xFF1A1A1E),
    // el libro elegido en la rejilla; la teja no va encima (4,06:1)
    surfaceVariant = Color(0xFFE9E4D8),
    onSurfaceVariant = Color(0xFF5C5A55),
    surfaceTint = Color(0xFFC0432A),
    inverseSurface = Color(0xFF1A1A1E),
    inverseOnSurface = Color(0xFFF4F2ED),
    error = Color(0xFFA32320),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DAD6),
    onErrorContainer = Color(0xFF5C0F0B),
    outline = Color(0xFFC9C4B8),
    outlineVariant = Color(0xFFDDD9D0),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFBFAF7),
    surfaceDim = Color(0xFFE9E4D8),
    surfaceContainerLowest = Color(0xFFFBFAF7),
    surfaceContainerLow = Color(0xFFFBFAF7),
    // el panel de la ficha en la tableta
    surfaceContainer = Color(0xFFF8F6F1),
    surfaceContainerHigh = Color(0xFFFBFAF7),
    surfaceContainerHighest = Color(0xFFFBFAF7),
    primaryFixed = PrimaryFixed,
    primaryFixedDim = PrimaryFixedDim,
    onPrimaryFixed = OnPrimaryFixed,
    onPrimaryFixedVariant = OnPrimaryFixedVariant,
    secondaryFixed = SecondaryFixed,
    secondaryFixedDim = SecondaryFixedDim,
    onSecondaryFixed = OnSecondaryFixed,
    onSecondaryFixedVariant = OnSecondaryFixedVariant,
    tertiaryFixed = TertiaryFixed,
    tertiaryFixedDim = TertiaryFixedDim,
    onTertiaryFixed = OnTertiaryFixed,
    onTertiaryFixedVariant = OnTertiaryFixedVariant,
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFE8806A),
    onPrimary = Color(0xFF2A0E07),
    primaryContainer = Color(0xFF6E2617),
    onPrimaryContainer = Color(0xFFFFDBD1),
    inversePrimary = Color(0xFFA8391F),
    secondary = Color(0xFFB5AFA4),
    onSecondary = Color(0xFF161519),
    secondaryContainer = Color(0xFFECE8E0),
    onSecondaryContainer = Color(0xFF161519),
    tertiary = Color(0xFF9DB8CC),
    onTertiary = Color(0xFF0F1D27),
    tertiaryContainer = Color(0xFF2A3A46),
    onTertiaryContainer = Color(0xFFD3E1EB),
    background = Color(0xFF161519),
    onBackground = Color(0xFFECE8E0),
    surface = Color(0xFF161519),
    onSurface = Color(0xFFECE8E0),
    surfaceVariant = Color(0xFF2C2A2F),
    onSurfaceVariant = Color(0xFFB5AFA4),
    surfaceTint = Color(0xFFE8806A),
    inverseSurface = Color(0xFFECE8E0),
    inverseOnSurface = Color(0xFF161519),
    error = Color(0xFFF2938A),
    onError = Color(0xFF3B0906),
    errorContainer = Color(0xFF6B1A15),
    onErrorContainer = Color(0xFFFFDAD5),
    outline = Color(0xFF5A564F),
    outlineVariant = Color(0xFF34322E),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF343238),
    surfaceDim = Color(0xFF161519),
    surfaceContainerLowest = Color(0xFF1E1D21),
    surfaceContainerLow = Color(0xFF1E1D21),
    surfaceContainer = Color(0xFF232227),
    surfaceContainerHigh = Color(0xFF29282D),
    surfaceContainerHighest = Color(0xFF2F2D33),
    primaryFixed = PrimaryFixed,
    primaryFixedDim = PrimaryFixedDim,
    onPrimaryFixed = OnPrimaryFixed,
    onPrimaryFixedVariant = OnPrimaryFixedVariant,
    secondaryFixed = SecondaryFixed,
    secondaryFixedDim = SecondaryFixedDim,
    onSecondaryFixed = OnSecondaryFixed,
    onSecondaryFixedVariant = OnSecondaryFixedVariant,
    tertiaryFixed = TertiaryFixed,
    tertiaryFixedDim = TertiaryFixedDim,
    onTertiaryFixed = OnTertiaryFixed,
    onTertiaryFixedVariant = OnTertiaryFixedVariant,
)

/**
 * «Alto contraste» fuera de los lectores: blanco sobre negro y la teja de `ReaderTheme.HIGH_CONTRAST`
 * (#E06C4A). Sin él, apagar el color dinámico dejaba esta opción de Ajustes idéntica a «Oscuro».
 */
private val HighContrastColorScheme = darkColorScheme(
    primary = Color(0xFFE06C4A),
    onPrimary = Color(0xFF000000),
    primaryContainer = Color(0xFFE06C4A),
    onPrimaryContainer = Color(0xFF000000),
    inversePrimary = Color(0xFFA8391F),
    secondary = Color(0xFFFFFFFF),
    onSecondary = Color(0xFF000000),
    secondaryContainer = Color(0xFFFFFFFF),
    onSecondaryContainer = Color(0xFF000000),
    tertiary = Color(0xFF8CC0E8),
    onTertiary = Color(0xFF000000),
    tertiaryContainer = Color(0xFF8CC0E8),
    onTertiaryContainer = Color(0xFF000000),
    background = Color(0xFF000000),
    onBackground = Color(0xFFFFFFFF),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFF262626),
    onSurfaceVariant = Color(0xFFFFFFFF),
    surfaceTint = Color(0xFFE06C4A),
    inverseSurface = Color(0xFFFFFFFF),
    inverseOnSurface = Color(0xFF000000),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF000000),
    errorContainer = Color(0xFFFF8A80),
    onErrorContainer = Color(0xFF000000),
    outline = Color(0xFFFFFFFF),
    outlineVariant = Color(0xFF8A8A8A),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF262626),
    surfaceDim = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF000000),
    surfaceContainer = Color(0xFF0A0A0A),
    surfaceContainerHigh = Color(0xFF141414),
    surfaceContainerHighest = Color(0xFF1A1A1A),
    primaryFixed = PrimaryFixed,
    primaryFixedDim = PrimaryFixedDim,
    onPrimaryFixed = OnPrimaryFixed,
    onPrimaryFixedVariant = OnPrimaryFixedVariant,
    secondaryFixed = SecondaryFixed,
    secondaryFixedDim = SecondaryFixedDim,
    onSecondaryFixed = OnSecondaryFixed,
    onSecondaryFixedVariant = OnSecondaryFixedVariant,
    tertiaryFixed = TertiaryFixed,
    tertiaryFixedDim = TertiaryFixedDim,
    onTertiaryFixed = OnTertiaryFixed,
    onTertiaryFixedVariant = OnTertiaryFixedVariant,
)

/** Colores de lectura vigentes. Fuera del lector nadie los mira. */
val LocalReaderColors = staticCompositionLocalOf { ReaderTheme.DARK.colors() }

/**
 * El esquema de la app fuera de los lectores (G638): [highContrast] manda sobre [darkTheme]. Es lo que pinta
 * [LectioTheme] sin color dinámico, y lo que `AppColorsTest` mide.
 */
internal fun appColorScheme(
    darkTheme: Boolean,
    highContrast: Boolean = false,
): ColorScheme = when {
    highContrast -> HighContrastColorScheme
    darkTheme -> DarkColorScheme
    else -> LightColorScheme
}

/**
 * Tema de la app **fuera** de los lectores: sigue al del sistema (docs/10 §108c) con la paleta de las maquetas
 * (G638), y su propio esquema cuando Ajustes pide alto contraste ([highContrast], que manda sobre [darkTheme]).
 *
 * **Sin Material You** (docs/10 §113c): con el color dinámico, la tableta y cualquier móvil con Android 12 o más
 * enseñarían los colores del fondo de pantalla y nunca los aprobados. [dynamicColor] se queda, apagado por
 * defecto, solo porque las capturas y las vistas previas lo pasan a `false` por su nombre; nadie lo enciende.
 */
@Composable
fun LectioTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    highContrast: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        !highContrast && dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        else -> appColorScheme(darkTheme, highContrast)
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
