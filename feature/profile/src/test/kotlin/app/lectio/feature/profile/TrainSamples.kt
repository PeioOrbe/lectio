package app.lectio.feature.profile

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.domain.ChunkPosition
import app.lectio.domain.PlannedStep
import app.lectio.domain.PlannedText
import app.lectio.domain.TrainingPlan
import java.time.Instant

/**
 * Planes como los que da `PlanTrainingSession` (docs/fase-6-diseno.md §3.1 y §3.2), escritos a mano: los
 * once pasos de la completa en el nivel 2 —el de grupos, cuya palanca aplica el paso 7— y los cuatro de
 * la corta con un ejercicio de procesamiento y un sondeo en el texto del nivel.
 */
internal object TrainSamples {
    private val base = SessionConfigSnapshot.of(UserPreferences(), "es-prueba", null)

    fun text(
        id: String = "t",
        title: String = "Sobre la memoria",
    ) = TextRecord(
        id = id, title = title, author = "Autora", source = TextSource.PDF, originalUri = null,
        contentPath = "texts/$id.txt", contentHash = id, language = "es", genre = TextGenre.DIVULGACION,
        genreAssignedBy = AssignedBy.USER, wordCount = 4_000, charCount = 20_000, syllableCount = 8_000,
        sentenceCount = 260, paragraphCount = 50, inflesz = 60.0, fernandezHuerta = null,
        meanWordLength = 5.0, meanSentenceLength = 15.0, rareWordRatio = null, lexiconId = "NONE",
        difficultyScore = 0.45, ocrUsed = false, extractionQuality = 1.0, importedAt = Instant.EPOCH,
        lastOpenedAt = null, isCurated = false,
    )

    /** El trozo [index] (desde 0) de un texto de [total], con [chapter] de título. */
    fun chunk(
        index: Int,
        total: Int = 8,
        chapter: String = "Capítulo 2",
        words: Int = 520,
        textRecord: TextRecord = text(),
    ) = PlannedText(
        text = textRecord,
        segment = TextSegmentRecord(
            id = "k$index", textId = textRecord.id, kind = SegmentKind.CHUNK, label = chapter, orderIndex = index,
            charStart = index * 3_000, charEnd = (index + 1) * 3_000, contentHash = "k$index", wordCount = words,
            syllableCount = words * 2, difficultyScore = 0.45, genreOverride = null, hasQuestionSet = false,
        ),
        chunkPosition = ChunkPosition(index, total, chapter),
    )

    /** Un texto completo, de un solo trozo: sin posición, como los de los niveles 6–9. */
    fun whole(words: Int = 720) = chunk(0, total = 1, chapter = "", words = words, textRecord = text("c", "El faro"))
        .copy(chunkPosition = null)

    /** La completa del nivel 2, con el RSVP primero en el par y el adaptativo solo en el bucket palabra a palabra. */
    @Suppress("LongMethod") // los once pasos de la completa, escritos uno a uno
    fun full(): TrainingPlan.Ready {
        val guided = base.copy(guideLevel = 3, wordsPerFixation = 2)
        val steps = listOf(
            PlannedStep(0, BlockKind.WARMUP, ReadingMode.PERIPHERAL_DRILL, minutes(2), guided),
            PlannedStep(
                1,
                BlockKind.FIXATION,
                ReadingMode.GUIDED_FIXATIONS,
                minutes(3),
                guided,
                reading = chunk(2),
                targetWpm = 250,
            ),
            PlannedStep(
                2,
                BlockKind.VISUAL_FIELD,
                ReadingMode.PERIPHERAL_DRILL,
                minutes(3),
                guided,
                drillType = DrillType.VISUAL_FIELD,
            ),
            PlannedStep(
                3,
                BlockKind.RSVP,
                ReadingMode.RSVP,
                seconds(200),
                base.copy(orpEnabled = false),
                reading = chunk(3),
                targetWpm = 325,
                wpmFromAdaptive = true,
            ),
            questions(4, about = 3, count = 3, seconds(40), guided),
            PlannedStep(
                5,
                BlockKind.RSVP_ORP,
                ReadingMode.RSVP_ORP,
                seconds(200),
                base.copy(orpEnabled = true),
                reading = chunk(4),
                targetWpm = 325,
                wpmFromAdaptive = true,
            ),
            questions(6, about = 5, count = 3, seconds(40), guided),
            PlannedStep(
                7,
                BlockKind.CHUNKED,
                ReadingMode.CHUNKED,
                minutes(3),
                base.copy(wordsPerFixation = 2),
                reading = chunk(5),
                targetWpm = 250,
            ),
            PlannedStep(
                8,
                BlockKind.REAL_TEXT,
                ReadingMode.GUIDED_FIXATIONS,
                minutes(4),
                guided,
                forLevel = true,
                reading = chunk(6),
                targetWpm = 250,
            ),
            questions(9, about = 8, count = 6, minutes(2), guided),
            questions(10, about = 3, count = 3, minutes(1), guided, DelayBucket.MIN_10),
        )
        return TrainingPlan.Ready(SessionPlanKind.FULL, Samples.table[2], steps)
    }

    /**
     * La corta del nivel [levelId] (el 6 por defecto): un flash de números, el texto del nivel en sondeo
     * —un texto completo en los niveles 6–9, un trozo en los demás— y sus cuatro preguntas.
     */
    fun short(levelId: Int = 6): TrainingPlan.Ready {
        val level = Samples.table[levelId]
        val guided = base.copy(
            guideLevel = level.presentation.guideLevel,
            wordsPerFixation = level.presentation.wordsPerFixation,
        )
        val steps = listOf(
            PlannedStep(0, BlockKind.WARMUP, ReadingMode.PERIPHERAL_DRILL, minutes(1), guided),
            PlannedStep(
                1,
                BlockKind.DRILL,
                ReadingMode.PERIPHERAL_DRILL,
                minutes(2),
                guided,
                drillType = DrillType.NUMBER_FLASH,
            ),
            PlannedStep(
                2, BlockKind.REAL_TEXT, ReadingMode.GUIDED_FIXATIONS, minutes(3), guided,
                forLevel = true, reading = if (levelId >= WHOLE_TEXT_LEVEL) whole() else chunk(6), targetWpm = 345,
                role = SessionRole.PROBE, wpmFromAdaptive = true,
            ),
            questions(3, about = 2, count = 4, seconds(90), guided),
        )
        return TrainingPlan.Ready(SessionPlanKind.SHORT, level, steps)
    }

    @Suppress("LongParameterList") // el paso, por qué lectura, cuántas, cuánto dura, con qué y cuándo
    private fun questions(
        index: Int,
        about: Int,
        count: Int,
        millis: Long,
        config: SessionConfigSnapshot,
        delay: DelayBucket = DelayBucket.IMMEDIATE,
    ) = PlannedStep(
        index,
        BlockKind.TEST,
        ReadingMode.COMPREHENSION_TEST,
        millis,
        config,
        aboutStepIndex = about,
        delayBucket = delay,
        questionCount = count,
    )

    private fun minutes(n: Long) = n * 60_000L

    /** Desde el nivel 6 el texto del nivel es un texto completo (docs/07 §6). */
    private const val WHOLE_TEXT_LEVEL = 6

    private fun seconds(n: Long) = n * 1_000L
}
