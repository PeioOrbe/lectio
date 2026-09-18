package app.lectio.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp

// Tipografía de docs/07 §1.2.

/**
 * Familia por defecto de toda la app.
 *
 * La decidida es Atkinson Hyperlegible (docs/10 §109a), diseñada para legibilidad y con buen
 * soporte de diacríticos españoles. Mientras su fichero no esté en `res/font`, aquí va la
 * del sistema: se cambia en esta línea y en ningún sitio más.
 */
val LectioFontFamily: FontFamily = FontFamily.Default

/**
 * Monoespaciada, prevista como condición experimental (docs/10 §110b): hace trivial el
 * anclaje del ORP a costa de legibilidad, y permite preguntar si el anclaje mejora cuando la
 * métrica del texto es exacta. Igual que la anterior, hoy es la del sistema.
 */
val LectioMonospaceFamily: FontFamily = FontFamily.Monospace

// Sin relleno de fuente: con él, la línea base salta entre «casa» y «ñandú» según los
// ascendentes de cada palabra, y el ancla del ORP se movería con ella (docs/04 §3.2).
private val NoFontPadding = PlatformTextStyle(includeFontPadding = false)

/**
 * Estilo de la palabra en RSVP: 34 sp por defecto (docs/07 §1.2). El tamaño es una variable
 * de la medida y se congela en `SessionConfigSnapshot`: leer a 34 sp y a 48 sp no es lo
 * mismo, y las sesiones no serían comparables.
 */
val RsvpTextStyle = TextStyle(
    fontFamily = LectioFontFamily,
    fontSize = 34.sp,
    lineHeight = 44.sp,
    platformStyle = NoFontPadding,
)

/** Estilo de la lectura convencional: 19 sp, con altura de línea cómoda para párrafos. */
val ConventionalReadingTextStyle = TextStyle(
    fontFamily = LectioFontFamily,
    fontSize = 19.sp,
    lineHeight = 30.sp,
    platformStyle = NoFontPadding,
)

private fun TextStyle.withLectioDefaults(): TextStyle =
    copy(fontFamily = LectioFontFamily, platformStyle = NoFontPadding)

/** Tipografía de Material 3 con la familia y el relleno de fuente del proyecto. */
val LectioTypography: Typography = with(Typography()) {
    Typography(
        displayLarge = displayLarge.withLectioDefaults(),
        displayMedium = displayMedium.withLectioDefaults(),
        displaySmall = displaySmall.withLectioDefaults(),
        headlineLarge = headlineLarge.withLectioDefaults(),
        headlineMedium = headlineMedium.withLectioDefaults(),
        headlineSmall = headlineSmall.withLectioDefaults(),
        titleLarge = titleLarge.withLectioDefaults(),
        titleMedium = titleMedium.withLectioDefaults(),
        titleSmall = titleSmall.withLectioDefaults(),
        bodyLarge = bodyLarge.withLectioDefaults(),
        bodyMedium = bodyMedium.withLectioDefaults(),
        bodySmall = bodySmall.withLectioDefaults(),
        labelLarge = labelLarge.withLectioDefaults(),
        labelMedium = labelMedium.withLectioDefaults(),
        labelSmall = labelSmall.withLectioDefaults(),
    )
}
