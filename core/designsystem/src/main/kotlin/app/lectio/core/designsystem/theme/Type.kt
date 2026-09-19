package app.lectio.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.lectio.core.designsystem.R

// Tipografía de docs/07 §1.2.

/** Una fuente variable en los pesos que usa la app: el mismo fichero con otro valor del eje `wght`. */
private fun variableFamily(
    resId: Int,
    vararg weights: FontWeight,
): FontFamily = FontFamily(
    weights.map { w ->
        Font(resId, weight = w, variationSettings = FontVariation.Settings(FontVariation.weight(w.weight)))
    },
)

/**
 * Familia por defecto de toda la app: Atkinson Hyperlegible Next (docs/10 §109a), diseñada para
 * legibilidad y con buen soporte de diacríticos españoles. Fuente variable (OFL 1.1, ver
 * `THIRD_PARTY.md`), en los pesos que usan la palabra del lector y Material 3.
 */
val LectioFontFamily: FontFamily = variableFamily(
    R.font.atkinson_hyperlegible_next,
    FontWeight.Normal,
    FontWeight.Medium,
    FontWeight.SemiBold,
    FontWeight.Bold,
)

/**
 * Atkinson Hyperlegible Mono, la condición experimental de docs/10 §110b: con métrica exacta, el
 * anclaje del ORP es trivial, y permite preguntar si el anclaje mejora cuando lo es.
 */
val LectioMonospaceFamily: FontFamily = variableFamily(
    R.font.atkinson_hyperlegible_mono,
    FontWeight.Normal,
    FontWeight.Medium,
)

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
