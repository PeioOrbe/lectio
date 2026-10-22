package app.lectio.feature.comprehension

import androidx.annotation.StringRes
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.StepSkipReason

/*
 * Las palabras del resumen de una sesión con plan que no son de un paso (docs/07 §7.4): la línea del
 * par con sus avisos, la retención y el título de cada apartado de «Qué cambia». Como datos, igual que
 * las de `PlanSummaryTexts.kt`.
 */

private fun line(
    @StringRes res: Int,
    vararg args: Any,
) = UiLine(res, args.toList())

/**
 * La línea del par, por partes: «RSVP sin ORP 2 de 3 · con ORP 3 de 3 · los dos a 350 WPM». Recuentos y
 * no porcentajes (docs/06 §7); un lado sin medir lo dice, y uno que no se leyó dice que no
 * se hizo. El WPM, solo si los dos se leyeron ([PairSummary.wpm]).
 */
fun pairParts(pair: PairSummary): List<UiLine> = listOfNotNull(
    sideLine(
        pair.withoutOrp,
        counted = R.string.plan_pair_without,
        unmeasured = R.string.plan_pair_without_unmeasured,
        notDone = R.string.plan_pair_without_not_done,
    ),
    sideLine(
        pair.withOrp,
        counted = R.string.plan_pair_with,
        unmeasured = R.string.plan_pair_with_unmeasured,
        notDone = R.string.plan_pair_with_not_done,
    ),
    pair.wpm?.let { line(R.string.plan_pair_wpm, it) },
)

private fun sideLine(
    side: PairSide,
    @StringRes counted: Int,
    @StringRes unmeasured: Int,
    @StringRes notDone: Int,
): UiLine = when (side) {
    is PairSide.Counted -> line(counted, side.tally.correct, side.tally.total)
    PairSide.Unmeasured -> line(unmeasured)
    PairSide.NotDone -> line(notDone)
}

/**
 * Lo que hay que saber para leer el par: con tres preguntas por bloque, una diferencia no dice nada por
 * sí sola —se dice solo si hay dos recuentos que comparar—; y con un texto propio, sus preguntas son
 * automáticas y el par no cuenta para el experimento C (docs/07 §7.1, docs/06 §1). Con dos curados no se
 * afirma que cuente: eso lo decide la fase 8.
 */
fun pairNotes(pair: PairSummary): List<UiLine> {
    val bothCounted = pair.withoutOrp is PairSide.Counted && pair.withOrp is PairSide.Counted
    return listOfNotNull(
        line(R.string.plan_pair_few_items).takeIf { bothCounted },
        line(R.string.plan_pair_not_experiment).takeIf { pair.ownTexts },
    )
}

/** «Retención (RSVP): 2 de 3, a los 11 min», o por qué no se hizo. */
fun retentionLine(retention: RetentionSummary): UiLine {
    val about = retention.aboutMode?.let { modeLine(it) } ?: line(R.string.plan_reading_unknown)
    return when (retention) {
        is RetentionSummary.Measured -> {
            val tally = retention.tally
            retention.minutes?.let { line(R.string.plan_retention, about, tally.correct, tally.total, it) }
                ?: line(R.string.plan_retention_no_delay, about, tally.correct, tally.total)
        }
        is RetentionSummary.NotMeasured -> line(
            when (retention.reason) {
                StepSkipReason.NOT_ENOUGH_ITEMS -> R.string.plan_retention_not_enough
                StepSkipReason.NO_QUESTIONS -> R.string.plan_retention_no_questions
                StepSkipReason.SOURCE_NOT_DONE -> R.string.plan_retention_source
                StepSkipReason.SKIPPED_BY_READER, null -> R.string.plan_retention_not_done
            },
        )
    }
}

/** El título de un apartado de «Qué cambia»: «Palabra a palabra · textos informativos». */
fun bucketLine(change: BucketChange): UiLine = line(
    R.string.plan_bucket,
    line(
        when (change.modeFamily) {
            ModeFamily.WORD_BY_WORD -> R.string.plan_family_word_by_word
            ModeFamily.CHUNKED -> R.string.plan_family_chunked
            ModeFamily.PACED_PAGE -> R.string.plan_family_paced_page
            ModeFamily.FREE_PAGE -> R.string.plan_family_free_page
        },
    ),
    line(
        when (change.genreFamily) {
            GenreFamily.NARRATIVE -> R.string.plan_genre_narrative
            GenreFamily.INFORMATIVE -> R.string.plan_genre_informative
            GenreFamily.ARGUMENTATIVE -> R.string.plan_genre_argumentative
            GenreFamily.SPECIALIZED -> R.string.plan_genre_specialized
        },
    ),
)

/** El nombre de cada modo de docs/07 §3, con el marcapasos aparte (docs/10 §54d). */
@StringRes
internal fun modeLabel(mode: ReadingMode): Int = when (mode) {
    ReadingMode.CONVENTIONAL -> R.string.adjustment_mode_conventional
    ReadingMode.CONVENTIONAL_PACED -> R.string.adjustment_mode_conventional_paced
    ReadingMode.RSVP -> R.string.adjustment_mode_rsvp
    ReadingMode.RSVP_ORP -> R.string.adjustment_mode_rsvp_orp
    ReadingMode.CHUNKED -> R.string.adjustment_mode_chunked
    ReadingMode.GUIDED_FIXATIONS -> R.string.adjustment_mode_guided
    ReadingMode.PERIPHERAL_DRILL -> R.string.adjustment_mode_peripheral
    ReadingMode.SPEED_TEST -> R.string.adjustment_mode_speed_test
    ReadingMode.COMPREHENSION_TEST -> R.string.adjustment_mode_comprehension_test
    ReadingMode.ADAPTIVE -> R.string.adjustment_mode_adaptive
    ReadingMode.SKIMMING -> R.string.adjustment_mode_skimming
    // ningún plan lee en páginas (G576): el nombre está para que un modo nuevo no compile sin el suyo
    ReadingMode.COMFORT -> R.string.adjustment_mode_comfort
}
