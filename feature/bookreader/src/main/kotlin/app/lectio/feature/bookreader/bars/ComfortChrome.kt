package app.lectio.feature.bookreader.bars

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.lectio.core.designsystem.theme.LocalReaderColors
import app.lectio.core.designsystem.theme.ReaderColors

// Lo que el lector cómodo pinta **encima** de la página o en lugar de ella (capa D, §5): las barras, los paneles
// «Aa» e índice y la tarjeta de las páginas de fin. Sale del tema de la página (`ReaderTheme`) y no del esquema de
// Material, que en el lector deja los contenedores en sus grises lilas de fábrica: con el sepia de la maqueta, la
// barra tiene que ser un sepia un poco más oscuro y el panel uno más claro, no un lila.
//
// Los contrastes los vigila `ComfortChromeTest` en los cuatro temas: el texto y el texto secundario sobre la
// barra, el panel y la página, con el 4,5:1 de WCAG AA; el acento como texto sobre el panel (los botones
// perfilados), también con 4,5:1; y el acento sobre la barra, que solo pinta iconos y el deslizador, con 3:1.

/** Cuánto se acerca la barra al color del texto, desde el fondo: un poco más oscura en claro, más clara en oscuro. */
private const val BAR_TOWARDS_TEXT = 0.08f

/** Cuánto se acerca el panel al blanco, desde el fondo, en los temas claros: la hoja de la maqueta. */
private const val SHEET_TOWARDS_WHITE = 0.6f

/** Cuánto se aleja el texto secundario del texto, hacia el fondo, en los temas claros. */
private const val MUTED_LIGHT = 0.2f

/** Lo mismo en los temas oscuros, donde el texto tiene más margen. */
private const val MUTED_DARK = 0.25f

/** Los bordes y separadores, y el carril del deslizador: el fondo con un poco de texto. Adorno, sin texto encima. */
private const val OUTLINE_TOWARDS_TEXT = 0.22f

/** Las marcas de capítulo del deslizador: a medio camino entre la barra y el texto. */
private const val TICK_TOWARDS_TEXT = 0.5f

/** Por debajo de esta luminancia relativa, el fondo es oscuro (la misma frontera que `isDarkPage`). */
private const val DARK_LUMINANCE = 0.5f

/**
 * Los colores del cromo del lector cómodo, para un tema de página:
 *
 * - [bar]: el fondo de las dos barras.
 * - [sheet]: el fondo de los paneles («Aa», índice) y de la tarjeta de las páginas de fin. En los temas oscuros es
 *   el de la barra: aclararlo más dejaría el acento por debajo del 4,5:1 en el tema oscuro.
 * - [content]: el texto y los iconos, el mismo de la página.
 * - [muted]: el texto secundario (el capítulo, «aprox. N min», «Página X de Y»).
 * - [accent] y [onAccent]: la píldora «Entrenar desde aquí», el deslizador, lo elegido y los botones; el acento
 *   es el del tema y lo de encima es el fondo de la página, el mismo par que `ReaderColorsTest` exige a 4,5:1.
 * - [outline]: los bordes de los controles segmentados y los separadores.
 * - [track] y [tick]: el carril sin recorrer del deslizador y sus marcas de capítulo.
 */
@Immutable
internal data class ComfortChrome(
    val bar: Color,
    val sheet: Color,
    val content: Color,
    val muted: Color,
    val accent: Color,
    val onAccent: Color,
    val outline: Color,
    val track: Color,
    val tick: Color,
) {
    companion object {
        /** El cromo de la página de colores [colors]: lo que vale para cualquiera de los cuatro temas. */
        fun of(colors: ReaderColors): ComfortChrome {
            val background = colors.background
            val text = colors.onBackground
            val dark = background.luminance() < DARK_LUMINANCE
            val bar = mix(background, text, BAR_TOWARDS_TEXT)
            val sheet = if (dark) bar else mix(background, Color.White, SHEET_TOWARDS_WHITE)
            return ComfortChrome(
                bar = bar,
                sheet = sheet,
                content = text,
                muted = mix(text, background, if (dark) MUTED_DARK else MUTED_LIGHT),
                accent = colors.anchor,
                onAccent = background,
                outline = mix(sheet, text, OUTLINE_TOWARDS_TEXT),
                track = mix(bar, text, OUTLINE_TOWARDS_TEXT),
                tick = mix(bar, text, TICK_TOWARDS_TEXT),
            )
        }
    }
}

/**
 * El cromo del tema que hay alrededor: el de `LectioReaderTheme(comfort.theme)`, que envuelve todo el lector
 * cómodo. Fuera de él, `LocalReaderColors` es el oscuro de fábrica.
 */
@Composable
internal fun comfortChrome(): ComfortChrome {
    val colors = LocalReaderColors.current
    return remember(colors) { ComfortChrome.of(colors) }
}

/**
 * La mezcla de [from] con [to] en una fracción [t], **componente a componente en sRGB**, opaca. No es el `lerp` de
 * Compose, que mezcla en Oklab: los contrastes de `ComfortChromeTest` se calcularon sobre esta mezcla, y una que
 * cambie de espacio de color los movería.
 */
internal fun mix(
    from: Color,
    to: Color,
    t: Float,
): Color = Color(
    red = from.red + (to.red - from.red) * t,
    green = from.green + (to.green - from.green) * t,
    blue = from.blue + (to.blue - from.blue) * t,
)
