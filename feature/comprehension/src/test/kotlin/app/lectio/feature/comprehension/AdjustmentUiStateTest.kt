package app.lectio.feature.comprehension

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.LevelProgressRecord
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.UserProfileRecord
import app.lectio.domain.BucketAdjustment
import app.lectio.domain.LevelOutcome
import app.lectio.domain.PendingOutcomeException
import app.lectio.domain.SessionOutcome
import app.lectio.domain.conventionalPage
import app.lectio.engine.adaptive.Adjustment
import app.lectio.engine.adaptive.AdjustmentReason
import app.lectio.engine.adaptive.FatigueAdvice
import app.lectio.engine.adaptive.LevelVerdict
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

/**
 * De lo que dejó cerrar la sesión a lo que el resumen enseña (docs/07 §7.4): qué se calla cuando
 * no hay adaptativo, cuándo hay sondeo que anunciar, cuándo se propone bajar, los retrocesos y la
 * fatiga declarada, y qué fallo se dice cuando el ajuste no se pudo calcular.
 */
class AdjustmentUiStateTest : StringSpec({

    val snapshot = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null)

    fun adjustment(
        reason: AdjustmentReason = AdjustmentReason.RULE_HOLD,
        probeNext: Boolean = false,
        probeWpm: Int? = null,
    ) = Adjustment(
        reason = reason, targetBefore = 300, targetAfter = 300, sustainable = null, probeNext = probeNext,
        probeWpm = probeWpm, fatigueAdvice = FatigueAdvice.NONE, plateauAdvice = emptyList(), curveActive = false,
    )

    /** El ajuste del único bucket de una sesión de un texto: el RSVP con divulgación. */
    fun adjusted(adjustment: Adjustment = adjustment()) = listOf(
        BucketAdjustment(AdaptiveBucket("local", ModeFamily.WORD_BY_WORD, GenreFamily.INFORMATIVE), adjustment),
    )

    fun verdict(
        proposeDemotion: Boolean = false,
        unlockNext: Boolean = false,
    ) = LevelVerdict(
        qualifying = 1,
        needed = 3,
        distinctGenres = 1,
        genresNeeded = 1,
        transferMissing = false,
        unlockNext = unlockNext,
        proposeDemotion = proposeDemotion,
    )

    fun levelOutcome(
        levelId: Int,
        proposeDemotion: Boolean = false,
        unlocked: Int? = null,
    ) = LevelOutcome(
        levelId = levelId,
        verdict = verdict(proposeDemotion, unlockNext = unlocked != null),
        progress = LevelProgressRecord(levelId, Instant.EPOCH, null, 1, 0.6, null),
        unlockedLevelId = unlocked,
    )

    val profile = UserProfileRecord(
        id = "local", createdAt = Instant.EPOCH, displayName = null, baselineWpm = null, baselineComprehension = null,
        baselineMeasuredAt = null, currentLevel = 1, maxWpmEverRecorded = 0, bestComprehension = null,
        totalSessions = 1, totalActiveMillis = 0, totalWordsProcessed = 0,
        preferredWordsPerFixation = UserProfileRecord.WORDS_PER_FIXATION_NOT_ASKED, fatigueStreak = 0,
    )

    fun session(
        mode: ReadingMode = ReadingMode.RSVP,
        levelId: Int? = null,
        comprehension: Double? = 0.83,
    ) = SessionRecord(
        id = "s1", profileId = "local", startedAt = Instant.EPOCH, endedAt = Instant.ofEpochSecond(90), mode = mode,
        textId = "t1", segmentId = "c0", levelId = levelId,
        plannedBy = if (levelId == null) SessionOrigin.FREE else SessionOrigin.LEVEL_PROGRAM,
        role = SessionRole.STANDARD.name, experimentRunId = null, experimentArm = null,
        textGenre = TextGenre.DIVULGACION, textDifficultyScore = 0.4, difficultyFormulaId = "DIFFICULTY_1",
        wordsPresented = 412, charsPresented = 2_000, syllablesPresented = 800, activeMillis = 58_800,
        nominalWpm = 420, nominalMillis = 58_000, achievedWpm = 420.0, comprehension = comprehension,
        comprehensionCorrected = comprehension?.let { (it - 0.25) / 0.75 }, effectiveWpm = comprehension?.let { 300.0 },
        scoreFormulaId = "chance_corrected_v1", retentionImmediate = null, backtrackCount = 0, pauseCount = 0,
        speedAdjustCount = 0, completed = true, timingValid = true, extractionQualityLow = false,
        powerSaveActive = false, excludedFromAnalysis = false, timingJitterP95Nanos = 0, displayRefreshHz = 60f,
        deviceModel = "test", appVersionCode = 1, config = snapshot,
    )

    "una sesión que no alimenta la curva se distingue de una que no se midió" {
        // Lo que el resumen necesita para no decir «sin comprensión medida» de una lectura corregida.
        notInCurveOf(session()).shouldBeNull()
        notInCurveOf(
            session(mode = ReadingMode.CONVENTIONAL)
                .copy(config = snapshot.conventionalPage(pacerWpm = null, columns = 2)),
        ) shouldBe NotInCurve.COLUMNS
        withClue("una página de una columna es la condición de control, y sí alimenta su bucket") {
            notInCurveOf(
                session(mode = ReadingMode.CONVENTIONAL).copy(config = snapshot.conventionalPage(pacerWpm = null)),
            ).shouldBeNull()
        }
        notInCurveOf(session().copy(plannedBy = SessionOrigin.BASELINE)) shouldBe NotInCurve.NOT_TRAINING
    }

    "sin bucket no hay «qué cambia», y se dice: change es null, no un ajuste vacío" {
        val ready = readyStateOf(session(), "El suelo que baja", SessionOutcome(emptyList(), null, profile), 0, null)
        ready.change.shouldBeNull()
        ready.level.shouldBeNull()
        ready.title shouldBe "El suelo que baja"
        ready.figures shouldBe ResultFigures(420.0, 0.83, 300.0)
    }

    "los tres números salen de la fila: sin comprensión, sin medir y sin efectiva" {
        val ready =
            readyStateOf(session(comprehension = null), "", SessionOutcome(adjusted(), null, profile), 1, null)
        ready.figures shouldBe ResultFigures(420.0, null, null)
        withClue("el WPM se sigue viendo: lo que la regla 2 prohíbe es enseñarlo solo") {
            ready.figures.achievedWpm shouldBe 420.0
        }
    }

    "el WPM del sondeo solo se enseña si la próxima sesión es de sondeo" {
        val announced = targetChangeOf(adjustment(probeNext = true, probeWpm = 500), snapshot, 9)
        announced.probeWpm shouldBe 500
        val stale = targetChangeOf(adjustment(probeNext = false, probeWpm = 500), snapshot, 9)
        stale.probeWpm.shouldBeNull()
        announced.observationCount shouldBe 9
    }

    "la propuesta de bajar lleva el nivel anterior y los umbrales de la tabla; en el nivel 1 no hay a dónde" {
        val level4 = levelStatusOf(levelOutcome(4, proposeDemotion = true))
        level4.demotion.shouldNotBeNull().let {
            it.toLevelId shouldBe 3
            it.thresholdRaw shouldBe 0.70
            it.streak shouldBe 3
            it.choice shouldBe DemotionChoice.PENDING
        }
        levelStatusOf(levelOutcome(1, proposeDemotion = true)).demotion.shouldBeNull()
        levelStatusOf(levelOutcome(4, proposeDemotion = false)).demotion.shouldBeNull()
    }

    "el umbral del nivel es el de su criterio, y el 9 no tiene" {
        levelStatusOf(levelOutcome(5)).minComprehensionRaw shouldBe 0.82
        levelStatusOf(levelOutcome(9)).minComprehensionRaw.shouldBeNull()
        levelStatusOf(levelOutcome(2, unlocked = 3)).unlockedLevelId shouldBe 3
    }

    "una sesión del programa lleva su nivel en la cabecera" {
        val outcome = SessionOutcome(adjusted(), levelOutcome(3), profile)
        val ready = readyStateOf(session(levelId = 3), "", outcome, 2, null)
        ready.levelId shouldBe 3
        ready.level.shouldNotBeNull().levelId shouldBe 3
        ready.change.shouldNotBeNull().reason shouldBe AdjustmentReason.RULE_HOLD
    }

    "los retrocesos, con su tasa por cada 100 palabras, solo en los modos del lector RSVP" {
        // docs/07 §7.4: «Retrocesos: 4 (0,9 por 100 palabras)»
        backtracksOf(session().copy(backtrackCount = 4, wordsPresented = 440)) shouldBe Backtracks(4, 4 * 100.0 / 440)
        listOf(ReadingMode.RSVP, ReadingMode.RSVP_ORP, ReadingMode.CHUNKED, ReadingMode.GUIDED_FIXATIONS).forEach {
            withClue("$it registra «atrás»") { backtracksOf(session(mode = it)).shouldNotBeNull() }
        }
        withClue("el modo 1 no tiene «atrás» y guarda cero: enseñar ese cero sería enseñar un dato que no se midió") {
            backtracksOf(session(mode = ReadingMode.CONVENTIONAL)).shouldBeNull()
            backtracksOf(session(mode = ReadingMode.CONVENTIONAL_PACED)).shouldBeNull()
        }
        withClue("sin palabras presentadas no hay tasa") {
            backtracksOf(session().copy(wordsPresented = 0)).shouldBeNull()
        }
    }

    "el resumen lleva la fatiga declarada, con las escalas que se preguntaron y sin inventar las demás" {
        val report = FatigueReportRecord("s1", 3, 5, 6, 7, null, null, Instant.EPOCH, 30)
        val ready = readyStateOf(session(), "", SessionOutcome(adjusted(), null, profile), 1, report)
        ready.fatigue shouldBe DeclaredFatigue(3, 5, 6, 7, subvocalization = null)
        ready.backtracks shouldBe Backtracks(0, 0.0)
        readyStateOf(session(), "", SessionOutcome(adjusted(), null, profile), 1, null).fatigue.shouldBeNull()
    }

    "si falla una anterior, el resumen dice que esta espera; si falla esta, que falló esta" {
        val cause = IllegalStateException("el perfil no tiene fila")
        failedStateOf("s1", PendingOutcomeException("s0", cause)) shouldBe
            AdjustmentUiState.Failed(blockedByEarlier = true)
        failedStateOf("s1", cause) shouldBe AdjustmentUiState.Failed(blockedByEarlier = false)
        failedStateOf("s1", PendingOutcomeException("s1", cause)) shouldBe
            AdjustmentUiState.Failed(blockedByEarlier = false)
    }
})
