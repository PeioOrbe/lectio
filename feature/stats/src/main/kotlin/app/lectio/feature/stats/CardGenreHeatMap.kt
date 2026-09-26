package app.lectio.feature.stats

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.ui.claim.ClaimNote
import app.lectio.domain.EmptyCellReason
import app.lectio.domain.GenreHeatCell

/**
 * «Velocidad sostenible por género» (docs/07 §8.2): el mapa de calor de los dieciséis buckets de docs/10
 * §92b, **familia de modo × familia de género**. Con el género solo, cada celda mezclaría buckets con curvas
 * distintas.
 *
 * **Las dieciséis cifras son velocidades sostenibles y lo dicen**: el título, cada celda, la clave y el
 * detalle de debajo nombran la magnitud, y la tarjeta lleva el mismo `ClaimNote` 🟦 que la serie de la
 * sostenible. No son un WPM leído: son la abscisa donde la curva del bucket cruza el objetivo de comprensión
 * (docs/04 §6.2), una cifra derivada de un modelo de esta aplicación. Un mapa titulado «Por género» con
 * «320 WPM» en la celda se lee como dieciséis velocidades de lectura medidas, que es lo que P1 no admite.
 *
 * Lo que esta tarjeta tiene que hacer bien, y es de P1 (docs/00, docs/07 §8.3): **una celda sin curva se
 * deja vacía y dice por qué, nunca a 0**. Un 0 aquí se leería como «sostiene 0 WPM en jurídico», que es
 * una medida que nadie ha hecho. Los tres motivos de `EmptyCellReason` se escriben distintos porque no son
 * lo mismo: no hay datos, hay datos y la curva **no gobierna todavía** —la cifra la sostendría el prior—, o
 * **ninguna velocidad alcanza el objetivo**. Y una celda vacía no se rellena con la de otro bucket ni con
 * una media global.
 *
 * Debajo del mapa van los números con **su denominador**: el ± del ajuste y sobre cuántas observaciones va
 * cada celda —las de la ventana del ajuste y las del bucket, que no son lo mismo (`FitObservations`)—. El
 * color del mapa solo ordena; el dato es el número, que se lee igual en escala de grises.
 */
@Composable
fun CardGenreHeatMap(
    cells: List<GenreHeatCell>,
    modifier: Modifier = Modifier,
) {
    val byFamilies = cells.associateBy { it.bucket.modeFamily to it.bucket.genreFamily }
    val filled = cells.filterIsInstance<GenreHeatCell.Filled>()
    val top = filled.maxOfOrNull { it.wpm } ?: 0
    CardFrame(stringResource(R.string.stats_card_genre_title), modifier) {
        HeatHeader()
        ModeFamily.entries.forEach { mode ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(cardModeFamilyLabel(mode)),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.width(ROW_LABEL_WIDTH),
                )
                GenreFamily.entries.forEach { genre ->
                    HeatCell(cell = byFamilies[mode to genre], mode = mode, genre = genre, top = top)
                }
            }
        }
        CardNote(stringResource(R.string.stats_card_genre_key))
        EmptyCellCounts(cells)
        filled.forEach { FilledCellFigures(it) }
        filled.firstOrNull()?.let { TargetFigure(it.target) }
        // el mismo de la serie: la sostenible y su corte con el objetivo son un modelo de esta app (P2)
        ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(R.string.stats_card_sustainable_definition))
    }
}

/** La cabecera: la esquina vacía y las cuatro familias de género. */
@Composable
private fun HeatHeader() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Box(Modifier.width(ROW_LABEL_WIDTH))
        GenreFamily.entries.forEach { genre ->
            Text(
                stringResource(cardGenreFamilyLabel(genre)),
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * Una celda: su velocidad sostenible, o el motivo corto de estar vacía. [cell] null no debería pasar —el
 * agregado devuelve las dieciséis— y aun así se dibuja **vacía y diciéndolo**, en vez de un hueco que
 * parecería un cero.
 *
 * El color sale de un **par contenedor/contenido del tema** y no de `primary` con alfa variable: con color
 * dinámico y tema oscuro, `onSurface` sobre `primary` casi opaco puede quedar claro sobre claro, y la celda
 * que se vuelve ilegible es justo la del número más alto. El calor se hace interpolando entre el fondo vacío
 * y `primaryContainer`, cuyo color de contenido el tema garantiza en los dos temas.
 *
 * `clearAndSetSemantics` y no `semantics`: la caja contiene un `Text` con el mismo valor, y TalkBack leería
 * cada celda dos veces —treinta y dos paradas para dieciséis celdas—.
 */
@Composable
private fun RowScope.HeatCell(
    cell: GenreHeatCell?,
    mode: ModeFamily,
    genre: GenreFamily,
    top: Int,
) {
    val value = cell as? GenreHeatCell.Filled
    val scheme = MaterialTheme.colorScheme
    val heat: Color
    val ink: Color
    if (value != null && top > 0) {
        heat = lerp(scheme.surfaceVariant, scheme.primaryContainer, HEAT_FLOOR + HEAT_SPAN * value.wpm / top)
        ink = scheme.onPrimaryContainer
    } else {
        heat = scheme.surfaceVariant
        ink = scheme.onSurfaceVariant
    }
    val label = if (value != null) {
        stringResource(R.string.stats_card_genre_cell_wpm, value.wpm)
    } else {
        stringResource(emptyCellLabel(cell))
    }
    val description = stringResource(
        R.string.stats_card_genre_cell_description,
        stringResource(cardModeFamilyLabel(mode)),
        stringResource(cardGenreFamilyLabel(genre)),
        label,
    )
    Box(
        Modifier
            .weight(1f)
            .heightIn(min = CELL_HEIGHT)
            .background(heat)
            .padding(2.dp)
            .clearAndSetSemantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = ink, textAlign = TextAlign.Center)
    }
}

/** Los recuentos de celdas vacías por motivo: los tres, siempre, para que ninguno se lea como cero por omisión. */
@Composable
private fun EmptyCellCounts(cells: List<GenreHeatCell>) {
    val empty = cells.filterIsInstance<GenreHeatCell.Empty>()
    if (empty.isEmpty()) return
    CardNote(
        stringResource(
            R.string.stats_card_genre_empty,
            empty.size,
            cells.size,
            empty.count { it.why == EmptyCellReason.NO_DATA },
            empty.count { it.why == EmptyCellReason.NOT_ENOUGH_OBSERVATIONS },
            empty.count { it.why == EmptyCellReason.TARGET_UNREACHABLE },
        ),
    )
}

/**
 * La velocidad sostenible de una celda llena con lo que la sostiene: su ±, o que no se sabe, y **los dos
 * recuentos** de `FitObservations` —las que pudieron entrar en el ajuste y las del bucket entero—, porque un
 * «120» al lado de un número ajustado con 40 diría que se apoya en tres veces más lecturas de las que lo
 * sostienen.
 */
@Composable
private fun FilledCellFigures(cell: GenreHeatCell.Filled) {
    val observations = cell.observations
    CardNote(
        stringResource(
            R.string.stats_card_genre_cell_detail,
            stringResource(cardModeFamilyLabel(cell.bucket.modeFamily)),
            stringResource(cardGenreFamilyLabel(cell.bucket.genreFamily)),
            cell.wpm,
            bandText(cell.band),
            observations.atMostInFit,
            observations.inBucket,
        ),
    )
}

/** El motivo corto de una celda vacía; el largo está en la clave de debajo del mapa. */
@StringRes
private fun emptyCellLabel(cell: GenreHeatCell?): Int {
    val empty = cell as? GenreHeatCell.Empty ?: return R.string.stats_card_genre_cell_missing
    return when (empty.why) {
        EmptyCellReason.NO_DATA -> R.string.stats_card_genre_cell_no_data
        EmptyCellReason.NOT_ENOUGH_OBSERVATIONS -> R.string.stats_card_genre_cell_few
        EmptyCellReason.TARGET_UNREACHABLE -> R.string.stats_card_genre_cell_unreachable
    }
}

/**
 * El calor como fracción de la interpolación entre el fondo de una celda vacía y `primaryContainer`. El
 * suelo separa la celda llena más floja de una vacía; el tramo llega hasta 1, de modo que la celda del
 * número más alto es exactamente `primaryContainer` y su texto, el `onPrimaryContainer` del tema.
 */
private const val HEAT_FLOOR = 0.25f
private const val HEAT_SPAN = 0.75f
private val ROW_LABEL_WIDTH = 84.dp
private val CELL_HEIGHT = 40.dp
