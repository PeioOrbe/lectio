package app.lectio.feature.comprehension

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillType
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepSkipReason
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.core.ui.text.DrillThresholdBound
import app.lectio.core.ui.text.DrillThresholdKind
import app.lectio.core.ui.text.DrillThresholdLabel
import app.lectio.engine.adaptive.AdjustmentReason
import app.lectio.engine.drills.staircase.Censoring
import app.lectio.feature.comprehension.PlanFixtures.fullSources
import app.lectio.feature.comprehension.PlanFixtures.fullSteps
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

/**
 * De lo que dejaron los pasos de una sesión con plan a lo que su resumen enseña (docs/07 §7.4,
 * docs/fase-6-diseno.md §3–§5): qué pasos salen y cómo, cuándo una lectura enseña su WPM (solo con su
 * comprensión: regla 2), el par en recuentos, la retención con su retraso real, un «Qué cambia» por
 * bucket con los umbrales con que se leyó en él, y los ejercicios con su umbral o su límite.
 */
class PlanSummaryTest : StringSpec({

    "la completa enseña sus pasos en orden, sin las preguntas, que son la comprensión de su lectura" {
        val state = planReadyStateOf(fullSources())

        state.kind shouldBe SessionPlanKind.FULL
        state.levelId shouldBe 3
        state.steps.map { it.index } shouldContainExactly listOf(0, 1, 2, 3, 5, 7, 8)
        state.steps[0] shouldBe StepSummary.Warmup(0, done = false)
    }

    "una lectura sin preguntas dice que no se midió, y su WPM no sale (regla 2)" {
        val steps = planReadyStateOf(fullSources()).steps.filterIsInstance<StepSummary.Reading>()

        withClue("las fijaciones y los grupos de la completa leen al objetivo y no preguntan") {
            steps.single { it.index == 1 }.result shouldBe ReadingResult.NoQuestions
            steps.single { it.index == 7 }.result shouldBe ReadingResult.NoQuestions
        }
    }

    "el par sale en recuentos, «2 de 3», y el texto del nivel en porcentaje, con seis ítems" {
        val readings = planReadyStateOf(fullSources()).steps.filterIsInstance<StepSummary.Reading>()

        readings.single { it.index == 3 }.result shouldBe
            ReadingResult.Measured(350, ComprehensionShown.Count(AnswerTally(2, 3)))
        readings.single { it.index == 5 }.result shouldBe
            ReadingResult.Measured(350, ComprehensionShown.Count(AnswerTally(3, 3)))
        readings.single { it.index == 8 }.let {
            it.forLevel shouldBe true
            it.result shouldBe ReadingResult.Measured(298, ComprehensionShown.Percent(0.83))
        }
    }

    "la línea del par: los dos recuentos, el WPM que comparten y que no cuenta para el experimento C" {
        val pair = planReadyStateOf(fullSources()).pair.shouldNotBeNull()

        pair shouldBe PairSummary(
            withoutOrp = PairSide.Counted(AnswerTally(2, 3)),
            withOrp = PairSide.Counted(AnswerTally(3, 3)),
            wpm = 350,
            ownTexts = true,
        )
    }

    "con los dos textos del corpus, el par no dice que no cuenta para el experimento" {
        val curated = mapOf(
            "own" to PlanFixtures.text("own", "Curado", TextSource.CURATED),
            "level" to PlanFixtures.text("level", "El suelo que baja"),
        )
        planReadyStateOf(fullSources(texts = curated)).pair.shouldNotBeNull().ownTexts shouldBe false
        withClue("un texto que no se encuentra no se da por curado") {
            planReadyStateOf(fullSources(texts = emptyMap())).pair.shouldNotBeNull().ownTexts shouldBe true
        }
    }

    "un lado del par leído y sin medir no enseña sus respuestas en recuento: lo dice el paso, no las respuestas" {
        fun withOrp(change: (SessionStepRecord) -> SessionStepRecord) =
            fullSteps().map { if (it.stepIndex == 5) change(it) else it }
        val unscored = withOrp { it.copy(comprehension = null, comprehensionCorrected = null, effectiveWpm = null) }
        val halfRead = withOrp { it.copy(completed = false, comprehension = null, comprehensionCorrected = null) }
        listOf(unscored, halfRead).forEach { steps ->
            withClue("sus tres respuestas siguen en las fuentes: si salen «3 de 3», no se miró el paso") {
                val pair = planReadyStateOf(fullSources(steps = steps)).pair.shouldNotBeNull()
                pair.withoutOrp shouldBe PairSide.Counted(AnswerTally(2, 3))
                pair.withOrp shouldBe PairSide.Unmeasured
            }
        }
    }

    "«los dos a N WPM» solo si los dos del par se leyeron enteros" {
        val steps = fullSteps().map {
            when (it.stepIndex) {
                5 -> it.copy(
                    status = StepStatus.PENDING,
                    startedAt = null,
                    completedAt = null,
                    completed = false,
                    comprehension = null,
                    comprehensionCorrected = null,
                    effectiveWpm = null,
                )
                6 -> it.copy(status = StepStatus.PENDING)
                else -> it
            }
        }
        val pair = planReadyStateOf(fullSources(steps = steps, immediate = PlanFixtures.fullImmediate - 5))
            .pair.shouldNotBeNull()

        withClue("el RSVP con ORP no se leyó: no se leyó a 350 WPM") { pair.wpm.shouldBeNull() }
        withClue("y dice que no se hizo, como la lista de pasos, no que no se midió") {
            pair.withOrp shouldBe PairSide.NotDone
        }
        pair.withoutOrp shouldBe PairSide.Counted(AnswerTally(2, 3))
    }

    "si no se leyó ninguno de los dos, no hay línea del par: la lista de pasos ya dice que no se hicieron" {
        val steps = fullSteps().map {
            if (it.stepIndex == 3 || it.stepIndex == 5) {
                it.copy(
                    status = StepStatus.PENDING,
                    startedAt = null,
                    completedAt = null,
                    completed = false,
                    comprehension = null,
                    comprehensionCorrected = null,
                    effectiveWpm = null,
                )
            } else {
                it
            }
        }
        val immediate = mapOf(8 to PlanFixtures.scoring(5, 6))

        planReadyStateOf(fullSources(steps = steps, immediate = immediate, retention = emptyList())).pair.shouldBeNull()
    }

    "la retención es del primero del par, en recuento, con los minutos reales redondeados" {
        val retention = planReadyStateOf(fullSources()).retention

        retention shouldBe RetentionSummary.Measured(ReadingMode.RSVP, AnswerTally(2, 3), minutes = 11)
    }

    "una retención saltada dice por qué" {
        val steps = fullSteps().map {
            if (it.stepIndex == 10) {
                it.copy(
                    status = StepStatus.SKIPPED,
                    skipReason = StepSkipReason.NOT_ENOUGH_ITEMS,
                    questionIds = emptyList(),
                )
            } else {
                it
            }
        }
        planReadyStateOf(fullSources(steps = steps, retention = emptyList())).retention shouldBe
            RetentionSummary.NotMeasured(ReadingMode.RSVP, StepSkipReason.NOT_ENOUGH_ITEMS)
    }

    "el campo visual contra su tope es un límite, «≥ 5,5°», y no un número" {
        val exercise = planReadyStateOf(fullSources()).steps.filterIsInstance<StepSummary.Exercise>().single()

        exercise.type shouldBe DrillType.VISUAL_FIELD
        exercise.result shouldBe ExerciseResult.Done(
            levelName = "B",
            threshold = DrillThresholdLabel(DrillThresholdKind.DEGREES, 5.5, DrillThresholdBound.AT_LEAST),
            counts = true,
        )
    }

    "una pasada con el timing no válido se enseña y se dice que no cuenta" {
        val state = planReadyStateOf(fullSources(drills = listOf(PlanFixtures.visualField(timingValid = false))))
        val exercise = state.steps.filterIsInstance<StepSummary.Exercise>().single()

        exercise.result.shouldBeInstanceOf<ExerciseResult.Done>().counts shouldBe false
    }

    "un ejercicio hecho con el ahorro de batería dice que quedó fuera del análisis, como una lectura" {
        // RecordDrillRun deja el paso fuera del análisis si la pasada no cuenta o con el ahorro de
        // batería activo (docs/10 §106d); la pasada, que no guarda el ahorro, cuenta igual
        fun exercise(
            excluded: Boolean,
            timingValid: Boolean = true,
        ): StepSummary.Exercise {
            val steps = fullSteps().map { if (it.stepIndex == 2) it.copy(excludedFromAnalysis = excluded) else it }
            val drills = listOf(PlanFixtures.visualField(timingValid = timingValid))
            return planReadyStateOf(fullSources(steps = steps, drills = drills))
                .steps.filterIsInstance<StepSummary.Exercise>().single()
        }

        stepDetailParts(exercise(excluded = true)) shouldContain UiLine(R.string.plan_step_excluded)
        stepDetailParts(exercise(excluded = false)) shouldNotContain UiLine(R.string.plan_step_excluded)
        withClue("una pasada que no cuenta ya dice por qué: no se añade «fuera del análisis»") {
            stepDetailParts(exercise(excluded = true, timingValid = false)).let {
                it shouldContain UiLine(R.string.plan_step_not_counted)
                it shouldNotContain UiLine(R.string.plan_step_excluded)
            }
        }
    }

    "cada ejercicio enseña su propia pasada, no la última de la sesión" {
        // la línea base hace dos ejercicios (docs/fase-6-diseno.md §3.3)
        val steps = listOf(
            PlanFixtures.warmup(skipped = false),
            PlanFixtures.drill(1, DrillType.VISUAL_FIELD),
            PlanFixtures.drill(2, DrillType.COLUMN_SWITCH),
        )
        val state = planReadyStateOf(
            fullSources(
                steps = steps,
                session = PlanFixtures.session(kind = SessionPlanKind.BASELINE, levelId = null),
                immediate = emptyMap(),
                retention = emptyList(),
                drills = listOf(PlanFixtures.visualField(index = 1), PlanFixtures.columns(index = 2)),
            ),
        )

        state.steps.filterIsInstance<StepSummary.Exercise>().map { it.type to it.result } shouldContainExactly listOf(
            DrillType.VISUAL_FIELD to ExerciseResult.Done(
                levelName = "B",
                threshold = DrillThresholdLabel(DrillThresholdKind.DEGREES, 5.5, DrillThresholdBound.AT_LEAST),
                counts = true,
            ),
            DrillType.COLUMN_SWITCH to ExerciseResult.Done(
                levelName = "1",
                threshold = DrillThresholdLabel(DrillThresholdKind.JUMP_MS, 216.7),
                counts = true,
            ),
        )
    }

    "un ejercicio que no se hizo lo dice" {
        val steps = fullSteps().map { if (it.stepIndex == 2) it.copy(status = StepStatus.PENDING) else it }
        planReadyStateOf(fullSources(steps = steps, drills = emptyList()))
            .steps.filterIsInstance<StepSummary.Exercise>().single().result shouldBe ExerciseResult.NotDone
    }

    "el texto del nivel es la lectura principal, con los tres números de docs/10 §123" {
        val principal = planReadyStateOf(fullSources()).principal.shouldNotBeNull()

        principal.title shouldBe "El suelo que baja"
        principal.mode shouldBe ReadingMode.GUIDED_FIXATIONS
        principal.figures.achievedWpm shouldBe 298.0
        principal.figures.comprehensionRaw shouldBe 0.83
    }

    "sin comprensión en el texto del nivel no hay lectura principal: su velocidad no es un resultado" {
        val steps = fullSteps().map {
            if (it.forLevel) it.copy(comprehension = null, comprehensionCorrected = null, effectiveWpm = null) else it
        }
        val state = planReadyStateOf(fullSources(steps = steps))

        state.principal.shouldBeNull()
        state.steps.filterIsInstance<StepSummary.Reading>().single { it.forLevel }.result shouldBe
            ReadingResult.Unmeasured(UnmeasuredWhy.NOTHING_SCORED)
    }

    "una lectura sin medir dice por qué: el estado y el motivo de su paso de preguntas" {
        fun whyOfLevel(
            test: SessionStepRecord,
            session: SessionRecord = PlanFixtures.session(),
        ): UnmeasuredWhy {
            val steps = PlanFixtures.fullSteps().map {
                when {
                    it.forLevel -> it.copy(comprehension = null, comprehensionCorrected = null, effectiveWpm = null)
                    it.stepIndex == 9 -> test
                    else -> it
                }
            }
            val reading = planReadyStateOf(fullSources(steps = steps, session = session))
                .steps.filterIsInstance<StepSummary.Reading>().single { it.forLevel }
            return reading.result.shouldBeInstanceOf<ReadingResult.Unmeasured>().why
        }

        val test = PlanFixtures.questions(9, about = 8, count = 6)
        whyOfLevel(test.copy(status = StepStatus.PENDING)) shouldBe UnmeasuredWhy.NOT_ANSWERED
        whyOfLevel(
            test.copy(status = StepStatus.SKIPPED, skipReason = StepSkipReason.SKIPPED_BY_READER),
        ) shouldBe UnmeasuredWhy.SKIPPED
        whyOfLevel(
            test.copy(status = StepStatus.SKIPPED, skipReason = StepSkipReason.NO_QUESTIONS),
        ) shouldBe UnmeasuredWhy.NO_QUESTIONS
        withClue("en una medida comparable no hay generador que supla: lo que falta es una variante de calidad A") {
            whyOfLevel(
                test.copy(status = StepStatus.SKIPPED, skipReason = StepSkipReason.NO_QUESTIONS),
                session = PlanFixtures.session(kind = SessionPlanKind.BASELINE, levelId = null),
            ) shouldBe UnmeasuredWhy.NO_QUALITY_A
        }
    }

    "una lectura a medias no se midió, y una que no se hizo tampoco" {
        val steps = fullSteps().map {
            when (it.stepIndex) {
                3 -> it.copy(completed = false, comprehension = null)
                5 -> it.copy(status = StepStatus.PENDING, comprehension = null)
                else -> it
            }
        }
        val readings = planReadyStateOf(fullSources(steps = steps)).steps.filterIsInstance<StepSummary.Reading>()

        readings.single { it.index == 3 }.result shouldBe ReadingResult.Incomplete
        readings.single { it.index == 5 }.result shouldBe ReadingResult.NotDone
    }

    "una lectura medida pero fuera del análisis lo dice; una sin medir no necesita decirlo" {
        val steps = fullSteps().map { if (it.stepIndex == 8) it.copy(excludedFromAnalysis = true) else it }
        val readings = planReadyStateOf(fullSources(steps = steps)).steps.filterIsInstance<StepSummary.Reading>()

        readings.single { it.index == 8 }.excluded shouldBe true
        withClue("las fijaciones quedan fuera del análisis por no tener comprensión: no es una exclusión que contar") {
            readings.single { it.index == 1 }.excluded shouldBe false
        }
    }

    "«Qué cambia» tiene un apartado por bucket, en el orden del cierre, con su «llevas n»" {
        val changes = planReadyStateOf(fullSources()).changes

        changes.map { it.modeFamily to it.genreFamily } shouldContainExactly listOf(
            ModeFamily.WORD_BY_WORD to GenreFamily.INFORMATIVE,
            ModeFamily.PACED_PAGE to GenreFamily.INFORMATIVE,
        )
        changes.map { it.change.reason } shouldContainExactly
            listOf(AdjustmentReason.RULE_HOLD, AdjustmentReason.RULE_INCREASE)
        changes.map { it.change.observationCount } shouldContainExactly listOf(4, 7)
    }

    "cada bucket se explica con los umbrales de la configuración con que se leyó en él" {
        val stricter = SessionConfigSnapshot.of(UserPreferences(comprehensionIncreaseThreshold = 0.95), "NONE", null)
        val changes = planReadyStateOf(fullSources(steps = fullSteps(pairConfig = stricter))).changes

        changes[0].change.thresholds.increaseThreshold shouldBe 0.95
        changes[1].change.thresholds.increaseThreshold shouldBe PlanFixtures.snapshot.comprehensionIncreaseThreshold
    }

    "la corta: su ejercicio rotatorio, el texto del nivel con cuatro preguntas en porcentaje, sin par ni retención" {
        val steps = listOf(
            PlanFixtures.warmup(skipped = false),
            PlanFixtures.drill(1, DrillType.ODD_ONE_OUT),
            PlanFixtures.reading(
                2,
                BlockKind.REAL_TEXT,
                ReadingMode.GUIDED_FIXATIONS,
                textId = "level",
                wpm = 300.0,
                comprehension = 0.75,
                forLevel = true,
            ),
            PlanFixtures.questions(3, about = 2, count = 4),
        )
        val state = planReadyStateOf(
            fullSources(
                steps = steps,
                session = PlanFixtures.session(kind = SessionPlanKind.SHORT),
                immediate = mapOf(2 to PlanFixtures.scoring(3, 4)),
                retention = emptyList(),
                drills = emptyList(),
            ),
        )

        state.kind shouldBe SessionPlanKind.SHORT
        state.pair.shouldBeNull()
        state.retention.shouldBeNull()
        state.steps[0] shouldBe StepSummary.Warmup(0, done = true)
        state.steps.filterIsInstance<StepSummary.Reading>().single().result shouldBe
            ReadingResult.Measured(300, ComprehensionShown.Percent(0.75))
        state.principal.shouldNotBeNull()
    }

    "con menos de cuatro ítems el texto del nivel también sale en recuento, y no es lectura principal" {
        val steps = fullSteps()
        val state = planReadyStateOf(
            fullSources(steps = steps, immediate = PlanFixtures.fullImmediate + (8 to PlanFixtures.scoring(2, 3))),
        )

        state.steps.filterIsInstance<StepSummary.Reading>().single { it.forLevel }.result shouldBe
            ReadingResult.Measured(298, ComprehensionShown.Count(AnswerTally(2, 3)))
        state.principal.shouldBeNull()
    }

    "una sesión incompleta lo dice en la cabecera" {
        planReadyStateOf(fullSources(session = PlanFixtures.session(completed = false))).completed shouldBe false
    }

    "la retención sin la hora de las respuestas no inventa un retraso" {
        val answers = PlanFixtures.retentionAnswers().map { it.copy(answeredAt = null) }
        planReadyStateOf(fullSources(retention = answers)).retention shouldBe
            RetentionSummary.Measured(ReadingMode.RSVP, AnswerTally(2, 3), minutes = null)
    }

    "una sesión de un texto no tiene resumen por pasos" {
        val reading = PlanFixtures.session(kind = SessionPlanKind.READING)
        runCatching { planReadyStateOf(fullSources(session = reading)) }.isFailure shouldBe true
    }

    "el retraso llega hasta la última respuesta y se redondea: a 10:20, 10:40 y 10:50 son 11 min" {
        // docs/06 §7: del final de la lectura a la última respuesta. La primera daría 10, y truncar, también
        val readAt = checkNotNull(fullSteps().single { it.stepIndex == 3 }.completedAt)
        val answers = PlanFixtures.retentionAnswers(readAt = readAt).zip(listOf(620L, 640L, 650L)) { answer, seconds ->
            answer.copy(answeredAt = readAt.plusSeconds(seconds))
        }

        planReadyStateOf(fullSources(retention = answers)).retention
            .shouldBeInstanceOf<RetentionSummary.Measured>().minutes shouldBe 11
    }

    "el retraso se mide desde el final de la lectura, no desde el de la sesión" {
        val steps = fullSteps()
        val readAt = checkNotNull(steps.single { it.stepIndex == 3 }.completedAt)
        val retention = PlanFixtures.retentionAnswers(minutesAfter = 9, readAt = readAt)
        planReadyStateOf(fullSources(retention = retention)).retention
            .shouldBeInstanceOf<RetentionSummary.Measured>().minutes shouldBe 9
        withClue("las inmediatas no son la retención") {
            retention.all { it.delayBucket == DelayBucket.MIN_10 } shouldBe true
        }
    }

    "responder a la propuesta de bajar cambia el nivel de un resumen con plan, y no toca los que no están listos" {
        val level = LevelStatus(4, 1, 4, 0.85, 1, 1, false, null, DemotionProposal(3, 0.70, 3))
        val state = planReadyStateOf(fullSources()).copy(level = level)
        val stayed = level.copy(demotion = checkNotNull(level.demotion).copy(choice = DemotionChoice.STAYED))

        state.levelStatus shouldBe level
        state.withLevel(stayed).levelStatus shouldBe stayed
        AdjustmentUiState.Loading.withLevel(stayed) shouldBe AdjustmentUiState.Loading
        AdjustmentUiState.Loading.levelStatus.shouldBeNull()
    }

    "un umbral censurado al suelo es «≤»: el de una exposición que acierta hasta en el fotograma más corto" {
        val floor = PlanFixtures.visualField(censoring = Censoring.AT_FLOOR)
        planReadyStateOf(fullSources(drills = listOf(floor)))
            .steps.filterIsInstance<StepSummary.Exercise>().single()
            .result.shouldBeInstanceOf<ExerciseResult.Done>()
            .threshold.shouldNotBeNull().bound shouldBe DrillThresholdBound.AT_MOST
    }
})
