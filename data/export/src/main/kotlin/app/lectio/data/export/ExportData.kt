package app.lectio.data.export

import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillTrialRecord
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.LevelProgressRecord
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionSetRecord
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.UserProfileRecord

/**
 * Todo lo que va a una exportación, ya leído de las dos bases.
 *
 * Es un volcado en memoria a propósito, y el límite está medido: el usuario es **uno** y las
 * muestras de timing se podan a los seis meses (docs/03 §5.1). Si algún día no cupiera, lo que
 * cambia es esto y no los escritores, que ya trabajan tabla a tabla.
 */
data class ExportData(
    val sessions: List<SessionRecord> = emptyList(),
    val steps: List<SessionStepRecord> = emptyList(),
    val blocks: List<BlockRecord> = emptyList(),
    val segments: List<BlockSegmentRecord> = emptyList(),
    val events: List<InteractionRecord> = emptyList(),
    val questions: List<Pair<QuestionRecord, QuestionSetRecord>> = emptyList(),
    val answers: List<AnswerRecord> = emptyList(),
    val timing: List<PresentationSampleRecord> = emptyList(),
    val drills: List<DrillResultRecord> = emptyList(),
    val drillTrials: List<DrillTrialRecord> = emptyList(),
    val fatigue: List<FatigueReportRecord> = emptyList(),
    val probes: List<RetentionProbeRecord> = emptyList(),
    // --- Solo para `lectio-full.json`: el paquete de investigación NO las lleva ---
    //
    // La lista de ficheros del paquete la fija docs/03 §5 y estas no están en ella. Pero el volcado
    // es «todas las tablas» y es **de donde se restaura**, así que sin ellas una restauración deja
    // cada sesión apuntando a un `textId` que no existe y **borra el estado del adaptativo**: la
    // curva, la velocidad sostenible y la meseta, que es lo más irreemplazable que hay después de
    // las propias sesiones. Faltaban, y por eso el volcado no era un volcado completo.
    val texts: List<TextRecord> = emptyList(),
    val textSegments: List<TextSegmentRecord> = emptyList(),
    val adaptiveStates: List<AdaptiveStateRecord> = emptyList(),
    val adaptiveUpdates: List<AdaptiveUpdateRecord> = emptyList(),
    val levels: List<LevelProgressRecord> = emptyList(),
    val profiles: List<UserProfileRecord> = emptyList(),
)

/** De dónde salió la exportación: lo que el diccionario y el `schema.json` tienen que decir. */
data class ExportContext(
    val exportedAt: String,
    val exportedAtMillis: Long,
    val lectioSchemaVersion: Int,
    val timingSchemaVersion: Int,
    val appVersionCode: Int,
)

/**
 * Arma `lectio-research-bundle.zip` (docs/03 §5): convierte [ExportData] en los ficheros del paquete.
 *
 * **Las tablas vacías viajan igual, con su cabecera y sin filas.** No es indiferente: un fichero
 * ausente se lee como «esta versión no exportaba eso» y uno con cabecera y cero filas se lee como
 * «no hubo ninguno», que es lo que de verdad pasa cuando todavía no se ha hecho ningún ejercicio.
 * La única tabla que **no** viaja es `experiments.csv`, y el diccionario dice por qué: su tabla
 * llega con la fase 8, así que ahí sí hay una diferencia entre «ninguno» y «no existe».
 */
object ResearchBundleWriter {
    /** Fichero → cabecera, en el orden en que se escriben. Es de donde sale el `schema.json`. */
    val TABLES: Map<String, List<String>> = linkedMapOf(
        "sessions.csv" to SessionCsv.HEADER,
        "steps.csv" to StepCsv.HEADER,
        "blocks.csv" to BlockCsv.HEADER,
        "segments.csv" to SegmentCsv.HEADER,
        "events.csv" to EventCsv.HEADER,
        "questions.csv" to QuestionCsv.HEADER,
        "answers.csv" to AnswerCsv.HEADER,
        "timing.csv" to TimingCsv.HEADER,
        "drills.csv" to DrillCsv.HEADER,
        "drill_trials.csv" to DrillTrialCsv.HEADER,
        "fatigue.csv" to FatigueCsv.HEADER,
        "probes.csv" to ProbeCsv.HEADER,
    )

    fun entries(
        data: ExportData,
        context: ExportContext,
    ): List<BundleEntry> = listOf(
        BundleEntry(
            ResearchBundle.README,
            VariableDictionary.readme(
                exportedAt = context.exportedAt,
                lectioSchemaVersion = context.lectioSchemaVersion,
                timingSchemaVersion = context.timingSchemaVersion,
                appVersionCode = context.appVersionCode,
            ),
        ),
        BundleEntry(
            ResearchBundle.SCHEMA,
            BundleSchema.json(TABLES, context.lectioSchemaVersion, context.timingSchemaVersion),
        ),
        BundleEntry("sessions.csv", SessionCsv.file(data.sessions)),
        BundleEntry("steps.csv", StepCsv.file(data.steps)),
        BundleEntry("blocks.csv", BlockCsv.file(data.blocks)),
        BundleEntry("segments.csv", SegmentCsv.file(data.segments)),
        BundleEntry("events.csv", EventCsv.file(data.events)),
        BundleEntry("questions.csv", QuestionCsv.file(data.questions)),
        BundleEntry("answers.csv", AnswerCsv.file(data.answers)),
        BundleEntry("timing.csv", TimingCsv.file(data.timing)),
        BundleEntry("drills.csv", DrillCsv.file(data.drills)),
        BundleEntry("drill_trials.csv", DrillTrialCsv.file(data.drillTrials)),
        BundleEntry("fatigue.csv", FatigueCsv.file(data.fatigue)),
        BundleEntry("probes.csv", ProbeCsv.file(data.probes)),
    )
}
