package app.lectio.data.sessions

import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.StrengthDatabase
import app.lectio.core.database.TimingDatabase
import app.lectio.core.database.entity.DeviceDiscontinuityEntity
import app.lectio.core.database.entity.InteractionEventEntity
import app.lectio.core.database.entity.PresentationSampleEntity
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.data.export.DeviceDiscontinuityRecord
import app.lectio.data.export.ExportContext
import app.lectio.data.export.ExportData
import app.lectio.data.export.FullJson
import app.lectio.data.export.ResearchBundle
import app.lectio.data.export.ResearchBundleWriter
import app.lectio.data.export.SessionCsv
import app.lectio.data.export.StrengthBackup
import app.lectio.data.library.toRecord
import app.lectio.domain.DataExporter
import app.lectio.domain.ExportFormat
import java.io.OutputStream
import java.time.Clock

/**
 * [DataExporter] sobre las dos bases (docs/03 §5).
 *
 * **Vive aquí y no en `:data:export` por una razón concreta**: los traductores de entidad a registro
 * ya están en este módulo, y duplicarlos en el otro es la forma más segura de que las dos copias se
 * separen sin que nadie lo note —y una exportación que traduce mal es peor que ninguna—. Así
 * `:data:export` se queda con lo suyo, que es **cómo se da forma** a los datos, y este módulo pone
 * **de dónde salen**.
 *
 * Lee de las **dos** bases: `lectio.db` y `timing.db`, que son ficheros distintos porque las muestras
 * de presentación quedan fuera del respaldo en la nube (docs/03 §5.1). Una exportación es la única
 * copia de esas muestras que sobrevive a un cambio de móvil.
 *
 * **No es una instantánea coherente.** Cada consulta ve la base en el momento en que corre, y una
 * sesión que se cierre a la mitad de la exportación puede salir a medias —su fila sí, su último
 * fragmento no—. No se resuelve con una transacción porque la exportación es larga y bloquearía la
 * escritura de quien esté leyendo justo entonces. La copia automática diaria **empieza** cuando
 * ninguna pantalla presenta, porque `RunDailyExport` espera a la puerta de la presentación
 * (`PresentationGate`, docs/02 §2.3) antes de llamar aquí; pero una lectura que se abra con la copia ya
 * en marcha no la para, y la exportación manual no mira la puerta. Queda dicho porque quien analice
 * dos exportaciones seguidas puede ver la diferencia y merece saber de dónde sale.
 */
class RoomDataExporter(
    private val lectio: LectioDatabase,
    private val timingDb: TimingDatabase,
    /**
     * La fuerza (fase 12), por su puerto y no abriendo `strength.db`: esa base es de `:data:strength` (docs/09 G775).
     * Sin valor por defecto, a propósito: un exportador construido sin decidir de dónde sale la fuerza no compila, en
     * vez de escribir una sección vacía que diría «no hubo ninguna».
     */
    private val strength: StrengthBackup,
    private val clock: Clock,
    private val appVersionCode: Int,
) : DataExporter {
    // Las dos bases enteras y no sus ocho DAO sueltos: así las versiones de esquema que el fichero
    // tiene que declarar salen de las propias bases y no de un número que alguien pasa aparte y se
    // queda viejo en la siguiente migración.
    private val sessions get() = lectio.sessionDao()
    private val blocks get() = lectio.blockDao()
    private val questions get() = lectio.questionDao()
    private val answers get() = lectio.answerDao()
    private val drills get() = lectio.drillDao()
    private val fatigue get() = lectio.fatigueDao()
    private val probes get() = lectio.retentionDao()
    private val timing get() = timingDb.timingDao()
    private val texts get() = lectio.textDao()
    private val adaptive get() = lectio.adaptiveDao()
    private val levels get() = lectio.levelDao()
    private val profiles get() = lectio.profileDao()
    private val discontinuities get() = lectio.discontinuityDao()
    private val experimentRuns get() = lectio.experimentDao()
    private val transferTests get() = lectio.transferDao()
    private val bookQuizzes get() = lectio.bookQuizDao()
    private val summaries get() = lectio.summaryDao()
    private val bookmarks get() = lectio.bookmarkDao()
    private val highlights get() = lectio.highlightDao()

    override suspend fun writeTo(
        out: OutputStream,
        format: ExportFormat,
    ) {
        val context = context()
        when (format) {
            // Solo las sesiones: es el fichero de «ábrelo en una hoja de cálculo», y leer el resto
            // de las tablas para tirarlas sería trabajo y batería por nada. Menos los pasos y los
            // fragmentos, de los que sale su última columna, `read_in_pages_before` (G676), que no se guarda.
            ExportFormat.SESSIONS_CSV -> out.write(
                SessionCsv.file(
                    sessions = sessions.allForExport().map { it.toRecord() },
                    steps = sessions.allStepsForExport().map { it.toRecord() },
                    blocks = blocks.allForExport().map { it.toRecord() },
                ),
            )
            ExportFormat.FULL_JSON -> out.write(FullJson.dump(readAll(), context))
            ExportFormat.RESEARCH_BUNDLE ->
                ResearchBundle.write(out, ResearchBundleWriter.entries(readAll(), context), context.exportedAtMillis)
        }
        out.flush()
    }

    private fun context(): ExportContext {
        val now = clock.instant()
        return ExportContext(
            exportedAt = now.toString(),
            exportedAtMillis = now.toEpochMilli(),
            lectioSchemaVersion = LectioDatabase.VERSION,
            timingSchemaVersion = TimingDatabase.VERSION,
            appVersionCode = appVersionCode,
            // De la propia base, como las otras dos: es el único origen de la versión de la sección de la fuerza.
            strengthSchemaVersion = StrengthDatabase.VERSION,
        )
    }

    private suspend fun readAll(): ExportData {
        val sets = questions.allSetsForExport().map { it.toRecord() }.associateBy { it.id }
        return ExportData(
            sessions = sessions.allForExport().map { it.toRecord() },
            steps = sessions.allStepsForExport().map { it.toRecord() },
            blocks = blocks.allForExport().map { it.toRecord() },
            segments = blocks.allSegmentsForExport().map { it.toRecord() },
            events = blocks.allEventsForExport().map { it.toRecord() },
            // Cada pregunta viaja con su conjunto para que `questions.csv` se lea solo. Una pregunta
            // sin conjunto no se exporta: no podría decir de qué texto ni con qué calidad es, y una
            // fila con esas dos columnas vacías se leería como si el dato no existiera.
            questions = questions.allQuestionsForExport().mapNotNull { question ->
                sets[question.questionSetId]?.let { question.toRecord() to it }
            },
            answers = answers.allForExport().map { it.toRecord() },
            timing = timing.allForExport().map { it.toRecord() },
            drills = drills.allForExport().map { it.toRecord() },
            drillTrials = drills.allTrialsForExport().map { it.toRecord() },
            fatigue = fatigue.allForExport().map { it.toRecord() },
            probes = probes.allForExport().map { it.toRecord() },
            // Sin esta línea el campo se queda con su `emptyList()` por defecto: compila, y el volcado
            // sale sin ni una marca de cambio de dispositivo. Es justo lo que §25d existe para evitar.
            discontinuities = discontinuities.allForExport().map { it.toRecord() },
            // Las tres de la v10, con el mismo aviso que la línea de arriba: los campos de [ExportData]
            // traen `emptyList()` por defecto, así que olvidarlas no rompe nada y deja el paquete con
            // tres cabeceras y cero filas, que se lee como «no hubo ningún experimento». Van las dos
            // tablas del experimento seguidas porque salen del mismo DAO: el preregistro escribe la fila
            // y su reparto en una transacción, y leerlos separados no tendría sentido.
            experiments = experimentRuns.allRunsForExport().map { it.toRecord() },
            experimentSlots = experimentRuns.allSlotsForExport().map { it.toRecord() },
            transfers = transferTests.allForExport().map { it.toRecord() },
            // Las dos del cuestionario del libro (v11), con el mismo aviso: sin estas líneas el paquete
            // saldría con dos cabeceras y cero filas, que se lee como «no se hizo ningún cuestionario», y
            // el volcado perdería lo respondido. Los traductores son los de `RoomBookQuizRepository`, que
            // son la única copia.
            bookQuizzes = bookQuizzes.allQuizzesForExport().map { it.toRecord() },
            bookQuizItems = bookQuizzes.allItemsForExport().map { it.toRecord() },
            // Las dos de la v12 (fase 11), con el mismo aviso: sin estas líneas el paquete saldría con dos
            // cabeceras y cero filas, que se lee como «no se marcó nada», y el volcado perdería las marcas y
            // las notas del lector. Los traductores son los de `RoomAnnotationRepository`, la única copia.
            bookmarks = bookmarks.allForExport().map { it.toRecord() },
            highlights = highlights.allForExport().map { it.toRecord() },
            // Las seis que solo van al volcado. Se leen siempre, también para el paquete, y ahí las
            // ignora `ResearchBundleWriter`: son unos cientos de filas contra las decenas de miles
            // de `presentation_sample`, y partir la lectura en dos caminos es una forma de que uno
            // de los dos se quede sin una tabla al añadirla.
            texts = texts.allForExport().map { it.toRecord() },
            textSegments = texts.allSegmentsForExport().map { it.toRecord() },
            adaptiveStates = adaptive.allStatesForExport().map { it.toRecord() },
            adaptiveUpdates = adaptive.allUpdatesForExport().map { it.toRecord() },
            levels = levels.allForExport().map { it.toRecord() },
            profiles = profiles.allForExport().map { it.toRecord() },
            // La séptima, de la v11: la cola del modelo del PC. Solo la usa el volcado, y con sus
            // traductores de `RoomSummaryRepository`. Sin ella, restaurar reenviaría al PC los trozos ya
            // resumidos (docs/10 §145).
            summaries = summaries.allForExport().map { it.toRecord() },
            // La fuerza (fase 12): las cinco tablas de `strength.db`, que van a los dos ficheros.
            strength = strength.read(),
        )
    }

    private fun OutputStream.write(text: String) = write(text.toByteArray(Charsets.UTF_8))
}

/**
 * El sentido contrario de `toEntity`, que hasta ahora no hacía falta: nadie volvía a leer un evento.
 * El `rowId` no viaja —es de la base, no del dato— y por eso el registro no lo tiene.
 */
internal fun InteractionEventEntity.toRecord() = InteractionRecord(
    blockId = blockId,
    segmentIndex = segmentIndex,
    atOffsetNanos = atOffsetNanos,
    type = type,
    wordIndex = wordIndex,
    valueAfter = valueAfter,
)

/**
 * Igual que el de los eventos. **`recordedAt` no viaja**: es la fecha por la que se podan las
 * muestras a los seis meses (docs/03 §5.1), no un dato de la presentación, y el registro no lo
 * tiene. Lo que sitúa a la muestra en el tiempo es su `nominalOnsetNanos` dentro del segmento.
 */
internal fun PresentationSampleEntity.toRecord() = PresentationSampleRecord(
    blockId = blockId,
    segmentIndex = segmentIndex,
    itemIndex = itemIndex,
    wordIndex = wordIndex,
    itemChars = itemChars,
    itemWords = itemWords,
    nominalDurationNanos = nominalDurationNanos,
    actualDurationNanos = actualDurationNanos,
    nominalOnsetNanos = nominalOnsetNanos,
    onsetOffsetNanos = onsetOffsetNanos,
    orpIndex = orpIndex,
    orpStrategyId = orpStrategyId,
    anchorRelaxed = anchorRelaxed,
)

/**
 * La marca de cambio de dispositivo a su registro, para que la tabla **también se exporte** y no solo se
 * restaure: sin esto el volcado saldría con `discontinuities` vacío y un tercer móvil perdería los cortes
 * anteriores, que es medio arreglo de docs/10 §25d.
 *
 * Vive con las otras dos de este fichero y no junto al `toEntity` que la restaura, que está en
 * `RoomDataImporter.kt`: el sentido de leer es de aquí. Estuvo allí un tiempo porque la oleada que la
 * escribió no podía tocar este fichero.
 */
internal fun DeviceDiscontinuityEntity.toRecord() = DeviceDiscontinuityRecord(
    detectedAt = detectedAt,
    fromDeviceModels = fromDeviceModels,
    toDeviceModel = toDeviceModel,
)
