package app.lectio.feature.importer

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.TextGenre
import app.lectio.core.ui.claim.ClaimNote
import app.lectio.core.ui.layout.contentSideMargin
import app.lectio.core.ui.text.genreLabel
import app.lectio.engine.ingest.CleanerIds

/**
 * La pantalla de revisión de docs/05 §4: qué se va a leer, qué limpió cada limpiador (con su
 * interruptor y lo quitado a la vista), las uniones dudosas, el principio del texto y el editor.
 * Sin «velocidad sugerida»: sin comprensión medida sería un número inventado (fase 5).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReviewScreen(
    review: ReviewUi,
    onIntent: (ImportFileIntent) -> Unit,
) {
    val editor = review.editor
    if (editor != null) {
        EditorScreen(editor, onIntent)
        return
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.import_review_title)) },
                navigationIcon = {
                    TextButton(onClick = { onIntent(ImportFileIntent.Back) }) {
                        Text(stringResource(I18nR.string.common_back))
                    }
                },
                actions = {
                    Button(
                        onClick = { onIntent(ImportFileIntent.Start) },
                        enabled = review.canStart,
                        modifier = Modifier.padding(end = 8.dp),
                    ) {
                        Text(
                            stringResource(
                                if (review.saving) R.string.import_review_saving else R.string.import_review_start,
                            ),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (review.evaluating) Evaluating()
            ReviewList(review, onIntent)
        }
    }
    when (val sheet = review.sheet) {
        is ReviewSheet.Removed -> RemovedSheet(sheet, onIntent)
        is ReviewSheet.Joins -> JoinsSheet(sheet, onIntent)
        null -> Unit
    }
    if (review.confirmDiscardEdit) DiscardEditDialog(onIntent)
}

@Composable
private fun ReviewList(
    review: ReviewUi,
    onIntent: (ImportFileIntent) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = contentSideMargin(16.dp), vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (review.qualityLow) item(key = "quality") { QualityWarning() }
        item(key = "summary") { Summary(review) }
        item(key = "form") { DetailsForm(review, onIntent) }
        item(key = "cleaners") { SectionTitle(stringResource(R.string.import_review_cleaners)) }
        items(review.cleaners, key = { it.id }) { CleanerRow(it, onIntent) }
        if (review.pendingJoins > 0) item(key = "joins") { PendingJoinsRow(review.pendingJoins, onIntent) }
        item(key = "preview") { SectionTitle(stringResource(R.string.import_review_preview)) }
        // sin palabras, no porque la vista previa empiece con los títulos de un índice
        if (review.wordCount == 0) {
            item(key = "preview-empty") { Text(stringResource(R.string.import_review_preview_empty)) }
        }
        items(review.preview.size) { PreviewItem(review.preview[it]) }
        item(key = "edit") { EditRow(review, onIntent) }
        review.failure?.let { failure ->
            item(key = "failure") {
                Text(
                    stringResource(
                        when (failure) {
                            ReviewFailure.EVALUATE -> R.string.import_review_evaluate_failed
                            ReviewFailure.SAVE -> R.string.import_review_save_failed
                        },
                    ),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/**
 * Mientras se recalcula, la barra va con su rótulo: en un libro tarda varios segundos, y una barra
 * sola no le dice nada a quien usa TalkBack (docs/07 §10). `liveRegion` lo anuncia al aparecer.
 */
@Composable
private fun Evaluating() {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            stringResource(R.string.import_review_evaluating),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
private fun SectionTitle(text: String) {
    Column(Modifier.padding(top = 12.dp)) {
        HorizontalDivider()
        Text(
            text,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .padding(top = 12.dp)
                .semantics { heading() },
        )
    }
}

/**
 * El aviso literal de docs/05 §7: la sesión se marcará con `extractionQualityLow`. La cadena vive en
 * :core:i18n porque la ficha del texto dice lo mismo, y con una copia por módulo el aviso acabó con
 * dos redacciones distintas en inglés.
 */
@Composable
private fun QualityWarning() {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Text(
            stringResource(I18nR.string.quality_extraction_low),
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(16.dp),
        )
    }
}

/**
 * Palabras, párrafos, trozos y capítulos; dificultad, INFLESZ y calidad.
 *
 * Las medidas que la app se inventa —dificultad compuesta y calidad de la extracción— van con la
 * etiqueta 🟦 de P2 (docs/00 §3), y el INFLESZ con la 🟩 y su referencia: es un índice validado
 * para el español, no una conjetura de la app. La etiqueta acompaña al texto explicativo y no a
 * cada cifra, para que la pantalla no se llene de insignias.
 *
 * El género propuesto no se dice aquí: lo decía el resumen y lo vuelve a decir el selector
 * ([GenreSelector]) muchos renglones más abajo, con su 🟦 y su explicación, así que arriba quedaba
 * la propuesta sin etiquetar. Una afirmación, un sitio.
 */
@Composable
private fun Summary(review: ReviewUi) {
    val locale = uiLocale()
    val separator = stringResource(R.string.import_review_separator)
    val counts = listOfNotNull(
        pluralStringResource(R.plurals.import_review_words, review.wordCount, formatCount(review.wordCount, locale)),
        pluralStringResource(
            R.plurals.import_review_paragraphs,
            review.paragraphCount,
            formatCount(review.paragraphCount, locale),
        ),
        pluralStringResource(R.plurals.import_review_chunks, review.chunkCount, formatCount(review.chunkCount, locale)),
        if (review.chapterCount > 0) {
            pluralStringResource(
                R.plurals.import_review_chapters,
                review.chapterCount,
                formatCount(review.chapterCount, locale),
            )
        } else {
            null
        },
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(counts.joinToString(separator), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.import_review_chunks_hint), style = MaterialTheme.typography.bodySmall)
        DifficultyBar(review.difficulty)
        ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(I18nR.string.difficulty_composite_note))
        val inflesz = review.inflesz
        if (inflesz == null) {
            // Sin frases no hay índice, y sin índice no hay nada que avalar: la referencia 🟩
            // quedaría respaldando una línea que dice que no se puede calcular.
            Text(stringResource(R.string.import_review_inflesz_none), style = MaterialTheme.typography.bodyMedium)
        } else {
            val shown = InfleszBand.shown(inflesz)
            Text(
                stringResource(
                    R.string.import_review_inflesz,
                    formatCount(shown, locale),
                    stringResource(infleszLabel(InfleszBand.of(shown))),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            ClaimNote(ClaimKind.EVIDENCE, stringResource(R.string.import_review_inflesz_reference))
        }
        Text(
            stringResource(I18nR.string.quality_extraction, review.qualityPercent),
            style = MaterialTheme.typography.bodyMedium,
        )
        ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(I18nR.string.quality_extraction_note))
    }
}

/** docs/04 §5.3: 0..1, con su cifra; es una escala sin calibrar y no lleva más etiqueta. */
@Composable
private fun DifficultyBar(difficulty: Double) {
    val figure = formatRatio(difficulty, uiLocale())
    val description = stringResource(R.string.import_review_difficulty_description, figure)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = description },
    ) {
        Text(stringResource(R.string.import_review_difficulty), style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(
            progress = { difficulty.toFloat().coerceIn(0f, 1f) },
            modifier = Modifier.weight(1f),
        )
        Text(figure, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun DetailsForm(
    review: ReviewUi,
    onIntent: (ImportFileIntent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
        OutlinedTextField(
            value = review.title,
            onValueChange = { onIntent(ImportFileIntent.TitleChanged(it)) },
            label = { Text(stringResource(R.string.import_field_title)) },
            singleLine = true,
            isError = review.titleMissing,
            supportingText = if (review.titleMissing) {
                { Text(stringResource(R.string.import_review_title_required)) }
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = review.author,
            onValueChange = { onIntent(ImportFileIntent.AuthorChanged(it)) },
            label = { Text(stringResource(R.string.import_field_author)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        GenreSelector(review, onIntent)
    }
}

/**
 * El género propuesto por la heurística va marcado; si el usuario elige uno, aunque sea el mismo,
 * se guarda como suyo (docs/10 §71b), y el campo lo dice.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GenreSelector(
    review: ReviewUi,
    onIntent: (ImportFileIntent) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    @Composable
    fun label(genre: TextGenre): String = if (genre == review.suggestedGenre) {
        stringResource(R.string.import_review_genre_suggested, stringResource(genreLabel(genre)))
    } else {
        stringResource(genreLabel(genre))
    }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = label(review.genre),
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.import_field_genre)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            // Mientras el género sea el que propuso la heurística, la explicación es una afirmación
            // de la app y lleva su etiqueta 🟦 (P2, docs/00 §3): «ninguno sale de un estudio», dice
            // el propio `GenreHeuristic`. El género elegido por el usuario no afirma nada.
            supportingText = {
                if (review.genreChosen) {
                    Text(stringResource(R.string.import_review_genre_hint_user))
                } else {
                    ClaimNote(
                        ClaimKind.APP_HYPOTHESIS,
                        stringResource(R.string.import_review_genre_hint_heuristic),
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            TextGenre.entries.forEach { genre ->
                DropdownMenuItem(
                    text = { Text(label(genre)) },
                    onClick = {
                        onIntent(ImportFileIntent.GenreChosen(genre))
                        expanded = false
                    },
                )
            }
        }
    }
}

/** Una limpieza: su interruptor, su cifra y [ver] si quitó o apartó algo (docs/05 §4). */
@Composable
private fun CleanerRow(
    row: CleanerRowUi,
    onIntent: (ImportFileIntent) -> Unit,
) {
    val name = cleanerName(row.id)?.let { stringResource(it) } ?: row.id
    val locale = uiLocale()
    // la bibliografía que no aparece no «queda sin cambios»: no se ha detectado
    val nothing = if (row.id == CleanerIds.BIBLIOGRAPHY) {
        R.string.import_cleaner_bibliography_none
    } else {
        R.string.import_cleaner_none
    }
    val figure = when {
        !row.enabled -> stringResource(R.string.import_cleaner_off)
        row.affected == 0 -> stringResource(nothing)
        else -> cleanerCount(row.id)?.let { pluralStringResource(it, row.affected, formatCount(row.affected, locale)) }
            ?: formatCount(row.affected, locale)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(
                value = row.enabled,
                role = Role.Switch,
                onValueChange = { onIntent(ImportFileIntent.ToggleCleaner(row.id)) },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(figure, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (row.enabled && row.hasDetails) {
            val description = stringResource(R.string.import_cleaner_show_description, name)
            TextButton(
                onClick = { onIntent(ImportFileIntent.ShowRemoved(row.id)) },
                modifier = Modifier.semantics { contentDescription = description },
            ) {
                Text(stringResource(R.string.import_cleaner_show))
            }
        }
        Switch(checked = row.enabled, onCheckedChange = null, modifier = Modifier.padding(start = 8.dp))
    }
}

/** «⚠ N uniones dudosas [revisar]» (docs/10 §62b). */
@Composable
private fun PendingJoinsRow(
    count: Int,
    onIntent: (ImportFileIntent) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            pluralStringResource(R.plurals.import_review_joins, count, formatCount(count, uiLocale())),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { onIntent(ImportFileIntent.ShowJoins) }) {
            Text(stringResource(R.string.import_review_joins_review))
        }
    }
}

/** Los títulos, marcados: dan nombre al segmento y no se leen (docs/10 §65b). */
@Composable
private fun PreviewItem(block: PreviewBlock) {
    when (block) {
        is PreviewBlock.Heading -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(
                start = (HEADING_INDENT_DP * (block.level - 1).coerceAtLeast(0)).dp,
                top = 4.dp,
            ),
        ) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                Text(
                    stringResource(R.string.import_review_preview_heading),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            Text(
                block.text,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        is PreviewBlock.Paragraph -> Text(block.text, style = MaterialTheme.typography.bodyMedium)
    }
}

private const val HEADING_INDENT_DP = 12

/**
 * «Editar texto», y «Volver al texto limpio» si se editó. Con un texto por encima del tope del editor
 * ([ReviewUi.editorTooLong]) el botón se queda desactivado y debajo se dice por qué, con los
 * caracteres en el formato del idioma: no se esconde, porque un botón que desaparece no explica nada.
 *
 * Si la edición se llevó formato por delante ([ReviewUi.lostStyleSpans], G599), se dice cuánto debajo de
 * «Editado a mano»: la revisión no pinta las cursivas, y sin esto se perderían sin que nadie lo viera. Lo que
 * se perdió porque la edición era demasiado grande para emparejar los párrafos ([ReviewUi.lostStyleSpansByCap])
 * va en otra frase, que no lo achaca a los párrafos editados.
 */
@Composable
private fun EditRow(
    review: ReviewUi,
    onIntent: (ImportFileIntent) -> Unit,
) {
    val edited = review.edited
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (edited) {
            Text(stringResource(R.string.import_review_edited), style = MaterialTheme.typography.bodySmall)
        }
        if (review.lostStyleSpans > 0) {
            Text(
                pluralStringResource(
                    R.plurals.import_review_styles_lost,
                    review.lostStyleSpans,
                    formatCount(review.lostStyleSpans, uiLocale()),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // los que el emparejamiento no pudo mirar: no se achacan a lo editado (B21, B27)
        if (review.lostStyleSpansByCap > 0) {
            Text(
                pluralStringResource(
                    R.plurals.import_review_styles_unplaced,
                    review.lostStyleSpansByCap,
                    formatCount(review.lostStyleSpansByCap, uiLocale()),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { onIntent(ImportFileIntent.OpenEditor) },
                enabled = !review.editorTooLong,
            ) {
                Text(stringResource(R.string.import_review_edit))
            }
            if (edited) {
                TextButton(onClick = { onIntent(ImportFileIntent.RevertEdit) }) {
                    Text(stringResource(R.string.import_review_revert_edit))
                }
            }
        }
        if (review.editorTooLong) {
            Text(
                stringResource(R.string.import_review_edit_too_long, formatCount(review.editableChars, uiLocale())),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Lo quitado, tachado y en gris: no desaparece sin más (docs/05 §4). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemovedSheet(
    sheet: ReviewSheet.Removed,
    onIntent: (ImportFileIntent) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = { onIntent(ImportFileIntent.CloseSheet) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        val name = cleanerName(sheet.cleanerId)?.let { stringResource(it) } ?: sheet.cleanerId
        Column(
            Modifier.padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.import_removed_title, name), style = MaterialTheme.typography.titleMedium)
            removedNote(sheet.cleanerId)?.let {
                Text(stringResource(it), style = MaterialTheme.typography.bodySmall)
            }
        }
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(sheet.items.size) { RemovedItem(sheet.items[it]) }
        }
    }
}

@Composable
private fun RemovedItem(item: RemovedItemUi) {
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            item.page?.let { stringResource(R.string.import_removed_page, it) }.orEmpty(),
            style = MaterialTheme.typography.labelSmall,
            color = grey,
            modifier = Modifier.width(PAGE_LABEL_WIDTH.dp),
        )
        Column {
            Text(
                item.text,
                style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.LineThrough),
                color = grey,
            )
            item.replacement?.let {
                Text(
                    stringResource(R.string.import_removed_replacement, it),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

private const val PAGE_LABEL_WIDTH = 40

/**
 * Las uniones dudosas (docs/10 §62b), cada una con su interruptor; «Confirmar todas» las une todas y
 * «Aplicar lo marcado» respeta lo que se haya apagado. Cerrar la hoja no decide nada.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JoinsSheet(
    sheet: ReviewSheet.Joins,
    onIntent: (ImportFileIntent) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = { onIntent(ImportFileIntent.CloseSheet) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.import_joins_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.import_joins_body), style = MaterialTheme.typography.bodySmall)
        }
        LazyColumn(
            modifier = Modifier.weight(1f, fill = false),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
        ) {
            items(sheet.items, key = { it.key }) { join ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(
                            value = join.join,
                            role = Role.Switch,
                            onValueChange = { onIntent(ImportFileIntent.ToggleJoin(join.key)) },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.import_joins_row, join.before, join.after),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = join.join, onCheckedChange = null)
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { onIntent(ImportFileIntent.ApplyJoins) }, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.import_joins_apply))
            }
            Button(onClick = { onIntent(ImportFileIntent.ConfirmAllJoins) }, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.import_joins_confirm_all))
            }
        }
    }
}

@Composable
private fun DiscardEditDialog(onIntent: (ImportFileIntent) -> Unit) {
    AlertDialog(
        onDismissRequest = { onIntent(ImportFileIntent.CancelDiscardEdit) },
        title = { Text(stringResource(R.string.import_discard_title)) },
        text = { Text(stringResource(R.string.import_discard_body)) },
        confirmButton = {
            TextButton(onClick = { onIntent(ImportFileIntent.ConfirmDiscardEdit) }) {
                Text(stringResource(R.string.import_discard_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = { onIntent(ImportFileIntent.CancelDiscardEdit) }) {
                Text(stringResource(R.string.import_cancel))
            }
        },
    )
}

/**
 * El editor de texto plano (docs/05 §4) a pantalla completa, sobre el formato de `EditableText`: los
 * títulos como líneas `#`. Al guardar, el texto pasa a `ReviewChoices.editedText`; atrás no guarda.
 *
 * Lo escrito vive en el propio editor y solo sale al guardar: [text] es el documento entero, y
 * mandarlo al ViewModel por cada tecla copiaría cientos de miles de caracteres, los emitiría por el
 * `StateFlow` y volvería a maquetar el campo, además de mover el cursor al escribir rápido. El precio
 * es que girar la pantalla con el editor abierto empieza de nuevo, como el campo de la contraseña.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorScreen(
    text: String,
    onIntent: (ImportFileIntent) -> Unit,
) {
    var draft by remember(text) { mutableStateOf(text) }
    BackHandler { onIntent(ImportFileIntent.CloseEditor) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.import_editor_title)) },
                navigationIcon = {
                    TextButton(onClick = { onIntent(ImportFileIntent.CloseEditor) }) {
                        Text(stringResource(R.string.import_cancel))
                    }
                },
                actions = {
                    Button(
                        onClick = { onIntent(ImportFileIntent.SaveEditor(draft)) },
                        modifier = Modifier.padding(end = 8.dp),
                    ) {
                        Text(stringResource(R.string.import_editor_save))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = contentSideMargin(16.dp), vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.import_editor_help), style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text(stringResource(R.string.import_editor_field)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            )
        }
    }
}

@Preview(name = "es", locale = "es", showBackground = true, heightDp = 1400)
@Preview(
    name = "en, oscuro",
    locale = "en",
    uiMode = Configuration.UI_MODE_NIGHT_YES,
    showBackground = true,
    heightDp = 1400,
)
@Composable
private fun ReviewPreview() {
    LectioTheme(dynamicColor = false) {
        ReviewScreen(
            review = ReviewUi(
                wordCount = 1_847,
                paragraphCount = 14,
                chunkCount = 4,
                chapterCount = 2,
                suggestedGenre = TextGenre.DIVULGACION,
                difficulty = 0.58,
                inflesz = 52.3,
                qualityPercent = 61,
                qualityLow = true,
                title = "La atención",
                author = "",
                genre = TextGenre.DIVULGACION,
                genreChosen = false,
                cleaners = CleanerIds.ORDER.map { CleanerRowUi(it, enabled = true, affected = 3, hasDetails = true) },
                pendingJoins = 3,
                preview = listOf(
                    PreviewBlock.Heading("Capítulo 1", 1),
                    PreviewBlock.Paragraph("El cerebro humano puede procesar información visual con enorme rapidez."),
                ),
                edited = false,
            ),
            onIntent = {},
        )
    }
}
