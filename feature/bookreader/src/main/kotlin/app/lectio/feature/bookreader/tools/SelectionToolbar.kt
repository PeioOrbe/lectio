package app.lectio.feature.bookreader.tools

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.HighlightRecord
import app.lectio.core.model.ReaderTheme
import app.lectio.core.ui.marks.RemoveNotedHighlightDialog
import app.lectio.feature.bookreader.R
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * La barra de la selección del lector cómodo (§5 «Herramientas», maqueta «Subrayar, nota y diccionario»): flota
 * junto a lo seleccionado, con los cuatro colores del subrayado arriba —y «Quitar» si lo seleccionado ya es un
 * subrayado— y debajo las cuatro acciones: Nota, Diccionario, Copiar y Buscar.
 *
 * - [anchor] es el rectángulo de la selección (`PageHitTester.boundsOf`), en las coordenadas del contenedor en que
 *   se compone la barra, que tienen que ser las del lienzo de la página. La barra ocupa ese contenedor entero
 *   —necesita su tamaño para colocarse— y solo recibe toques donde se pinta: fuera de ella, la página sigue
 *   recibiendo los suyos, también los de las asas de la selección. **Lo que cae en la tarjeta se queda en ella**,
 *   también fuera de sus botones ([keepGestures]): la página que la contiene escucha los mismos toques, y sin eso
 *   tocar el hueco de la fila de colores quitaba la selección y mantenerlo pulsado seleccionaba la palabra de debajo.
 * - [existing] es el subrayado seleccionado, si lo es: su color sale marcado y aparece «Quitar». **Quitarlo con
 *   nota pide confirmación** (la misma que la lista de marcas); sin nota, [onDelete] va directo.
 * - [theme] es el tema del lector: las muestras son el tono con que ese tema pinta cada subrayado.
 *
 * Se pone encima de la selección si cabe; si no, debajo, con hueco para las asas; si no cabe en ninguno de los dos
 * lados —una selección de casi toda la página—, abajo del todo ([ToolbarPlacement]). Nunca sale de la pantalla.
 *
 * Los colores son los del tema al revés —el fondo es el color del texto—, que es como la maqueta separa la barra
 * de la página; el contraste de los dos es el que `ReaderColorsTest` exige al texto sobre el fondo. Cada control
 * mide 48 dp (docs/07 §10). Sin estado propio salvo la confirmación.
 */
@Composable
fun SelectionToolbar(
    anchor: Rect,
    existing: HighlightRecord?,
    theme: ReaderTheme,
    onColor: (HighlightColor) -> Unit,
    onDelete: () -> Unit,
    onNote: () -> Unit,
    onDictionary: () -> Unit,
    onCopy: () -> Unit,
    onSearch: () -> Unit,
    onWebMeaning: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    val actions = ToolbarActions(
        onColor = onColor,
        onDelete = {
            if (existing?.note.isNullOrBlank()) {
                onDelete()
            } else {
                confirming = true
            }
        },
        onNote = onNote,
        onDictionary = onDictionary,
        onCopy = onCopy,
        onSearch = onSearch,
        onWebMeaning = onWebMeaning,
    )
    Layout(
        content = { ToolbarCard(existing, theme, actions) },
        modifier = modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val spacing = ToolbarSpacing(
            margin = TOOLBAR_MARGIN.roundToPx(),
            gapAbove = GAP_ABOVE.roundToPx(),
            gapBelow = GAP_BELOW.roundToPx(),
        )
        val container = IntSize(constraints.maxWidth, constraints.maxHeight)
        val width = ToolbarPlacement.widthIn(container.width, spacing.margin, MAX_WIDTH.roundToPx())
        val card = measurables.single().measure(Constraints.fixedWidth(width))
        val at = ToolbarPlacement.place(anchor, IntSize(card.width, card.height), container, spacing)
        layout(container.width, container.height) { card.place(at) }
    }
    if (confirming) {
        RemoveNotedHighlightDialog(
            onConfirm = {
                confirming = false
                onDelete()
            },
            onDismiss = { confirming = false },
        )
    }
}

/** Los huecos de la barra, en píxeles: con los bordes del contenedor y con la selección, por encima y por debajo. */
internal data class ToolbarSpacing(
    val margin: Int,
    val gapAbove: Int,
    val gapBelow: Int,
)

/**
 * Dónde va la barra, en píxeles y sin Android: pura, para probarla con cualquier selección. El contenedor es la
 * página entera; [ToolbarSpacing.margin] es lo que la barra deja con sus bordes.
 */
internal object ToolbarPlacement {
    /** El ancho de la barra: el del contenedor menos sus dos márgenes, sin pasar de [maxWidth] (la tableta). */
    fun widthIn(
        containerWidth: Int,
        margin: Int,
        maxWidth: Int,
    ): Int = minOf(containerWidth - 2 * margin, maxWidth).coerceAtLeast(0)

    /**
     * La esquina de la barra de tamaño [toolbar] para la selección [anchor] en un contenedor [container]: centrada
     * sobre la selección y dentro de los márgenes a lo ancho; a lo alto, encima de la selección con
     * [ToolbarSpacing.gapAbove] si cabe, si no debajo con [ToolbarSpacing.gapBelow], y si no cabe en ninguno de los
     * dos, pegada al margen de abajo. Una barra más alta que el contenedor se pega al margen de arriba.
     */
    fun place(
        anchor: Rect,
        toolbar: IntSize,
        container: IntSize,
        spacing: ToolbarSpacing,
    ): IntOffset {
        val margin = spacing.margin
        val maxX = (container.width - margin - toolbar.width).coerceAtLeast(margin)
        val x = (anchor.center.x - toolbar.width / 2f).roundToInt().coerceIn(margin, maxX)
        val above = floor(anchor.top).toInt() - spacing.gapAbove - toolbar.height
        val below = ceil(anchor.bottom).toInt() + spacing.gapBelow
        val lowest = container.height - margin - toolbar.height
        val y = when {
            above >= margin -> above
            below <= lowest -> below
            else -> lowest
        }
        // una selección dentro del margen de abajo dejaría la barra de encima pasada de él: se sube, y subir no la
        // pone nunca sobre una selección que tiene debajo
        return IntOffset(x, y.coerceAtMost(lowest).coerceAtLeast(margin))
    }
}

/** Lo que hace cada control de la barra, junto, para no pasar seis funciones por cada nivel. */
@Suppress("LongParameterList")
private class ToolbarActions(
    val onColor: (HighlightColor) -> Unit,
    val onDelete: () -> Unit,
    val onNote: () -> Unit,
    val onDictionary: () -> Unit,
    val onCopy: () -> Unit,
    val onSearch: () -> Unit,
    val onWebMeaning: () -> Unit,
)

@Composable
private fun ToolbarCard(
    existing: HighlightRecord?,
    theme: ReaderTheme,
    actions: ToolbarActions,
) {
    val page = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(CARD_RADIUS),
        color = page.onBackground,
        contentColor = page.background,
        shadowElevation = CARD_ELEVATION,
        modifier = Modifier
            .testTag(SELECTION_TOOLBAR_TAG)
            .keepGestures(),
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                HighlightColor.entries.forEach { color ->
                    Swatch(color, theme, current = existing?.color == color, onClick = { actions.onColor(color) })
                }
                Spacer(Modifier.weight(1f))
                if (existing != null) RemoveAction(actions.onDelete)
            }
            HorizontalDivider(color = LocalContentColor.current.copy(alpha = DIVIDER_ALPHA))
            Row(Modifier.fillMaxWidth()) {
                ToolAction(R.string.tools_note, actions.onNote)
                ToolAction(R.string.tools_dictionary, actions.onDictionary, bold = true)
                ToolAction(R.string.tools_copy, actions.onCopy)
                ToolAction(R.string.tools_search, actions.onSearch)
                ToolAction(R.string.tools_web, actions.onWebMeaning, description = R.string.tools_web_description)
            }
        }
    }
}

/** La etiqueta que buscan los tests para tocar la tarjeta de la barra. */
internal const val SELECTION_TOOLBAR_TAG = "bookreader.selectionToolbar"

/**
 * Que un gesto que empieza en la tarjeta sea suyo hasta levantar el dedo: consume la pulsación, cada movimiento y la
 * suelta. La barra es **hija** de la superficie de la página, que lleva el toque y la pulsación larga en sus propios
 * modificadores, y un ancestro recibe todo lo que nadie consume: no basta con no dejar pasar los toques a lo de
 * debajo, como las barras de arriba y abajo, que son hermanas de la página. Va en la pasada principal, que llega
 * antes a los botones de dentro: lo que ellos toman, lo siguen tomando.
 */
private fun Modifier.keepGestures(): Modifier = pointerInput(Unit) {
    // Solo la pulsación: el toque y la pulsación larga de la página esperan una sin consumir, así que no la ven.
    // Los movimientos se dejan: un botón cancela su toque si le llega un movimiento consumido, y un dedo de
    // verdad casi siempre se mueve un píxel; consumirlos dejaba los colores, el diccionario y «Buscar» sin
    // responder la mitad de las veces (lo vio el usuario en su tableta el 21-10-2026).
    awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume() }
}

/** Una muestra de color: un círculo con el tono del subrayado, con anillo si es el del subrayado seleccionado. */
@Composable
private fun Swatch(
    color: HighlightColor,
    theme: ReaderTheme,
    current: Boolean,
    onClick: () -> Unit,
) {
    val description = stringResource(highlightActionOf(color))
    val currentLabel = stringResource(R.string.tools_highlight_current)
    val ring = if (current) Modifier.border(RING_WIDTH, LocalContentColor.current, CircleShape) else Modifier
    Box(
        Modifier
            .size(TOUCH_TARGET)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = description
                if (current) stateDescription = currentLabel
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(SWATCH_SIZE)
                .clip(CircleShape)
                .background(swatchColor(color, theme))
                .then(ring),
        )
    }
}

/** «Quitar», el texto que dice lo que hace; a TalkBack, «Quitar el subrayado». */
@Composable
private fun RemoveAction(onClick: () -> Unit) {
    val description = stringResource(R.string.tools_highlight_remove_description)
    Box(
        Modifier
            .heightIn(min = TOUCH_TARGET)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(R.string.tools_highlight_remove), style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * Una de las cinco acciones de abajo, a partes iguales del ancho. Diccionario va en negrita, como la maqueta;
 * [description], si la hay, es lo que lee TalkBack en vez de la etiqueta corta.
 */
@Composable
private fun RowScope.ToolAction(
    @StringRes label: Int,
    onClick: () -> Unit,
    bold: Boolean = false,
    @StringRes description: Int? = null,
) {
    val spoken = description?.let { stringResource(it) }
    val described = if (spoken == null) {
        Modifier
    } else {
        Modifier.semantics(mergeDescendants = true) { contentDescription = spoken }
    }
    Box(
        Modifier
            .weight(1f)
            .heightIn(min = TOUCH_TARGET)
            .clickable(role = Role.Button, onClick = onClick)
            .then(described),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(label),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (bold) FontWeight.Bold else null,
            maxLines = 1,
        )
    }
}

@StringRes
private fun highlightActionOf(color: HighlightColor): Int = when (color) {
    HighlightColor.YELLOW -> R.string.tools_highlight_yellow
    HighlightColor.GREEN -> R.string.tools_highlight_green
    HighlightColor.BLUE -> R.string.tools_highlight_blue
    HighlightColor.PINK -> R.string.tools_highlight_pink
}

/** Lo que la barra deja con los bordes de la página: los 12 dp de la maqueta. */
private val TOOLBAR_MARGIN = 12.dp

/** El hueco entre la barra y la selección cuando va encima. */
private val GAP_ABOVE = 12.dp

/** El hueco cuando va debajo: más, porque ahí cuelgan las asas de la selección. 🟦 */
private val GAP_BELOW = 32.dp

/** El ancho máximo de la barra: en la tableta no cruza la página entera. 🟦 */
private val MAX_WIDTH = 480.dp

/** El tamaño mínimo de un control (docs/07 §10). */
private val TOUCH_TARGET = 48.dp
private val SWATCH_SIZE = 30.dp
private val RING_WIDTH = 3.dp
private val CARD_RADIUS = 14.dp
private val CARD_ELEVATION = 6.dp
private const val DIVIDER_ALPHA = 0.2f
