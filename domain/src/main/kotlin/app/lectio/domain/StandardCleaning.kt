package app.lectio.domain

import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.CleaningPipeline
import app.lectio.engine.ingest.cleaners.BibliographyCleaner
import app.lectio.engine.ingest.cleaners.ColumnCleaner
import app.lectio.engine.ingest.cleaners.FootnoteCleaner
import app.lectio.engine.ingest.cleaners.HeadingCleaner
import app.lectio.engine.ingest.cleaners.HyphenLexicon
import app.lectio.engine.ingest.cleaners.HyphenationCleaner
import app.lectio.engine.ingest.cleaners.NormalizeCleaner
import app.lectio.engine.ingest.cleaners.PageNumberCleaner
import app.lectio.engine.ingest.cleaners.ParagraphCleaner
import app.lectio.engine.ingest.cleaners.RepeatedHeaderFooterCleaner
import app.lectio.engine.ingest.cleaners.SyllablePlausibility
import app.lectio.engine.tokenizer.Lexicon
import app.lectio.engine.tokenizer.SpanishSyllables

/**
 * La cadena de limpiadores de docs/05 §3 tal como la usa la app, en el orden de [CleanerIds.ORDER].
 * Aquí se conectan las dos consultas que el motor de la ingesta deja abiertas: si una forma está en
 * la lista de frecuencias ([Lexicon.contains]) y si una unión es una palabra española plausible
 * ([SpanishSyllables.isPlausible], hueco H6).
 */
object StandardCleaning {
    fun pipeline(
        lexicon: Lexicon,
        hyphenDecisions: Map<String, Boolean> = emptyMap(),
    ): CleaningPipeline = CleaningPipeline(
        listOf(
            NormalizeCleaner(),
            RepeatedHeaderFooterCleaner(),
            PageNumberCleaner(),
            ColumnCleaner(),
            FootnoteCleaner(),
            HeadingCleaner(),
            BibliographyCleaner(),
            HyphenationCleaner(
                lexicon = HyphenLexicon(lexicon::contains),
                plausibility = SyllablePlausibility(SpanishSyllables::isPlausible),
                decisions = hyphenDecisions,
            ),
            ParagraphCleaner(),
        ),
    ).also { check(it.ids == CleanerIds.ORDER) { "la cadena no sigue CleanerIds.ORDER: ${it.ids}" } }
}
