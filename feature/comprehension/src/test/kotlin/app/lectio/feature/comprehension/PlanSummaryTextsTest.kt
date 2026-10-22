package app.lectio.feature.comprehension

import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DrillType
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.StepSkipReason
import app.lectio.core.ui.text.DrillThresholdBound
import app.lectio.core.ui.text.DrillThresholdKind
import app.lectio.core.ui.text.DrillThresholdLabel
import io.kotest.assertions.withClue
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.Exhaustive
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import io.kotest.property.exhaustive.enum

/**
 * Lo que dice el resumen de una sesión con plan de cada paso, del par, de la retención y de cada bucket
 * (docs/07 §7.4), como datos: qué cadena y con qué números. Sobre todo, la regla 2 de CLAUDE.md: el WPM
 * de una lectura sale solo al lado de su comprensión, y el umbral de las columnas nunca en WPM.
 */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que es donde va la semilla
class PlanSummaryTextsTest : StringSpec({

    val wpmLine = R.string.plan_step_wpm

    "cada modo se llama distinto, también la lectura en páginas (G576)" {
        // Ningún plan lee en páginas; el nombre está para que no se lea como otro modo si llegara uno.
        val labels = ReadingMode.entries.map { modeLabel(it) }
        labels.distinct() shouldHaveSize labels.size
        modeLabel(ReadingMode.COMFORT) shouldBe R.string.adjustment_mode_comfort
    }

    "la cabecera dice la clase de sesión y el nivel" {
        planHeaderLine(SessionPlanKind.FULL, 3) shouldBe
            UiLine(R.string.plan_header_level, listOf(UiLine(R.string.plan_kind_full), 3))
        planHeaderLine(SessionPlanKind.SHORT, null) shouldBe UiLine(R.string.plan_kind_short)
        planHeaderLine(SessionPlanKind.BASELINE, null) shouldBe UiLine(R.string.plan_kind_baseline)
    }

    "una lectura medida da su WPM y su comprensión, juntos: «350 WPM · 2 de 3»" {
        val step = StepSummary.Reading(
            index = 3,
            kind = BlockKind.RSVP,
            mode = ReadingMode.RSVP,
            forLevel = false,
            result = ReadingResult.Measured(350, ComprehensionShown.Count(AnswerTally(2, 3))),
            excluded = false,
        )
        stepTitleLine(step) shouldBe UiLine(I18nR.string.plan_step_name_rsvp)
        stepDetailParts(step) shouldContainExactly listOf(
            UiLine(wpmLine, listOf(350)),
            UiLine(R.string.plan_comprehension_count, listOf(2, 3)),
        )
    }

    "regla 2: el WPM de una lectura sale si y solo si sale su comprensión" {
        checkAll(
            PropTestConfig(seed = SEED),
            Arb.enum<ReadingMode>(),
            Arb.int(1..900),
            Arb.double(0.0..1.0, includeNaNs = false).orNull(0.3),
            Arb.boolean(),
            Arb.enum<ResultKind>(),
        ) { mode, wpm, raw, excluded, kind ->
            val result = when (kind) {
                ResultKind.NOT_DONE -> ReadingResult.NotDone
                ResultKind.INCOMPLETE -> ReadingResult.Incomplete
                ResultKind.NO_QUESTIONS -> ReadingResult.NoQuestions
                ResultKind.UNMEASURED -> ReadingResult.Unmeasured(UnmeasuredWhy.NOTHING_SCORED)
                ResultKind.MEASURED -> ReadingResult.Measured(
                    wpm,
                    raw?.let { ComprehensionShown.Percent(it) } ?: ComprehensionShown.Count(AnswerTally(1, 3)),
                )
            }
            val parts =
                stepDetailParts(StepSummary.Reading(0, BlockKind.RSVP, mode, forLevel = false, result, excluded))
            val showsWpm = parts.any { it.res == wpmLine }
            val showsComprehension = parts.any {
                it.res == R.string.plan_comprehension_percent || it.res == R.string.plan_comprehension_count
            }
            showsWpm shouldBe showsComprehension
            showsWpm shouldBe (kind == ResultKind.MEASURED)
        }
    }

    "una lectura sin medir dice por qué, sin WPM" {
        fun parts(result: ReadingResult) = stepDetailParts(
            StepSummary.Reading(1, BlockKind.FIXATION, ReadingMode.GUIDED_FIXATIONS, false, result, false),
        )
        parts(ReadingResult.NoQuestions) shouldContainExactly listOf(UiLine(R.string.plan_step_no_questions))
        withClue("y cada motivo lleva su frase: el «sin medir» a secas no decía qué arreglar") {
            UnmeasuredWhy.entries.map { why -> parts(ReadingResult.Unmeasured(why)).single() }
                .distinct() shouldHaveSize UnmeasuredWhy.entries.size
        }
        parts(ReadingResult.Unmeasured(UnmeasuredWhy.NO_QUALITY_A)) shouldContainExactly
            listOf(UiLine(R.string.plan_step_unmeasured_no_quality_a))
        parts(ReadingResult.Incomplete) shouldContainExactly listOf(UiLine(R.string.plan_step_incomplete))
        parts(ReadingResult.NotDone) shouldContainExactly listOf(UiLine(R.string.plan_step_not_done))
    }

    "el texto del nivel se nombra como tal, y una lectura fuera del análisis lo dice" {
        val step = StepSummary.Reading(
            8,
            BlockKind.REAL_TEXT,
            ReadingMode.GUIDED_FIXATIONS,
            forLevel = true,
            ReadingResult.Measured(298, ComprehensionShown.Percent(0.83)),
            excluded = true,
        )
        stepTitleLine(step) shouldBe UiLine(I18nR.string.plan_step_name_level_text)
        stepDetailParts(step) shouldContainExactly listOf(
            UiLine(wpmLine, listOf(298)),
            UiLine(R.string.plan_comprehension_percent, listOf(83)),
            UiLine(R.string.plan_step_excluded),
        )
    }

    "el paso de grupos se llama por lo que presenta: con una palabra por fijación, palabra a palabra" {
        // D3 del emulador: se llamaba «Grupos de 1 palabra» en Entrenar, «Lectura por grupos» en el
        // anfitrión y «RSVP» aquí. El nombre sale ya de planStepName, uno para las tres pantallas.
        fun title(words: Int) = stepTitleLine(
            StepSummary.Reading(
                index = 7,
                kind = BlockKind.CHUNKED,
                mode = if (words <= 1) ReadingMode.RSVP else ReadingMode.CHUNKED,
                forLevel = false,
                result = ReadingResult.NoQuestions,
                excluded = false,
                wordsPerFixation = words,
            ),
        )
        title(1) shouldBe UiLine(I18nR.string.plan_step_name_word_by_word)
        title(3) shouldBe UiLine(I18nR.string.plan_step_name_chunked, listOf(3))
    }

    "el calentamiento, hecho o saltado" {
        stepDetailParts(StepSummary.Warmup(0, done = true)) shouldContainExactly listOf(UiLine(R.string.plan_step_done))
        stepDetailParts(StepSummary.Warmup(0, done = false)) shouldContainExactly
            listOf(UiLine(R.string.plan_step_skipped))
    }

    "un ejercicio: su nombre con su nivel y su umbral en su unidad; si no contó, se dice" {
        val done = ExerciseResult.Done(
            levelName = "B",
            threshold = DrillThresholdLabel(DrillThresholdKind.DEGREES, 5.5, DrillThresholdBound.AT_LEAST),
            counts = false,
        )
        val step = StepSummary.Exercise(2, DrillType.VISUAL_FIELD, done, excluded = false)

        stepTitleLine(step) shouldBe
            UiLine(R.string.plan_step_exercise_level, listOf(UiLine(I18nR.string.drill_type_visual_field), "B"))
        stepDetailParts(step) shouldContainExactly listOf(
            UiLine(
                R.string.plan_step_threshold,
                listOf(
                    UiLine(
                        I18nR.string.drill_threshold_at_least,
                        listOf(UiLine(I18nR.string.drill_threshold_degrees, listOf(5.5))),
                    ),
                ),
            ),
            UiLine(R.string.plan_step_not_counted),
        )
        stepDetailParts(StepSummary.Exercise(2, DrillType.VISUAL_FIELD, ExerciseResult.NotDone, excluded = false))
            .shouldContainExactly(listOf(UiLine(R.string.plan_step_not_done)))
        withClue("hecho con el ahorro de batería: su umbral y que quedó fuera del análisis, como una lectura") {
            stepDetailParts(StepSummary.Exercise(2, DrillType.VISUAL_FIELD, done.copy(counts = true), excluded = true))
                .last() shouldBe UiLine(R.string.plan_step_excluded)
        }
    }

    "el umbral de las columnas va en milisegundos por salto y entero: nunca en WPM (regla 2)" {
        thresholdLine(DrillThresholdLabel(DrillThresholdKind.JUMP_MS, 216.7)) shouldBe
            UiLine(I18nR.string.drill_threshold_jump_ms, listOf(217))
        thresholdLine(DrillThresholdLabel(DrillThresholdKind.EXPOSURE_MS, 16.7, DrillThresholdBound.AT_MOST)) shouldBe
            UiLine(I18nR.string.drill_threshold_at_most, listOf(UiLine(I18nR.string.drill_threshold_ms, listOf(17))))
        thresholdLine(DrillThresholdLabel(DrillThresholdKind.DIGITS, null)) shouldBe
            UiLine(I18nR.string.drill_threshold_none)
    }

    "el par en recuentos, con el WPM que comparten; un lado sin medir lo dice, y uno que no se leyó, también" {
        pairParts(bothCounted) shouldContainExactly listOf(
            UiLine(R.string.plan_pair_without, listOf(2, 3)),
            UiLine(R.string.plan_pair_with, listOf(3, 3)),
            UiLine(R.string.plan_pair_wpm, listOf(350)),
        )
        pairParts(bothCounted.copy(withoutOrp = PairSide.Unmeasured)) shouldContainExactly listOf(
            UiLine(R.string.plan_pair_without_unmeasured),
            UiLine(R.string.plan_pair_with, listOf(3, 3)),
            UiLine(R.string.plan_pair_wpm, listOf(350)),
        )
        withClue("un lado que no se leyó no se hizo, como dice la lista de pasos; y sin WPM, que no tiene") {
            pairParts(bothCounted.copy(withOrp = PairSide.NotDone, wpm = null)) shouldContainExactly listOf(
                UiLine(R.string.plan_pair_without, listOf(2, 3)),
                UiLine(R.string.plan_pair_with_not_done),
            )
            pairParts(bothCounted.copy(withoutOrp = PairSide.NotDone, wpm = null)).first() shouldBe
                UiLine(R.string.plan_pair_without_not_done)
        }
    }

    "el par se lee con su aviso: tres ítems no deciden nada, y con textos propios no cuenta para el experimento C" {
        val own = pairNotes(bothCounted)
        own shouldContain UiLine(R.string.plan_pair_few_items)
        own shouldContain UiLine(R.string.plan_pair_not_experiment)
        withClue("con dos curados no se afirma que cuente: solo se calla lo que no se sabe") {
            pairNotes(bothCounted.copy(ownTexts = false)) shouldNotContain UiLine(R.string.plan_pair_not_experiment)
        }
        withClue("con un solo recuento no hay diferencia entre los dos de la que avisar") {
            pairNotes(bothCounted.copy(withOrp = PairSide.NotDone, wpm = null)) shouldNotContain
                UiLine(R.string.plan_pair_few_items)
            pairNotes(bothCounted.copy(withOrp = PairSide.Unmeasured)) shouldNotContain
                UiLine(R.string.plan_pair_few_items)
        }
    }

    "la retención: «Retención (RSVP): 2 de 3, a los 11 min», o por qué no se hizo" {
        retentionLine(RetentionSummary.Measured(ReadingMode.RSVP, AnswerTally(2, 3), 11)) shouldBe
            UiLine(R.string.plan_retention, listOf(UiLine(R.string.adjustment_mode_rsvp), 2, 3, 11L))
        retentionLine(RetentionSummary.Measured(ReadingMode.RSVP_ORP, AnswerTally(3, 3), null)) shouldBe
            UiLine(R.string.plan_retention_no_delay, listOf(UiLine(R.string.adjustment_mode_rsvp_orp), 3, 3))
        mapOf(
            StepSkipReason.NOT_ENOUGH_ITEMS to R.string.plan_retention_not_enough,
            StepSkipReason.NO_QUESTIONS to R.string.plan_retention_no_questions,
            StepSkipReason.SOURCE_NOT_DONE to R.string.plan_retention_source,
            StepSkipReason.SKIPPED_BY_READER to R.string.plan_retention_not_done,
            null to R.string.plan_retention_not_done,
        ).forEach { (reason, res) ->
            retentionLine(RetentionSummary.NotMeasured(ReadingMode.RSVP, reason)) shouldBe UiLine(res)
        }
    }

    "cada apartado de «Qué cambia» se titula con su familia de modo y la de género" {
        val change = BucketChange(ModeFamily.WORD_BY_WORD, GenreFamily.INFORMATIVE, targetChange())
        bucketLine(change) shouldBe UiLine(
            R.string.plan_bucket,
            listOf(UiLine(R.string.plan_family_word_by_word), UiLine(R.string.plan_genre_informative)),
        )
        checkAll(Exhaustive.enum<ModeFamily>(), Exhaustive.enum<GenreFamily>()) { mode, genre ->
            bucketLine(BucketChange(mode, genre, targetChange())).args.size shouldBe 2
        }
    }
}) {
    /** Lo que puede decir un paso de lectura, para recorrerlo entero. */
    enum class ResultKind { NOT_DONE, INCOMPLETE, NO_QUESTIONS, UNMEASURED, MEASURED }
}

private const val SEED = 20_260_924L

/** El par de la completa medido: 2 de 3 sin ORP y 3 de 3 con ORP, los dos a 350 WPM, con textos propios. */
private val bothCounted = PairSummary(
    withoutOrp = PairSide.Counted(AnswerTally(2, 3)),
    withOrp = PairSide.Counted(AnswerTally(3, 3)),
    wpm = 350,
    ownTexts = true,
)

private fun targetChange() = targetChangeOf(
    PlanFixtures.adjustment(app.lectio.engine.adaptive.AdjustmentReason.RULE_HOLD, 300, 300),
    PlanFixtures.snapshot,
    observationCount = 2,
)
