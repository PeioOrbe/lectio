package app.lectio.feature.library

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.ui.claim.ClaimNote
import app.lectio.domain.ReadingReservation
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/*
 * «Medir» (G665, G669, la maqueta «Ficha pestaña Medir»), lo que enseña un curado sin pestañas (G653), la frase de
 * un texto reservado (G668) y las lecturas del texto, cada una con su comprensión o «sin medir». Nada de esto lleva
 * un WPM (docs/05 §6, CLAUDE.md regla 2).
 */

/**
 * «Medir»: qué es medir; el trozo que se propone —uno que nadie ha empezado (G669)— con «Leer el trozo con
 * preguntas»; si el del marcador ya está empezado, que leerlo ahora no sería una primera lectura; si no queda ninguno
 * sin empezar, que no queda; los tres modos sobre el trozo que se propone; «Repetir»; y debajo, las lecturas. Es la
 * pestaña de un texto propio y lo que enseña un curado entero.
 *
 * **Los tres modos, solo sobre un trozo sin empezar.** Sin ninguno, no salen: sobre el trozo que se repite serían una
 * relectura, y nada lo diría. Releer queda en «Repetir», que dice lo que es.
 */
internal fun LazyListScope.measureItems(
    content: TextDetailContent,
    onIntent: (TextDetailIntent) -> Unit,
) {
    item(key = "measure") { MeasureProposal(content, onIntent) }
    content.measure?.let { target ->
        item(key = "measure-modes") { ModeButtons(target, onIntent) }
    }
    content.repeat?.let { target ->
        item(key = "measure-repeat") { RepeatButton(target, onIntent) }
    }
    readingItems(content.readings)
}

/**
 * Una ficha sin pestañas (G653): un reservado dice para qué y no ofrece ninguna lectura (G668); un curado enseña lo
 * de «Medir»; un texto sin trozos, que ya tiene arriba su «Leer», solo sus lecturas.
 */
internal fun LazyListScope.untabbedItems(
    content: TextDetailContent,
    onIntent: (TextDetailIntent) -> Unit,
) {
    val reservation = content.reservation
    when {
        reservation != null -> {
            item(key = "reserved") { ReservedNotice(reservation) }
            readingItems(content.readings)
        }
        content.needsSegments -> readingItems(content.readings)
        else -> measureItems(content, onIntent)
    }
}

@Composable
private fun MeasureProposal(
    content: TextDetailContent,
    onIntent: (TextDetailIntent) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.library_measure_intro), style = MaterialTheme.typography.bodyMedium)
        content.startedMarker?.let { number ->
            Text(
                stringResource(R.string.library_measure_started, number),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val measure = content.measure
        when {
            measure != null -> {
                Text(targetLabel(measure), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Button(
                    onClick = { onIntent(TextDetailIntent.OpenChunk(measure.segmentId)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = MEASURE_BUTTON_HEIGHT),
                ) { Text(stringResource(R.string.library_measure_read), fontWeight = FontWeight.Bold) }
            }
            // terminado no queda nada que medir, y no hace falta decirlo: lo dice «Terminado»
            content.finished -> Unit
            // sin poder mirar no se dice que no quede ninguno: se dice que no se pudo mirar
            else -> Text(
                stringResource(
                    if (content.measureUnknown) R.string.library_measure_unknown else R.string.library_measure_none,
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** «Capítulo VII · trozo 3 de 5», con su número dentro del capítulo; sin capítulo con título, «Trozo 3 de 12». */
@Composable
private fun targetLabel(target: ChunkTarget): String = if (target.chapterLabel.isBlank()) {
    stringResource(R.string.library_measure_target, target.number, target.total)
} else {
    stringResource(
        R.string.library_measure_target_in_chapter,
        target.chapterLabel,
        target.numberInChapter,
        target.chunksInChapter,
    )
}

/**
 * Los tres modos sobre [target] (docs/07 §2.3–§2.4): el 1, la condición de control y la única lectura sin ritmo
 * impuesto; el marcapasos, otra condición (docs/10 §54d), con su etiqueta 🟦; y el 5, una propuesta del método, con
 * la suya (P2).
 */
@Composable
private fun ModeButtons(
    target: ChunkTarget,
    onIntent: (TextDetailIntent) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ModeButton(R.string.library_read_conventional) { onIntent(TextDetailIntent.ReadConventional(target.segmentId)) }
        Text(
            stringResource(R.string.library_read_conventional_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ModeButton(R.string.library_read_paced) { onIntent(TextDetailIntent.ReadPaced(target.segmentId)) }
        ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(R.string.library_read_paced_hint))
        ModeButton(R.string.library_read_guided) { onIntent(TextDetailIntent.ReadGuided(target.segmentId)) }
        ClaimNote(ClaimKind.CAMPAYO_PROPOSAL, stringResource(R.string.library_read_guided_hint))
    }
}

/** «Repetir el trozo N» y que no cuenta como uno nuevo (docs/10 §70d): una relectura, y lo dice. */
@Composable
private fun RepeatButton(
    target: ChunkTarget,
    onIntent: (TextDetailIntent) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            onClick = { onIntent(TextDetailIntent.OpenChunk(target.segmentId)) },
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = MODE_BUTTON_HEIGHT),
        ) { Text(stringResource(R.string.library_repeat, target.number)) }
        Text(
            stringResource(R.string.library_repeat_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Un botón de modo, como en la maqueta: borde gris y texto en tinta, para que no compita con el de medir. */
@Composable
private fun ModeButton(
    @StringRes label: Int,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MODE_BUTTON_HEIGHT),
    ) { Text(stringResource(label)) }
}

/**
 * La frase de un texto reservado (G668): para qué está y por qué no se lee desde aquí. Leerlo una vez lo saca para
 * siempre de esa medida, así que la ficha no ofrece nada que lo abra.
 */
@Composable
private fun ReservedNotice(reservation: ReadingReservation) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Text(
            stringResource(reservedText(reservation)),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(14.dp),
        )
    }
}

@StringRes
private fun reservedText(reservation: ReadingReservation): Int = when (reservation) {
    ReadingReservation.BASELINE -> R.string.library_reserved_baseline
    ReadingReservation.TRANSFER -> R.string.library_reserved_transfer
    ReadingReservation.UNKNOWN -> R.string.library_reserved_unknown
}

/** «Lecturas», la más reciente primero; sin ninguna, nada. */
private fun LazyListScope.readingItems(readings: List<ReadingRow>) {
    if (readings.isEmpty()) return
    item(key = "readings-title") {
        Text(
            stringResource(R.string.library_readings),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
        )
    }
    items(readings, key = { "reading-${it.key}" }) { ReadingItem(it) }
}

/**
 * Una lectura del texto: cuándo y qué trozo, de qué sesión —con su paso, si tenía plan— y en qué modo, y
 * su comprensión: un porcentaje, un recuento con pocos ítems o «sin medir». Sin WPM (docs/05 §6).
 */
@Composable
private fun ReadingItem(reading: ReadingRow) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp),
    ) {
        Column(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            val chunk =
                reading.chunkNumber?.let { stringResource(R.string.library_reading_chunk, it, reading.chunkCount) }
                    ?: stringResource(R.string.library_reading_whole)
            Text(
                stringResource(R.string.library_reading_when, readingDate(reading.epochDay), chunk),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                readingSource(reading),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(readingScore(reading), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** El día con el idioma de la pantalla: «23 sept 2026», «Sep 23, 2026». */
@Composable
private fun readingDate(epochDay: Long): String = LocalDate.ofEpochDay(epochDay).format(
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        .withLocale(LocalContext.current.resources.configuration.locales[0]),
)

/** «RSVP con ORP», o «Sesión completa, paso 6 de 11 · RSVP con ORP» si la lectura era un paso de un plan. */
@Composable
private fun readingSource(reading: ReadingRow): String {
    val mode = stringResource(modeLabel(reading.mode))
    val step = reading.stepNumber
    val count = reading.stepCount
    if (step == null || count == null) return mode
    val plan = stringResource(
        when (reading.plan) {
            SessionPlanKind.SHORT -> R.string.library_reading_plan_short
            SessionPlanKind.BASELINE -> R.string.library_reading_plan_baseline
            else -> R.string.library_reading_plan_full
        },
    )
    return stringResource(R.string.library_reading_plan, plan, step, count, mode)
}

/** «Comprensión: 83 %», «Comprensión: 2 de 3» o «Comprensión: sin medir», y si se quedó a medias. */
@Composable
private fun readingScore(reading: ReadingRow): String {
    val score = stringResource(R.string.library_reading_comprehension, scoreText(reading.comprehension))
    return if (reading.finished) score else stringResource(R.string.library_reading_unfinished, score)
}

/** El nombre de cada modo de lectura (docs/07 §3), con el marcapasos aparte (docs/10 §54d). */
@StringRes
private fun modeLabel(mode: ReadingMode): Int = when (mode) {
    ReadingMode.CONVENTIONAL -> R.string.library_mode_conventional
    ReadingMode.CONVENTIONAL_PACED -> R.string.library_mode_conventional_paced
    ReadingMode.RSVP -> R.string.library_mode_rsvp
    ReadingMode.RSVP_ORP -> R.string.library_mode_rsvp_orp
    ReadingMode.CHUNKED -> R.string.library_mode_chunked
    ReadingMode.GUIDED_FIXATIONS -> R.string.library_mode_guided
    // Las lecturas en páginas no salen en la lista (G578, `ObserveTextReadings`): su tiempo va aparte. Tiene
    // nombre propio para que, si alguna llegara, no se leyera como «otro modo · sin medir».
    ReadingMode.COMFORT -> R.string.library_mode_comfort
    // Sin `else`: un modo nuevo no compila hasta que decida cómo se llama aquí.
    ReadingMode.PERIPHERAL_DRILL,
    ReadingMode.SPEED_TEST,
    ReadingMode.COMPREHENSION_TEST,
    ReadingMode.ADAPTIVE,
    ReadingMode.SKIMMING,
    -> R.string.library_mode_other
}

private val MEASURE_BUTTON_HEIGHT = 50.dp
private val MODE_BUTTON_HEIGHT = 48.dp
