package app.lectio.feature.library

import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.TextGenre
import app.lectio.core.ui.claim.ClaimNote
import app.lectio.core.ui.text.bookPlaceText
import app.lectio.core.ui.text.genreLabel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * La ficha de un texto (docs/05 §6): la cabecera con lo que se sabe de él, seguir o repetir
 * (docs/10 §70d) —de corrido y con el lugar en el libro si es propio (fase 9)—, la tarjeta de las
 * preguntas del libro, sus capítulos con sus trozos, las notas al pie que se consultan aparte (§63b), sus
 * lecturas con su comprensión o «sin medir» y quitarlo de la biblioteca.
 *
 * Sin estado (docs/02 §3.1). Ningún WPM: la ficha no enseña ninguno (docs/05 §6), así que ninguno puede
 * quedarse sin su comprensión al lado (CLAUDE.md, regla 2). El lugar en el libro es un lugar, no un
 * resultado, y el cuestionario del libro se cuenta en aciertos, nunca en porcentaje.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextDetailScreen(
    state: TextDetailUiState,
    onIntent: (TextDetailIntent) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        state.content?.header?.title ?: stringResource(I18nR.string.nav_library),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    TextButton(onClick = { onIntent(TextDetailIntent.Back) }) {
                        Text(stringResource(I18nR.string.common_back))
                    }
                },
            )
        },
    ) { padding ->
        val content = state.content
        when {
            state.removedMessage != null -> RemovedNotice(state.removedMessage, onIntent, Modifier.padding(padding))
            state.missing -> Message(stringResource(R.string.library_detail_missing), Modifier.padding(padding))
            // Si la ficha no se pudo leer se dice: quedarse «cargando» para siempre no informa de nada.
            state.failed -> Message(stringResource(R.string.library_detail_failed), Modifier.padding(padding))
            content != null -> Detail(content, state, onIntent, Modifier.padding(padding))
            else -> Unit // cargando: la ficha aparece entera o no aparece
        }
        if (state.genrePickerOpen && content != null) {
            GenrePicker(content.header.genre, onIntent)
        }
        if (state.removeAsked && content != null) {
            RemoveDialog(content.header.title, onIntent)
        }
        state.notes?.let { NotesSheet(it, onIntent) }
        state.bibliography?.let { BibliographySheet(it, onIntent) }
    }
}

@Composable
private fun Detail(
    content: TextDetailContent,
    state: TextDetailUiState,
    onIntent: (TextDetailIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        state.error?.let { error ->
            item(key = "error") { ErrorNotice(error, onIntent) }
        }
        item(key = "header") { Header(content.header, onIntent) }
        item(key = "actions") { ReadingActions(content, state.preparing, onIntent) }
        state.bookQuiz?.let { card ->
            item(key = "book-quiz") { BookQuizCard(card, onIntent) }
        }
        if (content.noteCount > 0) {
            item(key = "notes") {
                OutlinedButton(
                    onClick = { onIntent(TextDetailIntent.OpenNotes) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.library_notes, content.noteCount)) }
            }
        }
        // La bibliografía apartada al importar se consulta como las notas (docs/10 §64b): el dominio
        // la guarda en su fichero, así que ya no hay que apagar el limpiador para verla.
        if (content.bibliographyCount > 0) {
            item(key = "bibliography") {
                OutlinedButton(
                    onClick = { onIntent(TextDetailIntent.OpenBibliography) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.library_bibliography, content.bibliographyCount)) }
            }
        }
        if (content.chapters.any { it.chunks.isNotEmpty() }) {
            item(key = "chunks-title") {
                Text(
                    stringResource(
                        if (content.chapters.any { it.label.isNotEmpty() }) {
                            R.string.library_chapters
                        } else {
                            R.string.library_chunks
                        },
                    ),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
        content.chapters.forEach { section ->
            if (section.collapsible) {
                item(key = "chapter-${section.id}") { ChapterHeader(section, onIntent) }
            }
            if (section.expanded) {
                items(section.chunks, key = { "chunk-${it.segmentId}" }) { chunk ->
                    ChunkItem(chunk, onIntent)
                }
            }
        }
        if (content.readings.isNotEmpty()) {
            item(key = "readings-title") {
                Text(stringResource(R.string.library_readings), style = MaterialTheme.typography.titleSmall)
            }
            items(content.readings, key = { "reading-${it.key}" }) { ReadingItem(it) }
        }
        if (content.header.removable) {
            item(key = "remove") {
                TextButton(onClick = { onIntent(TextDetailIntent.AskRemove) }) {
                    Text(stringResource(R.string.library_remove))
                }
            }
        }
    }
}

@Composable
private fun Header(
    header: TextHeader,
    onIntent: (TextDetailIntent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // El título también aquí, y en varias líneas: el de la barra es de una sola y un título
        // largo de PDF se recorta ahí sin aparecer entero en ninguna otra parte de la ficha.
        Text(header.title, style = MaterialTheme.typography.headlineSmall)
        header.author?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.library_detail_genre_value, stringResource(genreLabel(header.genre))),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = { onIntent(TextDetailIntent.OpenGenrePicker) },
                modifier = Modifier.heightIn(min = TOUCH_TARGET_MIN),
            ) { Text(stringResource(R.string.library_detail_genre_change)) }
        }
        if (!header.genreByUser) {
            // El género lo propuso la heurística; hasta que el usuario elija, sigue siendo una
            // propuesta (§71b) y, como tal, una afirmación de la app con su etiqueta (P2, docs/00 §3).
            ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(R.string.library_detail_genre_suggested))
        }
        Text(
            stringResource(R.string.library_detail_source_value, stringResource(header.source)),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            pluralStringResource(I18nR.plurals.common_words, header.wordCount, header.wordCount),
            style = MaterialTheme.typography.bodyMedium,
        )
        DifficultyBar(header.difficulty, stringResource(header.difficultyLabel))
        // La dificultad compuesta es una escala de la app, sin calibrar: lleva su etiqueta 🟦 (P2).
        ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(I18nR.string.difficulty_composite_note))
        Text(
            chunkCountLabel(header),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (header.readWholeBeforeChunks && header.chunksRead == 0) {
            // Por qué sigue apareciendo en «sin terminar»: ningún trozo está leído —no se inventan—
            // y releerlo por trozos sigue pendiente (`LibraryEntry.readWholeBeforeChunks`).
            Text(
                stringResource(R.string.library_read_before_chunks_hint),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        header.lowQualityPercent?.let { percent -> LowQualityNotice(percent) }
    }
}

/**
 * La calidad de la extracción cuando baja del umbral (docs/05 §7): la cifra, el aviso —la misma
 * cadena que la revisión de la importación, en :core:i18n— y su etiqueta 🟦, porque la fórmula y sus
 * pesos son una hipótesis de la app sin calibrar (P2, docs/00 §3).
 *
 * Solo se dice cuando hay algo que avisar: de una extracción buena no hay nada que contar, y la
 * sesión queda marcada para poder excluirla del análisis.
 */
@Composable
private fun LowQualityNotice(percent: Int) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                stringResource(I18nR.string.quality_extraction, percent),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
                stringResource(I18nR.string.quality_extraction_low),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(I18nR.string.quality_extraction_note))
        }
    }
}

/**
 * El progreso en números. En la ficha, «Terminado» va aparte y en grande, con los botones: decirlo
 * aquí también lo repetiría dos veces en la misma pantalla.
 *
 * Un texto leído entero antes de que existieran los trozos se dice con esas palabras y no con
 * «0 de N trozos», que de un texto leído no es verdad (`LibraryEntry.readWholeBeforeChunks`). Si
 * además tiene algún trozo leído, la cuenta ya informa de algo y es la que se enseña.
 */
@Composable
private fun chunkCountLabel(header: TextHeader): String = when {
    header.readWholeBeforeChunks && header.chunksRead == 0 ->
        stringResource(R.string.library_read_before_chunks)
    header.chunkCount == 0 -> stringResource(R.string.library_no_chunks)
    else ->
        pluralStringResource(R.plurals.library_progress, header.chunkCount, header.chunksRead, header.chunkCount)
}

/**
 * Seguir o repetir (docs/10 §70d). Un texto sin trozos se trocea antes, y entonces solo hay «Leer».
 *
 * En un texto propio, seguir va de corrido (fase 9): «Seguir leyendo» —o «Empezar a leer», sin ninguna
 * lectura— con el lugar del libro debajo y lo que eso significa. Debajo, «Leer en páginas» (fase 11), también
 * con el libro terminado: el lector cómodo, que se abre en el mismo marcador. Es la entrada mínima, que la
 * capa E rehará. Repetir, el modo 1, el marcapasos y el modo 5 siguen sobre un trozo, con sus preguntas:
 * medir sigue a un toque.
 */
@Composable
private fun ReadingActions(
    content: TextDetailContent,
    preparing: Boolean,
    onIntent: (TextDetailIntent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (content.needsSegments) {
            Button(
                onClick = { onIntent(TextDetailIntent.ReadWholeText) },
                enabled = !preparing,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.library_read)) }
            return@Column
        }
        if (content.finished) {
            Text(stringResource(R.string.library_finished), style = MaterialTheme.typography.titleMedium)
        }
        content.continueWith?.let { target ->
            if (content.continuous) {
                ContinuousAction(content, onIntent)
            } else {
                Button(
                    onClick = { onIntent(TextDetailIntent.OpenChunk(target.segmentId)) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(continueLabel(target)) }
            }
        }
        // un curado no: leerlo a gusto antes de medirlo lo dejaría leído para la medida (G579)
        if (content.continuous) ReadInPagesAction(onIntent)
        content.repeat?.let { target ->
            OutlinedButton(
                onClick = { onIntent(TextDetailIntent.OpenChunk(target.segmentId)) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.library_repeat, target.number)) }
            Text(stringResource(R.string.library_repeat_hint), style = MaterialTheme.typography.bodySmall)
        }
        // Modo 1 (docs/07 §2.4): la condición de control, y la única forma de leer un texto sin
        // que la app imponga el ritmo. Va sobre el mismo trozo que las dos acciones de arriba.
        (content.continueWith ?: content.repeat)?.let { target ->
            OutlinedButton(
                onClick = { onIntent(TextDetailIntent.ReadConventional(target.segmentId)) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.library_read_conventional)) }
            Text(
                stringResource(R.string.library_read_conventional_hint),
                style = MaterialTheme.typography.bodySmall,
            )
            // El marcapasos es otra condición (docs/10 §54d): va aparte y dice que no es la de control.
            OutlinedButton(
                onClick = { onIntent(TextDetailIntent.ReadPaced(target.segmentId)) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.library_read_paced)) }
            ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(R.string.library_read_paced_hint))
            // Modo 5 (docs/07 §2.3): la página de siempre con una zona que avanza. Lleva su etiqueta
            // de P2: fijar la mirada en zonas del renglón es una propuesta del método (docs/01 §2.1).
            OutlinedButton(
                onClick = { onIntent(TextDetailIntent.ReadGuided(target.segmentId)) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.library_read_guided)) }
            ClaimNote(ClaimKind.CAMPAYO_PROPOSAL, stringResource(R.string.library_read_guided_hint))
        }
    }
}

/**
 * «Seguir leyendo» de corrido: el botón, el lugar del libro en la palabra por la que se sigue —capítulo,
 * página y porcentaje, con lo que se sepa— y qué quiere decir leer así. No nombra ningún trozo: el lector
 * lo elige por el marcador.
 */
@Composable
private fun ContinuousAction(
    content: TextDetailContent,
    onIntent: (TextDetailIntent) -> Unit,
) {
    Button(
        onClick = { onIntent(TextDetailIntent.ReadContinuously) },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            stringResource(
                if (content.anyReading) R.string.library_continue_reading else R.string.library_start_reading,
            ),
        )
    }
    content.place?.let { place ->
        Text(bookPlaceText(place), style = MaterialTheme.typography.bodyMedium)
    }
    Text(stringResource(R.string.library_continue_reading_hint), style = MaterialTheme.typography.bodySmall)
}

/**
 * «Leer en páginas»: el libro página a página, a gusto, y qué quiere decir leer así —no es una medida—. Se abre en
 * el marcador del libro, como «Seguir leyendo», y no nombra ningún trozo.
 */
@Composable
private fun ReadInPagesAction(onIntent: (TextDetailIntent) -> Unit) {
    OutlinedButton(
        onClick = { onIntent(TextDetailIntent.ReadInPages) },
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.library_read_in_pages)) }
    Text(stringResource(R.string.library_read_in_pages_hint), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun continueLabel(target: ChunkTarget): String = if (target.chapterLabel.isEmpty()) {
    stringResource(R.string.library_continue, target.number, target.total)
} else {
    stringResource(R.string.library_continue_in_chapter, target.chapterLabel, target.number, target.total)
}

@Composable
private fun ChapterHeader(
    section: ChapterSection,
    onIntent: (TextDetailIntent) -> Unit,
) {
    val description = stringResource(
        if (section.expanded) R.string.library_collapse else R.string.library_expand,
        section.label,
    )
    TextButton(
        onClick = { onIntent(TextDetailIntent.ToggleChapter(section.id)) },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_MIN)
            .semantics { contentDescription = description },
    ) {
        Text(
            stringResource(
                if (section.expanded) {
                    I18nR.string.settings_chevron_open
                } else {
                    I18nR.string.settings_chevron_closed
                },
            ),
        )
        Text(
            section.label,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier
                .weight(1f)
                .padding(start = 8.dp),
        )
    }
}

@Composable
private fun ChunkItem(
    chunk: ChunkRow,
    onIntent: (TextDetailIntent) -> Unit,
) {
    Card(
        onClick = { onIntent(TextDetailIntent.OpenChunk(chunk.segmentId)) },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_MIN),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.library_chunk, chunk.number),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Text(
                pluralStringResource(I18nR.plurals.common_words, chunk.wordCount, chunk.wordCount),
                style = MaterialTheme.typography.labelMedium,
            )
            if (chunk.read) {
                val read = stringResource(R.string.library_chunk_read)
                Text(
                    stringResource(R.string.library_glyph_read),
                    modifier = Modifier.semantics { contentDescription = read },
                )
            }
        }
    }
}

/**
 * Una lectura del texto: cuándo y qué trozo, de qué sesión —con su paso, si tenía plan— y en qué modo, y
 * su comprensión: un porcentaje, un recuento con pocos ítems o «sin medir». Sin WPM (docs/05 §6).
 */
@Composable
private fun ReadingItem(reading: ReadingRow) {
    Card(modifier = Modifier.fillMaxWidth()) {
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
    val score = when (val c = reading.comprehension) {
        ReadingScore.NotMeasured -> stringResource(R.string.library_reading_not_measured)
        is ReadingScore.Percent -> stringResource(R.string.library_reading_percent, c.value)
        is ReadingScore.Count -> stringResource(R.string.library_reading_count, c.correct, c.of)
    }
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

/**
 * Lo que no salió. Una acción que falla —trocear, quitar, guardar el género, abrir las notas— se
 * dice y se puede volver a intentar; sin esto, el único aviso era que no pasaba nada.
 */
@Composable
private fun ErrorNotice(
    error: TextDetailError,
    onIntent: (TextDetailIntent) -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(start = 12.dp, top = 4.dp, end = 4.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(error.message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = { onIntent(TextDetailIntent.DismissError) },
                modifier = Modifier.heightIn(min = TOUCH_TARGET_MIN),
            ) { Text(stringResource(I18nR.string.common_close)) }
        }
    }
}

/** Después de quitarlo, la ficha ya no tiene texto que enseñar: dice qué pasó y vuelve. */
@Composable
private fun RemovedNotice(
    @StringRes message: Int,
    onIntent: (TextDetailIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(message), style = MaterialTheme.typography.bodyLarge)
        Button(
            onClick = { onIntent(TextDetailIntent.Back) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.library_back_to_library)) }
    }
}

@Composable
private fun Message(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 24.dp),
    )
}

/** El género se cambia a mano y entonces se guarda como del usuario (docs/10 §71b). */
@Composable
private fun GenrePicker(
    selected: TextGenre,
    onIntent: (TextDetailIntent) -> Unit,
) {
    AlertDialog(
        onDismissRequest = { onIntent(TextDetailIntent.CloseGenrePicker) },
        title = { Text(stringResource(R.string.library_detail_genre)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TextGenre.entries.forEach { genre ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = TOUCH_TARGET_MIN)
                            .selectable(
                                selected = genre == selected,
                                onClick = { onIntent(TextDetailIntent.ChangeGenre(genre)) },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = genre == selected, onClick = null)
                        Text(stringResource(genreLabel(genre)), Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onIntent(TextDetailIntent.CloseGenrePicker) }) {
                Text(stringResource(I18nR.string.common_close))
            }
        },
    )
}

/** Quitar de la biblioteca (docs/03 §2.1): con sesiones se conserva la ficha, sin ellas se borra. */
@Composable
private fun RemoveDialog(
    title: String,
    onIntent: (TextDetailIntent) -> Unit,
) {
    AlertDialog(
        onDismissRequest = { onIntent(TextDetailIntent.CancelRemove) },
        title = { Text(stringResource(R.string.library_remove_title, title)) },
        text = { Text(stringResource(R.string.library_remove_body)) },
        confirmButton = {
            TextButton(onClick = { onIntent(TextDetailIntent.ConfirmRemove) }) {
                Text(stringResource(R.string.library_remove_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = { onIntent(TextDetailIntent.CancelRemove) }) {
                Text(stringResource(R.string.library_remove_cancel))
            }
        },
    )
}

/** Las notas al pie se consultan aquí; no entran en la sesión ni en el recuento (docs/10 §63b). */
@Composable
private fun NotesSheet(
    notes: List<String>,
    onIntent: (TextDetailIntent) -> Unit,
) {
    ApartSheet(
        items = notes,
        title = stringResource(R.string.library_notes, notes.size),
        hint = R.string.library_notes_hint,
        empty = R.string.library_notes_empty,
        close = R.string.library_notes_close,
        onClose = { onIntent(TextDetailIntent.CloseNotes) },
    )
}

/**
 * La bibliografía apartada al importar (docs/10 §64b), en la misma hoja que las notas: el dominio la
 * guarda entrada por entrada, así que se consulta sin apagar el limpiador ni volver a importar.
 */
@Composable
private fun BibliographySheet(
    entries: List<String>,
    onIntent: (TextDetailIntent) -> Unit,
) {
    ApartSheet(
        items = entries,
        title = stringResource(R.string.library_bibliography, entries.size),
        hint = R.string.library_bibliography_hint,
        empty = R.string.library_bibliography_empty,
        close = R.string.library_bibliography_close,
        onClose = { onIntent(TextDetailIntent.CloseBibliography) },
    )
}

/**
 * Lo que se apartó del cuerpo al importar y se consulta aquí: las notas al pie o la bibliografía.
 * Las dos se enseñan igual —título con su cuenta, por qué están aquí, las entradas y cerrar—, así
 * que es una sola hoja con sus cadenas.
 *
 * Va en una `LazyColumn` y no en un `Column`: el contenido de un `ModalBottomSheet` no rueda solo, y
 * un PDF académico deja decenas o cientos de notas (docs/05 §3.8 las aparta todas). Con un `Column`
 * liso, las últimas entradas y el botón de cerrar quedaban fuera de la pantalla.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ApartSheet(
    items: List<String>,
    title: String,
    @StringRes hint: Int,
    @StringRes empty: Int,
    @StringRes close: Int,
    onClose: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        LazyColumn(
            Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "title") { Text(title, style = MaterialTheme.typography.titleMedium) }
            item(key = "hint") {
                Text(stringResource(hint), style = MaterialTheme.typography.bodySmall)
            }
            item(key = "divider") { HorizontalDivider() }
            // El recuento del texto y lo guardado pueden no coincidir —un reimportado, por
            // ejemplo—: se dice, en vez de abrir una hoja vacía sin explicación.
            if (items.isEmpty()) {
                item(key = "empty") {
                    Text(stringResource(empty), style = MaterialTheme.typography.bodyMedium)
                }
            }
            // Sin clave: dos entradas pueden tener el mismo texto y la posición las distingue igual.
            items(items) { entry ->
                Text(entry, style = MaterialTheme.typography.bodyMedium)
            }
            item(key = "close") {
                TextButton(onClick = onClose) { Text(stringResource(close)) }
            }
        }
    }
}

/** El tamaño mínimo de un control (docs/07 §10). */
private val TOUCH_TARGET_MIN = 48.dp

@Preview(name = "es", locale = "es", showBackground = true)
@Preview(name = "en, oscuro", locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun TextDetailPreview() {
    LectioTheme(dynamicColor = false) {
        TextDetailScreen(state = LibrarySamples.detailWithChapters(), onIntent = {})
    }
}

@Preview(name = "sin capítulos", locale = "es", showBackground = true)
@Composable
private fun TextDetailWithoutChaptersPreview() {
    LectioTheme(dynamicColor = false) {
        TextDetailScreen(state = LibrarySamples.detailWithoutChapters(), onIntent = {})
    }
}
