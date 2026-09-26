package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.TimingDatabase
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.data.export.ProbeCsv
import app.lectio.data.export.ResearchBundle
import app.lectio.data.export.SessionCsv
import app.lectio.domain.ExportFormat
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.zip.ZipInputStream
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La exportación leyendo de verdad las dos bases (docs/03 §5).
 *
 * Lo que prueba es el cableado completo, que es donde falla una exportación: **las doce consultas
 * corren contra el esquema real** y lo que sale es un fichero que se puede volver a abrir. Que el
 * formato sea correcto lo prueban los tests de `:data:export`; aquí lo que se mira es que las tablas
 * lleguen, y que una tabla vacía salga con su cabecera en vez de no salir.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomDataExporterTest {
    private lateinit var db: LectioDatabase
    private lateinit var timingDb: TimingDatabase
    private lateinit var exporter: RoomDataExporter

    private val ahora = Instant.parse("2026-09-24T18:00:00Z")

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        timingDb = Room.inMemoryDatabaseBuilder(context, TimingDatabase::class.java).allowMainThreadQueries().build()
        exporter = RoomDataExporter(db, timingDb, Clock.fixed(ahora, ZoneOffset.UTC), appVersionCode = 42)
    }

    @After
    fun close() {
        db.close()
        timingDb.close()
    }

    @Test
    fun elPaqueteSaleConSusTreceTablasAunqueLaBaseEsteVacia() = runTest {
        // Recién instalada no hay nada, y eso NO es lo mismo que no exportar: un fichero ausente se
        // lee como «esta versión no exportaba eso» y uno con cabecera y cero filas, como «no hubo».
        //
        // Trece, no doce: la decimotercera es `discontinuities.csv`, que la v9 añadió a la lista de
        // docs/03 §5 por el motivo que está escrito allí y en el KDoc de `DiscontinuityCsv`. El
        // conjunto se escribe entero y a mano, y no se deduce de `ResearchBundleWriter.TABLES`: con
        // la lista del código a los dos lados, añadir un fichero que docs/03 §5 no recoja pasaría sin
        // que nadie se enterara, que es justo lo que este test tiene que impedir.
        val salida = ByteArrayOutputStream()

        exporter.writeTo(salida, ExportFormat.RESEARCH_BUNDLE)

        val ficheros = leer(salida.toByteArray())
        ficheros.keys shouldBe setOf(
            ResearchBundle.README, ResearchBundle.SCHEMA,
            "sessions.csv", "steps.csv", "blocks.csv", "segments.csv", "events.csv", "questions.csv",
            "answers.csv", "timing.csv", "drills.csv", "drill_trials.csv", "fatigue.csv", "probes.csv",
            "discontinuities.csv",
        )
        withClue("cada CSV vacío trae su cabecera y ninguna fila") {
            ficheros.getValue("sessions.csv") shouldBe SessionCsv.HEADER.joinToString(",") + "\n"
        }
    }

    @Test
    fun loQueHayEnLaBaseLlegaAlFichero() = runTest {
        // Una sonda basta para probar el camino entero: consulta, traducción a registro y escritura.
        RoomRetentionRepository(db.retentionDao()).save(
            RetentionProbeRecord(
                id = "p1",
                originSessionId = "s1",
                originBlockId = null,
                scheduledFor = ahora.plusSeconds(86_400),
                completedAt = null,
                delayBucket = DelayBucket.HOURS_24,
                score = null,
                questionSetId = "qs1",
                notifiedAt = null,
            ),
        )
        val salida = ByteArrayOutputStream()

        exporter.writeTo(salida, ExportFormat.RESEARCH_BUNDLE)

        val probes = leer(salida.toByteArray()).getValue("probes.csv").trim().split("\n")
        probes.size shouldBe 2
        probes[0] shouldBe ProbeCsv.HEADER.joinToString(",")
        withClue("y la sonda sin responder deja sus celdas vacías, que no es un cero") {
            probes[1] shouldContain "p1,s1,,HOURS_24,"
        }
    }

    @Test
    fun elCsvDeSesionesNoEsElPaquete() = runTest {
        // Es el fichero de «ábrelo en una hoja de cálculo»: una sola tabla, sin comprimir.
        val salida = ByteArrayOutputStream()

        exporter.writeTo(salida, ExportFormat.SESSIONS_CSV)

        String(salida.toByteArray(), Charsets.UTF_8) shouldBe SessionCsv.HEADER.joinToString(",") + "\n"
    }

    @Test
    fun elVolcadoLlevaLaVersionDeLasDosBases() = runTest {
        // Sin ellas, quien restaure no sabe contra qué migraciones está leyendo el fichero, y esas
        // versiones salen de las propias bases y no de un número que alguien pasa aparte.
        val salida = ByteArrayOutputStream()

        exporter.writeTo(salida, ExportFormat.FULL_JSON)

        val volcado = String(salida.toByteArray(), Charsets.UTF_8)
        volcado shouldContain "\"lectioSchemaVersion\": ${LectioDatabase.VERSION}"
        volcado shouldContain "\"timingSchemaVersion\": ${TimingDatabase.VERSION}"
        withClue("y la marca de la exportación es la del reloj inyectado, no la del reloj de pared") {
            volcado shouldContain "\"exportedAt\": \"$ahora\""
        }
    }

    private fun leer(bytes: ByteArray): Map<String, String> = ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        generateSequence { zip.nextEntry }
            .map { it.name to zip.readBytes().toString(Charsets.UTF_8) }
            .toList()
            .toMap()
    }
}
