package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.StrengthDatabase
import app.lectio.core.database.TimingDatabase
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
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TransferTestRecord
import app.lectio.data.export.BackupParse
import app.lectio.data.export.BookQuizCsv
import app.lectio.data.export.BookQuizItemCsv
import app.lectio.data.export.BookmarkCsv
import app.lectio.data.export.ExperimentCsv
import app.lectio.data.export.FullJsonReader
import app.lectio.data.export.HighlightCsv
import app.lectio.data.export.ProbeCsv
import app.lectio.data.export.ResearchBundle
import app.lectio.data.export.SessionCsv
import app.lectio.data.export.SlotCsv
import app.lectio.data.export.TransferCsv
import app.lectio.data.library.toEntity
import app.lectio.data.strength.RoomStrengthBackup
import app.lectio.domain.ExportFormat
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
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
 * Lo que prueba es el cableado completo, que es donde falla una exportación: **las consultas de
 * exportación corren contra el esquema real** y lo que sale es un fichero que se puede volver a abrir.
 * Que el formato sea correcto lo prueban los tests de `:data:export`; aquí lo que se mira es que las
 * tablas lleguen, y que una tabla vacía salga con su cabecera en vez de no salir.
 *
 * El recuento de ficheros va escrito a mano y no sale de `ResearchBundleWriter.TABLES`: con la lista
 * del código a los dos lados, una tabla nueva que docs/03 §5 no recoja entraría sin que nadie se
 * enterara.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomDataExporterTest {
    private lateinit var db: LectioDatabase
    private lateinit var timingDb: TimingDatabase
    private lateinit var strengthDb: StrengthDatabase
    private lateinit var exporter: RoomDataExporter

    private val ahora = Instant.parse("2026-09-24T18:00:00Z")

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        timingDb = Room.inMemoryDatabaseBuilder(context, TimingDatabase::class.java).allowMainThreadQueries().build()
        strengthDb = Room.inMemoryDatabaseBuilder(context, StrengthDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        exporter = RoomDataExporter(
            db,
            timingDb,
            RoomStrengthBackup(strengthDb),
            Clock.fixed(ahora, ZoneOffset.UTC),
            appVersionCode = 42,
        )
    }

    @After
    fun close() {
        db.close()
        timingDb.close()
        strengthDb.close()
    }

    @Test
    fun elPaqueteSaleConSusVeinticincoTablasAunqueLaBaseEsteVacia() = runTest {
        // Recién instalada no hay nada, y eso NO es lo mismo que no exportar: un fichero ausente se
        // lee como «esta versión no exportaba eso» y uno con cabecera y cero filas, como «no hubo».
        //
        // Veinticinco, no trece: la decimotercera es `discontinuities.csv`, que la v9 añadió a la lista
        // de docs/03 §5 por el motivo que está escrito allí y en el KDoc de `DiscontinuityCsv`; las
        // tres siguientes son las de la v10 —`experiments.csv`, `slots.csv` y `transfers.csv`—, que hasta
        // la fase 8 estaban prometidas con el aviso de que no viajaban; las dos siguientes, las del
        // cuestionario del libro de la v11 (fase 9); las dos siguientes, las marcas del lector cómodo de la
        // v12 (fase 11); y las cinco últimas, las de la fuerza (fase 12), que salen de `strength.db` por su
        // puerto: las sesiones, las series, las reps, las dudas y el peso corporal (docs/03 §7). La cola del
        // modelo del PC (`text_summary`) **no** está, y tampoco es un olvido: no es una medida y solo va al
        // volcado.
        //
        // El conjunto se escribe entero y a mano, y no se deduce de `ResearchBundleWriter.TABLES`: con
        // la lista del código a los dos lados, añadir un fichero que docs/03 §5 no recoja pasaría sin
        // que nadie se enterara, que es justo lo que este test tiene que impedir.
        val salida = ByteArrayOutputStream()

        exporter.writeTo(salida, ExportFormat.RESEARCH_BUNDLE)

        val ficheros = leer(salida.toByteArray())
        ficheros.keys shouldBe setOf(
            ResearchBundle.README, ResearchBundle.SCHEMA,
            "sessions.csv", "steps.csv", "blocks.csv", "segments.csv", "events.csv", "questions.csv",
            "answers.csv", "timing.csv", "drills.csv", "drill_trials.csv", "fatigue.csv", "probes.csv",
            "discontinuities.csv", "experiments.csv", "slots.csv", "transfers.csv",
            "book_quizzes.csv", "book_quiz_items.csv",
            "bookmarks.csv", "highlights.csv",
            "strength_sessions.csv", "strength_sets.csv", "strength_reps.csv", "strength_doubts.csv",
            "body_weights.csv",
        )
        withClue("cada CSV vacío trae su cabecera y ninguna fila") {
            ficheros.getValue("sessions.csv") shouldBe SessionCsv.HEADER.joinToString(",") + "\n"
        }
    }

    @Test
    fun lasTresTablasDeLaV10LleganAlPaquete() = runTest {
        // Las tres consultas de exportación nuevas, contra el esquema real. Es el mismo cableado que
        // olvidar deja mudo: los tres campos de `ExportData` traen `emptyList()` por defecto, así que
        // una línea que falte en `readAll()` sale como «no hubo ningún experimento» en vez de fallar.
        // Y las plazas van con su experimento **porque la clave ajena lo exige**: sin la fila de
        // `experiment_run` la inserción de la plaza no entra, así que este test también prueba que el
        // preregistro escribe las dos en una transacción.
        RoomExperimentRepository(db.experimentDao()).preregister(experimento(), listOf(plaza()))
        RoomTransferRepository(db.transferDao()).save(prueba())
        val salida = ByteArrayOutputStream()

        exporter.writeTo(salida, ExportFormat.RESEARCH_BUNDLE)

        val ficheros = leer(salida.toByteArray())
        withClue("el experimento, con su predicción en cuatro columnas y no en prosa") {
            val filas = ficheros.getValue("experiments.csv").trim().split("\n")
            filas.size shouldBe 2
            filas[0] shouldBe ExperimentCsv.HEADER.joinToString(",")
            filas[1] shouldContain "EFFECTIVE_WPM,FAVORS_ARM,CHUNKED,20.000"
        }
        withClue("la plaza sin cumplir deja su sesión vacía, que es lo que la hace reserva") {
            val filas = ficheros.getValue("slots.csv").trim().split("\n")
            filas.size shouldBe 2
            filas[0] shouldBe SlotCsv.HEADER.joinToString(",")
            filas[1] shouldBe "p0,e1,0,CHUNKED,t-g-a,g-a,"
        }
        withClue("y la prueba de transferencia, con sus cuatro columnas de equiparación") {
            val filas = ficheros.getValue("transfers.csv").trim().split("\n")
            filas.size shouldBe 2
            filas[0] shouldBe TransferCsv.HEADER.joinToString(",")
            filas[1] shouldBe "tt1,ses-1,0,2,t-g-b,g-b,g-a,-0.030,1.070,1"
        }
    }

    @Test
    fun lasTablasDeLaV11LleganAlVolcadoYElCuestionarioTambienAlPaquete() = runTest {
        // Las tres consultas de exportación de la v11 contra el esquema real, y las columnas nuevas de
        // `text`. Con el mismo aviso que las de la v10: los campos de `ExportData` traen `emptyList()` por
        // defecto, así que una línea que falte en `readAll()` compila y deja el volcado sin la cola —y
        // una restauración reenviaría al PC lo ya resumido— o el paquete sin el cuestionario.
        db.textDao().insert(FullBackup.text().toEntity())
        RoomBookQuizRepository(db.bookQuizDao()).create(
            FullBackup.bookQuiz(),
            listOf(FullBackup.answeredItem(), FullBackup.blankItem()),
        )
        RoomSummaryRepository(db.summaryDao()).enqueue(listOf(FullBackup.pendingSummary(), FullBackup.doneSummary()))

        val volcado = ByteArrayOutputStream().also { exporter.writeTo(it, ExportFormat.FULL_JSON) }
        val leido = FullJsonReader.parse(
            String(volcado.toByteArray(), Charsets.UTF_8),
            LectioDatabase.VERSION,
            StrengthDatabase.VERSION,
        )

        leido.shouldBeInstanceOf<BackupParse.Ok>()
        withClue("el cuestionario y sus dos preguntas, con lo respondido y lo que se dejó en blanco") {
            leido.backup.data.bookQuizzes shouldBe listOf(FullBackup.bookQuiz())
            leido.backup.data.bookQuizItems shouldBe listOf(FullBackup.answeredItem(), FullBackup.blankItem())
        }
        withClue("las dos filas de la cola, la pendiente con sus nulos y la hecha con su resumen") {
            leido.backup.data.summaries shouldBe listOf(FullBackup.pendingSummary(), FullBackup.doneSummary())
        }
        withClue("y el mapa de páginas del texto, que viaja dentro de su registro") {
            leido.backup.data.texts.single().pageMap shouldBe "pm1:0,0;1,431"
        }

        val paquete = ByteArrayOutputStream().also { exporter.writeTo(it, ExportFormat.RESEARCH_BUNDLE) }
        val ficheros = leer(paquete.toByteArray())
        withClue("en el paquete, el cuestionario con una fila y sus preguntas con dos") {
            ficheros.getValue("book_quizzes.csv").trimEnd('\n').lines().size shouldBe 2
            ficheros.getValue("book_quiz_items.csv").trimEnd('\n').lines().size shouldBe 3
            ficheros.getValue("book_quiz_items.csv").lines().first() shouldBe BookQuizItemCsv.HEADER.joinToString(",")
            ficheros.getValue("book_quizzes.csv").lines().first() shouldBe BookQuizCsv.HEADER.joinToString(",")
        }
        withClue("y la cola, en ninguno: no es una medida") {
            ficheros.values.none { "Las mareas suben y bajan" in it } shouldBe true
        }
    }

    @Test
    fun lasMarcasDelLectorLleganAlVolcadoYAlPaquete() = runTest {
        // Las dos consultas de exportación de la v12 contra el esquema real, con el mismo aviso que las
        // anteriores: los campos de `ExportData` traen `emptyList()` por defecto, así que una línea que falte
        // en `readAll()` compila y deja el paquete con dos cabeceras sin filas —«no se marcó nada»— y el
        // volcado sin las notas del lector.
        db.textDao().insert(FullBackup.text().toEntity())
        RoomBookmarkRepository(db.bookmarkDao()).add(FullBackup.bookmark())
        RoomHighlightRepository(db.highlightDao()).add(FullBackup.highlight())

        val volcado = ByteArrayOutputStream().also { exporter.writeTo(it, ExportFormat.FULL_JSON) }
        val leido = FullJsonReader.parse(
            String(volcado.toByteArray(), Charsets.UTF_8),
            LectioDatabase.VERSION,
            StrengthDatabase.VERSION,
        )

        leido.shouldBeInstanceOf<BackupParse.Ok>()
        leido.backup.data.bookmarks shouldBe listOf(FullBackup.bookmark())
        leido.backup.data.highlights shouldBe listOf(FullBackup.highlight())

        val paquete = ByteArrayOutputStream().also { exporter.writeTo(it, ExportFormat.RESEARCH_BUNDLE) }
        val ficheros = leer(paquete.toByteArray())
        ficheros.getValue("bookmarks.csv") shouldBe BookmarkCsv.file(listOf(FullBackup.bookmark()))
        ficheros.getValue("highlights.csv") shouldBe HighlightCsv.file(listOf(FullBackup.highlight()))
    }

    @Test
    fun laFuerzaSaleDeSuBaseALosDosFicheros() = runTest {
        // El cableado que olvidar deja mudo, como el de las tablas de la v10: `ExportData.strength` trae una sección
        // vacía por defecto, así que un exportador que no la leyera escribiría «no hubo ninguna sesión de fuerza».
        val fuerza = FullBackup.strength()
        RoomStrengthBackup(strengthDb).write(fuerza)

        val volcado = ByteArrayOutputStream().also { exporter.writeTo(it, ExportFormat.FULL_JSON) }
        val leido = FullJsonReader.parse(
            String(volcado.toByteArray(), Charsets.UTF_8),
            LectioDatabase.VERSION,
            StrengthDatabase.VERSION,
        )

        leido.shouldBeInstanceOf<BackupParse.Ok>()
        withClue("en el volcado, las cinco tablas de la fuerza tal como están en strength.db") {
            leido.backup.data.strength shouldBe fuerza
            leido.backup.strengthSchemaVersion shouldBe StrengthDatabase.VERSION
        }
        val salidaPaquete = ByteArrayOutputStream().also { exporter.writeTo(it, ExportFormat.RESEARCH_BUNDLE) }
        val paquete = leer(salidaPaquete.toByteArray())
        val ficherosDeLaFuerza = listOf(
            "strength_sessions.csv",
            "strength_sets.csv",
            "strength_reps.csv",
            "strength_doubts.csv",
            "body_weights.csv",
        )
        withClue("y en el paquete, la cabecera y una fila en cada uno de sus cinco ficheros") {
            ficherosDeLaFuerza.associateWith { paquete.getValue(it).trimEnd('\n').lines().size } shouldBe
                ficherosDeLaFuerza.associateWith { 2 }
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
    fun unaSondaReleidaEnPaginasSaleMarcadaEnElPaquete() = runTest {
        // Hallazgo A9 de la revisión de la capa A (G596). `reread_in_pages` se deduce al exportar de los pasos
        // y los fragmentos, y el único test de la columna llamaba a `ProbeCsv.file` con sus propias listas: si
        // el paquete le pasara otros pasos —solo los cerrados, sin los COMFORT— o ningún fragmento, el CI
        // seguiría en verde y `probes.csv` diría 0 en todas, contra la tarjeta de retención. Aquí va el camino
        // entero: la base, `RoomDataExporter` y el escritor del paquete. La relectura está a medias a
        // propósito: una que se quedó abierta también se leyó, si dejó palabras leídas antes de responder.
        releidaEnElPaquete(ReadingMode.COMFORT) shouldBe "1"
    }

    @Test
    fun unaSondaReleidaEnOtroModoNoSaleMarcada() = runTest {
        // El control del anterior, con todo igual menos el modo: la decisión del 16-10-2026 habla de releer en
        // páginas, y una relectura en RSVP del mismo trozo no la marca.
        releidaEnElPaquete(ReadingMode.RSVP) shouldBe "0"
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
        withClue("y la de la fuerza, dentro de su sección (fase 12)") {
            volcado shouldContain "\"schemaVersion\": ${StrengthDatabase.VERSION}"
        }
        withClue("y la marca de la exportación es la del reloj inyectado, no la del reloj de pared") {
            volcado shouldContain "\"exportedAt\": \"$ahora\""
        }
    }

    /**
     * Un experimento D preregistrado y en curso: es el que rellena `chunk_words_per_fixation`, así que
     * con él la fila del CSV pasa por todas sus columnas y no solo por las de un experimento B.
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
        deviceModel = "Pixel 8a",
        appVersionCode = 42,
        startedAt = ahora,
        endedAt = null,
        conclusion = null,
    )

    /** Una plaza sin cumplir: su trozo está reservado mientras el experimento siga en curso. */
    private fun plaza() = ExperimentSlotRecord(
        id = "p0",
        runId = "e1",
        sessionIndex = 0,
        arm = ReadingMode.CHUNKED.name,
        textId = "t-g-a",
        segmentId = "g-a",
        sessionId = null,
    )

    /**
     * Una prueba equiparada contra la anterior de su número. **No hace falta su fila de `session`**:
     * `transfer_test` no tiene clave ajena sobre `session`, solo el índice único de `(sessionId,
     * stepIndex)`, y la consulta de exportación no cruza con nada.
     */
    private fun prueba() = TransferTestRecord(
        id = "tt1",
        sessionId = "ses-1",
        stepIndex = 0,
        probe = 2,
        textId = "t-g-b",
        segmentId = "g-b",
        referenceSegmentId = "g-a",
        difficultyDelta = -0.03,
        lengthRatio = 1.07,
        matched = true,
    )

    /**
     * La celda `reread_in_pages` de `probes.csv` tal como sale del paquete, con una base que tiene la lectura
     * medida de [FullBackup] —la sesión `s1`, su paso 0 sobre `t1-k0` y su fragmento `b1`—, su sonda de 24 h
     * respondida, y otra sesión **abierta** en [modo] sobre el mismo trozo que empezó una hora después del
     * final de aquella lectura y antes de la respuesta.
     */
    private suspend fun releidaEnElPaquete(modo: ReadingMode): String {
        val completo = FullBackup.data()
        val medida = completo.sessions.single()
        val sonda = completo.probes.single().let {
            it.copy(completedAt = it.scheduledFor.plusSeconds(HORA), score = 0.5)
        }
        val relectura = medida.copy(
            id = "s-relectura",
            mode = modo,
            startedAt = checkNotNull(medida.endedAt).plusSeconds(HORA),
            endedAt = null,
            completed = false,
            continuedToEnd = false,
            sittingId = null,
        )
        db.textDao().insert(FullBackup.text().toEntity())
        db.textDao().restoreTextSegments(completo.textSegments.map { it.toEntity() })
        db.sessionDao().restoreSessions(listOf(medida, relectura).map { it.toEntity() })
        db.sessionDao().restoreSteps((completo.steps + SessionStepRecord.mirrorOf(relectura)).map { it.toEntity() })
        // el fragmento de la relectura: sin palabras leídas antes de responder no sería una relectura
        val fragmento = completo.blocks.first().copy(
            id = "b-relectura",
            sessionId = relectura.id,
            orderIndex = 0,
            mode = modo,
            startedAt = relectura.startedAt,
            endedAt = relectura.startedAt.plusSeconds(MINUTO),
            wordsPresented = PALABRAS_RELEIDAS,
        )
        db.blockDao().restoreBlocks((completo.blocks + fragmento).map { it.toEntity() })
        db.retentionDao().restoreProbes(listOf(sonda.toEntity()))
        val salida = ByteArrayOutputStream()

        exporter.writeTo(salida, ExportFormat.RESEARCH_BUNDLE)

        val filas = leer(salida.toByteArray()).getValue("probes.csv").trimEnd('\n').lines()
        filas.size shouldBe 2
        withClue("es la fila de la sonda respondida, la que tiene algo que una relectura pudiera tocar") {
            filas[1] shouldContain "p1,s1,b1,HOURS_24,"
        }
        return filas[1].split(",").last()
    }

    private fun leer(bytes: ByteArray): Map<String, String> = ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        generateSequence { zip.nextEntry }
            .map { it.name to zip.readBytes().toString(Charsets.UTF_8) }
            .toList()
            .toMap()
    }

    private companion object {
        const val HORA = 3_600L
        const val MINUTO = 60L
        const val PALABRAS_RELEIDAS = 120
    }
}
