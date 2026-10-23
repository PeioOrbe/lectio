package app.lectio.engine.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.DiscSpec
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthConfigSnapshot
import app.lectio.core.model.StrengthDoubtRecord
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

    /**
     * Una lectura de los discos: de fábrica, por color —sin método— y con la tarjeta a la vista; con [method], la de
     * por el grosor (capa C2a), con sus [alternatives] y su [previous].
     */
    @Suppress("LongParameterList") // cada campo de la lectura, con su nombre; cada test pone solo los suyos
    fun reading(
        left: List<Double>?,
        right: List<Double>? = left,
        confidence: Double = 0.9,
        cardVisible: Boolean = true,
        atMicros: Long = 0,
        method: String? = null,
        alternatives: List<LoadAlternative> = emptyList(),
        previous: PreviousReading? = null,
    ): LoadReading = LoadReading(
        atMicros = atMicros,
        leftKg = left,
        rightKg = right,
        confidence = confidence,
        referenceCardVisible = cardVisible,
        method = method,
        alternatives = alternatives,
        previous = previous,
    )

    /** La lectura por el grosor del PC de la capa C2a: sin tarjeta, que no mira. */
    fun thickness(
        side: List<Double>?,
        atMicros: Long,
        confidence: Double,
        previous: PreviousReading? = null,
        alternatives: List<LoadAlternative> = emptyList(),
    ): LoadReading = reading(
        left = side,
        confidence = confidence,
        cardVisible = false,
        atMicros = atMicros,
        method = LoadReading.METHOD_THICKNESS_V1,
        alternatives = alternatives,
        previous = previous,
    )

    /** Una alternativa simétrica: [side] a cada lado. */
    fun alternative(
        side: List<Double>,
        probability: Double,
    ): LoadAlternative = LoadAlternative(leftKg = side, rightKg = side, probability = probability)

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
        discsRead: String? = null,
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
        discsRead = discsRead,
        clipName = null,
        clipSha256 = null,
    )

    @Suppress("LongParameterList") // los instantes, las marcas y la velocidad: cada test pone solo los suyos
    fun repRecord(
        bottomReached: Boolean?,
        topReached: Boolean?,
        setId: String = "s1-0",
        repIndex: Int = 0,
        startMicros: Long = 0,
        turnMicros: Long = startMicros + SECOND,
        endMicros: Long = turnMicros + SECOND,
        velocityCmPerS: Double? = null,
        rangeCm: Double? = null,
    ): StrengthRepRecord = StrengthRepRecord(
        setId = setId,
        repIndex = repIndex,
        startMicros = startMicros,
        turnMicros = turnMicros,
        endMicros = endMicros,
        confidence = 0.9,
        bottomReached = bottomReached,
        topReached = topReached,
        meanConcentricVelocityCmPerS = velocityCmPerS,
        rangeOfMotionCm = rangeCm,
    )

    /** Una duda sobre la serie [setId] de la sesión `"s1"`, contestada o no, con lo detectado y lo respondido. */
    @Suppress("LongParameterList") // cada campo que dice cómo se contestó, con su nombre
    fun doubt(
        id: String,
        setId: String?,
        kind: DoubtKind,
        detected: String?,
        answer: String?,
        outcome: DoubtOutcome,
        moment: DoubtMoment = DoubtMoment.REST,
        raisedBy: DoubtRaisedBy = DoubtRaisedBy.DETECTOR,
        sessionId: String = "s1",
    ): StrengthDoubtRecord = StrengthDoubtRecord(
        id = id,
        sessionId = sessionId,
        setId = setId,
        setStartMicros = 0,
        kind = kind,
        raisedBy = raisedBy,
        moment = moment,
        confidence = if (raisedBy == DoubtRaisedBy.DETECTOR) 0.5 else null,
        detected = detected,
        answer = answer,
        outcome = outcome,
        askedAt = null,
        answeredAt = null,
        reaskOf = null,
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

    /**
     * El congelado de fábrica con el diámetro del disco de 20 kg medido, 45 cm: el único que da escala a la velocidad.
     * El de fábrica no tiene ningún diámetro, y con él la velocidad no tiene unidad.
     */
    fun scaledConfig(): StrengthConfigSnapshot = config().let { frozen ->
        frozen.copy(discs = frozen.discs.map { if (it.weightKg == 20.0) it.copy(diameterMm = 450) else it })
    }

    /**
     * Una sesión de 45 minutos con el congelado de fábrica; cambian su id, cuándo empieza, si su registro es
     * definitivo, qué la analizó, cuánto duró y, si hace falta, el congelado.
     */
    @Suppress("LongParameterList") // cada campo que decide el panel, con su nombre; cada test pone solo los suyos
    fun session(
        id: String = "s1",
        registryState: StrengthRegistryState = StrengthRegistryState.DEFINITIVE,
        startedAt: Instant = SESSION_START,
        analyzerId: String? = "detector-de-prueba",
        recordedDurationMicros: Long? = 45L * 60 * SECOND,
        config: StrengthConfigSnapshot = config(),
    ): StrengthSessionRecord {
        val definitive = registryState == StrengthRegistryState.DEFINITIVE
        return StrengthSessionRecord(
            id = id,
            startedAt = startedAt,
            endedAt = startedAt.plusSeconds(45L * 60),
            endReason = StrengthEndReason.USER_STOPPED,
            recordedDurationMicros = recordedDurationMicros,
            linkMode = StrengthLinkMode.LIVE,
            liveGapCount = 0,
            registryState = registryState,
            definitiveAt = if (definitive) startedAt.plusSeconds(46L * 60) else null,
            analyzerId = analyzerId,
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
            config = config,
        )
    }

    /** Cuándo empieza la sesión de fábrica: el 16-10-2026 a las 18:00 UTC. */
    val SESSION_START: Instant = Instant.parse("2026-10-16T18:00:00Z")

    /** La captura de la tableta en vertical, la de fábrica. */
    private val CAPTURE = CaptureFormat(
        widthPx = 1080,
        heightPx = 1920,
        fps = 30,
        bitrateBps = 8_000_000,
        lens = StrengthPreferences.FRONT_LENS,
    )
}
