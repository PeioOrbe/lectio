package app.lectio.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// Paleta de docs/07 §1.1. Ni negro puro ni blanco puro fuera del tema de alto contraste: el
// contraste máximo produce halación y acelera la fatiga, que es justo la variable que este
// proyecto quiere controlar.

/** Los cuatro temas de lectura disponibles (docs/10 §112d). */
enum class ReaderTheme {
    DARK,
    LIGHT,
    SEPIA,
    HIGH_CONTRAST,
}

/**
 * Colores de la pantalla de lectura. Son pocos a propósito: durante un bloque, la pantalla
 * es texto sobre fondo y nada más.
 *
 * [anchor] se usa **solo** para el marcador del ORP y [guide] para las guías de fijación.
 * Cada tema tiene su ancla, ajustada a su fondo para superar el 4,5:1: un color único no
 * pasa de unos 3,8:1 en el peor de los cuatro fondos. Los cuatro colores se congelan en
 * `SessionConfigSnapshot` (docs/07 §1.1, docs/03 §2.3); ReaderColorsTest vigila los umbrales.
 */
@Immutable
data class ReaderColors(
    val background: Color,
    val onBackground: Color,
    val anchor: Color,
    val guide: Color,
)

private val DarkReaderColors = ReaderColors(
    background = Color(0xFF101014),
    onBackground = Color(0xFFE8E6E1),
    anchor = Color(0xFFE06C4A),
    guide = Color(0xFF2A2A32),
)

private val LightReaderColors = ReaderColors(
    background = Color(0xFFF4F2ED),
    onBackground = Color(0xFF1A1A1E),
    anchor = Color(0xFFC0432A),
    guide = Color(0xFFDDD9D0),
)

private val SepiaReaderColors = ReaderColors(
    background = Color(0xFFEDE4D3),
    onBackground = Color(0xFF3A3226),
    anchor = Color(0xFFA8452C),
    guide = Color(0xFFD6C9B0),
)

/**
 * Alto contraste, disponible como cuarto tema para quien lo necesite (docs/07 §1.1). Es el
 * único que llega al blanco y negro puros, y por eso mismo no es el predeterminado.
 */
private val HighContrastReaderColors = ReaderColors(
    background = Color(0xFF000000),
    onBackground = Color(0xFFFFFFFF),
    anchor = Color(0xFFE06C4A),
    guide = Color(0xFF3A3A3A),
)

fun ReaderTheme.colors(): ReaderColors = when (this) {
    ReaderTheme.DARK -> DarkReaderColors
    ReaderTheme.LIGHT -> LightReaderColors
    ReaderTheme.SEPIA -> SepiaReaderColors
    ReaderTheme.HIGH_CONTRAST -> HighContrastReaderColors
}
