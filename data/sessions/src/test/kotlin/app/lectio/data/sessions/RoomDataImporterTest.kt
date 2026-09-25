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
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.data.library.toEntity
import app.lectio.domain.DataImporter
import app.lectio.domain.ExportFormat
import app.lectio.domain.TextBodyStore
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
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
            conCuerpo.warnings.none { it.contains("sin su cuerpo") } shouldBe true
        }
        withClue("y sin él, se dice; la fila entra igual, porque quitarla dejaría su sesión sin texto") {
            sinCuerpo.warnings.any { it.contains("sin su cuerpo") } shouldBe true
            sinCuerpo.written["texts"] shouldBe 1
        }
        withClue("y el aviso no da el cuerpo por salvado en el respaldo, y dice qué hacer (P1, docs/00)") {
            val aviso = sinCuerpo.warnings.single { it.contains("sin su cuerpo") }
            aviso shouldNotContain "viaja con el respaldo"
            aviso shouldContain "importar el documento original"
        }
    }

    private fun <T : RoomDatabase> enMemoria(
        context: Context,
        clase: Class<T>,
    ): T = Room.inMemoryDatabaseBuilder(context, clase).allowMainThreadQueries().build()

    private suspend fun volcado(): String {
        val salida = ByteArrayOutputStream()
        RoomDataExporter(origen, origenTiming, Clock.fixed(ahora, ZoneOffset.UTC), appVersionCode = 42)
            .writeTo(salida, ExportFormat.FULL_JSON)
        return String(salida.toByteArray(), Charsets.UTF_8)
    }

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

    private fun sesion() = SessionRecord(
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
        deviceModel = "Pixel 8",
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
