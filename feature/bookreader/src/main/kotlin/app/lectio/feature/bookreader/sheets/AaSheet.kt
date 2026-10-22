package app.lectio.feature.bookreader.sheets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lectio.core.designsystem.theme.colors
import app.lectio.core.model.ComfortLimits
import app.lectio.core.model.ComfortMargins
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.FontFamilyId
import app.lectio.core.model.PageTurnMode
import app.lectio.core.model.ReaderTheme
import app.lectio.feature.bookreader.R
import app.lectio.feature.bookreader.bars.ComfortChrome
import app.lectio.feature.bookreader.bars.TOUCH_TARGET
import app.lectio.feature.bookreader.bars.comfortChrome
import app.lectio.feature.bookreader.page.comfortFontFamily
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * El panel «Aa» del lector cómodo (§5, G586 y G589), como la maqueta aprobada: el tema, la letra, el tamaño, el
 * interlineado, los márgenes y tres interruptores —justificado con guiones, pasar página sin animación y pasar
 * página con el volumen—. Sin estado: cada toque es [onChange] con **un cambio**, que quien lo recibe aplica a los
 * últimos ajustes pedidos, no a [comfort], que puede ir por detrás mientras se corta la página nueva. Elegir un tema,
 * una letra, un interlineado o unos márgenes pone ese; «A−» y «A+» bajan o suben un paso desde el tamaño de entonces, y
 * un interruptor da la vuelta al ajuste de entonces: dos toques seguidos se suman, y uno no deshace al anterior.
 *
 * - **Se aplica en vivo**: quien lo recibe guarda los ajustes y la página se vuelve a pintar debajo, a la vista,
 *   porque la hoja no oscurece la página (sin velo). Al cerrar el panel ([onDismiss]) se aplica la regla de G586:
 *   si algo de lo que se congela cambió, la sesión abierta se cierra y la siguiente pasada abre otra en la misma
 *   palabra, sin avisar. Eso no es de aquí: el panel solo cambia ajustes.
 * - Los temas son los cuatro de [ReaderTheme], cada uno pintado con sus colores. Las letras, las de
 *   [ComfortLimits.FONTS], cada una escrita en sí misma; con Atkinson, el panel dice que su cursiva es sintética
 *   (G590).
 * - El tamaño va de [ComfortLimits.MIN_FONT_SP] a [ComfortLimits.MAX_FONT_SP] en pasos de
 *   [ComfortLimits.FONT_STEP_SP]: «A−» no hace nada en el mínimo y «A+» en el máximo. El interlineado, uno de
 *   [ComfortLimits.LINE_HEIGHTS], escrito con la coma o el punto del idioma; los márgenes, uno de [ComfortMargins].
 * - «Justificado, con guiones» es un solo interruptor para los dos ajustes ([ComfortPreferences.justified] y
 *   [ComfortPreferences.hyphenated]), como en la maqueta: encendido si están los dos, y al tocarlo los pone los dos
 *   igual. «Pasar página sin animación» es el contrario de [ComfortPreferences.pageAnimation], y solo sale pasando
 *   página: con el desplazamiento continuo ([ComfortPreferences.pageTurn]) no hay paso que animar.
 *
 * Cada control ocupa al menos 48 dp. El panel sigue la escala de letra del sistema y rueda si no cabe. En la tableta
 * no pasa de 560 dp de ancho.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AaSheet(
    comfort: ComfortPreferences,
    onChange: (change: (ComfortPreferences) -> ComfortPreferences) -> Unit,
    onDismiss: () -> Unit,
    onTouched: () -> Unit = {},
) {
    val chrome = comfortChrome()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // cada toque dentro reinicia el plazo de la pantalla encendida, como en la página (G907)
        modifier = Modifier.notifiesTouch(onTouched),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = SHEET_MAX_WIDTH,
        containerColor = chrome.sheet,
        contentColor = chrome.content,
        // sin velo: lo que se cambia se ve en la página de debajo mientras el panel está abierto (G586)
        scrimColor = Color.Transparent,
        dragHandle = { BottomSheetDefaults.DragHandle(color = chrome.outline) },
    ) {
        AaSheetContent(comfort, onChange)
    }
}

/**
 * Lo que va dentro de la hoja, sin la hoja: se puede capturar y probar sin abrir una ventana modal, que Robolectric
 * dibuja fuera de la raíz.
 */
@Composable
internal fun AaSheetContent(
    comfort: ComfortPreferences,
    onChange: (change: (ComfortPreferences) -> ComfortPreferences) -> Unit,
    modifier: Modifier = Modifier,
) {
    val chrome = comfortChrome()
    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
    ) {
        Section(stringResource(R.string.bookreader_aa_theme), chrome) {
            ThemeChoices(comfort.theme, chrome) { theme -> onChange { it.copy(theme = theme) } }
        }
        Section(stringResource(R.string.bookreader_aa_font), chrome) {
            Segmented(
                options = ComfortLimits.FONTS,
                selected = comfort.font,
                chrome = chrome,
                onSelect = { font -> onChange { it.copy(font = font) } },
            ) { font, color -> SegmentText(fontName(font), color, comfortFontFamily(font)) }
            if (comfort.font == FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT) {
                Text(
                    stringResource(R.string.bookreader_aa_font_atkinson_italic),
                    color = chrome.muted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Section(stringResource(R.string.bookreader_aa_size), chrome, Modifier.weight(1f)) {
                SizeStepper(comfort, chrome, onChange)
            }
            Section(stringResource(R.string.bookreader_aa_line_height), chrome, Modifier.weight(1f)) {
                LineHeights(comfort, chrome, onChange)
            }
        }
        Section(stringResource(R.string.bookreader_aa_margins), chrome) {
            Segmented(
                options = ComfortMargins.entries,
                selected = comfort.margins,
                chrome = chrome,
                onSelect = { margins -> onChange { it.copy(margins = margins) } },
            ) { margins, color -> SegmentText(marginsName(margins), color) }
        }
        Section(stringResource(R.string.bookreader_aa_page_turn), chrome) {
            Segmented(
                options = PageTurnMode.entries,
                selected = comfort.pageTurn,
                chrome = chrome,
                onSelect = { mode -> onChange { it.copy(pageTurn = mode) } },
            ) { mode, color -> SegmentText(pageTurnName(mode), color) }
        }
        Switches(comfort, chrome, onChange)
    }
}

/** Un apartado del panel: su nombre, pequeño y en negrita, y debajo lo que se elige. */
@Composable
private fun Section(
    label: String,
    chrome: ComfortChrome,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = modifier) {
        Text(label, color = chrome.muted, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        content()
    }
}

/**
 * Los cuatro temas, en el orden de la maqueta, cada uno con su fondo y su texto: se elige viendo el color. El elegido
 * lleva un borde grueso del acento y su nombre en negrita.
 */
@Composable
private fun ThemeChoices(
    selected: ReaderTheme,
    chrome: ComfortChrome,
    onSelect: (ReaderTheme) -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
    ) {
        THEMES.forEach { theme ->
            val chosen = theme == selected
            val colors = theme.colors()
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = THEME_HEIGHT)
                    .clip(THEME_SHAPE)
                    .background(colors.background)
                    .border(
                        if (chosen) BorderStroke(3.dp, chrome.accent) else BorderStroke(1.dp, chrome.outline),
                        THEME_SHAPE,
                    )
                    .selectable(selected = chosen, role = Role.RadioButton, onClick = { onSelect(theme) })
                    .padding(4.dp),
            ) {
                Text(
                    themeName(theme),
                    color = colors.onBackground,
                    fontSize = 13.sp,
                    fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                )
            }
        }
    }
}

/**
 * Un control segmentado como el de la maqueta: una cápsula con un borde fino, partida en [options], con la elegida
 * rellena del color del texto y escrita en el del panel. Cada parte es una opción de un grupo para TalkBack.
 */
@Composable
private fun <T> Segmented(
    options: List<T>,
    selected: T,
    chrome: ComfortChrome,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (T, Color) -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(TOUCH_TARGET)
            .clip(CAPSULE)
            .border(1.dp, chrome.outline, CAPSULE)
            .selectableGroup(),
    ) {
        options.forEachIndexed { index, option ->
            if (index > 0) {
                Box(
                    Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(chrome.outline),
                )
            }
            val chosen = option == selected
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(if (chosen) chrome.content else Color.Transparent)
                    .selectable(selected = chosen, role = Role.RadioButton, onClick = { onSelect(option) }),
            ) {
                label(option, if (chosen) chrome.sheet else chrome.content)
            }
        }
    }
}

/** El texto de una parte de un control segmentado, en un renglón y centrado. */
@Composable
private fun SegmentText(
    text: String,
    color: Color,
    family: FontFamily? = null,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        color = color,
        fontFamily = family,
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
        maxLines = 1,
        modifier = modifier.padding(horizontal = 4.dp),
    )
}

/** «A−», el tamaño y «A+», en una cápsula; cada botón, de 48 dp, se apaga en su tope. */
@Composable
private fun SizeStepper(
    comfort: ComfortPreferences,
    chrome: ComfortChrome,
    onChange: (change: (ComfortPreferences) -> ComfortPreferences) -> Unit,
) {
    val size = comfort.fontSizeSp
    val shown = size.roundToInt()
    val sizeDescription = stringResource(R.string.bookreader_aa_size_value_description, shown)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .height(TOUCH_TARGET)
            .clip(CAPSULE)
            .border(1.dp, chrome.outline, CAPSULE),
    ) {
        StepButton(
            glyph = stringResource(R.string.bookreader_aa_size_smaller_glyph),
            description = stringResource(R.string.bookreader_aa_size_smaller),
            enabled = size > ComfortLimits.MIN_FONT_SP,
            chrome = chrome,
            glyphSize = 15,
        ) { onChange { it.stepFont(-ComfortLimits.FONT_STEP_SP) } }
        Text(
            stringResource(R.string.bookreader_aa_size_value, shown),
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.clearAndSetSemantics { contentDescription = sizeDescription },
        )
        StepButton(
            glyph = stringResource(R.string.bookreader_aa_size_larger_glyph),
            description = stringResource(R.string.bookreader_aa_size_larger),
            enabled = size < ComfortLimits.MAX_FONT_SP,
            chrome = chrome,
            glyphSize = 19,
        ) { onChange { it.stepFont(ComfortLimits.FONT_STEP_SP) } }
    }
}

/** Un botón de 48 dp con un glifo y su descripción para TalkBack; apagado, el glifo va tenue y no hace nada. */
@Composable
private fun StepButton(
    glyph: String,
    description: String,
    enabled: Boolean,
    chrome: ComfortChrome,
    glyphSize: Int,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(TOUCH_TARGET)
            .clip(CAPSULE)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Text(
            glyph,
            color = if (enabled) chrome.content else chrome.content.copy(alpha = DISABLED_ALPHA),
            fontSize = glyphSize.sp,
            modifier = Modifier.clearAndSetSemantics { contentDescription = description },
        )
    }
}

/**
 * El tamaño un paso más arriba (o más abajo, con [step] negativo), acotado a [ComfortLimits]: en un tope, el mismo.
 */
private fun ComfortPreferences.stepFont(step: Float): ComfortPreferences =
    copy(fontSizeSp = (fontSizeSp + step).coerceIn(ComfortLimits.MIN_FONT_SP, ComfortLimits.MAX_FONT_SP))

/** Los interlineados que se ofrecen, escritos con el separador decimal del idioma («1,6» o «1.6»). */
@Composable
private fun LineHeights(
    comfort: ComfortPreferences,
    chrome: ComfortChrome,
    onChange: (change: (ComfortPreferences) -> ComfortPreferences) -> Unit,
) {
    val format = decimalFormat()
    val selected = ComfortLimits.LINE_HEIGHTS.minBy { abs(it - comfort.lineHeightEm) }
    Segmented(
        options = ComfortLimits.LINE_HEIGHTS,
        selected = selected,
        chrome = chrome,
        onSelect = { em -> onChange { it.copy(lineHeightEm = em) } },
    ) { em, color ->
        val text = format.format(em.toDouble())
        val description = stringResource(R.string.bookreader_aa_line_height_value, text)
        SegmentText(text, color, modifier = Modifier.clearAndSetSemantics { contentDescription = description })
    }
}

/**
 * Los tres interruptores, separados por una raya fina, como en la maqueta. Cada toque da la vuelta al ajuste tal como
 * está en los últimos pedidos, no como lo pinta el interruptor: dos toques seguidos lo dejan como estaba.
 */
@Composable
private fun Switches(
    comfort: ComfortPreferences,
    chrome: ComfortChrome,
    onChange: (change: (ComfortPreferences) -> ComfortPreferences) -> Unit,
) {
    Column {
        SwitchRow(
            label = stringResource(R.string.bookreader_aa_justified),
            checked = comfort.justified && comfort.hyphenated,
            chrome = chrome,
        ) { _ -> onChange(::toggledJustified) }
        // desplazando no se pasa ninguna página: la animación no haría nada, y no se ofrece
        if (comfort.pageTurn == PageTurnMode.PAGES) {
            HorizontalDivider(color = chrome.outline)
            SwitchRow(
                label = stringResource(R.string.bookreader_aa_no_animation),
                checked = !comfort.pageAnimation,
                chrome = chrome,
            ) { _ -> onChange { it.copy(pageAnimation = !it.pageAnimation) } }
        }
        HorizontalDivider(color = chrome.outline)
        SwitchRow(
            label = stringResource(R.string.bookreader_aa_volume_keys),
            checked = comfort.volumeKeys,
            chrome = chrome,
            hint = stringResource(R.string.bookreader_aa_volume_keys_hint),
        ) { _ -> onChange { it.copy(volumeKeys = !it.volumeKeys) } }
    }
}

/**
 * «Justificado, con guiones» al revés de como está en [comfort]: un solo interruptor para los dos ajustes, encendido
 * si están los dos; al tocarlo los pone los dos igual.
 */
private fun toggledJustified(comfort: ComfortPreferences): ComfortPreferences {
    val on = !(comfort.justified && comfort.hyphenated)
    return comfort.copy(justified = on, hyphenated = on)
}

/** Un interruptor con su texto: la fila entera se toca, y TalkBack la lee como un interruptor. */
@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    chrome: ComfortChrome,
    hint: String? = null,
    onChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 4.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (hint != null) Text(hint, color = chrome.muted, style = MaterialTheme.typography.bodySmall)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = chrome.onAccent,
                checkedTrackColor = chrome.accent,
                checkedBorderColor = chrome.accent,
                uncheckedThumbColor = chrome.muted,
                uncheckedTrackColor = chrome.sheet,
                uncheckedBorderColor = chrome.muted,
            ),
        )
    }
}

/** El nombre de un tema en el panel. */
@Composable
private fun themeName(theme: ReaderTheme): String = stringResource(
    when (theme) {
        ReaderTheme.LIGHT -> R.string.bookreader_aa_theme_light
        ReaderTheme.SEPIA -> R.string.bookreader_aa_theme_sepia
        ReaderTheme.DARK -> R.string.bookreader_aa_theme_dark
        ReaderTheme.HIGH_CONTRAST -> R.string.bookreader_aa_theme_high_contrast
    },
)

/** El nombre de una letra en el panel; una que el lector cómodo no ofrece no llega aquí (`coherent()`). */
@Composable
private fun fontName(font: String): String = stringResource(
    when (font) {
        FontFamilyId.LITERATA -> R.string.bookreader_aa_font_literata
        FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT -> R.string.bookreader_aa_font_atkinson
        else -> R.string.bookreader_aa_font_system
    },
)

/** El nombre de unos márgenes en el panel. */
@Composable
private fun pageTurnName(mode: PageTurnMode): String = stringResource(
    when (mode) {
        PageTurnMode.PAGES -> R.string.bookreader_aa_page_turn_pages
        PageTurnMode.SCROLL -> R.string.bookreader_aa_page_turn_scroll
    },
)

@Composable
private fun marginsName(margins: ComfortMargins): String = stringResource(
    when (margins) {
        ComfortMargins.NARROW -> R.string.bookreader_aa_margins_narrow
        ComfortMargins.MEDIUM -> R.string.bookreader_aa_margins_medium
        ComfortMargins.WIDE -> R.string.bookreader_aa_margins_wide
    },
)

/** Un número con un decimal, con el separador del idioma de la interfaz. */
@Composable
private fun decimalFormat(): NumberFormat {
    val locale = LocalConfiguration.current.locales[0]
    return NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 1
        maximumFractionDigits = 1
    }
}

/** Los temas en el orden de la maqueta: de más claro a más oscuro, con el alto contraste al final. */
private val THEMES = listOf(ReaderTheme.LIGHT, ReaderTheme.SEPIA, ReaderTheme.DARK, ReaderTheme.HIGH_CONTRAST)

/** El alto de cada muestra de tema, como en la maqueta: algo más que un objetivo táctil. */
private val THEME_HEIGHT = 52.dp

/** La forma de una muestra de tema. */
private val THEME_SHAPE = RoundedCornerShape(12.dp)

/** La cápsula de los controles segmentados y del tamaño. */
private val CAPSULE = RoundedCornerShape(24.dp)

/** La opacidad del glifo de un botón apagado (la de Material para lo desactivado). */
private const val DISABLED_ALPHA = 0.38f
