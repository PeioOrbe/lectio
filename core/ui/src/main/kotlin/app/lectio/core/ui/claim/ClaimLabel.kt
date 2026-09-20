package app.lectio.core.ui.claim

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.designsystem.theme.claimColors
import app.lectio.core.i18n.R

/*
 * P2 (docs/00 §3): todo texto explicativo de la app dice de qué categoría es —🟩 evidencia,
 * 🟨 propuesta del método, 🟦 hipótesis de esta app— con un indicador visual distinto.
 *
 * Vive en :core:ui porque lo usan la revisión de la importación, la biblioteca y, en cuanto se
 * repase lo que dejó la fase 1, los ajustes y el lector: lo que usan dos pantallas no vive en
 * ninguna de ellas (docs/02 §6).
 */

/**
 * La etiqueta de una categoría: su texto corto sobre el color de la categoría.
 *
 * El color viene de [claimColors] y no del `ColorScheme` —ahí está explicado por qué—, y el tema
 * claro u oscuro se deduce de la luminancia del fondo vigente en lugar de `isSystemInDarkTheme`:
 * así la etiqueta acierta también dentro del lector, cuyo tema es oscuro aunque el sistema esté en
 * claro (docs/10 §108c), y en las capturas, que fijan el tema a mano.
 *
 * Para TalkBack la etiqueta dice la categoría completa, no su texto corto: «Hipótesis de la app» sin
 * más no se entiende si es lo único que se oye (docs/07 §10).
 */
@Composable
fun ClaimLabel(
    kind: ClaimKind,
    modifier: Modifier = Modifier,
) {
    val colors = kind.claimColors(dark = MaterialTheme.colorScheme.surface.luminance() < DARK_BELOW)
    val description = stringResource(claimDescription(kind))
    Surface(
        color = colors.container,
        contentColor = colors.onContainer,
        shape = MaterialTheme.shapes.small,
        // El borde le da un canto propio: con color dinámico el fondo de la pantalla puede quedar
        // muy cerca del de la etiqueta, y sin canto el cuadro se deshace.
        border = BorderStroke(1.dp, colors.onContainer.copy(alpha = BORDER_ALPHA)),
        modifier = modifier.semantics { contentDescription = description },
    ) {
        Text(
            stringResource(claimLabel(kind)),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/**
 * Una afirmación con su etiqueta: el cuadro de la categoría y debajo el texto que explica algo.
 *
 * La etiqueta va con el **texto explicativo** y no pegada a la cifra: lo que se clasifica es la
 * afirmación, y una insignia por número llenaría la pantalla de cuadros de color (P2, docs/00 §3).
 *
 * En columna y no en fila porque el texto es una frase entera: al lado de la etiqueta le quedarían
 * cuatro palabras por línea en un móvil estrecho. Los dos nodos se leen juntos, de manera que
 * TalkBack dice primero la categoría y después la explicación.
 */
@Composable
fun ClaimNote(
    kind: ClaimKind,
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodySmall,
) {
    Column(
        modifier.semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        ClaimLabel(kind)
        Text(text, style = style)
    }
}

/** El texto corto de cada categoría, el que se lee dentro del cuadro. */
@StringRes
internal fun claimLabel(kind: ClaimKind): Int = when (kind) {
    ClaimKind.EVIDENCE -> R.string.claim_evidence
    ClaimKind.CAMPAYO_PROPOSAL -> R.string.claim_campayo
    ClaimKind.APP_HYPOTHESIS -> R.string.claim_app_hypothesis
}

/** La categoría entera, tal como la define docs/00 §3: es lo que oye quien usa TalkBack. */
@StringRes
internal fun claimDescription(kind: ClaimKind): Int = when (kind) {
    ClaimKind.EVIDENCE -> R.string.claim_evidence_description
    ClaimKind.CAMPAYO_PROPOSAL -> R.string.claim_campayo_description
    ClaimKind.APP_HYPOTHESIS -> R.string.claim_app_hypothesis_description
}

/** Por debajo de esta luminancia, el fondo es oscuro y la etiqueta usa sus colores oscuros. */
private const val DARK_BELOW = 0.5f
private const val BORDER_ALPHA = 0.45f
