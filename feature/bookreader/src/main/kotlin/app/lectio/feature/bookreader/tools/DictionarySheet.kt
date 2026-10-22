package app.lectio.feature.bookreader.tools

import android.graphics.drawable.Drawable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lectio.feature.bookreader.R
import kotlin.math.roundToInt

/**
 * El diccionario del lector cómodo (G610, maqueta «Subrayar, nota y diccionario»): «Buscar «vellorí» con» y las
 * apps del móvil que aceptan un texto ([ProcessTextApps]), cada una con su icono. Tocar una es [onPick]: quien
 * llama le manda el texto con [ProcessTextApps.launch] y cierra la hoja.
 *
 * **Sin red**: la hoja solo enseña lo que el sistema dice que hay, y lo dice. Sin ninguna app, dice que no hay y qué
 * haría falta, en lugar de una lista vacía. No es una medida y no toca la sesión: el diccionario no abre ninguna
 * (ajuste 2 de `capas-cd-ajustes.md`).
 *
 * [word] es lo seleccionado, entero: es lo que se manda. En el título se enseña recortado si es largo.
 */
@Composable
fun DictionarySheet(
    word: String,
    apps: List<ProcessTextApp>,
    onPick: (ProcessTextApp) -> Unit,
    onWeb: () -> Unit,
    onDismiss: () -> Unit,
    onTouched: () -> Unit = {},
) {
    ToolSheet(onDismiss, onTouched) { DictionarySheetContent(word, apps, onPick, onWeb) }
}

/**
 * Lo seleccionado tal como lo dice el título: los blancos seguidos como un espacio y, si pasa de
 * [MAX_TITLE_CHARS], recortado con «…» sin partir una letra que el sistema escribe con dos `Char`.
 */
internal fun dictionaryTitleWord(word: String): String {
    val text = word.replace(BLANKS, " ").trim()
    if (text.length <= MAX_TITLE_CHARS) return text
    val cut = if (text[MAX_TITLE_CHARS - 1].isHighSurrogate()) MAX_TITLE_CHARS - 1 else MAX_TITLE_CHARS
    return text.substring(0, cut).trimEnd() + ELLIPSIS
}

/** Lo que va dentro de la hoja, sin la hoja: se puede capturar sin abrir una ventana modal. */
@Composable
internal fun DictionarySheetContent(
    word: String,
    apps: List<ProcessTextApp>,
    onPick: (ProcessTextApp) -> Unit,
    onWeb: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.tools_dictionary_title, dictionaryTitleWord(word)),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            stringResource(R.string.tools_dictionary_note),
            style = MaterialTheme.typography.bodySmall,
            color = secondaryText(),
        )
        // la primera, siempre: el significado en Google, que no depende de qué apps haya instaladas
        WebRow(onWeb)
        HorizontalDivider(color = dividerColor())
        if (apps.isEmpty()) {
            Text(
                stringResource(R.string.tools_dictionary_empty),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                stringResource(R.string.tools_dictionary_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = secondaryText(),
            )
        } else {
            LazyColumn(Modifier.fillMaxWidth()) {
                itemsIndexed(apps, key = { _, app -> "${app.packageName}/${app.activityName}" }) { index, app ->
                    AppRow(app, onPick)
                    if (index < apps.lastIndex) HorizontalDivider(color = dividerColor())
                }
            }
        }
    }
}

/** «Buscar el significado en Google»: abre el navegador con `define:` (WebMeaning). */
@Composable
private fun WebRow(onWeb: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = ROW_HEIGHT)
            .clickable(role = Role.Button, onClick = onWeb),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.tools_dictionary_web), style = MaterialTheme.typography.bodyLarge)
    }
}

/** Una app de la lista: su icono y su nombre, a lo ancho y con la altura de un dedo. */
@Composable
private fun AppRow(
    app: ProcessTextApp,
    onPick: (ProcessTextApp) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = ROW_HEIGHT)
            .clickable(role = Role.Button) { onPick(app) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AppIcon(app.icon)
        Text(app.label, style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * El icono que da el sistema, dibujado tal cual en su hueco; sin icono, el hueco vacío, para que los nombres sigan
 * alineados. Es decoración: el nombre ya lo dice.
 */
@Composable
private fun AppIcon(icon: Drawable?) {
    Canvas(Modifier.size(ICON_SIZE)) {
        val drawable = icon ?: return@Canvas
        drawIntoCanvas { canvas ->
            drawable.setBounds(0, 0, size.width.roundToInt(), size.height.roundToInt())
            drawable.draw(canvas.nativeCanvas)
        }
    }
}

private val BLANKS = Regex("\\s+")
private const val ELLIPSIS = "…"

/** Lo que el título enseña de lo seleccionado: una palabra o una frase corta se ven enteras. 🟦 */
private const val MAX_TITLE_CHARS = 40
private val ROW_HEIGHT = 52.dp
private val ICON_SIZE = 32.dp
