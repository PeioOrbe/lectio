package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.StrengthDatabase
import app.lectio.core.database.TimingDatabase
import app.lectio.core.database.entity.DeviceDiscontinuityEntity
import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.BookQuizItemRecord
import app.lectio.core.model.BookQuizRecord
import app.lectio.core.model.BookQuizScope
import app.lectio.core.model.BookmarkRecord
import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillTrialRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.ExperimentDesign
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.EyeDistanceMethod
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.HighlightRecord
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.InteractionType
import app.lectio.core.model.LevelProgressRecord
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.PredictedOutcome
import app.lectio.core.model.PredictionDirection
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionSetRecord
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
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
import app.lectio.core.model.SummaryLevel
import app.lectio.core.model.SummaryStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.TextSummaryRecord
import app.lectio.core.model.TransferTestRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.UserProfileRecord
import app.lectio.data.export.BackupParse
import app.lectio.data.export.DeviceDiscontinuityRecord
import app.lectio.data.export.ExportContext
import app.lectio.data.export.ExportData
import app.lectio.data.export.FullJson
import app.lectio.data.export.FullJsonReader
import app.lectio.data.export.StrengthBackup
import app.lectio.data.export.StrengthExport
import app.lectio.data.export.StrengthTables
import app.lectio.data.library.toEntity
import app.lectio.data.strength.RoomStrengthBackup
import app.lectio.domain.DataImporter
import app.lectio.domain.ExportFormat
import app.lectio.domain.RestoreNotice
import app.lectio.domain.TextBodyStore
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.ByteArrayOutputStream
import java.lang.reflect.Modifier
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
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
// Un viaje de restauración por caso, sobre dos bases de verdad: partir la clase separaría los casos de las
// bases, los volcados de ejemplo y los traductores que comparten.
@Suppress("LargeClass")
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomDataImporterTest {
    private lateinit var origen: LectioDatabase
    private lateinit var origenTiming: TimingDatabase
    private lateinit var destino: LectioDatabase
    private lateinit var destinoTiming: TimingDatabase
    private lateinit var otroDestino: LectioDatabase

    /** Las tres `strength.db` de la fuerza (fase 12), una por cada base de la lectura, y su puerto de verdad. */
    private lateinit var origenFuerzaDb: StrengthDatabase
    private lateinit var destinoFuerzaDb: StrengthDatabase
    private lateinit var otroDestinoFuerzaDb: StrengthDatabase
    private lateinit var fuerzaOrigen: RoomStrengthBackup
    private lateinit var fuerzaDestino: RoomStrengthBackup
    private lateinit var fuerzaOtroDestino: RoomStrengthBackup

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
        origenFuerzaDb = enMemoria(context, StrengthDatabase::class.java)
        destinoFuerzaDb = enMemoria(context, StrengthDatabase::class.java)
        otroDestinoFuerzaDb = enMemoria(context, StrengthDatabase::class.java)
        fuerzaOrigen = RoomStrengthBackup(origenFuerzaDb)
        fuerzaDestino = RoomStrengthBackup(destinoFuerzaDb)
        fuerzaOtroDestino = RoomStrengthBackup(otroDestinoFuerzaDb)
    }

    @After
    fun close() {
        origen.close()
        origenTiming.close()
        destino.close()
        destinoTiming.close()
        otroDestino.close()
        origenFuerzaDb.close()
        destinoFuerzaDb.close()
        otroDestinoFuerzaDb.close()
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
        //
        // La v9, y no una de las tres anteriores: la v10 se acepta desde la fase 9, la v11 desde la 11 y la v12
        // desde la v13, cada una con su subida explícita (`unVolcadoDeLaV10…`, `unVolcadoDeLaV11…` y
        // `unVolcadoDeLaV12…`). Las demás, no. Va escrita y no restada de `VERSION`: la resta que había
        // (`VERSION - 2`) cae desde la v12 en la v10, que se acepta, y el test dejaba de probar lo que dice.
        val deOtraVersion = volcado().replace(
            "\"lectioSchemaVersion\": ${LectioDatabase.VERSION}",
            "\"lectioSchemaVersion\": 9",
        )

        val error = shouldThrow<BackupRefusedException> { importer().restore(deOtraVersion) }

        error.refusal.toString() shouldContain "WrongSchema"
    }

    @Test
    fun unVolcadoDeLaV10SeRestauraConLaMismaSubidaQueLaMigracion() = runTest {
        // Decidido al integrar la oleada 1 (H14): sin esto, cada copia escrita antes de actualizar —la
        // diaria incluida— dejaba de restaurarse el día de la actualización. Lo que entra en la base es lo
        // mismo que habría dejado MIGRATION_10_11 sobre esas filas: el PDF con «UNKNOWN», el pegado con
        // nulo, ninguna continuación terminada y ninguna tanda.
        val pdf = texto().copy(source = TextSource.PDF, sourcePageCount = 12)
        val pegado = texto().copy(id = "t2", contentHash = "h2", contentPath = "texts/t2.txt")
        val json = comoV10(volcadoDe(ExportData(texts = listOf(pdf, pegado), sessions = listOf(sesion()))))

        val informe = RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Pixel 8", relojFijo)
            .restore(json)

        informe.written["texts"] shouldBe 2
        informe.written["sessions"] shouldBe 1
        withClue("el PDF tenía páginas y su mapa no se calculó; el pegado no tiene páginas") {
            destino.textDao().allForExport().associate { it.id to it.pageMap } shouldBe
                mapOf("t1" to ImportProvenance.UNKNOWN, "t2" to null)
        }
        withClue("y la sesión llega como la v10 la dejó: ni continuación terminada ni tanda") {
            val fila = destino.sessionDao().allForExport().single()
            fila.continuedToEnd shouldBe false
            fila.sittingId shouldBe null
        }
    }

    @Test
    fun unVolcadoDeLaV11SeRestauraConLaMismaSubidaQueLaMigracion() = runTest {
        // Lo que entra en la base es lo mismo que habría dejado MIGRATION_11_12 sobre esas filas: ninguna
        // serie, todos los cuestionarios del libro, y la página congelada de cada sesión y de cada paso con
        // su centinela de «no se registró» —que la subida tiene que escribir en el JSON antes de leerlo,
        // porque la configuración congelada no tiene valores por defecto—.
        val completo = FullBackup.data()
        val json = comoV11(volcadoDe(completo))

        val informe =
            RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Pixel 8", relojFijo).restore(json)

        informe.written["texts"] shouldBe 1
        informe.written["sessions"] shouldBe 1
        informe.written["steps"] shouldBe 1
        withClue("sin serie conocida, que es el hecho") {
            destino.textDao().allForExport().map { it.series to it.seriesIndex } shouldBe listOf(null to null)
        }
        withClue("los dos cuestionarios, del libro: no existía el de capítulo") {
            destino.bookQuizDao().allQuizzesForExport().map { it.scope to it.chapterSegmentId } shouldBe
                listOf(BookQuizScope.BOOK to null, BookQuizScope.BOOK to null)
        }
        withClue("la sesión y su paso, con la página sin registrar y el resto de su configuración intacto") {
            val sesion = destino.sessionDao().allForExport().single().config
            val paso = destino.sessionDao().allStepsForExport().single().config
            listOf(sesion, paso).forEach { config ->
                config.lineHeightEm shouldBe SessionConfigSnapshot.LINE_HEIGHT_NOT_RECORDED
                listOf(config.justified, config.hyphenated, config.pageTurnAnimated) shouldBe listOf(null, null, null)
                config.continuousScroll shouldBe null
            }
            sesion.fontSizeSp shouldBe completo.sessions.single().config.fontSizeSp
        }
        withClue("y ninguna marca: antes de la v12 no se podía marcar") {
            destino.bookmarkDao().allForExport() shouldBe emptyList()
            destino.highlightDao().allForExport() shouldBe emptyList()
        }
    }

    @Test
    fun unVolcadoDeLaV12SeRestauraConLaMismaSubidaQueLaMigracion() = runTest {
        // Lo que entra en la base es lo mismo que habría dejado MIGRATION_12_13 sobre esas filas: el
        // desplazamiento continuo de cada sesión y de cada paso en nulo, «no se registró», y la página que la
        // v12 sí registraba, tal cual.
        val completo = FullBackup.data()
        val conPagina = completo.copy(
            sessions = completo.sessions.map { it.copy(config = it.config.copy(justified = true)) },
        )
        val json = comoV12(volcadoDe(conPagina))

        val informe =
            RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Pixel 8", relojFijo).restore(json)

        informe.written["sessions"] shouldBe 1
        informe.written["steps"] shouldBe 1
        val sesion = destino.sessionDao().allForExport().single().config
        val paso = destino.sessionDao().allStepsForExport().single().config
        withClue("el desplazamiento continuo, sin registrar en la sesión y en su paso") {
            listOf(sesion, paso).map { it.continuousScroll } shouldBe listOf(null, null)
        }
        withClue("y lo que registró la v12, intacto") {
            sesion shouldBe conPagina.sessions.single().config.copy(continuousScroll = null)
            sesion.justified shouldBe true
        }
    }

    @Test
    fun lasMarcasDeUnTextoEnlazadoEntranColgandoDelDeAquiYElCuestionarioDeCapituloConSuCapitulo() = runTest {
        // G594 y la crítica 7 de la fase 11. Una instalación nueva tiene el texto como A, con su trozo A0; la
        // copia lo nombra B, con B0. Las marcas tienen que entrar colgando de A —su clave ajena lo exige: si
        // apuntaran a B la transacción entera fallaría— y el cuestionario del capítulo B0 tiene que nombrar
        // A0, o no se encontraría nunca como el abierto de ese capítulo.
        val aqui = texto().copy(id = "A", contentHash = "h-cur", contentPath = "texts/A.txt")
        destino.textDao().insert(aqui.toEntity())
        destino.textDao().restoreTextSegments(listOf(trozo(id = "A0", textId = "A").toEntity()))
        val copia = ExportData(
            texts = listOf(aqui.copy(id = "B", contentPath = "texts/B.txt")),
            textSegments = listOf(trozo(id = "B0", textId = "B")),
            bookQuizzes = listOf(FullBackup.chapterQuiz().copy(textId = "B", chapterSegmentId = "B0")),
            bookmarks = listOf(FullBackup.bookmark().copy(textId = "B")),
            highlights = listOf(FullBackup.highlight().copy(textId = "B")),
        )

        val informe = RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Pixel 8", relojFijo)
            .restore(volcadoDe(copia))

        informe.written["bookmarks"] shouldBe 1
        informe.written["highlights"] shouldBe 1
        informe.notices.filterIsInstance<RestoreNotice.TextsRelinked>().single().count shouldBe 1
        destino.bookmarkDao().allForExport().map { it.textId to it.bodyOffset } shouldBe
            listOf("A" to FullBackup.bookmark().bodyOffset)
        destino.highlightDao().allForExport().map { it.textId to it.note } shouldBe
            listOf("A" to FullBackup.highlight().note)
        destino.bookQuizDao().allQuizzesForExport().map { Triple(it.textId, it.scope, it.chapterSegmentId) } shouldBe
            listOf(Triple("A", BookQuizScope.CHAPTER, "A0"))
    }

    @Test
    fun lasMarcasDeUnTextoQueNoSePuedeEnlazarEntranColgandoDelDeAquiConSuContenido() = runTest {
        // Hallazgo A2 de la revisión de la capa A. El mismo libro está aquí como A, troceado de otra forma (su
        // trozo A0 no coincide con el B0 de la copia), así que B no se enlaza y lo que nombra sus trozos se cae.
        // Las marcas no nombran ningún trozo: su ancla es un offset del cuerpo, que es el mismo porque el
        // contenido es el mismo. Tienen que entrar colgando de A —la clave ajena rechazaría B— con sus notas.
        val aqui = texto().copy(id = "A", contentHash = "h-cur", contentPath = "texts/A.txt")
        destino.textDao().insert(aqui.toEntity())
        destino.textDao().restoreTextSegments(
            listOf(trozo(id = "A0", textId = "A").copy(contentHash = "h-cur-otro-troceo").toEntity()),
        )
        val copia = ExportData(
            texts = listOf(aqui.copy(id = "B", contentPath = "texts/B.txt")),
            textSegments = listOf(trozo(id = "B0", textId = "B")),
            sessions = listOf(sesion().copy(textId = "B", segmentId = "B0")),
            bookmarks = listOf(FullBackup.bookmark().copy(textId = "B")),
            highlights = listOf(FullBackup.highlight().copy(textId = "B")),
        )

        val informe = RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Pixel 8", relojFijo)
            .restore(volcadoDe(copia))

        withClue("B no se enlaza: sus trozos no coinciden, y la sesión que nombra B0 se queda fuera") {
            informe.notices.filterIsInstance<RestoreNotice.DuplicateTexts>().single().count shouldBe 1
            informe.notices.filterIsInstance<RestoreNotice.TextsRelinked>() shouldBe emptyList()
            informe.notices.filterIsInstance<RestoreNotice.Orphans>().single().byTable shouldBe
                mapOf("sessions" to 1, "textSegments" to 1)
            destino.sessionDao().allForExport() shouldBe emptyList()
        }
        informe.written["bookmarks"] shouldBe 1
        informe.written["highlights"] shouldBe 1
        withClue("las marcas cuelgan de A con su ancla, su cita y su nota intactas") {
            destino.bookmarkDao().allForExport().map { it.toRecord() } shouldBe
                listOf(FullBackup.bookmark().copy(textId = "A"))
            destino.highlightDao().allForExport().map { it.toRecord() } shouldBe
                listOf(FullBackup.highlight().copy(textId = "A"))
        }
    }

    @Test
    fun unaMarcaSinSuTextoNoEntraNiTumbaLaRestauracionYSeCuenta() = runTest {
        // La clave ajena rechazaría una marca cuyo texto no está, y un `IGNORE` no alcanza a las claves
        // ajenas: si el plan la dejara pasar, la transacción entera fallaría y no entraría nada.
        val copia = ExportData(
            sessions = listOf(sesion().copy(textId = null)),
            bookmarks = listOf(FullBackup.bookmark()),
            highlights = listOf(FullBackup.highlight()),
        )

        val informe = RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Pixel 8", relojFijo)
            .restore(volcadoDe(copia))

        informe.written["sessions"] shouldBe 1
        informe.notices.filterIsInstance<RestoreNotice.Orphans>().single().byTable shouldBe
            mapOf("bookmarks" to 1, "highlights" to 1)
        destino.bookmarkDao().allForExport() shouldBe emptyList()
    }

    @Test
    fun elViajeEnteroConservaTodasLasListas() = runTest {
        // El test de ida y vuelta de la v11, y el que cierra el agujero de los «consumidores olvidados»:
        // un campo nuevo de `ExportData` tiene que pasar por seis sitios —el exportador, el volcado, el
        // lector, el plan, la escritura y el recuento de saltadas— y olvidar uno compila y tira sus filas
        // sin avisar. Aquí van todas las listas a la vez, de una base a otra, y lo que sale de la segunda
        // se compara con lo que entró en la primera.
        val completo = FullBackup.data()
        withClue("el volcado de prueba no deja ninguna lista vacía: una lista nueva sin fila aquí sale en rojo") {
            FullBackup.tablesOf(completo).filterValues { it.isEmpty() }.keys shouldBe emptySet()
        }
        val importador = RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Pixel 8", relojFijo)

        val primera = importador.restore(volcadoDe(completo))

        withClue("se escribe cada tabla —las preguntas, en dos: conjuntos e ítems— y no se avisa de nada") {
            primera.written.keys shouldBe FullBackup.tablesOf(completo).keys + "questionSets"
            primera.notices shouldBe emptyList()
        }
        val salida = ByteArrayOutputStream()
        RoomDataExporter(destino, destinoTiming, fuerzaDestino, relojFijo, appVersionCode = 42)
            .writeTo(salida, ExportFormat.FULL_JSON)
        val vuelta = FullJsonReader.parse(
            String(salida.toByteArray(), Charsets.UTF_8),
            LectioDatabase.VERSION,
            StrengthDatabase.VERSION,
        )
        vuelta.shouldBeInstanceOf<BackupParse.Ok>()
        FullBackup.tablesOf(vuelta.backup.data).forEach { (lista, filas) ->
            withClue("lo que vuelve a salir de $lista") {
                filas.toList() shouldContainExactlyInAnyOrder FullBackup.tablesOf(completo).getValue(lista).toList()
            }
        }

        val segunda = importador.restore(volcadoDe(completo))

        segunda.totalWritten shouldBe 0
        withClue("la segunda vez cada tabla se cuenta como saltada o como ya presente, y ninguna se pierde") {
            // Menos `texts`: un texto que ya está con el mismo id y el mismo contenido lo quita el plan por
            // su `contentHash` antes de escribir, así que no llega a contarse como saltado.
            val yaEstaban = segunda.notices.filterIsInstance<RestoreNotice.AlreadyPresent>().single().byTable
            segunda.skipped.keys + yaEstaban.keys shouldBe primera.written.keys - "texts"
        }
    }

    @Test
    fun unCuestionarioYaEntregadoNoVuelveASinEntregarPorRestaurarUnaCopiaVieja() = runTest {
        // IGNORE en las dos tablas: una fila que vuelve de una copia no es más reciente que la que hay, es
        // más vieja (regla 3). El cuestionario se entregó aquí después de escribir la copia; restaurarla no
        // puede dejarlo sin entregar ni borrar sus respuestas. Y lo mismo con la cola del modelo: una fila
        // DONE no vuelve a PENDING, que la reenviaría al PC (docs/10 §145).
        destino.textDao().insert(FullBackup.text().toEntity())
        destino.bookQuizDao().restoreQuizzes(listOf(FullBackup.bookQuiz().toEntity()))
        destino.bookQuizDao().restoreItems(listOf(FullBackup.answeredItem().toEntity()))
        destino.summaryDao().restoreSummaries(listOf(FullBackup.doneSummary().toEntity()))
        val copiaVieja = ExportData(
            bookQuizzes = listOf(FullBackup.bookQuiz().copy(completedAt = null)),
            bookQuizItems = listOf(
                FullBackup.answeredItem().copy(
                    selectedIndex = null,
                    isCorrect = null,
                    responseMillis = null,
                    answeredAt = null,
                ),
            ),
            summaries = listOf(
                FullBackup.doneSummary().copy(
                    status = SummaryStatus.PENDING,
                    summary = null,
                    model = null,
                    promptVersion = null,
                    completedAt = null,
                    questionSetId = null,
                ),
            ),
        )

        val informe = RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Pixel 8", relojFijo)
            .restore(volcadoDe(copiaVieja))

        informe.totalWritten shouldBe 0
        informe.skipped shouldBe mapOf("bookQuizzes" to 1, "bookQuizItems" to 1, "summaries" to 1)
        withClue("el cuestionario sigue entregado y su respuesta sigue ahí") {
            val repo = RoomBookQuizRepository(destino.bookQuizDao())
            repo.quiz("bq1") shouldBe FullBackup.bookQuiz()
            repo.itemsOf("bq1") shouldBe listOf(FullBackup.answeredItem())
        }
        withClue("y el resumen sigue hecho") {
            RoomSummaryRepository(destino.summaryDao()).ofText("t1") shouldBe listOf(FullBackup.doneSummary())
        }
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
        val sinCuerpo = RoomDataImporter(otroDestino, destinoTiming, fuerzaOtroDestino, SinCuerpos, "Pixel 8")
            .restore(json)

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

        val informe = RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Pixel 8", relojFijo)
            .restore(json)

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
        val importador = RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Pixel 8", relojFijo)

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
    @Suppress("LongMethod") // una fila por tabla que nombra el texto o su trozo, y una comprobación por cada una
    fun unCuradoQueYaEstaConOtroIdSeEnlazaYNoSePierdeNadaDeLoQueColgaba() = runTest {
        // docs/03 §5 («detección de conflictos por contentHash») y la regla 3. Una instalación nueva carga
        // los curados al arrancar con un id nuevo (A, con su trozo A0), y el volcado del móvil viejo los
        // nombra con el suyo (B, B0). Antes, todo lo que colgaba de B se caía como huérfano: la sesión, el
        // paso de una sesión con plan, la respuesta —y con ella el conjunto volvía a parecer sin usar— y la
        // prueba de transferencia.
        val aqui = texto().copy(id = "A", contentHash = "h-cur", contentPath = "texts/A.txt", isCurated = true)
        destino.textDao().insert(aqui.toEntity())
        destino.textDao().restoreTextSegments(listOf(trozo(id = "A0", textId = "A").toEntity()))
        destino.questionDao().restoreSets(listOf(conjuntoCurado(segmentId = "A0").toEntity()))
        destino.questionDao().restoreQuestions(listOf(preguntaCurada().toEntity()))

        val viejo = aqui.copy(id = "B", contentPath = "texts/B.txt")
        val lectura = sesion().copy(id = "s-lib", textId = "B", segmentId = "B0")
        val conPlan = sesion().copy(
            id = "s-plan",
            textId = null,
            segmentId = null,
            planKind = SessionPlanKind.FULL,
            startedAt = Instant.parse("2026-09-26T08:00:00Z"),
            endedAt = Instant.parse("2026-09-26T08:30:00Z"),
        )
        val pasoDelPlan = SessionStepRecord(
            sessionId = "s-plan",
            stepIndex = 1,
            kind = BlockKind.RSVP,
            mode = ReadingMode.RSVP,
            status = StepStatus.DONE,
            textId = "B",
            segmentId = "B0",
            config = lectura.config,
            startedAt = Instant.parse("2026-09-26T08:05:00Z"),
            completedAt = Instant.parse("2026-09-26T08:07:00Z"),
            completed = true,
        )
        val copia = ExportData(
            texts = listOf(viejo),
            textSegments = listOf(trozo(id = "B0", textId = "B")),
            sessions = listOf(lectura, conPlan),
            steps = listOf(SessionStepRecord.mirrorOf(lectura), pasoDelPlan),
            questions = listOf(preguntaCurada() to conjuntoCurado(segmentId = "B0")),
            answers = listOf(
                AnswerRecord(
                    sessionId = "s-lib", blockId = null, questionId = "q-cur", selectedIndex = 0, isCorrect = true,
                    responseMillis = 3_000, confidence = null, delayBucket = DelayBucket.IMMEDIATE, stepIndex = 0,
                    answeredAt = Instant.parse("2026-09-25T08:11:00Z"),
                ),
            ),
            transfers = listOf(
                TransferTestRecord(
                    id = "tt-b", sessionId = "s-plan", stepIndex = 1, probe = 1, textId = "B", segmentId = "B0",
                    referenceSegmentId = null, difficultyDelta = null, lengthRatio = null, matched = null,
                ),
            ),
        )

        val informe = RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Pixel 8", relojFijo)
            .restore(volcadoDe(copia))

        withClue("se dice que se enlazó, y no que se perdiera nada") {
            informe.notices.filterIsInstance<RestoreNotice.TextsRelinked>().single().count shouldBe 1
            informe.notices.filterIsInstance<RestoreNotice.Orphans>() shouldBe emptyList()
            informe.notices.filterIsInstance<RestoreNotice.DuplicateTexts>() shouldBe emptyList()
        }
        withClue("la biblioteca no se duplica: ni el texto ni el trozo de la copia se escriben") {
            destino.textDao().allForExport().map { it.id } shouldBe listOf("A")
            destino.textDao().allSegmentsForExport().map { it.id } shouldBe listOf("A0")
        }
        withClue("la sesión y los dos pasos nombran el texto y el trozo de aquí") {
            destino.sessionDao().allForExport().associate { it.id to (it.textId to it.segmentId) } shouldBe
                mapOf("s-lib" to ("A" to "A0"), "s-plan" to (null to null))
            destino.sessionDao().allStepsForExport().map { it.textId to it.segmentId } shouldBe
                listOf("A" to "A0", "A" to "A0")
        }
        withClue("la respuesta entra, así que el conjunto curado no vuelve a parecer sin usar (regla 8)") {
            destino.answerDao().allForExport().map { it.sessionId to it.questionId } shouldBe listOf("s-lib" to "q-cur")
        }
        destino.transferDao().allForExport().single().let { it.textId to it.segmentId } shouldBe ("A" to "A0")
        withClue("y la biblioteca sabe cuándo se leyó A: lastReadAt sale de los pasos") {
            val leidos = destino.sessionDao().observeReadingSummaries().first()
            leidos.map { it.textId } shouldBe listOf("A")
            leidos.single().lastReadAt shouldBe pasoDelPlan.startedAt
        }
    }

    @Test
    fun trasAutoBackupRestaurarElVolcadoDelMovilViejoMarcaElCorteAunqueNoEntreNingunaSesion() = runTest {
        // docs/03 §5.1 y docs/10 §25d: «al restaurar en un dispositivo distinto se marca una discontinuidad».
        // Auto Backup ya trajo `lectio.db` entera, con las sesiones del móvil viejo, así que del volcado no
        // entra ninguna. Antes eso bastaba para no marcar, y era justo el caso del cambio de móvil.
        destino.textDao().insert(texto().toEntity())
        destino.sessionDao().insert(sesion(device = "Google Pixel 6").toEntity())
        val json = volcadoDe(ExportData(texts = listOf(texto()), sessions = listOf(sesion(device = "Google Pixel 6"))))

        val informe = RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Google Pixel 9", relojFijo)
            .restore(json)

        informe.written["sessions"] shouldBe null
        informe.notices.filterIsInstance<RestoreNotice.DiscontinuityMarked>().single().at shouldBe ahora
        withClue("la marca dice de dónde y a cuál") {
            val marca = destino.discontinuityDao().allForExport().single()
            marca.fromDeviceModels shouldContainExactly listOf("Google Pixel 6")
            marca.toDeviceModel shouldBe "Google Pixel 9"
        }

        // Y restaurar otra vez el mismo fichero, más tarde, no marca otro corte: ya hay uno hacia este móvil.
        val masTarde = Clock.fixed(ahora.plusSeconds(3_600), ZoneOffset.UTC)
        val segunda = RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Google Pixel 9", masTarde)
            .restore(json)

        segunda.notices.filterIsInstance<RestoreNotice.DiscontinuityNotMarked>().size shouldBe 1
        segunda.notices.filterIsInstance<RestoreNotice.DiscontinuityMarked>() shouldBe emptyList()
        destino.discontinuityDao().allForExport().size shouldBe 1
    }

    @Test
    fun conUnaMarcaViejaHaciaElMovilViejoTrasAutoBackupSeMarcaIgualElCorteHaciaEste() = runTest {
        // El caso real de Auto Backup: `lectio.db` llega entera y con ella las marcas de los cambios de antes,
        // así que la última apunta al móvil viejo y no a este. No basta con que haya alguna marca: lo que
        // calla la segunda es que la última apunte **a este** móvil (docs/03 §5.1, docs/10 §25d).
        destino.textDao().insert(texto().toEntity())
        destino.sessionDao().insert(sesion(device = "Google Pixel 6").toEntity())
        val corteViejo = Instant.parse("2026-03-01T10:00:00Z")
        destino.discontinuityDao().insert(
            DeviceDiscontinuityEntity(
                detectedAt = corteViejo,
                fromDeviceModels = listOf("Google Pixel 5"),
                toDeviceModel = "Google Pixel 6",
            ),
        )
        val json = volcadoDe(ExportData(texts = listOf(texto()), sessions = listOf(sesion(device = "Google Pixel 6"))))

        val informe = RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Google Pixel 9", relojFijo)
            .restore(json)

        informe.written["sessions"] shouldBe null
        informe.notices.filterIsInstance<RestoreNotice.DiscontinuityMarked>().single().at shouldBe ahora
        informe.notices.filterIsInstance<RestoreNotice.DiscontinuityNotMarked>() shouldBe emptyList()
        withClue("quedan las dos: la de hace meses y la de ahora, hacia este móvil") {
            destino.discontinuityDao().allForExport().map { it.detectedAt to it.toDeviceModel } shouldContainExactly
                listOf(corteViejo to "Google Pixel 6", ahora to "Google Pixel 9")
        }
    }

    @Test
    fun siEntranSesionesDeOtroMovilSeMarcaAunqueYaHayaUnaMarcaHaciaEste() = runTest {
        // La guarda solo calla la marca si **no entró ninguna sesión**: si entra historial de otro móvil que
        // aquí no estaba, las series sí cambian y hay un corte que decir, aunque la última marca ya apunte a
        // este móvil (regla 3 del KDoc de `markDiscontinuity`: en cualquier otro caso, se marca).
        val marcaAnterior = Instant.parse("2026-09-20T10:00:00Z")
        destino.discontinuityDao().insert(
            DeviceDiscontinuityEntity(
                detectedAt = marcaAnterior,
                fromDeviceModels = listOf("Google Pixel 6"),
                toDeviceModel = "Google Pixel 9",
            ),
        )
        val json = volcadoDe(ExportData(texts = listOf(texto()), sessions = listOf(sesion(device = "Google Pixel 6"))))

        val informe = RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Google Pixel 9", relojFijo)
            .restore(json)

        informe.written["sessions"] shouldBe 1
        informe.notices.filterIsInstance<RestoreNotice.DiscontinuityMarked>().single().at shouldBe ahora
        informe.notices.filterIsInstance<RestoreNotice.DiscontinuityNotMarked>() shouldBe emptyList()
        destino.discontinuityDao().allForExport().map { it.detectedAt } shouldContainExactly
            listOf(marcaAnterior, ahora)
    }

    @Test
    fun unVolcadoDelMismoModeloNoAvisaNiMarcaNada() = runTest {
        // El formato del modelo es uno solo —fabricante, espacio y modelo—, así que el mismo móvil se escribe
        // igual en el volcado y aquí: ni «otro dispositivo» ni ninguna marca.
        val json = volcadoDe(ExportData(texts = listOf(texto()), sessions = listOf(sesion(device = "Google Pixel 7"))))

        val informe = RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Google Pixel 7", relojFijo)
            .restore(json)

        informe.notices.filterIsInstance<RestoreNotice.DifferentDevice>() shouldBe emptyList()
        informe.notices.filterIsInstance<RestoreNotice.DiscontinuityMarked>() shouldBe emptyList()
        informe.notices.filterIsInstance<RestoreNotice.DiscontinuityNotMarked>() shouldBe emptyList()
        destino.discontinuityDao().allForExport() shouldBe emptyList()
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

        val informe = RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Pixel 8", relojFijo)
            .restore(json)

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

        val informe = RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Pixel 8", relojFijo)
            .restore(json)

        informe.written["experimentSlots"] shouldBe 1
        withClue("y no se cuenta como huérfana, que es lo que diría si su experimento no contara") {
            informe.notices.filterIsInstance<RestoreNotice.Orphans>() shouldBe emptyList()
        }
        withClue("el que ya estaba no se cuenta como que entra: ya bloqueaba antes de restaurar") {
            informe.written["experiments"] shouldBe null
            informe.notices.filterIsInstance<RestoreNotice.ExperimentsInProgress>() shouldBe emptyList()
        }
    }

    @Test
    fun siLaEscrituraDeLaLecturaFallaLaDeLaFuerzaSeDeshace() = runTest {
        // G768: la fuerza se escribe primero y la lectura **dentro** de su transacción. Un reloj que lanza al marcar
        // el cambio de móvil hace caer la transacción de la lectura después de haber escrito sus filas, y con ella
        // tiene que caer la de la fuerza, que ya había escrito las suyas: si no, la fuerza quedaría restaurada y la
        // lectura no, y el informe diría que no se escribió nada.
        val completo = FullBackup.data()
        val importador =
            RoomDataImporter(destino, destinoTiming, fuerzaDestino, ConCuerpos, "Google Pixel 9", RelojRoto)

        val error = shouldThrow<IllegalStateException> { importador.restore(volcadoDe(completo)) }

        error.message shouldContain "reloj roto"
        withClue("la lectura no dejó nada: su transacción se deshizo") {
            destino.sessionDao().allForExport() shouldBe emptyList()
            destino.textDao().allForExport() shouldBe emptyList()
        }
        withClue("y la fuerza tampoco, aunque se escribió antes: la transacción de la lectura iba dentro de la suya") {
            FullBackup.strengthListsOf(fuerzaDestino.read()).filterValues { it.isNotEmpty() } shouldBe emptyMap()
        }
    }

    @Test
    fun siLaEscrituraDeLaFuerzaFallaLaLecturaNoEmpieza() = runTest {
        // El otro lado de G768: la fuerza va primero, así que si lanza, la lectura no llega a escribir nada.
        val completo = FullBackup.data()
        val fuerzaQueFalla = object : StrengthBackup by fuerzaDestino {
            override suspend fun write(plan: StrengthExport): Map<String, Int> {
                fuerzaDestino.write(plan)
                error("la fuerza no cabe")
            }
        }
        val importador = RoomDataImporter(destino, destinoTiming, fuerzaQueFalla, ConCuerpos, "Pixel 8", relojFijo)

        val error = shouldThrow<IllegalStateException> { importador.restore(volcadoDe(completo)) }

        error.message shouldContain "la fuerza no cabe"
        withClue("lo que la fuerza llegó a escribir se deshizo con su transacción") {
            FullBackup.strengthListsOf(fuerzaDestino.read()).filterValues { it.isNotEmpty() } shouldBe emptyMap()
        }
        withClue("y la lectura no empezó") {
            destino.sessionDao().allForExport() shouldBe emptyList()
        }
    }

    @Test
    fun loDeUnaSesionDeFuerzaQueYaEstaYTambienEstaAquiCuentaComoYaPresenteYNoComoHuerfano() = runTest {
        // La línea de `existingKeys` que pasa lo que la fuerza ya tiene: no hay guarda de compilación que la exija
        // (`ExistingKeys` le da valor por defecto vacío), así que sin ella la serie, la rep y la duda de una sesión que
        // ya está saldrían como huérfanas —«se ha perdido algo»— cuando no se ha perdido nada. Y con solo las sesiones,
        // como filas que la copia trae y aquí no están, cuando sí están.
        val fuerza = FullBackup.strength()
        fuerzaDestino.write(fuerza.copy(bodyWeights = emptyList()))
        val json = volcadoDe(ExportData(strength = fuerza))

        val informe = importer().restore(json)

        withClue("la sesión ya estaba: la salta el IGNORE") {
            informe.written[StrengthTables.SESSIONS] shouldBe null
            informe.skipped[StrengthTables.SESSIONS] shouldBe 1
        }
        withClue("lo suyo de la copia también está aquí: ya presente, fila a fila") {
            informe.notices.filterIsInstance<RestoreNotice.AlreadyPresent>().single().byTable shouldBe mapOf(
                StrengthTables.SETS to 1,
                StrengthTables.REPS to 1,
                StrengthTables.DOUBTS to 1,
            )
            informe.notices.filterIsInstance<RestoreNotice.StrengthRowsNotApplied>() shouldBe emptyList()
            informe.notices.filterIsInstance<RestoreNotice.Orphans>() shouldBe emptyList()
        }
        withClue("y el peso corporal, que no cuelga de nada, entra") {
            informe.written[StrengthTables.BODY_WEIGHTS] shouldBe 1
        }
    }

    @Test
    fun loDeUnaSesionDeFuerzaQueYaEstaYAquiNoEstaNoSeEscribeYSeDiceSinDecirQueYaEstaba() = runTest {
        // Una restauración no es una fusión: de una sesión que ya está se queda la versión de aquí, y lo que la copia
        // traía de ella y aquí no está —aquí, una sesión sin series; en la copia, su serie, su rep y su duda— no se
        // escribe. Antes se contaba como «ya estaban en la base», que es falso: no están. Ahora tiene su propio aviso.
        val fuerza = FullBackup.strength()
        fuerzaDestino.write(StrengthExport(sessions = fuerza.sessions))
        val json = volcadoDe(ExportData(strength = fuerza))

        val informe = importer().restore(json)

        withClue("nada de lo suyo se escribe: se queda la versión de aquí") {
            val aqui = fuerzaDestino.read()
            aqui.sets shouldBe emptyList()
            aqui.reps shouldBe emptyList()
            aqui.doubts shouldBe emptyList()
        }
        withClue("y se dice como lo que es, con su sesión y sus filas, y no como ya presente ni como huérfano") {
            informe.notices.filterIsInstance<RestoreNotice.StrengthRowsNotApplied>().single() shouldBe
                RestoreNotice.StrengthRowsNotApplied(
                    sessions = 1,
                    byTable = mapOf(
                        StrengthTables.SETS to 1,
                        StrengthTables.REPS to 1,
                        StrengthTables.DOUBTS to 1,
                    ),
                )
            informe.notices.filterIsInstance<RestoreNotice.AlreadyPresent>() shouldBe emptyList()
            informe.notices.filterIsInstance<RestoreNotice.Orphans>() shouldBe emptyList()
        }
    }

    private fun <T : RoomDatabase> enMemoria(
        context: Context,
        clase: Class<T>,
    ): T = Room.inMemoryDatabaseBuilder(context, clase).allowMainThreadQueries().build()

    private suspend fun volcado(): String {
        val salida = ByteArrayOutputStream()
        RoomDataExporter(origen, origenTiming, fuerzaOrigen, relojFijo, appVersionCode = 42)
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
            strengthSchemaVersion = StrengthDatabase.VERSION,
        ),
    )

    /**
     * Un volcado de hoy convertido en el que habría escrito la v10: primero en el de la v11 ([comoV11]) y
     * después sin las columnas ni las tablas que la v10 no tenía, con su versión. Tampoco lleva la sección de
     * la fuerza, que llegó con la v11 (fase 12): un fichero de la v10 que la trajera se rechaza
     * (`FullJsonReaderTest`, en `:data:export`).
     */
    private fun comoV10(json: String): String = comoVersion(
        comoV11(json),
        version = 10,
        columnas = mapOf(
            "texts" to setOf("pageMap"),
            "sessions" to setOf("continuedToEnd", "sittingId"),
            "steps" to setOf("continuedToEnd", "sittingId"),
        ),
        tablas = setOf("summaries", "bookQuizzes", "bookQuizItems"),
    )

    /**
     * Un volcado de hoy convertido en el que habría escrito la v12: sin el desplazamiento continuo dentro de la
     * configuración congelada de cada sesión y de cada paso, y con su versión.
     */
    private fun comoV12(json: String): String = comoVersion(
        json,
        version = 12,
        columnas = emptyMap(),
        tablas = emptySet(),
        config = setOf("continuousScroll"),
    )

    /**
     * Un volcado de hoy convertido en el que habría escrito la v11: primero en el de la v12 ([comoV12]), y
     * después sin las columnas ni las tablas que la v11 no tenía, sin las cuatro claves de la página dentro de
     * la configuración congelada de cada sesión y de cada paso, y con su versión. Es la forma fiel de
     * fabricarlo, porque los registros de la v11 son los de hoy menos eso, y el escritor escribe siempre todos
     * los campos (`encodeDefaults`).
     */
    private fun comoV11(json: String): String = comoVersion(
        comoV12(json),
        version = 11,
        columnas = mapOf(
            "texts" to setOf("series", "seriesIndex"),
            "bookQuizzes" to setOf("scope", "chapterSegmentId"),
        ),
        tablas = setOf("bookmarks", "highlights"),
        config = setOf("lineHeightEm", "justified", "hyphenated", "pageTurnAnimated"),
    )

    /**
     * [json] sin las [columnas] ni las [tablas] que la versión [version] no tenía, sin las claves de [config]
     * dentro del `config` de cada fila que lo lleve, y con esa versión.
     */
    private fun comoVersion(
        json: String,
        version: Int,
        columnas: Map<String, Set<String>>,
        tablas: Set<String>,
        config: Set<String> = emptySet(),
    ): String {
        val raiz = Json.parseToJsonElement(json).jsonObject
        val nuevas = raiz.getValue("tables").jsonObject
            .filterKeys { it !in tablas }
            .mapValues { (tabla, filas) ->
                val fuera = columnas[tabla].orEmpty()
                JsonArray(
                    filas.jsonArray.map { fila ->
                        val sin = fila.jsonObject.filterKeys { it !in fuera }
                        val cfg = sin["config"] as? JsonObject ?: return@map JsonObject(sin)
                        JsonObject(sin + ("config" to JsonObject(cfg.filterKeys { it !in config })))
                    },
                )
            }
        return Json.encodeToString(
            JsonObject.serializer(),
            JsonObject(
                // Uno de la v10 no podía traer la sección de la fuerza, que llegó con la v11 (fase 12).
                raiz.filterKeys { version >= 11 || it != "strength" } +
                    ("tables" to JsonObject(nuevas)) +
                    ("lectioSchemaVersion" to JsonPrimitive(version)),
            ),
        )
    }

    private fun importer(cuerpos: TextBodyStore = ConCuerpos): DataImporter =
        RoomDataImporter(destino, destinoTiming, fuerzaDestino, cuerpos, currentDevice = "Pixel 8")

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

    /** Un trozo único de un texto curado: orden 0 y el mismo contenido en las dos instalaciones. */
    private fun trozo(
        id: String,
        textId: String,
    ) = TextSegmentRecord(
        id = id,
        textId = textId,
        kind = SegmentKind.CHUNK,
        label = "Trozo 1",
        orderIndex = 0,
        charStart = 0,
        charEnd = 2_000,
        contentHash = "h-cur-k0",
        wordCount = 400,
        syllableCount = 900,
        difficultyScore = 0.5,
        genreOverride = null,
        hasQuestionSet = true,
    )

    /** El conjunto de un curado: su id sale de su contenido, así que es el mismo en las dos instalaciones. */
    private fun conjuntoCurado(segmentId: String) = QuestionSetRecord(
        id = "qs-cur",
        segmentId = segmentId,
        segmentHash = "h-cur-k0",
        generatorId = "CURATED",
        generatorVersion = "1",
        qualityTier = QualityTier.B,
        variant = "A",
        createdAt = Instant.parse("2026-09-20T10:00:00Z"),
        language = "es",
    )

    private fun preguntaCurada() = QuestionRecord(
        id = "q-cur",
        questionSetId = "qs-cur",
        orderIndex = 0,
        type = QuestionType.MAIN_IDEA,
        stem = "¿De qué trata?",
        options = listOf("De las mareas", "Del viento", "De la sal", "De los ríos"),
        correctIndex = 0,
        optionCount = 4,
        sourceCharStart = null,
        sourceCharEnd = null,
        isTrap = false,
    )

    private object ConCuerpos : TextBodyStore {
        override suspend fun hasBody(contentPath: String) = true
    }

    private object SinCuerpos : TextBodyStore {
        override suspend fun hasBody(contentPath: String) = false
    }

    /** Un reloj que lanza al pedirle la hora: la marca del cambio de móvil es lo último que escribe la lectura. */
    private object RelojRoto : Clock() {
        override fun getZone(): ZoneOffset = ZoneOffset.UTC

        override fun withZone(zone: java.time.ZoneId?): Clock = this

        override fun instant(): Instant = error("reloj roto")
    }
}

/**
 * Una copia con **al menos una fila en cada lista** de [ExportData], todas colgando de lo que deben —un
 * texto PDF `t1` con su mapa de páginas y su serie, la sesión `s1` que lo leyó de corrido, su fragmento
 * `b1`, el conjunto `qs1`, el ejercicio `d1`, el experimento `e1`, el cuestionario del libro `bq1` y el de
 * su capítulo `bq2`, y un marcador y un subrayado del texto— y válida contra las claves ajenas y los índices
 * únicos de la base, así que se restaura entera.
 *
 * Es la misma que `FullExport` de `:data:export`, que no se ve desde aquí: los tests de un módulo no
 * comparten fuentes con los de otro. Los instantes van en segundos enteros porque la base los guarda
 * en milisegundos, y el viaje de ida y vuelta compara con `==`. La usa también `RoomDataExporterTest`.
 */
internal object FullBackup {
    private val SNAPSHOT = SessionConfigSnapshot.of(UserPreferences(), lexiconId = "lex-1", orpAbSeed = null)
    private val T0 = Instant.parse("2026-09-28T10:00:00Z")
    private val BUCKET = AdaptiveBucket("local", ModeFamily.WORD_BY_WORD, GenreFamily.INFORMATIVE)

    /**
     * Cada lista de [data] por el nombre de su campo, que es el de su tabla en el volcado y en el informe. **Solo
     * las listas**: la fuerza (fase 12) es otra base y va en su propio campo, [ExportData.strength], que se cuenta
     * aparte con [strengthListsOf]. Un campo de [ExportData] que no sea ni una lista ni la fuerza no se ve aquí, y
     * lo vigila `FullJsonTest` en `:data:export` (`nonListFieldsOf`).
     */
    fun listsOf(data: ExportData): Map<String, List<*>> = ExportData::class.java.declaredFields
        .filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
        .filter { List::class.java.isAssignableFrom(it.type) }
        .associate { field ->
            field.isAccessible = true
            field.name to (field.get(data) as List<*>)
        }

    /** El nombre de su tabla en el informe y en la sección del volcado, por el del campo de [StrengthExport]. */
    private val STRENGTH_TABLE_OF_FIELD: Map<String, String> = mapOf(
        "sessions" to StrengthTables.SESSIONS,
        "sets" to StrengthTables.SETS,
        "reps" to StrengthTables.REPS,
        "doubts" to StrengthTables.DOUBTS,
        "bodyWeights" to StrengthTables.BODY_WEIGHTS,
    )

    /** Cada lista de la fuerza por el nombre de **su tabla**, que es la clave con que la cuenta el informe. */
    fun strengthListsOf(data: StrengthExport): Map<String, List<*>> = StrengthExport::class.java.declaredFields
        .filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
        .associate { field ->
            field.isAccessible = true
            val table = STRENGTH_TABLE_OF_FIELD[field.name]
                ?: error("el campo ${field.name} de StrengthExport no tiene tabla en el informe: añádelo aquí")
            table to (field.get(data) as List<*>)
        }

    /** Todas las tablas de la copia, de la lectura y de la fuerza, por el nombre con que las cuenta el informe. */
    fun tablesOf(data: ExportData): Map<String, List<*>> = listsOf(data) + strengthListsOf(data.strength)

    @Suppress("LongMethod") // una fila por tabla: el sentido de la copia es que no falte ninguna
    fun data(): ExportData = ExportData(
        texts = listOf(text()),
        textSegments = listOf(
            segment(id = "t1-c0", kind = SegmentKind.CHAPTER, label = "Capítulo 1 · Las mareas", hash = "h-c0"),
            segment(id = "t1-k0", kind = SegmentKind.CHUNK, label = "Trozo 1", hash = "h-k0"),
        ),
        sessions = listOf(session()),
        steps = listOf(
            SessionStepRecord(
                sessionId = "s1",
                stepIndex = 0,
                kind = BlockKind.RSVP,
                mode = ReadingMode.RSVP,
                status = StepStatus.DONE,
                textId = "t1",
                segmentId = "t1-k0",
                textGenre = TextGenre.DIVULGACION,
                textDifficultyScore = 0.5,
                difficultyFormulaId = "DIFFICULTY_1",
                config = SNAPSHOT,
                startedAt = T0.plusSeconds(3_600),
                completedAt = T0.plusSeconds(3_660),
                wordsPresented = 231,
                activeMillis = 46_800,
                nominalMillis = 46_200,
                nominalWpm = 300,
                achievedWpm = 296.5,
                continuedToEnd = true,
                sittingId = "tanda-1",
            ),
        ),
        blocks = listOf(
            BlockRecord(
                id = "b1", sessionId = "s1", orderIndex = 0, kind = BlockKind.RSVP, mode = ReadingMode.RSVP,
                startedAt = T0.plusSeconds(3_600), endedAt = T0.plusSeconds(3_660), nominalWpm = 300,
                achievedWpm = 296.5, wordsPresented = 231, charsPresented = 1_100, syllablesPresented = 480,
                itemsPresented = 231, activeMillis = 46_800, nominalMillis = 46_200, backtrackCount = 0,
                timingErrorMeanNanos = 400_000, timingJitterP95Nanos = 900_000, timingValid = true,
                timingErrorSignedNanos = 100_000, timingEventCount = 230, framePeriodNanos = 16_666_667,
                comprehension = null, comprehensionCorrected = null, accuracy = null,
                startWordIndex = 200, endWordIndex = 430, stepIndex = 0,
            ),
        ),
        segments = listOf(
            BlockSegmentRecord(
                blockId = "b1", segmentIndex = 0, nominalWpm = 300, startItem = 0, wordsPresented = 231,
                activeMillis = 46_800, nominalMillis = 46_200, timingErrorMeanNanos = 400_000,
                timingJitterP95Nanos = 900_000,
            ),
        ),
        events = listOf(
            InteractionRecord(
                blockId = "b1",
                segmentIndex = 0,
                atOffsetNanos = 5_000_000_000,
                type = InteractionType.PAUSE,
                wordIndex = 210,
                valueAfter = null,
            ),
        ),
        questions = listOf(question() to questionSet()),
        answers = listOf(
            AnswerRecord(
                sessionId = "s1", blockId = "b1", questionId = "q1", selectedIndex = 0, isCorrect = true,
                responseMillis = 4_200, confidence = 3, delayBucket = DelayBucket.IMMEDIATE, stepIndex = 0,
                answeredAt = T0.plusSeconds(3_700),
            ),
        ),
        timing = listOf(
            PresentationSampleRecord(
                blockId = "b1", segmentIndex = 0, itemIndex = 0, wordIndex = 200, itemChars = 6, itemWords = 1,
                nominalDurationNanos = 200_000_000, actualDurationNanos = 200_100_000, nominalOnsetNanos = 0,
                onsetOffsetNanos = 100_000, orpIndex = 2, orpStrategyId = "orp-prop-0.35", anchorRelaxed = false,
            ),
        ),
        drills = listOf(
            DrillResultRecord(
                id = "d1", sessionId = "s1", stepIndex = 0, drillType = DrillType.VISUAL_FIELD, level = 1,
                seed = 7L, wordPoolId = "FREQUENCYWORDS_ES_2018@50000", configJson = """{"staircaseTarget":0.8}""",
                frameNanos = 8_333_333L, displayRefreshHz = 120f, deviceModel = "Pixel 8", appVersionCode = 42,
                fixationFrames = 60, maskFrames = 12, trialCount = 1, correctCount = 1, staircaseTrialCount = 1,
                staircaseCorrectCount = 1, flaggedCount = 0, meanResponseMillis = 640.0, thresholdEstimate = 9.5,
                thresholdUnit = "DEGREES", thresholdMillis = null, thresholdCensoring = "NONE",
                censoredAtHardEnd = false, countedReversals = 1, stopReason = "STOPPED_EARLY", accuracy = 1.0,
                timingValid = true, powerSaveActive = false, eccentricityDeg = 9.5,
                eyeDistanceMethod = EyeDistanceMethod.USER_ENTERED, eyeDistanceCm = 35.0,
                startedAt = T0.plusSeconds(3_000), completedAt = T0.plusSeconds(3_120),
            ),
        ),
        drillTrials = listOf(
            DrillTrialRecord(
                drillResultId = "d1", trialIndex = 0, parameterValue = 9.5, stimulus = "«año» a 9°",
                expected = "año", given = "año", isCorrect = true, responseMillis = 600L,
                plannedStimulusFrames = 6, shownStimulusFrames = 6, stimulusNanos = 50_000_000L,
                maskNanos = 100_000_000L, flagged = false, flagReason = null, eccentricityDeg = 9.5,
                side = "RIGHT", drivesStaircase = true,
            ),
        ),
        fatigue = listOf(
            FatigueReportRecord(
                sessionId = "s1", visualFatigue = 2, mentalFatigue = 1, perceivedDifficulty = 3,
                concentration = 4, subvocalization = 2, note = "Algo cansado, ¿será la luz?",
                recordedAt = T0.plusSeconds(3_720), secondsSinceSessionEnd = 60,
            ),
        ),
        probes = listOf(
            RetentionProbeRecord(
                id = "p1", originSessionId = "s1", originBlockId = "b1", scheduledFor = T0.plusSeconds(90_000),
                completedAt = null, delayBucket = DelayBucket.HOURS_24, score = null, questionSetId = "qs1",
                notifiedAt = null,
            ),
        ),
        discontinuities = listOf(
            DeviceDiscontinuityRecord(
                detectedAt = T0.minusSeconds(86_400),
                fromDeviceModels = listOf("Pixel 6"),
                toDeviceModel = "Pixel 8",
            ),
        ),
        experiments = listOf(experiment()),
        experimentSlots = listOf(
            ExperimentSlotRecord(
                id = "sl1",
                runId = "e1",
                sessionIndex = 0,
                arm = ReadingMode.RSVP.name,
                textId = "t1",
                segmentId = "t1-k0",
                sessionId = "s1",
            ),
        ),
        transfers = listOf(
            TransferTestRecord(
                id = "tt1", sessionId = "s1", stepIndex = 0, probe = 2, textId = "t1", segmentId = "t1-k0",
                referenceSegmentId = null, difficultyDelta = null, lengthRatio = null, matched = null,
            ),
        ),
        bookQuizzes = listOf(bookQuiz(), chapterQuiz()),
        bookQuizItems = listOf(answeredItem(), blankItem()),
        bookmarks = listOf(bookmark()),
        highlights = listOf(highlight()),
        adaptiveStates = listOf(
            AdaptiveStateRecord(
                bucket = BUCKET, priorAsymptote = 0.9, priorW50 = 520.0, priorSlope = 0.012, w50 = 505.5,
                slope = 0.011, asymptote = 0.88, fitConfidence = 0.4, observationCount = 7,
                currentTargetWpm = 325, sustainableWpm = 310, sustainableWpmError = 40, plateauDetected = false,
                plateauWpm = null, lastComprehension = 0.8333333333333334, consecutiveHighComprehension = 1,
                consecutiveLowComprehension = 0, sessionsSinceProbe = 2, fatigueCap = null,
                updatedAt = T0.plusSeconds(3_700),
            ),
        ),
        adaptiveUpdates = listOf(
            AdaptiveUpdateRecord(
                id = "au1", sessionId = "s1", bucket = BUCKET, observedWpm = null, observedComprehensionRaw = null,
                observedComprehensionCorrected = null, observationWeight = 0.0, reason = "NOT_MEASURED",
                targetBefore = 325, targetAfter = 325, sustainableWpm = 310, sustainableWpmError = 40,
                fitConfidence = 0.4, observationCount = 7, curveActive = true, plateauDetected = false,
                probeNext = false, probeWpm = null, fatigueAdvice = emptyList(), plateauAdvice = emptyList(),
                recordedAt = T0.plusSeconds(3_700),
            ),
        ),
        levels = listOf(
            LevelProgressRecord(
                levelId = 1,
                unlockedAt = T0,
                completedAt = null,
                sessionsCompleted = 7,
                bestComprehension = 0.8,
                bestSustainableWpm = 380,
            ),
        ),
        // Con sesiones y línea base: así, la segunda vez, el perfil de esta base ya no es el recién
        // sembrado y no se pisa (`RoomDataImporter.stateRows`).
        profiles = listOf(
            UserProfileRecord(
                id = "local", createdAt = T0, displayName = null, baselineWpm = 250, baselineComprehension = 0.7,
                baselineMeasuredAt = T0, currentLevel = 2, maxWpmEverRecorded = 410, bestComprehension = 0.9,
                totalSessions = 12, totalActiveMillis = 3_600_000, totalWordsProcessed = 48_000,
                preferredWordsPerFixation = UserProfileRecord.WORDS_PER_FIXATION_NOT_ASKED, fatigueStreak = 0,
            ),
        ),
        summaries = listOf(pendingSummary(), doneSummary()),
        strength = strength(),
    )

    /**
     * Una fila en cada lista de la fuerza (fase 12), coherentes entre sí: la serie y la duda cuelgan de la sesión
     * `fs1` y la rep de la serie, así que se restauran todas. Con nulos donde la tabla los admite, para que un nulo
     * que vuelva como otra cosa se vea. Es la misma que `FullExport.strength()` de `:data:export`. El móvil de la
     * sesión de fuerza no es el de las sesiones de lectura a propósito: la fuerza no cuenta para el cambio de
     * dispositivo (G794).
     */
    @Suppress("LongMethod") // una fila por tabla, con todos sus campos
    fun strength(): StrengthExport {
        val capture = CaptureFormat(1080, 1920, 30, 8_000_000, StrengthPreferences.FRONT_LENS)
        val session = StrengthSessionRecord(
            id = "fs1",
            startedAt = T0,
            endedAt = T0.plusSeconds(2_460),
            endReason = StrengthEndReason.USER_STOPPED,
            recordedDurationMicros = 2_460_000_000,
            linkMode = StrengthLinkMode.LIVE,
            liveGapCount = 0,
            registryState = StrengthRegistryState.DEFINITIVE,
            definitiveAt = T0.plusSeconds(2_470),
            analyzerId = "fuerza-0.1+pose-x",
            analyzerThresholdsHash = "h-umbrales",
            unreliable = false,
            uploadState = StrengthUploadState.NOT_NEEDED,
            uploadAttempts = 0,
            uploadLastError = null,
            uploadLastAttemptAt = null,
            videoFileName = null,
            videoDeletedAt = T0.plusSeconds(2_480),
            deviceModel = "samsung SM-X620",
            appVersionCode = 3,
            config = StrengthPreferences().snapshot(capture),
        )
        val set = StrengthSetRecord(
            id = "fset1",
            sessionId = "fs1",
            orderIndex = 0,
            exercise = StrengthExercise.SQUAT,
            exerciseOrigin = FieldOrigin.DETECTED,
            exerciseConfidence = 0.97,
            startMicros = 12_000_000,
            endMicros = 31_500_000,
            detectedRepCount = 6,
            repCount = 5,
            repCountOrigin = FieldOrigin.CORRECTED,
            repCountConfidence = 0.61,
            loadKg = 100.0,
            loadOrigin = LoadOrigin.DETECTED,
            detectedLoadKg = 100.0,
            loadConfidence = 0.93,
            discsRead = "20+20|20+20",
            clipName = "fs1-0.mp4",
            clipSha256 = "ab12",
        )
        val rep = StrengthRepRecord(
            setId = "fset1",
            repIndex = 0,
            startMicros = 12_000_000,
            turnMicros = 13_900_000,
            endMicros = 15_100_000,
            confidence = 0.95,
            bottomReached = null,
            topReached = true,
            meanConcentricVelocityCmPerS = 41.5,
            rangeOfMotionCm = null,
        )
        val doubt = StrengthDoubtRecord(
            id = "fd1",
            sessionId = "fs1",
            setId = "fset1",
            setStartMicros = 12_000_000,
            kind = DoubtKind.REPS,
            raisedBy = DoubtRaisedBy.DETECTOR,
            moment = DoubtMoment.REST,
            confidence = 0.61,
            detected = "6",
            answer = "5",
            outcome = DoubtOutcome.CORRECTED,
            askedAt = T0.plusSeconds(40),
            answeredAt = T0.plusSeconds(55),
            reaskOf = null,
        )
        return StrengthExport(
            sessions = listOf(session),
            sets = listOf(set),
            reps = listOf(rep),
            doubts = listOf(doubt),
            bodyWeights = listOf(BodyWeightRecord(id = "bw1", recordedAt = T0.minusSeconds(3_600), kg = 72.5)),
        )
    }

    /**
     * Un PDF importado desde la v11: tiene su mapa de páginas, que es lo que la columna nueva guarda. Y una
     * serie, de la v12, para que el viaje de ida y vuelta la compruebe con un valor y no con el nulo de siempre.
     */
    fun text() = TextRecord(
        id = "t1",
        title = "El libro de las mareas",
        author = "Ana Pérez",
        source = TextSource.PDF,
        originalUri = "content://documentos/mareas.pdf",
        contentPath = "texts/t1.txt",
        contentHash = "h-t1",
        language = "es",
        genre = TextGenre.DIVULGACION,
        genreAssignedBy = AssignedBy.USER,
        wordCount = 900,
        charCount = 4_500,
        syllableCount = 1_900,
        sentenceCount = 45,
        paragraphCount = 9,
        inflesz = 62.5,
        fernandezHuerta = 70.1,
        meanWordLength = 5.0,
        meanSentenceLength = 20.0,
        rareWordRatio = 0.04,
        lexiconId = "lex-1",
        difficultyScore = 0.5,
        ocrUsed = false,
        extractionQuality = 0.97,
        importedAt = T0,
        lastOpenedAt = T0.plusSeconds(3_600),
        isCurated = false,
        reservedFor = "NONE",
        sourcePageCount = 2,
        pageMap = "pm1:0,0;1,431",
        series = "Las mareas del norte",
        seriesIndex = 2.0,
    )

    private fun segment(
        id: String,
        kind: SegmentKind,
        label: String,
        hash: String,
    ) = TextSegmentRecord(
        id = id,
        textId = "t1",
        kind = kind,
        label = label,
        orderIndex = 0,
        charStart = 0,
        charEnd = 2_000,
        contentHash = hash,
        wordCount = 431,
        syllableCount = 900,
        difficultyScore = 0.5,
        genreOverride = null,
        hasQuestionSet = true,
        charCount = 1_800,
    )

    /** Un trozo leído de corrido: una continuación que terminó su trozo dentro de una tanda, sin medir. */
    private fun session() = SessionRecord(
        id = "s1",
        profileId = "local",
        startedAt = T0.plusSeconds(3_600),
        endedAt = T0.plusSeconds(3_660),
        mode = ReadingMode.RSVP,
        textId = "t1",
        segmentId = "t1-k0",
        levelId = null,
        plannedBy = SessionOrigin.FREE,
        role = SessionRole.STANDARD.name,
        experimentRunId = null,
        experimentArm = null,
        textGenre = TextGenre.DIVULGACION,
        textDifficultyScore = 0.5,
        difficultyFormulaId = "DIFFICULTY_1",
        wordsPresented = 231,
        charsPresented = 1_100,
        syllablesPresented = 480,
        activeMillis = 46_800,
        nominalWpm = 300,
        nominalMillis = 46_200,
        achievedWpm = 296.5,
        comprehension = null,
        comprehensionCorrected = null,
        effectiveWpm = null,
        scoreFormulaId = "NONE",
        retentionImmediate = null,
        backtrackCount = 0,
        pauseCount = 1,
        speedAdjustCount = 0,
        completed = false,
        timingValid = true,
        extractionQualityLow = false,
        powerSaveActive = false,
        excludedFromAnalysis = true,
        timingJitterP95Nanos = 900_000,
        displayRefreshHz = 60f,
        deviceModel = "Pixel 8",
        appVersionCode = 42,
        config = SNAPSHOT,
        continuedToEnd = true,
        sittingId = "tanda-1",
    )

    private fun questionSet() = QuestionSetRecord(
        id = "qs1",
        segmentId = "t1-k0",
        segmentHash = "h-k0",
        generatorId = "REMOTE_LLM",
        generatorVersion = "ollama-p1/qwen3.5:9b+book-chunk",
        qualityTier = QualityTier.B,
        variant = null,
        createdAt = T0.plusSeconds(4_000),
        language = "es",
    )

    private fun question() = QuestionRecord(
        id = "q1",
        questionSetId = "qs1",
        orderIndex = 0,
        type = QuestionType.INFERENCE,
        stem = "¿Por qué suben dos veces al día las mareas?",
        options = listOf("Por la Luna", "Por el viento", "Por la sal", "Por los ríos"),
        correctIndex = 0,
        optionCount = 4,
        sourceCharStart = 120,
        sourceCharEnd = 240,
        isTrap = false,
    )

    private fun experiment() = ExperimentRunRecord(
        id = "e1",
        templateId = ExperimentId.B_RSVP_VS_CONVENTIONAL,
        name = "¿Me sirve el RSVP?",
        hypothesis = "Leeré más rápido con la misma comprensión.",
        prediction = PredictedOutcome(
            metric = ExperimentMetric.EFFECTIVE_WPM,
            direction = PredictionDirection.NO_DIFFERENCE,
            favoredArm = null,
            minimumDifference = 20.0,
        ),
        design = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
        arms = listOf(ReadingMode.RSVP.name, ReadingMode.CONVENTIONAL.name),
        plannedSessionsPerArm = 12,
        textAssignmentSeed = 7L,
        genre = TextGenre.DIVULGACION,
        targetWpm = 400,
        chunkWordsPerFixation = null,
        deviceModel = "Pixel 8",
        appVersionCode = 42,
        startedAt = T0.minusSeconds(3_600),
        endedAt = T0.plusSeconds(7_200),
        conclusion = null,
    )

    /** Entregado: sus dos preguntas llevan la respuesta, una respondida y otra en blanco. */
    fun bookQuiz() = BookQuizRecord(
        id = "bq1",
        textId = "t1",
        seed = 1_234_567_890_123L,
        selectionId = "book_quiz_v1",
        createdAt = T0.plusSeconds(5_000),
        completedAt = T0.plusSeconds(5_300),
        bookFinished = false,
        chunksRead = 1,
        chunkCount = 2,
        chunksPending = 0,
    )

    /** El del capítulo `t1-c0` (v12, G595), sin entregar y sin preguntas. */
    fun chapterQuiz() = BookQuizRecord(
        id = "bq2",
        textId = "t1",
        seed = 42L,
        selectionId = "book_quiz_chapter_v1",
        createdAt = T0.plusSeconds(5_400),
        completedAt = null,
        bookFinished = false,
        chunksRead = 1,
        chunkCount = 1,
        chunksPending = 0,
        scope = BookQuizScope.CHAPTER,
        chapterSegmentId = "t1-c0",
    )

    /** Un marcador del texto `t1`. */
    fun bookmark() = BookmarkRecord(
        id = "m1",
        textId = "t1",
        bodyOffset = 431,
        quote = "—¿Y si la marea no vuelve? —preguntó, «por si acaso».",
        createdAt = T0.plusSeconds(3_700),
    )

    /** Un subrayado verde del texto `t1`, con su nota y cambiado después de hacerlo. */
    fun highlight() = HighlightRecord(
        id = "h1",
        textId = "t1",
        startOffset = 120,
        endOffset = 240,
        quote = "La Luna tira del agua,\ndos veces al día.",
        color = HighlightColor.GREEN,
        note = "Vuelve en el capítulo 7, \"la marea\".",
        createdAt = T0.plusSeconds(3_650),
        updatedAt = T0.plusSeconds(3_800),
    )

    /** De trozo, con su evidencia, respondida y acertada; las opciones en el orden en que se enseñaron. */
    fun answeredItem() = BookQuizItemRecord(
        quizId = "bq1",
        orderIndex = 0,
        questionId = "q1",
        questionSetId = "qs1",
        level = SummaryLevel.CHUNK,
        chapterSegmentId = "t1-c0",
        chapterOrder = 0,
        chapterLabel = "Capítulo 1 · Las mareas",
        evidenceSegmentId = "t1-k0",
        type = QuestionType.INFERENCE,
        stem = "¿Por qué suben dos veces al día las mareas?",
        options = listOf("Por los ríos", "Por la Luna", "Por el viento", "Por la sal"),
        optionOrder = listOf(3, 0, 1, 2),
        correctIndex = 1,
        sourceCharStart = 120,
        sourceCharEnd = 240,
        selectedIndex = 1,
        isCorrect = true,
        responseMillis = 5_300,
        answeredAt = T0.plusSeconds(5_300),
    )

    /** De capítulo, sin evidencia ni título, y **en blanco**: `selectedIndex` nulo e `isCorrect` false. */
    fun blankItem() = BookQuizItemRecord(
        quizId = "bq1",
        orderIndex = 1,
        questionId = "q2",
        questionSetId = "qs2",
        level = SummaryLevel.CHAPTER,
        chapterSegmentId = "t1-c0",
        chapterOrder = 0,
        chapterLabel = "",
        evidenceSegmentId = null,
        type = QuestionType.MAIN_IDEA,
        stem = "¿De qué trata el capítulo?",
        options = listOf("De la Luna", "De las mareas", "Del viento", "De los barcos"),
        optionOrder = listOf(0, 1, 2, 3),
        correctIndex = 1,
        sourceCharStart = null,
        sourceCharEnd = null,
        selectedIndex = null,
        isCorrect = false,
        responseMillis = 0,
        answeredAt = T0.plusSeconds(5_300),
    )

    /** Pendiente tras un intento que no llegó al PC: sin resumen, sin modelo y sin terminar. */
    fun pendingSummary() = TextSummaryRecord(
        id = "t1/CHUNK/0",
        textId = "t1",
        level = SummaryLevel.CHUNK,
        segmentId = "t1-k0",
        orderIndex = 0,
        segmentHash = "h-k0",
        status = SummaryStatus.PENDING,
        attempts = 1,
        lastError = "UNREACHABLE: timeout",
        summary = null,
        model = null,
        promptVersion = null,
        enqueuedAt = T0.plusSeconds(3_700),
        lastAttemptAt = T0.plusSeconds(3_800),
        completedAt = null,
        questionSetId = null,
    )

    /** Terminada, con su resumen, su procedencia y el conjunto que dejó. */
    fun doneSummary() = TextSummaryRecord(
        id = "t1/CHAPTER/0",
        textId = "t1",
        level = SummaryLevel.CHAPTER,
        segmentId = "t1-c0",
        orderIndex = 0,
        segmentHash = "h-c0",
        status = SummaryStatus.DONE,
        attempts = 0,
        lastError = null,
        summary = "Las mareas suben y bajan por la atracción de la Luna.",
        model = "qwen3.5:9b",
        promptVersion = "ollama-p1",
        enqueuedAt = T0.plusSeconds(3_700),
        lastAttemptAt = T0.plusSeconds(3_900),
        completedAt = T0.plusSeconds(3_900),
        questionSetId = "qs2",
    )
}
