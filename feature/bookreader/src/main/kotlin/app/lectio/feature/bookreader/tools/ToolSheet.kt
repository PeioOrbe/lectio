package app.lectio.feature.bookreader.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lectio.core.designsystem.theme.LiterataFontFamily
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.ReaderTheme
import app.lectio.feature.bookreader.page.highlightColor
import app.lectio.feature.bookreader.sheets.notifiesTouch

// Lo que comparten las herramientas del lector cómodo (§5 «Herramientas»): la hoja que las lleva, los dos tonos
// del texto dentro de ella y la cita del libro. Todas viven dentro de `LectioReaderTheme(comfort.theme)`, así que
// los colores de Material son los del tema del lector y sus contrastes, los que vigila `ReaderColorsTest`.

/**
 * La hoja de una herramienta: deslizante desde abajo, abierta del todo y del color de la página. Material pondría
 * los de su esquema de base, que el del lector no fija (un malva sobre el sepia). [onTouched] recibe cada toque
 * dentro de la hoja, que es otra ventana y no los ve la pantalla del lector (G907).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ToolSheet(
    onDismiss: () -> Unit,
    onTouched: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.notifiesTouch(onTouched),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        content = content,
    )
}

/**
 * El tono **sólido** con que se enseña un color de subrayado fuera de la página —una muestra de la barra, la raya
 * de una marca—: el mismo tono que pinta la página en ese tema, sin la transparencia con que va detrás del texto.
 */
internal fun swatchColor(
    color: HighlightColor,
    theme: ReaderTheme,
): Color = highlightColor(color, theme).copy(alpha = 1f)

/**
 * El texto secundario de una hoja: el del tema al 75 %. Sobre el fondo de los cuatro temas queda por encima del
 * 4,5:1 (el peor, el sepia, en 5,0:1); `onSurfaceVariant` no lo garantiza, porque el esquema del lector no la fija.
 */
@Composable
internal fun secondaryText(): Color = MaterialTheme.colorScheme.onSurface.copy(alpha = SECONDARY_ALPHA)

/** El fondo de una cita o una nota: el color del texto al 6 % sobre el de la hoja, un tono del propio tema. */
@Composable
internal fun quietFill(): Color =
    MaterialTheme.colorScheme.onSurface.copy(alpha = QUIET_FILL_ALPHA).compositeOver(MaterialTheme.colorScheme.surface)

/**
 * La raya entre dos filas de una hoja: el color del texto al 12 %. La de Material sale de `outlineVariant`, que el
 * esquema del lector no fija, y sobre el sepia es una raya malva.
 */
@Composable
internal fun dividerColor(): Color = MaterialTheme.colorScheme.onSurface.copy(alpha = DIVIDER_ALPHA)

/** Una cita del libro dentro de una hoja: en Literata, como las páginas de la maqueta, y con [maxLines] a lo sumo. */
@Composable
internal fun BookQuote(
    text: String,
    maxLines: Int,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        fontFamily = LiterataFontFamily,
        fontSize = QUOTE_SIZE,
        lineHeight = QUOTE_LINE_HEIGHT,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .fillMaxWidth()
            .background(quietFill(), RoundedCornerShape(QUOTE_RADIUS))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

private const val SECONDARY_ALPHA = 0.75f
private const val QUIET_FILL_ALPHA = 0.06f
private const val DIVIDER_ALPHA = 0.12f
private val QUOTE_SIZE = 16.sp
private val QUOTE_LINE_HEIGHT = 1.45.em
private val QUOTE_RADIUS = 8.dp
