package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.TimingDatabase
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.ExperimentDesign
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.PredictedOutcome
import app.lectio.core.model.PredictionDirection
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.TransferTestRecord
import app.lectio.core.model.UserPreferences
import app.lectio.data.export.DeviceDiscontinuityRecord
import app.lectio.data.export.ExportContext
import app.lectio.data.export.ExportData
import app.lectio.data.export.FullJson
import app.lectio.data.library.toEntity
import app.lectio.domain.DataImporter
import app.lectio.domain.ExportFormat
import app.lectio.domain.RestoreNotice
import app.lectio.domain.TextBodyStore
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.ByteArrayOutputStream
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El viaje entero de una copia de seguridad (docs/03 §5): exportar de una base y restaurar en otra.
 *
 * Es el test que de verdad prueba para qué existe el fichero. Los demás miran una pieza; este mira si
 * **lo que sale de un móvil entra en otro**, que es lo único que le importa a quien cambia de
 * dispositivo. Y comprueba lo que nadie piensa probar: que restaurar **dos veces** no duplique nada,
 * porque quien no está seguro de que la primera funcionó lo intenta otra vez.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomDataImporterTest {
    private lateinit var origen: LectioDatabase
    private lateinit var origenTiming: TimingDatabase
    private lateinit var destino: LectioDatabase
    private lateinit var destinoTiming: TimingDatabase
    private lateinit var otroDestino: LectioDatabase

    private val ahora = Instant.parse("2026-09-25T09:00:00Z")

    /** El reloj de la exportación y el de la marca de discontinuidad: fijo, para poder compararla. */
    private val relojFijo: Clock = Clock.fixed(ahora, ZoneOffset.UTC)

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        origen = enMemoria(context, LectioDatabase::class.java)
        origenTiming = enMemoria(context, TimingDatabase::class.java)
        destino = enMemoria(context, LectioDatabase::class.java)
        destinoTiming = enMemoria(context, TimingDatabase::class.java)
        otroDestino = enMemoria(context, LectioDatabase::class.java)
    }

    @After
    fun close() {
        origen.close()
        origenTiming.close()
        destino.close()
        destinoTiming.close()
        otroDestino.close()
    }

    @Test
    fun loQueSaleDeUnMovilEntraEnOtro() = runTest {
        sembrar()

        val informe = importer().restore(volcado())

        informe.written["sessions"] shouldBe 1
        informe.written["probes"] shouldBe 1
        withClue("y la sonda está de verdad en la base de destino, con sus campos") {
            val restaurada = RoomRetentionRepository(destino.retentionDao()).get("p1")
            restaurada?.originSessionId shouldBe "s1"
            restaurada?.delayBucket shouldBe DelayBucket.HOURS_24
            restaurada?.completedAt shouldBe null
        }
    }

    @Test
    fun restaurarDosVecesNoDuplicaNada() = runTest {
        // Quien no está seguro de que la primera funcionó lo intenta otra vez. Si eso duplicara
        // filas, la segunda restauración estropearía lo que la primera arregló.
        sembrar()
        val json = volcado()
        val importador = importer()

        importador.restore(json)
        val segunda = importador.restore(json)

        segunda.totalWritten shouldBe 0
        segunda.skipped["probes"] shouldBe 1
        segunda.skipped["sessions"] shouldBe 1
        withClue("y sigue habiendo una sola sonda") {
            RoomRetentionRepository(destino.retentionDao()).probesOf("s1").size shouldBe 1
        }
    }

    @Test
    fun unVolcadoDeOtraVersionDelEsquemaSeRechaza() = runTest {
        // Las columnas cambian entre versiones: leerlo dejaría campos a su valor por defecto sin
        // avisar, y un valor por defecto en una medida es indistinguible de una medida.
        val deOtraVersion = volcado().replace(
            "\"lectioSchemaVersion\": ${LectioDatabase.VERSION}",
            "\"lectioSchemaVersion\": ${LectioDatabase.VERSION - 1}",
        )

        val error = shouldThrow<BackupRefusedException> { importer().restore(deOtraVersion) }

        error.refusal.toString() shouldContain "WrongSchema"
    }

    @Test
    fun unTextoRestauradoSinSuCuerpoEnElDiscoSeDice() = runTest {
        // El volcado no lleva los cuerpos, y **el respaldo en la nube tampoco**: `files/texts/` está
        // excluido en backup_rules.xml y en el `<cloud-backup>` de data_extraction_rules.xml, por tamaño
        // (docs/03 §5.1). Sin el aviso, la biblioteca enseñaría textos que no se pueden abrir y nadie
        // sabría por qué; con un aviso que los diera por salvados en el respaldo, peor: quien restaura
        // de la nube no volvería a importar el original, que es lo único que los repone.
        sembrar()
        val json = volcado()

        val conCuerpo = importer().restore(json)
        val sinCuerpo = RoomDataImporter(otroDestino, destinoTiming, SinCuerpos, "Pixel 8").restore(json)

        withClue("con el fichero en el disco no hay nada que avisar") {
            conCuerpo.notices.filterIsInstance<RestoreNotice.MissingTextBodies>() shouldBe emptyList()
        }
        withClue("y sin él, se dice; la fila entra igual, porque quitarla dejaría su sesión sin texto") {
            sinCuerpo.notices.filterIsInstance<RestoreNotice.MissingTextBodies>()
                .single().count shouldBe 1
            sinCuerpo.written["texts"] shouldBe 1
        }
    }

    @Test
    fun lasMarcasDeCambioDeDispositivoViajanEnElVolcado() = runTest {
        // Sin esto, el lector que cambia de móvil dos veces pierde el primer corte: al restaurar en el
        // tercero se escribe la marca B→C y la de A→B no viajaba en el fichero, así que el gráfico de
        // docs/07 §8.2 dibujaría un corte menos de los que hubo y «un salto de 40 WPM parecería
        // progreso» (docs/10 §25d), que es justo lo que la marca existe para evitar.
        val corteViejo = DeviceDiscontinuityRecord(
            detectedAt = Instant.parse("2026-03-01T10:00:00Z"),
            fromDeviceModels = listOf("Pixel 5"),
            toDeviceModel = "Pixel 6",
        )
        val json = volcadoDe(
            ExportData(
                texts = listOf(texto()),
                sessions = listOf(sesion(device = "Pixel 6")),
                discontinuities = listOf(corteViejo),
            ),
        )

        val informe = RoomDataImporter(destino, destinoTiming, ConCuerpos, "Pixel 8", relojFijo).restore(json)

        informe.written["discontinuities"] shouldBe 1
        withClue("y en la base quedan LAS DOS: la de hace meses y la de esta restauración") {
            destino.discontinuityDao().allForExport().map { it.detectedAt } shouldContainExactly
                listOf(corteViejo.detectedAt, ahora)
        }
        withClue("la vieja llega intacta: si perdiera sus modelos diría de dónde no se vino") {
            val vieja = destino.discontinuityDao().allForExport().first()
            vieja.fromDeviceModels shouldContainExactly listOf("Pixel 5")
            vieja.toDeviceModel shouldBe "Pixel 6"
        }
        withClue("y la nueva se cuenta aparte del fichero, porque no viene de él (P1, G315)") {
            informe.notices.filterIsInstance<RestoreNotice.DiscontinuityMarked>().single().at shouldBe ahora
        }
    }

    @Test
    fun restaurarDosVecesNoDuplicaNiLasMarcas() = runTest {
        // Su clave primaria es el instante, así que la segunda pasada no añade una segunda línea al
        // gráfico; y de la segunda no entra ninguna sesión, así que tampoco se marca un corte nuevo:
        // eso sería afirmar que el hardware cambió dos veces.
        val corteViejo = DeviceDiscontinuityRecord(
            detectedAt = Instant.parse("2026-03-01T10:00:00Z"),
            fromDeviceModels = listOf("Pixel 5"),
            toDeviceModel = "Pixel 6",
        )
        val json = volcadoDe(
            ExportData(
                texts = listOf(texto()),
                sessions = listOf(sesion(device = "Pixel 6")),
                discontinuities = listOf(corteViejo),
            ),
        )
        val importador = RoomDataImporter(destino, destinoTiming, ConCuerpos, "Pixel 8", relojFijo)

        importador.restore(json)
        val segunda = importador.restore(json)

        segunda.written["discontinuities"] shouldBe null
        segunda.skipped["discontinuities"] shouldBe 1
        withClue("siguen siendo dos marcas, no cuatro") {
            destino.discontinuityDao().allForExport().size shouldBe 2
        }
        withClue("y se dice que NO se marca ninguna nueva, en vez de callarlo (P1 en las dos direcciones)") {
            segunda.notices.filterIsInstance<RestoreNotice.DiscontinuityNotMarked>().size shouldBe 1
            segunda.notices.filterIsInstance<RestoreNotice.DiscontinuityMarked>() shouldBe emptyList()
        }
    }

    @Test
    fun lasTresTablasDeLaV10ViajanEnElVolcado() = runTest {
        // El orden de las inserciones **es** el contrato: `experiment_slot.runId` es clave ajena con
        // CASCADE, así que escribir la plaza antes que su experimento haría fallar la inserción y con
        // ella la transacción entera. Si alguien las reordenara, este test se cae en rojo y no en
        // silencio.
        val json = volcadoDe(
            ExportData(
                texts = listOf(texto()),
                sessions = listOf(sesion()),
                experiments = listOf(experimento()),
                // Cumplida por la sesión que sí viaja: así la plaza no cuenta como
                // `SlotsWithMissingSession`, que es otro caso y tiene su test en `RestorePlanTest`.
                experimentSlots = listOf(plaza(sessionId = "s1")),
                transfers = listOf(prueba()),
            ),
        )

        val informe = RoomDataImporter(destino, destinoTiming, ConCuerpos, "Pixel 8", relojFijo).restore(json)

        informe.written["experiments"] shouldBe 1
        informe.written["experimentSlots"] shouldBe 1
        informe.written["transfers"] shouldBe 1
        withClue("y las filas están de verdad, con lo que las hace útiles: la predicción y la reserva") {
            val repo = RoomExperimentRepository(destino.experimentDao())
            repo.run("e1")?.prediction?.minimumDifference shouldBe 20.0
            repo.slotsOf("e1").single().sessionId shouldBe "s1"
            RoomTransferRepository(destino.transferDao()).all().single().matched shouldBe true
        }
        withClue("y se dice que entra uno en curso: con él no se puede preregistrar otro (docs/08 §2)") {
            informe.notices.filterIsInstance<RestoreNotice.ExperimentsInProgress>().single().count shouldBe 1
        }
    }

    @Test
    fun unaPlazaCuyoExperimentoYaEstabaEnLaBaseEntraIgual() = runTest {
        // Lo que prueba esto es **una línea sin guarda**: `existingKeys` tiene que rellenar
        // `experimentRunIds`, porque «el experimento va a estar» incluye «ya estaba» y el campo trae
        // valor por defecto vacío, así que olvidarlo compila. Sin él, la plaza de un experimento que
        // esta base ya tiene se descartaría como huérfana y el reparto llegaría incompleto.
        RoomExperimentRepository(destino.experimentDao()).preregister(experimento(), emptyList())
        val json = volcadoDe(ExportData(experimentSlots = listOf(plaza())))

        val informe = RoomDataImporter(destino, destinoTiming, ConCuerpos, "Pixel 8", relojFijo).restore(json)

        informe.written["experimentSlots"] shouldBe 1
        withClue("y no se cuenta como huérfana, que es lo que diría si su experimento no contara") {
            informe.notices.filterIsInstance<RestoreNotice.Orphans>() shouldBe emptyList()
        }
        withClue("el que ya estaba no se cuenta como que entra: ya bloqueaba antes de restaurar") {
            informe.written["experiments"] shouldBe null
            informe.notices.filterIsInstance<RestoreNotice.ExperimentsInProgress>() shouldBe emptyList()
        }
    }

    private fun <T : RoomDatabase> enMemoria(
        context: Context,
        clase: Class<T>,
    ): T = Room.inMemoryDatabaseBuilder(context, clase).allowMainThreadQueries().build()

    private suspend fun volcado(): String {
        val salida = ByteArrayOutputStream()
        RoomDataExporter(origen, origenTiming, relojFijo, appVersionCode = 42)
            .writeTo(salida, ExportFormat.FULL_JSON)
        return String(salida.toByteArray(), Charsets.UTF_8)
    }

    /**
     * Un volcado escrito **sin pasar por la base de origen**, para poner en el fichero exactamente las
     * filas que interesan. Sale del mismo [FullJson] que el de verdad, así que el formato es el mismo.
     */
    private fun volcadoDe(data: ExportData): String = FullJson.dump(
        data,
        ExportContext(
            exportedAt = ahora.toString(),
            exportedAtMillis = ahora.toEpochMilli(),
            lectioSchemaVersion = LectioDatabase.VERSION,
            timingSchemaVersion = TimingDatabase.VERSION,
            appVersionCode = 42,
        ),
    )

    private fun importer(cuerpos: TextBodyStore = ConCuerpos): DataImporter =
        RoomDataImporter(destino, destinoTiming, cuerpos, currentDevice = "Pixel 8")

    /** El mínimo que se sostiene: un texto, una sesión que lo leyó y una sonda de esa sesión. */
    private suspend fun sembrar() {
        origen.textDao().insert(texto().toEntity())
        origen.sessionDao().insert(sesion().toEntity())
        RoomRetentionRepository(origen.retentionDao()).save(sonda())
    }

    private fun sonda() = RetentionProbeRecord(
        id = "p1",
        originSessionId = "s1",
        originBlockId = null,
        scheduledFor = ahora.plusSeconds(86_400),
        completedAt = null,
        delayBucket = DelayBucket.HOURS_24,
        score = null,
        questionSetId = "qs1",
        notifiedAt = null,
    )

    /**
     * Un experimento **en curso**, que es lo que hace que la restauración tenga algo que avisar: con el
     * `endedAt` nulo, el lector no podrá preregistrar otro hasta cerrarlo (docs/08 §2).
     */
    private fun experimento() = ExperimentRunRecord(
        id = "e1",
        templateId = ExperimentId.D_CHUNKED_VS_WORD_BY_WORD,
        name = "¿Me sirven los grupos?",
        hypothesis = "con grupos de dos leo más rápido y entiendo lo mismo",
        prediction = PredictedOutcome(
            metric = ExperimentMetric.EFFECTIVE_WPM,
            direction = PredictionDirection.FAVORS_ARM,
            favoredArm = ReadingMode.CHUNKED.name,
            minimumDifference = 20.0,
        ),
        design = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
        arms = listOf(ReadingMode.CHUNKED.name, ReadingMode.RSVP.name),
        plannedSessionsPerArm = 12,
        textAssignmentSeed = -6_148_914_691_236_517_205L,
        genre = TextGenre.DIVULGACION,
        targetWpm = 400,
        chunkWordsPerFixation = 2,
        deviceModel = "Pixel 8",
        appVersionCode = 42,
        startedAt = Instant.parse("2026-09-22T09:00:00Z"),
        endedAt = null,
        conclusion = null,
    )

    /** Una plaza de [experimento]; sin sesión es «sin cumplir», y entonces su trozo está reservado. */
    private fun plaza(sessionId: String? = null) = ExperimentSlotRecord(
        id = "p0",
        runId = "e1",
        sessionIndex = 0,
        arm = ReadingMode.CHUNKED.name,
        textId = "t-g-a",
        segmentId = "g-a",
        sessionId = sessionId,
    )

    /** Una prueba de transferencia de la sesión que viaja: sin su sesión, `RestorePlan` la deja fuera. */
    /**
     * Una prueba de transferencia **sobre el texto que viaja en el mismo volcado** (`t1`), y no sobre uno
     * inventado: desde la revisión de la capa C, una prueba cuyo texto no entra se queda fuera, porque su
     * trozo es contra lo que se equipara la prueba siguiente de su número y sin él esa equiparación se
     * anotaría como «no había con qué equiparar», que sería falso (`RestorePlan`).
     */
    private fun prueba() = TransferTestRecord(
        id = "tt1",
        sessionId = "s1",
        stepIndex = 0,
        probe = 2,
        textId = "t1",
        segmentId = "t1-k0",
        referenceSegmentId = "g-a",
        difficultyDelta = -0.03,
        lengthRatio = 1.07,
        matched = true,
    )

    private fun texto() = TextRecord(
        id = "t1",
        title = "Las mareas",
        author = null,
        source = TextSource.PASTED,
        originalUri = null,
        contentPath = "texts/t1.txt",
        contentHash = "h1",
        language = "es",
        genre = TextGenre.DIVULGACION,
        genreAssignedBy = AssignedBy.USER,
        wordCount = 400,
        charCount = 2_000,
        syllableCount = 900,
        sentenceCount = 20,
        paragraphCount = 4,
        inflesz = null,
        fernandezHuerta = null,
        meanWordLength = 5.0,
        meanSentenceLength = 20.0,
        rareWordRatio = null,
        lexiconId = "lex-1",
        difficultyScore = 0.5,
        ocrUsed = false,
        extractionQuality = 1.0,
        importedAt = Instant.parse("2026-09-20T10:00:00Z"),
        lastOpenedAt = null,
        isCurated = false,
    )

    private fun sesion(device: String = "Pixel 8") = SessionRecord(
        id = "s1",
        profileId = "local",
        startedAt = Instant.parse("2026-09-25T08:00:00Z"),
        endedAt = Instant.parse("2026-09-25T08:10:00Z"),
        mode = ReadingMode.RSVP,
        textId = "t1",
        segmentId = null,
        levelId = null,
        plannedBy = SessionOrigin.FREE,
        role = SessionRole.STANDARD.name,
        experimentRunId = null,
        experimentArm = null,
        textGenre = TextGenre.DIVULGACION,
        textDifficultyScore = 0.5,
        difficultyFormulaId = "d1",
        wordsPresented = 400,
        charsPresented = 2_000,
        syllablesPresented = 900,
        activeMillis = 60_000,
        nominalWpm = 400,
        nominalMillis = 60_000,
        achievedWpm = 400.0,
        comprehension = null,
        comprehensionCorrected = null,
        effectiveWpm = null,
        scoreFormulaId = "NONE",
        retentionImmediate = null,
        backtrackCount = 0,
        pauseCount = 0,
        speedAdjustCount = 0,
        completed = true,
        timingValid = true,
        extractionQualityLow = false,
        powerSaveActive = false,
        excludedFromAnalysis = false,
        timingJitterP95Nanos = 0,
        displayRefreshHz = 60f,
        deviceModel = device,
        appVersionCode = 42,
        config = SessionConfigSnapshot.of(UserPreferences(), lexiconId = "lex-1", orpAbSeed = null),
    )

    private object ConCuerpos : TextBodyStore {
        override suspend fun hasBody(contentPath: String) = true
    }

    private object SinCuerpos : TextBodyStore {
        override suspend fun hasBody(contentPath: String) = false
    }
}
