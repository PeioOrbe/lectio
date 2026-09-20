package app.lectio.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/*
 * Los colores de las etiquetas de P2 (docs/00 §3): cada afirmación de la app dice de qué categoría
 * es, con un indicador visual distinto para cada una.
 */

/**
 * Las tres categorías de P2 (docs/00 §3), que son las mismas con las que docs/01 clasifica cada
 * característica del proyecto:
 *
 * - [EVIDENCE] 🟩 hallazgo replicado en la literatura revisada por pares, con referencia consultable.
 * - [CAMPAYO_PROPOSAL] 🟨 afirmación del método, presentada como tal.
 * - [APP_HYPOTHESIS] 🟦 algo que esta app cree y que el propio usuario va a comprobar con sus datos.
 */
enum class ClaimKind {
    EVIDENCE,
    CAMPAYO_PROPOSAL,
    APP_HYPOTHESIS,
}

/** El par de colores de una etiqueta: su fondo y el texto que va encima. */
@Immutable
data class ClaimColors(
    val container: Color,
    val onContainer: Color,
)

/**
 * Los colores de cada categoría, fijos y no sacados del `ColorScheme`, por dos razones:
 *
 * 1. Fuera del lector el tema puede ser el dinámico de Material You (`LectioTheme`), y entonces
 *    nada garantiza el 4,5:1 de docs/07 §1.1 entre el texto de la etiqueta y su fondo; con colores
 *    fijos, `ClaimColorsTest` lo comprueba de una vez por todas.
 * 2. Las tres categorías tienen que distinguirse **entre sí**, y los roles del esquema no lo
 *    prometen: con color dinámico, dos contenedores del tema pueden acabar casi del mismo tono.
 *
 * Lo que sí cambia es el tema claro o oscuro, [dark]: un fondo pastel sobre una pantalla oscura
 * deslumbra. El verde, el ámbar y el azul siguen a los cuadros 🟩 🟨 🟦 de docs/00 §3, y la
 * categoría no se dice solo con el color: la etiqueta lleva su texto (docs/07 §10).
 */
fun ClaimKind.claimColors(dark: Boolean): ClaimColors = if (dark) {
    when (this) {
        ClaimKind.EVIDENCE -> EVIDENCE_DARK
        ClaimKind.CAMPAYO_PROPOSAL -> CAMPAYO_DARK
        ClaimKind.APP_HYPOTHESIS -> HYPOTHESIS_DARK
    }
} else {
    when (this) {
        ClaimKind.EVIDENCE -> EVIDENCE_LIGHT
        ClaimKind.CAMPAYO_PROPOSAL -> CAMPAYO_LIGHT
        ClaimKind.APP_HYPOTHESIS -> HYPOTHESIS_LIGHT
    }
}

// La paleta, con los contrastes que mide `ClaimColorsTest`: en claro, texto oscuro sobre pastel
// (7,7:1 el verde, 8,5:1 el ámbar, 8,4:1 el azul); en oscuro, texto claro sobre un fondo apagado
// (9,1:1, 9,4:1 y 8,8:1). Ninguno es negro ni blanco puros (docs/07 §1.1).
private val EVIDENCE_LIGHT = ClaimColors(container = Color(0xFFC3E2BE), onContainer = Color(0xFF1B4620))
private val CAMPAYO_LIGHT = ClaimColors(container = Color(0xFFF2DCA4), onContainer = Color(0xFF4A3611))
private val HYPOTHESIS_LIGHT = ClaimColors(container = Color(0xFFC2D8F4), onContainer = Color(0xFF17365C))
private val EVIDENCE_DARK = ClaimColors(container = Color(0xFF26351F), onContainer = Color(0xFFBFE0BC))
private val CAMPAYO_DARK = ClaimColors(container = Color(0xFF3B2F17), onContainer = Color(0xFFEED9A6))
private val HYPOTHESIS_DARK = ClaimColors(container = Color(0xFF20304A), onContainer = Color(0xFFBDD5F2))
