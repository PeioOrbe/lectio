package app.lectio.engine.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.DiscSpec
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthConfigSnapshot
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthPreferences
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.core.model.StrengthUploadState
import java.time.Instant

/**
 * Lo que comparten los tests del motor de la fuerza: reps, series, lecturas y pesos con lo justo para cada regla, y
 * el resto de campos con valores que ninguna regla lee.
 */
internal object StrengthFixtures {
    /** Un segundo, en micros del vídeo. */
    const val SECOND = 1_000_000L

    fun rep(
        startMicros: Long,
        endMicros: Long = startMicros + 2 * SECOND,
        exercise: StrengthExercise? = StrengthExercise.SQUAT,
        exerciseConfidence: Double = 0.875,
        confidence: Double = 0.9,
    ): RepObservation = RepObservation(
        startMicros = startMicros,
        turnMicros = startMicros + (endMicros - startMicros) / 2,
        endMicros = endMicros,
        exercise = exercise,
        exerciseConfidence = exerciseConfidence,
        confidence = confidence,
        bottomReached = null,
        topReached = null,
        meanConcentricVelocityCmPerS = null,
        rangeOfMotionCm = null,
    )

    fun disc(
        weightKg: Double,
        count: Int,
    ): DiscSpec = DiscSpec(
        weightKg = weightKg,
        count = count,
        colorName = "",
        colorArgb = null,
        diameterMm = null,
        thicknessMm = null,
    )

    fun reading(
        left: List<Double>?,
        right: List<Double>? = left,
        confidence: Double = 0.9,
        cardVisible: Boolean = true,
        atMicros: Long = 0,
    ): LoadReading = LoadReading(
        atMicros = atMicros,
        leftKg = left,
        rightKg = right,
        confidence = confidence,
        referenceCardVisible = cardVisible,
    )

    @Suppress("LongParameterList") // cada campo que decide un total, con su nombre; cada test pone solo los suyos
    fun set(
        orderIndex: Int,
        exercise: StrengthExercise? = StrengthExercise.SQUAT,
        repCount: Int = 5,
        loadKg: Double? = 60.0,
        loadOrigin: LoadOrigin = LoadOrigin.DETECTED,
        exerciseOrigin: FieldOrigin = FieldOrigin.DETECTED,
        repCountOrigin: FieldOrigin = FieldOrigin.DETECTED,
        startMicros: Long = orderIndex * 120 * SECOND,
        endMicros: Long = startMicros + 30 * SECOND,
        sessionId: String = "s1",
    ): StrengthSetRecord = StrengthSetRecord(
        id = "$sessionId-$orderIndex",
        sessionId = sessionId,
        orderIndex = orderIndex,
        exercise = exercise,
        exerciseOrigin = exerciseOrigin,
        exerciseConfidence = 0.9,
        startMicros = startMicros,
        endMicros = endMicros,
        detectedRepCount = repCount,
        repCount = repCount,
        repCountOrigin = repCountOrigin,
        repCountConfidence = 0.9,
        loadKg = loadKg,
        loadOrigin = loadOrigin,
        detectedLoadKg = loadKg,
        loadConfidence = 0.9,
        discsRead = null,
        clipName = null,
        clipSha256 = null,
    )

    fun repRecord(
        bottomReached: Boolean?,
        topReached: Boolean?,
        setId: String = "s1-0",
    ): StrengthRepRecord = StrengthRepRecord(
        setId = setId,
        repIndex = 0,
        startMicros = 0,
        turnMicros = SECOND,
        endMicros = 2 * SECOND,
        confidence = 0.9,
        bottomReached = bottomReached,
        topReached = topReached,
        meanConcentricVelocityCmPerS = null,
        rangeOfMotionCm = null,
    )

    fun weight(
        id: String,
        recordedAt: Instant,
        kg: Double = 80.0,
    ): BodyWeightRecord = BodyWeightRecord(id = id, recordedAt = recordedAt, kg = kg)

    /**
     * El congelado de fábrica —pausa de 15 s, barra de 20 kg y dos discos de 5, 10, 15 y 20 kg— con los umbrales de
     * las dudas que pida cada test (0,80 los tres de fábrica).
     */
    fun config(
        exerciseThreshold: Double = 0.8,
        repThreshold: Double = 0.8,
        loadThreshold: Double = 0.8,
    ): StrengthConfigSnapshot = StrengthPreferences(
        exerciseDoubtThreshold = exerciseThreshold,
        repDoubtThreshold = repThreshold,
        loadDoubtThreshold = loadThreshold,
    ).snapshot(CAPTURE)

    /** Una sesión de 45 minutos con el congelado de fábrica; solo cambian su id y si su registro es definitivo. */
    fun session(
        id: String = "s1",
        registryState: StrengthRegistryState = StrengthRegistryState.DEFINITIVE,
    ): StrengthSessionRecord {
        val definitive = registryState == StrengthRegistryState.DEFINITIVE
        return StrengthSessionRecord(
            id = id,
            startedAt = SESSION_START,
            endedAt = SESSION_START.plusSeconds(45L * 60),
            endReason = StrengthEndReason.USER_STOPPED,
            recordedDurationMicros = 45L * 60 * SECOND,
            linkMode = StrengthLinkMode.LIVE,
            liveGapCount = 0,
            registryState = registryState,
            definitiveAt = if (definitive) SESSION_START.plusSeconds(46L * 60) else null,
            analyzerId = "detector-de-prueba",
            analyzerThresholdsHash = "umbrales-de-prueba",
            unreliable = false,
            uploadState = StrengthUploadState.NOT_NEEDED,
            uploadAttempts = 0,
            uploadLastError = null,
            uploadLastAttemptAt = null,
            videoFileName = null,
            videoDeletedAt = null,
            deviceModel = "tableta de prueba",
            appVersionCode = 3,
            config = config(),
        )
    }

    private val SESSION_START: Instant = Instant.parse("2026-10-16T18:00:00Z")

    /** La captura de la tableta en vertical, la de fábrica. */
    private val CAPTURE = CaptureFormat(
        widthPx = 1080,
        heightPx = 1920,
        fps = 30,
        bitrateBps = 8_000_000,
        lens = StrengthPreferences.FRONT_LENS,
    )
}
