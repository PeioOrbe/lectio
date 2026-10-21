package app.lectio.data.export

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.DiscSpec
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/*
 * Los cinco ficheros de la fuerza en el paquete de investigación (fase 12, docs/03 §7): una tabla de `strength.db`
 * cada uno, con su nombre de [StrengthTables] en `snake_case`.
 *
 * **Sin columnas derivadas**, a propósito: ni «cuenta en los totales» ni «reps completas». Las dos salen de una
 * regla del motor (`:engine:strength`), y escritas aquí serían la regla del día en que se exportó, no la de cuando se
 * midió; además ataría el formato de los datos al motor. Lo que va es lo medido y su origen, y el diccionario
 * ([VariableDictionary]) dice cómo se derivan las dos cosas. Por lo mismo no van los descansos, el tempo ni el
 * tonelaje (docs/09 G770).
 *
 * **Los instantes son micros del vídeo desde el primer fotograma** (PTS − PTS₀, G776), y una celda vacía es «no hay
 * dato», nunca un cero ([CsvRow]).
 */

/**
 * `strength_sessions.csv`: una fila por sesión de fuerza, con su configuración congelada en columnas `cfg_*`.
 *
 * **No lleva la cola de subida ni el fichero del vídeo** (`upload*`, `videoFileName`, `videoDeletedAt`): no son un
 * hecho del entrenamiento sino del estado de la tableta, y viajan solo en `lectio-full.json`, que es de donde se
 * restaura. Lo que sí importa de ellos para analizar ya lo dice `registry_state`: una sesión cuya subida se perdió se
 * queda provisional.
 *
 * `cfg_discs` es **una celda JSON**, la misma lista que guarda la base: el inventario con sus colores, diámetros y
 * grosores. Partirla en una cadena propia perdería el diámetro, que es de donde sale la escala en centímetros, y
 * obligaría a escapar a mano un nombre de color que escribe el usuario.
 */
object StrengthSessionCsv {
    val HEADER = listOf(
        "session_id",
        "started_at",
        "ended_at",
        "end_reason",
        "recorded_duration_micros",
        "link_mode",
        "live_gap_count",
        "registry_state",
        "definitive_at",
        "analyzer_id",
        "analyzer_thresholds_hash",
        "unreliable",
        "device_model",
        "app_version_code",
        "cfg_set_closing_pause_millis",
        "cfg_rep_definition_id",
        "cfg_exercise_doubt_threshold",
        "cfg_rep_doubt_threshold",
        "cfg_load_doubt_threshold",
        "cfg_max_rest_doubts",
        "cfg_reconciliation_tolerance_millis",
        "cfg_bar_weight_kg",
        "cfg_discs",
        "cfg_body_weight_validity_days",
        "cfg_one_rm_formula_id",
        "cfg_camera_lens",
        "cfg_video_width",
        "cfg_video_height",
        "cfg_video_fps",
        "cfg_video_bitrate_bps",
    )

    private val DISCS = ListSerializer(DiscSpec.serializer())

    fun row(session: StrengthSessionRecord): List<String> = CsvRow()
        .text(session.id)
        .text(session.startedAt.toString())
        .text(session.endedAt?.toString())
        .text(session.endReason?.name)
        .long(session.recordedDurationMicros)
        .text(session.linkMode.name)
        .int(session.liveGapCount)
        .text(session.registryState.name)
        .text(session.definitiveAt?.toString())
        .text(session.analyzerId)
        .text(session.analyzerThresholdsHash)
        .flag(session.unreliable)
        .text(session.deviceModel)
        .int(session.appVersionCode)
        .int(session.config.setClosingPauseMillis)
        .text(session.config.repDefinitionId)
        .number(session.config.exerciseDoubtThreshold)
        .number(session.config.repDoubtThreshold)
        .number(session.config.loadDoubtThreshold)
        .int(session.config.maxRestDoubts)
        .int(session.config.reconciliationToleranceMillis)
        .number(session.config.barWeightKg)
        .text(Json.encodeToString(DISCS, session.config.discs))
        .int(session.config.bodyWeightValidityDays)
        .text(session.config.oneRmFormulaId)
        .text(session.config.cameraLens)
        .int(session.config.videoWidth)
        .int(session.config.videoHeight)
        .int(session.config.videoFps)
        .int(session.config.videoBitrateBps)
        .build()

    fun file(sessions: List<StrengthSessionRecord>): String = Csv.file(HEADER, sessions.map { row(it) })
}

/**
 * `strength_sets.csv`: una fila por serie. Cada valor que el usuario puede confirmar va con su origen y con lo que
 * detectó el PC al lado, que es lo que deja medir fuera de la app el criterio de la fase: cuántas reps de más o de
 * menos dio el detector antes de la corrección.
 */
object StrengthSetCsv {
    val HEADER = listOf(
        "set_id",
        "session_id",
        "order_index",
        "exercise",
        "exercise_origin",
        "exercise_confidence",
        "start_micros",
        "end_micros",
        "detected_rep_count",
        "rep_count",
        "rep_count_origin",
        "rep_count_confidence",
        "load_kg",
        "load_origin",
        "detected_load_kg",
        "load_confidence",
        "discs_read",
        "clip_name",
        "clip_sha256",
    )

    fun row(set: StrengthSetRecord): List<String> = CsvRow()
        .text(set.id)
        .text(set.sessionId)
        .int(set.orderIndex)
        .text(set.exercise?.name)
        .text(set.exerciseOrigin.name)
        .number(set.exerciseConfidence)
        .long(set.startMicros)
        .long(set.endMicros)
        .int(set.detectedRepCount)
        .int(set.repCount)
        .text(set.repCountOrigin.name)
        .number(set.repCountConfidence)
        .number(set.loadKg)
        .text(set.loadOrigin.name)
        .number(set.detectedLoadKg)
        .number(set.loadConfidence)
        .text(set.discsRead)
        .text(set.clipName)
        .text(set.clipSha256)
        .build()

    fun file(sets: List<StrengthSetRecord>): String = Csv.file(HEADER, sets.map { row(it) })
}

/** `strength_reps.csv`: una fila por rep, con sus tres instantes y los atributos que se midieron (vacíos si no). */
object StrengthRepCsv {
    val HEADER = listOf(
        "set_id",
        "rep_index",
        "start_micros",
        "turn_micros",
        "end_micros",
        "confidence",
        "bottom_reached",
        "top_reached",
        "mean_concentric_velocity_cm_per_s",
        "range_of_motion_cm",
    )

    fun row(rep: StrengthRepRecord): List<String> = CsvRow()
        .text(rep.setId)
        .int(rep.repIndex)
        .long(rep.startMicros)
        .long(rep.turnMicros)
        .long(rep.endMicros)
        .number(rep.confidence)
        .flag(rep.bottomReached)
        .flag(rep.topReached)
        .number(rep.meanConcentricVelocityCmPerS)
        .number(rep.rangeOfMotionCm)
        .build()

    fun file(reps: List<StrengthRepRecord>): String = Csv.file(HEADER, reps.map { row(it) })
}

/**
 * `strength_doubts.csv`: una fila por pregunta sobre una serie —la del detector y la que abrió el usuario—, con lo
 * detectado y lo respondido en su forma canónica (`StrengthDoubtValues`), así que se comparan con un `==`.
 * `reask_of` enlaza una pregunta repetida tras la reconciliación con la anterior, que no se reescribe.
 */
object StrengthDoubtCsv {
    val HEADER = listOf(
        "doubt_id",
        "session_id",
        "set_id",
        "set_start_micros",
        "kind",
        "raised_by",
        "moment",
        "confidence",
        "detected",
        "answer",
        "outcome",
        "asked_at",
        "answered_at",
        "reask_of",
    )

    fun row(doubt: StrengthDoubtRecord): List<String> = CsvRow()
        .text(doubt.id)
        .text(doubt.sessionId)
        .text(doubt.setId)
        .long(doubt.setStartMicros)
        .text(doubt.kind.name)
        .text(doubt.raisedBy.name)
        .text(doubt.moment.name)
        .number(doubt.confidence)
        .text(doubt.detected)
        .text(doubt.answer)
        .text(doubt.outcome.name)
        .text(doubt.askedAt?.toString())
        .text(doubt.answeredAt?.toString())
        .text(doubt.reaskOf)
        .build()

    fun file(doubts: List<StrengthDoubtRecord>): String = Csv.file(HEADER, doubts.map { row(it) })
}

/** `body_weights.csv`: el peso corporal, apuntado a mano. */
object BodyWeightCsv {
    val HEADER = listOf("body_weight_id", "recorded_at", "kg")

    fun row(entry: BodyWeightRecord): List<String> = CsvRow()
        .text(entry.id)
        .text(entry.recordedAt.toString())
        .number(entry.kg)
        .build()

    fun file(entries: List<BodyWeightRecord>): String = Csv.file(HEADER, entries.map { row(it) })
}
