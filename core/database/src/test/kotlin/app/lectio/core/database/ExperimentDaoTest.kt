package app.lectio.core.database

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.entity.ExperimentRunEntity
import app.lectio.core.database.entity.ExperimentSlotEntity
import app.lectio.core.model.ExperimentDesign
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.PredictedOutcome
import app.lectio.core.model.PredictionDirection
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.TextGenre
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.io.File
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Los experimentos preregistrados y sus plazas (v10, docs/08 §2 y §3): se escriben enteros y una sola
 * vez, hay uno en curso como máximo, y lo preregistrado no se puede reescribir por ningún camino.
 *
 * Lo que de verdad prueba cada caso: que el preregistro sea **el bloqueo** de docs/10 §129a y no una
 * promesa —ni una hipótesis ni una predicción cambian después de empezar—, que el contrapeso ABBA se
 * consuma en su orden y no en el que quede libre, y que la tabla vacía signifique «no se preregistró
 * ningún experimento» y no «no se experimentó».
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ExperimentDaoTest {
    private lateinit var db: LectioDatabase
    private val dao get() = db.experimentDao()

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    @Test
    fun sinPreregistrarNadaNoHayNingunExperimentoYEsoNoEsQueNoSeHayaExperimentado() = runTest {
        dao.runsInProgress() shouldBe 0
        dao.runInProgress().shouldBeNull()
        dao.observeRuns().first().shouldBeEmpty()
        withClue("sin experimento en curso no hay ningún trozo reservado, y eso no bloquea nada") {
            dao.reservedSegmentIds().shouldBeEmpty()
        }
        dao.allRunsForExport().shouldBeEmpty()
        dao.allSlotsForExport().shouldBeEmpty()
    }

    @Test
    fun preregistrarEscribeElExperimentoConTodasSusPlazas() = runTest {
        dao.preregister(runEntity("e1"), slotEntities("e1")).shouldBeTrue()

        dao.run("e1") shouldBe runEntity("e1")
        withClue("las plazas son el contrapeso entero, y se leen en su orden") {
            dao.slotsOf("e1").map { it.sessionIndex } shouldContainExactly listOf(0, 1, 2, 3)
            dao.slotsOf("e1").map { it.arm } shouldContainExactly listOf(RSVP, CONVENTIONAL, CONVENTIONAL, RSVP)
        }
        dao.runsInProgress() shouldBe 1
        dao.runInProgress()?.id shouldBe "e1"
        dao.observeRuns().first().map { it.id } shouldContainExactly listOf("e1")
    }

    @Test
    fun unSegundoPreregistroConUnExperimentoEnCursoNoEscribeNada() = runTest {
        // Dos experimentos a la vez intercalarían sus condiciones —una sesión del brazo de uno entre
        // dos del otro— y arruinarían los dos, sin que ninguna fila dijera que pasó.
        dao.preregister(runEntity("e1"), slotEntities("e1")).shouldBeTrue()

        dao.preregister(runEntity("e2"), slotEntities("e2")).shouldBeFalse()

        dao.run("e2").shouldBeNull()
        withClue("ni la fila ni una sola plaza: la transacción es atómica") {
            dao.slotsOf("e2").shouldBeEmpty()
        }
        dao.runsInProgress() shouldBe 1
    }

    @Test
    fun unSegundoInsertDelMismoIdAbortaYLaFilaOriginalSigueConSuHipotesisYSuPrediccion() = runTest {
        // El bloqueo del preregistro (docs/10 §129a): lo escrito antes de la primera sesión no se
        // reescribe por ningún camino, y el «ya me lo imaginaba» retrospectivo no tiene por dónde entrar.
        dao.preregister(runEntity("e1"), slotEntities("e1")).shouldBeTrue()
        val retrospectivo = runEntity("e1").copy(
            hypothesis = "Ya me lo imaginaba: el RSVP no cambia nada.",
            prediction = PredictedOutcome(
                metric = ExperimentMetric.COMPREHENSION_RAW,
                direction = PredictionDirection.FAVORS_ARM,
                favoredArm = CONVENTIONAL,
                minimumDifference = 0.0,
            ),
        )

        shouldThrow<SQLiteConstraintException> { dao.insertRun(retrospectivo) }

        dao.run("e1")?.hypothesis shouldBe runEntity("e1").hypothesis
        dao.run("e1")?.prediction shouldBe runEntity("e1").prediction
    }

    @Test
    fun cerrarUnExperimentoNoAbreLaPuertaAPreregistrarloOtraVez() = runTest {
        // Con el experimento cerrado ya no hay ninguno en curso, así que `preregister` no devuelve
        // false: lo que corta la reescritura es el ABORT de la inserción, y la transacción se lleva
        // por delante también las plazas nuevas.
        dao.preregister(runEntity("e1"), slotEntities("e1")).shouldBeTrue()
        dao.finish("e1", EN_MARZO) shouldBe 1

        shouldThrow<SQLiteConstraintException> {
            dao.preregister(runEntity("e1").copy(hypothesis = "otra"), slotEntities("e1", count = 6))
        }

        dao.run("e1")?.hypothesis shouldBe runEntity("e1").hypothesis
        dao.slotsOf("e1").size shouldBe 4
    }

    @Test
    fun unaPlazaSeCumpleUnaSolaVezYNoSeReasigna() = runTest {
        dao.preregister(runEntity("e1"), slotEntities("e1")).shouldBeTrue()

        dao.linkSession("e1-p0", "s1") shouldBe 1
        withClue("repetir el cierre de una sesión no mueve la plaza a otra: 0 es «ya estaba»") {
            dao.linkSession("e1-p0", "s2") shouldBe 0
        }
        dao.slotsOf("e1").first().sessionId shouldBe "s1"
        withClue("y una plaza que no existe tampoco se inventa") {
            dao.linkSession("no-existe", "s3") shouldBe 0
        }
    }

    @Test
    fun unaSesionNoPuedeCumplirDosPlazas() = runTest {
        // Si pudiera, una sola lectura contaría en los dos brazos y la comparación se compararía consigo
        // misma. Lo impide el índice único de `sessionId`, no la consulta.
        dao.preregister(runEntity("e1"), slotEntities("e1")).shouldBeTrue()
        dao.linkSession("e1-p0", "s1") shouldBe 1

        shouldThrow<SQLiteConstraintException> { dao.linkSession("e1-p1", "s1") }

        dao.slotsOf("e1")[1].sessionId.shouldBeNull()
    }

    @Test
    fun laPlazaSiguienteVaEnElOrdenDelContrapesoYNoEnLaQueQuedeLibre() = runTest {
        dao.preregister(runEntity("e1"), slotEntities("e1")).shouldBeTrue()

        dao.nextSlot("e1")?.sessionIndex shouldBe 0
        dao.linkSession("e1-p0", "s1") shouldBe 1
        dao.nextSlot("e1")?.sessionIndex shouldBe 1
        withClue("cumplir una de más adelante no adelanta el turno: el orden es lo que hace que sea ABBA") {
            dao.linkSession("e1-p3", "s4") shouldBe 1
            dao.nextSlot("e1")?.sessionIndex shouldBe 1
        }
        dao.linkSession("e1-p1", "s2") shouldBe 1
        dao.linkSession("e1-p2", "s3") shouldBe 1
        dao.nextSlot("e1").shouldBeNull()
    }

    @Test
    fun losTrozosReservadosSonLosDeLasPlazasSinLeerDeUnExperimentoEnCurso() = runTest {
        dao.preregister(runEntity("cerrado"), slotEntities("cerrado", count = 2)).shouldBeTrue()
        dao.finish("cerrado", EN_MARZO) shouldBe 1
        dao.preregister(runEntity("abierto"), slotEntities("abierto", count = 3)).shouldBeTrue()
        dao.linkSession("abierto-p0", "s1") shouldBe 1

        withClue("la plaza leída se excluye sola —su trozo está leído— y un cerrado no reserva para siempre") {
            dao.reservedSegmentIds() shouldContainExactly listOf("abierto-trozo-1", "abierto-trozo-2")
        }
    }

    @Test
    fun cerrarUnExperimentoNoLoReabreNiLeMueveLaFecha() = runTest {
        dao.preregister(runEntity("e1"), slotEntities("e1")).shouldBeTrue()

        dao.finish("e1", EN_MARZO) shouldBe 1
        withClue("correrle el final sería decidir dónde para mirando los datos (docs/08 §2)") {
            dao.finish("e1", EN_MAYO) shouldBe 0
            dao.run("e1")?.endedAt shouldBe EN_MARZO
        }
        dao.runsInProgress() shouldBe 0
        dao.runInProgress().shouldBeNull()
    }

    @Test
    fun laConclusionSiSeReescribeYNoTocaNadaDeLoPreregistrado() = runTest {
        dao.preregister(runEntity("e1"), slotEntities("e1")).shouldBeTrue()
        dao.run("e1")?.conclusion.shouldBeNull()

        dao.setConclusion("e1", "No distingo las dos condiciones.") shouldBe 1
        withClue("es una interpretación y no una medida (docs/10 §132b): cambiar de opinión es legítimo") {
            dao.setConclusion("e1", "La dispersión se come la diferencia.") shouldBe 1
            dao.run("e1")?.conclusion shouldBe "La dispersión se come la diferencia."
        }
        dao.run("e1")?.hypothesis shouldBe runEntity("e1").hypothesis
        dao.run("e1")?.prediction shouldBe runEntity("e1").prediction
        dao.setConclusion("no-existe", "nada") shouldBe 0
    }

    @Test
    fun elVolcadoLoLlevaTodoYLaRestauracionNoPisaLoQueYaEstaba() = runTest {
        // Regla 3: una fila que vuelve de una copia no es más reciente que la que hay, es más vieja. Y
        // aquí pesa el doble: restaurar no puede ser la vía por la que se reescribe un preregistro.
        dao.preregister(runEntity("e1"), slotEntities("e1", count = 2)).shouldBeTrue()
        dao.linkSession("e1-p0", "s1") shouldBe 1

        dao.allRunsForExport().map { it.id } shouldContainExactly listOf("e1")
        dao.allSlotsForExport().map { it.id } shouldContainExactly listOf("e1-p0", "e1-p1")

        val runs = dao.restoreRuns(
            listOf(
                runEntity("e1").copy(hypothesis = "la del otro móvil", conclusion = "y su conclusión"),
                runEntity("e2", endedAt = EN_MARZO),
            ),
        )
        runs.count { it == IGNORADA } shouldBe 1
        dao.run("e1")?.hypothesis shouldBe runEntity("e1").hypothesis
        dao.run("e1")?.conclusion.shouldBeNull()

        val slots = dao.restoreSlots(
            slotEntities("e1", count = 2).map { it.copy(sessionId = "la-de-otro-movil") } +
                slotEntities("e2", count = 1),
        )
        slots.count { it == IGNORADA } shouldBe 2
        dao.slotsOf("e1").first().sessionId shouldBe "s1"
        dao.slotsOf("e2").map { it.id } shouldContainExactly listOf("e2-p0")
    }

    /**
     * El bloqueo del preregistro es **estructural**: lo que lo garantiza es que en el DAO no existe
     * ninguna consulta capaz de reescribir lo preregistrado (docs/10 §129a). Eso no se puede comprobar
     * por reflexión —las anotaciones de Room son `BINARY` y no llegan al tiempo de ejecución, así que un
     * test que las buscara saldría verde sobre una lista vacía—, así que este lee los ficheros de los DAO,
     * como `ReachableDestinationsTest` lee las llamadas a `navigate`. Sin él, añadir un `@Update` de la
     * fila entera abriría el bloqueo de golpe y no habría nada que avisara.
     *
     * Vigila los cuatro caminos que la primera versión de esta guarda dejaba abiertos: `@Update` y
     * `@Upsert` —que escribe la fila entera igual—; el `REPLACE` escrito de cualquier forma, no solo
     * `onConflict = OnConflictStrategy.REPLACE`; **todas** las columnas de un `SET`, porque
     * `SET endedAt = :cierre, hypothesis = :otra` es una sola sentencia y dos columnas; y **todos** los
     * DAO de la base que nombren estas tablas, no solo el suyo.
     *
     * **Probado por mutación (27-09-2026)**: el `@Upsert`, la segunda columna del `SET` y un
     * `UPDATE experiment_run` escondido en `TransferDao` ponen este test en rojo, y ese último es el que
     * la versión anterior no veía de ninguna manera. La cuarta forma, la posicional `@Insert(REPLACE)`,
     * **no llega a compilar**: KSP la toma por la entidad y aborta con un `ClassCastException`, así que el
     * patrón la cubre por si acaso y no porque hoy sea un camino abierto.
     */
    @Test
    fun ningunaConsultaDeNingunDaoReescribeLoPreregistrado() {
        val sources = daoSourcesTouchingExperiments()
        withClue("sin el DAO de los experimentos delante este test no comprueba nada") {
            sources.keys shouldContain DAO_FILE
        }
        sources.forEach { (file, code) ->
            withClue("$file: un @Update o un @Upsert reescriben la fila entera, la hipótesis con ella") {
                ROW_WRITING_ANNOTATION.findAll(code).map { it.value }.toList().shouldBeEmpty()
            }
            withClue("$file: un REPLACE, escrito como se escriba, la sustituiría en silencio") {
                REPLACE_STRATEGY.findAll(code).map { it.value }.toList().shouldBeEmpty()
            }
        }
        val written = sources.values.flatMap(::writtenColumns).toSet()
        withClue("lo único que se escribe con un UPDATE: cumplir una plaza, cerrar e interpretar") {
            written.sorted() shouldContainExactly listOf("conclusion", "endedAt", "sessionId")
        }
        withClue(
            "ninguna consulta escribe la hipótesis, la predicción, el diseño, los brazos, la semilla, " +
                "el género, el WPM, las palabras por fijación, el modelo de dispositivo, las sesiones " +
                "por brazo ni startedAt: eso es el bloqueo del preregistro",
        ) {
            written.filter { column -> FROZEN_COLUMNS.any { column.startsWith(it) } }.shouldBeEmpty()
        }
    }

    /**
     * El código —sin comentarios— de **todos** los DAO que nombran las tablas del experimento, por su
     * nombre de fichero. Son todos y no solo [DAO_FILE] porque una consulta que reescribiera lo
     * preregistrado vale igual escrita en otro DAO de la misma base, y el KDoc se quita porque ahí las
     * palabras `@Update` y `REPLACE` aparecen justo para explicar que no se usan.
     */
    private fun daoSourcesTouchingExperiments(): Map<String, String> {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").isFile) {
            dir = dir.parentFile ?: error("no se encontró settings.gradle.kts desde ${File("").absolutePath}")
        }
        val daos = File(dir, DAO_DIR).listFiles { file: File -> file.extension == "kt" }
        withClue("el directorio de los DAO tiene que estar donde dice $DAO_DIR") {
            daos.shouldNotBeNull()
        }
        return daos!!.associate { it.name to withoutComments(it.readText()) }
            .filterValues { code -> EXPERIMENT_TABLES.any { it in code } }
    }

    /** Las columnas que escribe cada `SET`, **todas** y no solo la primera: `SET a = :a, b = :b` son dos. */
    private fun writtenColumns(code: String): List<String> = SET_CLAUSE.findAll(code)
        .flatMap { clause -> ASSIGNED_COLUMN.findAll(clause.groupValues[1]).map { it.groupValues[1] } }
        .toList()

    private fun withoutComments(source: String): String = source
        .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), " ")
        .replace(Regex("""//[^\n]*"""), " ")

    /** Un experimento B preregistrado: la predicción negativa de docs/08 §3, que es la sugerida. */
    private fun runEntity(
        id: String,
        endedAt: Instant? = null,
    ) = ExperimentRunEntity(
        id = id,
        templateId = ExperimentId.B_RSVP_VS_CONVENTIONAL,
        name = "¿Me sirve el RSVP?",
        hypothesis = "Al mismo WPM objetivo, el RSVP no me dará más velocidad efectiva que una página normal.",
        design = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
        arms = listOf(RSVP, CONVENTIONAL),
        plannedSessionsPerArm = 2,
        textAssignmentSeed = 42L,
        genre = TextGenre.DIVULGACION,
        targetWpm = 400,
        chunkWordsPerFixation = null,
        deviceModel = "Pixel 8",
        appVersionCode = 8,
        startedAt = EN_ENERO,
        endedAt = endedAt,
        conclusion = null,
        prediction = PredictedOutcome(
            metric = ExperimentMetric.EFFECTIVE_WPM,
            direction = PredictionDirection.NO_DIFFERENCE,
            favoredArm = null,
            minimumDifference = 20.0,
        ),
    )

    /**
     * El reparto de [runId]: [count] plazas en el orden ABBA, cada una con su trozo. Cuatro por defecto,
     * las dos por brazo de [runEntity]; los tests que piden otro número no rompen nada, porque ninguna
     * consulta compara las plazas con `plannedSessionsPerArm`.
     */
    private fun slotEntities(
        runId: String,
        count: Int = 4,
    ) = (0 until count).map { index ->
        ExperimentSlotEntity(
            id = "$runId-p$index",
            runId = runId,
            sessionIndex = index,
            arm = if (index % 4 == 0 || index % 4 == 3) RSVP else CONVENTIONAL,
            textId = "t$index",
            segmentId = "$runId-trozo-$index",
            sessionId = null,
        )
    }

    private companion object {
        /** Lo que devuelve un `INSERT … ON CONFLICT IGNORE` por la fila que no escribió. */
        const val IGNORADA = -1L

        val RSVP: String = ReadingMode.RSVP.name
        val CONVENTIONAL: String = ReadingMode.CONVENTIONAL.name

        val EN_ENERO: Instant = Instant.parse("2026-01-15T10:00:00Z")
        val EN_MARZO: Instant = Instant.parse("2026-03-01T18:30:00Z")
        val EN_MAYO: Instant = Instant.parse("2026-05-20T09:00:00Z")

        const val DAO_DIR = "core/database/src/main/kotlin/app/lectio/core/database/dao"

        const val DAO_FILE = "ExperimentDao.kt"

        val EXPERIMENT_TABLES = listOf("experiment_run", "experiment_slot")

        /**
         * Las dos anotaciones de Room que escriben una fila entera. `@Upsert` va con `@Update` y no
         * aparte: hace `INSERT` o `UPDATE` de todas las columnas, así que abre el mismo boquete.
         */
        val ROW_WRITING_ANNOTATION = Regex("""@(Update|Upsert)\b""")

        /**
         * `REPLACE` escrito de cualquier forma —`onConflict = OnConflictStrategy.REPLACE`, la posicional
         * `@Insert(REPLACE)` o la constante ya importada—, porque las tres borran la fila y la vuelven a
         * escribir. Sobre el código sin comentarios: en el KDoc esa palabra sale para decir que no se usa.
         */
        val REPLACE_STRATEGY = Regex("""\bREPLACE\b""")

        /** Desde `SET` hasta `WHERE` o hasta que se cierra el literal, sin salirse de la consulta. */
        val SET_CLAUSE = Regex("""\bSET\b([^"]*?)(?:\bWHERE\b|")""", RegexOption.IGNORE_CASE)

        /** Cada `columna =` de una cláusula `SET`, que pueden ser varias separadas por comas. */
        val ASSIGNED_COLUMN = Regex("""(\w+)\s*=""")

        /** Lo que el preregistro congela; `pred_` cubre las cuatro columnas de la predicción. */
        val FROZEN_COLUMNS = listOf(
            "hypothesis", "pred_", "design", "arms", "textAssignmentSeed", "genre", "targetWpm",
            "chunkWordsPerFixation", "deviceModel", "plannedSessionsPerArm", "startedAt",
        )
    }
}
