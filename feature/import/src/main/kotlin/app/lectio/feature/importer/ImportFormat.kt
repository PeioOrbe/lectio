package app.lectio.feature.importer

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import app.lectio.engine.ingest.CleanerIds
import java.text.NumberFormat
import java.util.Locale

/*
 * Cifras y nombres de la importación, en el idioma de la interfaz: «1.847 palabras» y «0,58» en
 * español, «1,847 words» y «0.58» en inglés.
 */

@Composable
@ReadOnlyComposable
internal fun uiLocale(): Locale = LocalConfiguration.current.locales[0]

internal fun formatCount(
    value: Int,
    locale: Locale,
): String = NumberFormat.getIntegerInstance(locale).format(value)

/**
 * Dos decimales: la dificultad compuesta es una proporción de 0 a 1 y así la escribe docs/05 §4.
 *
 * La calidad de la extracción ya no pasa por aquí: se dice en porcentaje entero, como en la ficha
 * del texto (`extractionQualityPercent`, en :core:ui).
 */
internal fun formatRatio(
    value: Double,
    locale: Locale,
): String = String.format(locale, "%.2f", value)

/** El nombre de cada limpiador (docs/05 §3): el motor no tiene cadenas de interfaz (`TextCleaner`). */
@StringRes
internal fun cleanerName(id: String): Int? = when (id) {
    CleanerIds.NORMALIZE -> R.string.import_cleaner_normalize
    CleanerIds.HEADERS_FOOTERS -> R.string.import_cleaner_headers_footers
    CleanerIds.PAGE_NUMBERS -> R.string.import_cleaner_page_numbers
    CleanerIds.COLUMNS -> R.string.import_cleaner_columns
    CleanerIds.FOOTNOTES -> R.string.import_cleaner_footnotes
    CleanerIds.HEADINGS -> R.string.import_cleaner_headings
    CleanerIds.BIBLIOGRAPHY -> R.string.import_cleaner_bibliography
    CleanerIds.HYPHENATION -> R.string.import_cleaner_hyphenation
    CleanerIds.PARAGRAPHS -> R.string.import_cleaner_paragraphs
    else -> null
}

/**
 * Qué cuenta la cifra de cada limpiador (`CleanResult.affected`): líneas corregidas, lo eliminado,
 * páginas reordenadas, notas y llamadas separadas, títulos, líneas de bibliografía, uniones
 * aplicadas y saltos de línea convertidos en espacio.
 */
@PluralsRes
internal fun cleanerCount(id: String): Int? = when (id) {
    CleanerIds.NORMALIZE -> R.plurals.import_cleaner_normalize_count
    CleanerIds.HEADERS_FOOTERS, CleanerIds.PAGE_NUMBERS -> R.plurals.import_cleaner_removed_count
    CleanerIds.COLUMNS -> R.plurals.import_cleaner_columns_count
    CleanerIds.FOOTNOTES -> R.plurals.import_cleaner_footnotes_count
    CleanerIds.HEADINGS -> R.plurals.import_cleaner_headings_count
    CleanerIds.BIBLIOGRAPHY -> R.plurals.import_cleaner_bibliography_count
    CleanerIds.HYPHENATION -> R.plurals.import_cleaner_hyphenation_count
    CleanerIds.PARAGRAPHS -> R.plurals.import_cleaner_paragraphs_count
    else -> null
}

/** Lo que conviene saber de lo que un limpiador aparta: que no se pierde (docs/10 §63b, §64b, §65b). */
@StringRes
internal fun removedNote(id: String): Int? = when (id) {
    CleanerIds.FOOTNOTES -> R.string.import_removed_note_footnotes
    CleanerIds.HEADINGS -> R.string.import_removed_note_headings
    CleanerIds.BIBLIOGRAPHY -> R.string.import_removed_note_bibliography
    else -> null
}

@StringRes
internal fun infleszLabel(band: InfleszBand): Int = when (band) {
    InfleszBand.VERY_HARD -> R.string.import_inflesz_very_hard
    InfleszBand.SOMEWHAT_HARD -> R.string.import_inflesz_somewhat_hard
    InfleszBand.NORMAL -> R.string.import_inflesz_normal
    InfleszBand.FAIRLY_EASY -> R.string.import_inflesz_fairly_easy
    InfleszBand.VERY_EASY -> R.string.import_inflesz_very_easy
}

/**
 * El aviso breve al abrir el lector con un texto que ya estaba (docs/05 §6), o con uno guardado sin su formato
 * o su portada (B26).
 */
@StringRes
internal fun noticeText(notice: ImportNotice): Int = when (notice) {
    ImportNotice.ALREADY_IN_LIBRARY -> R.string.import_notice_already
    ImportNotice.RESTORED -> R.string.import_notice_restored
    ImportNotice.ASSETS_NOT_SAVED -> R.string.import_notice_assets_not_saved
}
