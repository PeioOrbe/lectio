package app.lectio.core.model

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.of
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import java.time.Instant

/**
 * El paso 0 de una sesión de un texto como espejo de la sesión (docs/03 §2.4): lo que
 * copia de ella, lo que conserva del paso que ya había y el tipo que le toca por su modo.
 */
class SessionStepRecordTest : StringSpec({
    // La tabla que la migración 6 → 7 escribe en SQL para las sesiones sin fragmentos, y la que el
    // lector usa hoy para etiquetar los suyos (ReaderViewModel.kindFor, RecordConventionalBlock).
    "cada modo tiene el tipo de paso con que el lector etiqueta sus fragmentos" {
        mapOf(
            ReadingMode.CONVENTIONAL to BlockKind.REAL_TEXT,
            ReadingMode.RSVP to BlockKind.RSVP,
            ReadingMode.RSVP_ORP to BlockKind.RSVP_ORP,
            ReadingMode.CHUNKED to BlockKind.CHUNKED,
            ReadingMode.GUIDED_FIXATIONS to BlockKind.REAL_TEXT,
            ReadingMode.PERIPHERAL_DRILL to BlockKind.VISUAL_FIELD,
            ReadingMode.SPEED_TEST to BlockKind.REAL_TEXT,
            ReadingMode.COMPREHENSION_TEST to BlockKind.TEST,
            ReadingMode.ADAPTIVE to BlockKind.REAL_TEXT,
            ReadingMode.SKIMMING to BlockKind.REAL_TEXT,
            ReadingMode.CONVENTIONAL_PACED to BlockKind.REAL_TEXT,
            // fase 11: las páginas del lector cómodo, como el `ELSE` de la tabla de la migración 6 → 7
            ReadingMode.COMFORT to BlockKind.REAL_TEXT,
        ).also { it.keys shouldBe ReadingMode.entries.toSet() }
            .forEach { (mode, kind) -> withClue(mode) { SessionStepRecord.kindFor(mode) shouldBe kind } }
    }

    "el paso 0 de una sesión nueva copia la sesión y no tiene plan" {
        val step = SessionStepRecord.mirrorOf(session)
        step.sessionId shouldBe "s1"
        step.stepIndex shouldBe 0
        step.kind shouldBe BlockKind.RSVP_ORP
        step.status shouldBe StepStatus.PENDING
        step.plannedMillis shouldBe 0L
        step.targetWpm.shouldBeNull()
        step.drillType.shouldBeNull()
        step.aboutStepIndex.shouldBeNull()
        step.delayBucket.shouldBeNull()
        step.questionCount.shouldBeNull()
        step.questionSetId.shouldBeNull()
        step.questionIds.shouldBeEmpty()
        step.accuracy.shouldBeNull()
        step.shouldMirror(session)
    }

    // El papel varía también: STANDARD es el valor por defecto del paso, y un espejo que no copiara el
    // de la sesión dejaría un sondeo (PROBE) contado como una observación normal.
    "cualquier sesión deja su paso 0 igual a ella campo a campo" {
        checkAll(
            PropTestConfig(seed = 20_260_923),
            Arb.boolean(),
            Arb.boolean(),
            Arb.enum<SessionOrigin>(),
            Arb.enum<ReadingMode>(),
            Arb.double(0.0, 1.0, includeNaNs = false).orNull(),
            Arb.int(0..5_000),
            Arb.long(0L..600_000L),
            Arb.of(SessionRole.STANDARD.name, SessionRole.PROBE.name, SessionRole.NOT_RECORDED),
        ) { closed, completed, origin, mode, comprehension, words, active, role ->
            val s = session.copy(
                endedAt = if (closed) Instant.ofEpochMilli(9_000) else null,
                completed = completed,
                plannedBy = origin,
                role = role,
                levelId = if (origin == SessionOrigin.LEVEL_PROGRAM) 2 else null,
                mode = mode,
                comprehension = comprehension,
                comprehensionCorrected = comprehension?.let { it * 0.9 },
                effectiveWpm = comprehension?.let { it * 300 },
                scoreFormulaId = if (comprehension == null) "NONE" else "chance_corrected_v1",
                wordsPresented = words,
                activeMillis = active,
                excludedFromAnalysis = !completed,
                // v11: una continuación que llegó al final no es `completed`, y la tanda es de la sesión cerrada
                continuedToEnd = !completed && closed,
                sittingId = if (closed) "tanda" else null,
            )
            val step = SessionStepRecord.mirrorOf(s)
            step.shouldMirror(s)
            step.kind shouldBe SessionStepRecord.kindFor(mode)
            step.status shouldBe if (closed) StepStatus.DONE else StepStatus.PENDING
            step.forLevel shouldBe (origin == SessionOrigin.LEVEL_PROGRAM)
        }
    }

    // Escribir la sesión no borra lo que otro haya guardado en su paso 0: unas preguntas, el tipo con
    // que se migró o el WPM de un plan.
    "lo que la sesión no tiene se conserva del paso 0 que ya había" {
        val previous = SessionStepRecord.mirrorOf(session).copy(
            kind = BlockKind.REAL_TEXT,
            plannedMillis = 120_000L,
            targetWpm = 300,
            drillType = DrillType.COUNTING,
            aboutStepIndex = 0,
            delayBucket = DelayBucket.MIN_10,
            questionCount = 3,
            questionSetId = "q1",
            questionIds = listOf("q1#0", "q1#2"),
            accuracy = 0.75,
            comprehension = 0.1,
        )
        val closed = session.copy(endedAt = Instant.ofEpochMilli(9_000), completed = true, comprehension = 0.8)
        val step = SessionStepRecord.mirrorOf(closed, previous)
        step.kind shouldBe BlockKind.REAL_TEXT
        step.plannedMillis shouldBe 120_000L
        step.targetWpm shouldBe 300
        step.drillType shouldBe DrillType.COUNTING
        step.aboutStepIndex shouldBe 0
        step.delayBucket shouldBe DelayBucket.MIN_10
        step.questionCount shouldBe 3
        step.questionSetId shouldBe "q1"
        step.questionIds shouldBe listOf("q1#0", "q1#2")
        step.accuracy shouldBe 0.75
        // y lo que sí tiene la sesión manda
        step.shouldMirror(closed)
        step.status shouldBe StepStatus.DONE
    }

    "el paso anterior del espejo tiene que ser el 0 de la misma sesión" {
        val previous = SessionStepRecord.mirrorOf(session)
        shouldThrow<IllegalArgumentException> {
            SessionStepRecord.mirrorOf(session.copy(id = "otra"), previous)
        }
        shouldThrow<IllegalArgumentException> {
            SessionStepRecord.mirrorOf(session, previous.copy(stepIndex = 1))
        }
    }

    "un paso sin empezar nace pendiente, fuera del análisis y sin comprensión medida" {
        val step = SessionStepRecord(
            sessionId = "s1",
            stepIndex = 3,
            kind = BlockKind.VISUAL_FIELD,
            mode = ReadingMode.PERIPHERAL_DRILL,
            config = session.config,
        )
        step.status shouldBe StepStatus.PENDING
        step.completed shouldBe false
        step.excludedFromAnalysis shouldBe true
        step.timingValid shouldBe true
        step.comprehension.shouldBeNull()
        step.scoreFormulaId shouldBe "NONE"
        step.role shouldBe SessionRole.STANDARD.name
    }

    // Los mismos minutos los anuncia el anfitrión y los dura el paso: el calentamiento y el tope de un
    // ejercicio en una sesión (docs/07 §7.1–7.2) salen de aquí.
    "los minutos del paso son los del plan redondeados, y nunca menos de uno" {
        val step = SessionStepRecord(
            sessionId = "s1",
            stepIndex = 1,
            kind = BlockKind.DRILL,
            mode = ReadingMode.PERIPHERAL_DRILL,
            config = session.config,
        )
        step.copy(plannedMillis = 120_000).plannedMinutes(whenMissing = 9) shouldBe 2
        step.copy(plannedMillis = 180_000).plannedMinutes(whenMissing = 9) shouldBe 3
        step.copy(plannedMillis = 150_000).plannedMinutes(whenMissing = 9) shouldBe 3
        withClue("20 s son un minuto: ni el calentamiento ni una pasada admiten cero") {
            step.copy(plannedMillis = 20_000).plannedMinutes(whenMissing = 9) shouldBe 1
        }
        withClue("un paso migrado no dice minutos, y lo que vale sin ellos lo decide quien pregunta") {
            step.plannedMinutes(whenMissing = 9) shouldBe 9
            step.copy(plannedMillis = -1).plannedMinutes(whenMissing = 9) shouldBe 9
        }
    }
})

/** Cada campo que el paso 0 copia de su sesión, uno a uno, sin pasar por [SessionStepRecord.mirrorOf]. */
private fun SessionStepRecord.shouldMirror(s: SessionRecord) {
    sessionId shouldBe s.id
    mode shouldBe s.mode
    role shouldBe s.role
    textId shouldBe s.textId
    segmentId shouldBe s.segmentId
    textGenre shouldBe s.textGenre
    textDifficultyScore shouldBe s.textDifficultyScore
    difficultyFormulaId shouldBe s.difficultyFormulaId
    config shouldBe s.config
    startedAt shouldBe s.startedAt
    completedAt shouldBe s.endedAt
    completed shouldBe s.completed
    wordsPresented shouldBe s.wordsPresented
    charsPresented shouldBe s.charsPresented
    syllablesPresented shouldBe s.syllablesPresented
    activeMillis shouldBe s.activeMillis
    nominalMillis shouldBe s.nominalMillis
    nominalWpm shouldBe s.nominalWpm
    achievedWpm shouldBe s.achievedWpm
    backtrackCount shouldBe s.backtrackCount
    timingValid shouldBe s.timingValid
    timingJitterP95Nanos shouldBe s.timingJitterP95Nanos
    extractionQualityLow shouldBe s.extractionQualityLow
    excludedFromAnalysis shouldBe s.excludedFromAnalysis
    comprehension shouldBe s.comprehension
    comprehensionCorrected shouldBe s.comprehensionCorrected
    effectiveWpm shouldBe s.effectiveWpm
    scoreFormulaId shouldBe s.scoreFormulaId
    continuedToEnd shouldBe s.continuedToEnd
    sittingId shouldBe s.sittingId
}

private val session = SessionRecord(
    id = "s1", profileId = "local", startedAt = Instant.ofEpochMilli(1_000), endedAt = null,
    mode = ReadingMode.RSVP_ORP, textId = "t1", segmentId = "g1", levelId = null, plannedBy = SessionOrigin.FREE,
    role = SessionRole.STANDARD.name, experimentRunId = null, experimentArm = null,
    textGenre = TextGenre.DIVULGACION, textDifficultyScore = 0.4, difficultyFormulaId = "DIFFICULTY_1",
    wordsPresented = 120, charsPresented = 600, syllablesPresented = 250, activeMillis = 30_000,
    nominalWpm = 275, nominalMillis = 29_000, achievedWpm = 240.0, comprehension = null,
    comprehensionCorrected = null, effectiveWpm = null, scoreFormulaId = "NONE", retentionImmediate = null,
    backtrackCount = 2, pauseCount = 1, speedAdjustCount = 1, completed = false, timingValid = true,
    extractionQualityLow = false, powerSaveActive = false, excludedFromAnalysis = true,
    timingJitterP95Nanos = 3_000_000, displayRefreshHz = 60f, deviceModel = "test", appVersionCode = 1,
    config = SessionConfigSnapshot.of(UserPreferences(orpEnabled = true), "NONE", null),
)
