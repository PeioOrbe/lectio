package app.lectio.data.export

import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillTrialRecord
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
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
import app.lectio.core.model.TransferTestRecord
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
    /**
     * Las marcas de cambio de dispositivo (docs/10 §25d), la tabla que estrena la v9.
     *
     * Va a los **dos** ficheros, y es la única de las añadidas por la fase 7 de la que eso se puede
     * decir. Al volcado, porque sin ella restaurar en un tercer móvil pierde el corte de hace un año
     * y el gráfico dibuja uno menos de los que hubo. Y al paquete de investigación, porque quien
     * analice una serie temporal en R necesita saber dónde cambió el hardware **igual que** el panel
     * de la app: sin ese dato, un salto de 40 WPM entre dos meses se lee como progreso. El argumento
     * es el mismo que metió `probes.csv` en el paquete: **este hecho no está en ningún otro sitio**.
     * `sessions.csv` trae un `device_model` por sesión, y de ahí no sale —no distingue «cambié de
     * móvil y traje mi historial» de «leí una sesión en la tablet», no dice de dónde vino el volcado,
     * y no existe hasta que hay una sesión nueva después de restaurar—.
     */
    val discontinuities: List<DeviceDiscontinuityRecord> = emptyList(),
    /**
     * Los experimentos preregistrados (`experiment_run`, la v10) y sus plazas (`experiment_slot`), y
     * las pruebas de transferencia hechas (`transfer_test`). Las tres van a los **dos** ficheros, como
     * las marcas de cambio de dispositivo y por el mismo motivo: **el hecho no está en ningún otro
     * sitio**.
     *
     * Al volcado, porque sin ellas restaurar deja un experimento a medias sin su hipótesis —y una
     * hipótesis que se vuelve a escribir después de ver los números no es un preregistro (docs/08
     * §2)— y una serie de transferencia sin saber qué prueba era cada punto ni contra qué se equiparó.
     *
     * Y al paquete de investigación, porque es lo que hace analizable un experimento fuera de la app:
     * `sessions.csv` trae `experiment_run_id` y `experiment_arm` por sesión, pero no la hipótesis, ni
     * la predicción con la que se compara, ni el reparto que decidió qué brazo leía qué texto. Sin
     * `experiments.csv` y `slots.csv`, quien lo abra en R puede promediar por brazo y **no** puede
     * decir si la predicción se cumplió ni comprobar que las dos condiciones vieron la misma
     * dificultad media, que es lo que hace que la comparación signifique algo (docs/08 §3.1).
     * `transfers.csv` es el mismo argumento para la serie de §4.3: el número de prueba, el trozo que
     * leyó y su equiparación no están en ninguna otra tabla.
     */
    val experiments: List<ExperimentRunRecord> = emptyList(),
    val experimentSlots: List<ExperimentSlotRecord> = emptyList(),
    val transfers: List<TransferTestRecord> = emptyList(),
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
 * **Desde la fase 8 no queda ninguna fuera**: `experiments.csv`, `slots.csv` y `transfers.csv` eran
 * la excepción mientras sus tablas no existían, y con la v10 existen, así que viajan como las demás.
 * Hoy viajan con cero filas, que es la verdad: ninguna pantalla preregistra todavía un experimento
 * (eso es la capa D), y una fila de cero es lo que hay que poder distinguir de un fichero que falta.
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
        "discontinuities.csv" to DiscontinuityCsv.HEADER,
        "experiments.csv" to ExperimentCsv.HEADER,
        "slots.csv" to SlotCsv.HEADER,
        "transfers.csv" to TransferCsv.HEADER,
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
        // Va al paquete y no solo al volcado. El motivo, en el campo `discontinuities` de
        // [ExportData]: sin ella una serie temporal analizada fuera de la app no sabe dónde cambió el
        // hardware, y ese hecho no está en ninguna otra tabla.
        BundleEntry("discontinuities.csv", DiscontinuityCsv.file(data.discontinuities)),
        // Las tres de la fase 8, por el mismo argumento y en el campo `experiments` de [ExportData]:
        // `sessions.csv` trae el experimento y el brazo de cada sesión, pero la predicción con la que
        // se compara y el reparto que decidió qué brazo leía qué trozo no están en ninguna otra tabla,
        // así que sin ellas un experimento se puede promediar y no se puede juzgar.
        BundleEntry("experiments.csv", ExperimentCsv.file(data.experiments)),
        BundleEntry("slots.csv", SlotCsv.file(data.experimentSlots)),
        BundleEntry("transfers.csv", TransferCsv.file(data.transfers)),
    )
}
