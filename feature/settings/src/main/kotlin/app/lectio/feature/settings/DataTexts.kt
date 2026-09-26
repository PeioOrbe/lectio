package app.lectio.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalContext
import app.lectio.domain.ExportFormat
import java.text.NumberFormat
import java.util.Locale

/*
 * Las cifras y los nombres de la sección «Datos» (docs/07 §9 sección 7), en el idioma de la interfaz.
 *
 * Están en su propio fichero y no en `SettingsScreen.kt` porque no dibujan nada: convierten un recuento o
 * un formato en el texto con el que se nombra. Son `internal` y no privadas por eso mismo: un privado de
 * nivel superior solo se ve en su fichero.
 */

/**
 * `sessions 12 · steps 34`: el nombre de la tabla **tal cual** y su recuento en el idioma de la interfaz.
 *
 * Los nombres no se traducen a propósito: son los mismos identificadores que llevan las tablas del volcado
 * y los ficheros del paquete (docs/03 §5), así que traducirlos separaría lo que el lector ve en pantalla de
 * lo que encontraría al abrir el fichero. Los recuentos sí llevan el separador de miles del idioma, que en
 * español y en inglés no es el mismo (docs/07 §10).
 *
 * En orden alfabético de tabla y no en el del mapa: así dos restauraciones se pueden comparar de un vistazo.
 */
internal fun tableCounts(
    counts: Map<String, Int>,
    locale: Locale,
): String = counts.entries
    .sortedBy { it.key }
    .joinToString(" · ") { (table, rows) -> "$table ${formatCount(rows, locale)}" }

/** «2.816» en español y «2,816» en inglés (docs/07 §10): un número sin separador se lee mal a partir de mil. */
internal fun formatCount(
    value: Int,
    locale: Locale,
): String = NumberFormat.getIntegerInstance(locale).format(value)

/**
 * El idioma **de la interfaz** y no el de la JVM: en el móvil coinciden, pero el de la JVM no lo elige el
 * lector. Es el mismo criterio que la fecha de la biblioteca.
 */
@Composable
@ReadOnlyComposable
internal fun uiLocale(): Locale = LocalContext.current.resources.configuration.locales[0]

/**
 * Cómo se nombra cada formato dentro de una frase: «Escrito el volcado completo».
 *
 * Tres nombres distintos porque son tres ficheros distintos (docs/03 §5): confundir la copia de seguridad
 * con el fichero de análisis es exactamente lo que un «exportado» sin nombre provocaría.
 */
internal fun formatName(format: ExportFormat): Int = when (format) {
    ExportFormat.SESSIONS_CSV -> R.string.settings_data_format_sessions
    ExportFormat.FULL_JSON -> R.string.settings_data_format_full
    ExportFormat.RESEARCH_BUNDLE -> R.string.settings_data_format_bundle
}
