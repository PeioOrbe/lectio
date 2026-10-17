package app.lectio.feature.bookreader.bars

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lectio.core.ui.icons.LineIcons
import app.lectio.feature.bookreader.R

/**
 * La barra de arriba del lector cómodo (§5), que sale al tocar el centro de la página y se va con cualquier otro
 * toque. Sin estado: pinta lo que recibe y devuelve cada toque por su callback.
 *
 * - En el móvil, dos filas: atrás, el título del libro con su capítulo debajo y el marcador de la página; y debajo
 *   el índice, «Marcadores y subrayados», buscar, «Aa» y la píldora «Entrenar desde aquí».
 * - En la tableta ([tablet]), una sola fila con todo: atrás, el título, los cuatro iconos, el marcador y la píldora,
 *   como la maqueta de la tableta.
 *
 * El marcador va relleno, en el color del acento, si la página tiene uno ([bookmarked]); su descripción para TalkBack
 * dice lo que hará el toque («Poner…» o «Quitar el marcador de esta página»). Sale solo con [canBookmark], que es
 * falso en las páginas de fin: allí no hay página que marcar, y un botón que dice «Poner un marcador» sin ponerlo
 * mentiría. La píldora sale solo con [canTrain], también falso en las páginas de fin: desde «Fin» no hay primera
 * palabra de página que presentar.
 *
 * [onBack] **sale del lector**, como el «Volver a la ficha» de la maqueta: no recorre el orden de «Atrás» (§5:
 * selección, panel, barras y salir), porque con la barra a la vista ese orden solo escondería la barra.
 *
 * Cada botón ocupa al menos 48 dp, que es el objetivo táctil de §5. La barra sigue la escala de letra del sistema
 * (`ReaderDensity` envuelve solo la página): con la letra grande, el título se corta con puntos suspensivos y la
 * píldora pasa a dos renglones antes de empujar a los iconos. Lleva su propio relleno por el recorte de la cámara y
 * las barras del sistema, si se ven, así que quien la coloque no tiene que ponérselo.
 */
@Composable
fun TopBar(
    title: String,
    chapter: String,
    bookmarked: Boolean,
    tablet: Boolean,
    canTrain: Boolean,
    canBookmark: Boolean,
    onBack: () -> Unit,
    onBookmark: () -> Unit,
    onToc: () -> Unit,
    onMarks: () -> Unit,
    onSearch: () -> Unit,
    onAa: () -> Unit,
    onTrain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val chrome = comfortChrome()
    val tools = BarTools(onToc, onMarks, onSearch, onAa)
    Column(
        modifier
            .fillMaxWidth()
            .background(chrome.bar)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        if (tablet) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BarIcon(LineIcons.back, stringResource(R.string.bookreader_bar_back), chrome, onBack)
                TitleBlock(title, chapter, chrome, Modifier.weight(1f))
                ToolIcons(tools, chrome)
                if (canBookmark) BookmarkIcon(bookmarked, chrome, onBookmark)
                if (canTrain) {
                    Spacer(Modifier.width(6.dp))
                    TrainPill(chrome, onTrain)
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BarIcon(LineIcons.back, stringResource(R.string.bookreader_bar_back), chrome, onBack)
                TitleBlock(title, chapter, chrome, Modifier.weight(1f))
                if (canBookmark) BookmarkIcon(bookmarked, chrome, onBookmark)
            }
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) { ToolIcons(tools, chrome) }
                // con peso y sin llenar: ocupa lo suyo, y si no cabe pasa a dos renglones en vez de echar a los iconos
                if (canTrain) TrainPill(chrome, onTrain, Modifier.weight(1f, fill = false))
            }
        }
    }
}

/** Los cuatro botones que abren algo encima de la página: el índice, las marcas, la búsqueda y el panel «Aa». */
private class BarTools(
    val onToc: () -> Unit,
    val onMarks: () -> Unit,
    val onSearch: () -> Unit,
    val onAa: () -> Unit,
)

/** El título del libro, en negrita, y debajo el capítulo, si lo tiene; los dos en un renglón, cortados si no caben. */
@Composable
private fun TitleBlock(
    title: String,
    chapter: String,
    chrome: ComfortChrome,
    modifier: Modifier = Modifier,
) {
    Column(modifier.padding(horizontal = 4.dp)) {
        Text(
            title,
            color = chrome.content,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (chapter.isNotBlank()) {
            Text(
                chapter,
                color = chrome.muted,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** El índice, las marcas, la búsqueda y «Aa», en ese orden, como en la maqueta. */
@Composable
private fun ToolIcons(
    tools: BarTools,
    chrome: ComfortChrome,
) {
    BarIcon(LineIcons.toc, stringResource(R.string.bookreader_bar_toc), chrome, tools.onToc)
    BarIcon(LineIcons.marks, stringResource(R.string.bookreader_bar_marks), chrome, tools.onMarks)
    BarIcon(LineIcons.search, stringResource(R.string.bookreader_bar_search), chrome, tools.onSearch)
    AaButton(chrome, tools.onAa)
}

/** Un icono de la barra, en un botón de 48 dp con su descripción para TalkBack. */
@Composable
private fun BarIcon(
    icon: ImageVector,
    description: String,
    chrome: ComfortChrome,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(TOUCH_TARGET)) {
        Icon(icon, contentDescription = description, tint = chrome.content)
    }
}

/** El marcador de la página: relleno y en el acento si la página tiene uno, vacío si no. */
@Composable
private fun BookmarkIcon(
    bookmarked: Boolean,
    chrome: ComfortChrome,
    onClick: () -> Unit,
) {
    val description = stringResource(
        if (bookmarked) R.string.bookreader_bar_bookmark_remove else R.string.bookreader_bar_bookmark_add,
    )
    IconButton(onClick = onClick, modifier = Modifier.size(TOUCH_TARGET)) {
        Icon(
            if (bookmarked) LineIcons.bookmarked else LineIcons.bookmark,
            contentDescription = description,
            tint = if (bookmarked) chrome.accent else chrome.content,
        )
    }
}

/** «Aa»: el glifo del panel de la letra y la página; TalkBack dice lo que abre y no «A a». */
@Composable
private fun AaButton(
    chrome: ComfortChrome,
    onClick: () -> Unit,
) {
    val description = stringResource(R.string.bookreader_bar_aa_description)
    IconButton(onClick = onClick, modifier = Modifier.size(TOUCH_TARGET)) {
        Text(
            stringResource(R.string.bookreader_bar_aa),
            color = chrome.content,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.clearAndSetSemantics { contentDescription = description },
        )
    }
}

/**
 * La píldora «Entrenar desde aquí» (G605, G627): abre el RSVP de corrido en la primera palabra de la página. Rellena
 * en el acento, con el fondo de la página encima; si no cabe en un renglón, en dos y centrada.
 */
@Composable
private fun TrainPill(
    chrome: ComfortChrome,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = chrome.accent, contentColor = chrome.onAccent),
        contentPadding = PaddingValues(start = 10.dp, end = 14.dp),
        modifier = modifier.heightIn(min = TOUCH_TARGET),
    ) {
        Icon(LineIcons.train, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            stringResource(R.string.bookreader_bar_train),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

/** El objetivo táctil de cada botón de las barras (§5). */
internal val TOUCH_TARGET = 48.dp
