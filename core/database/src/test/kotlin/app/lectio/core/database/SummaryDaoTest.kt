package app.lectio.core.database

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.entity.TextSummaryEntity
import app.lectio.core.model.SummaryLevel
import app.lectio.core.model.SummaryLevel.BOOK
import app.lectio.core.model.SummaryLevel.CHAPTER
import app.lectio.core.model.SummaryLevel.CHUNK
import app.lectio.core.model.SummaryStatus
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import java.io.File
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La cola de resúmenes del libro (v11, docs/10 §145–§148): una fila por unidad, que se encola una vez,
 * se cierra una vez y, cerrada, no la toca nada.
 *
 * Lo que de verdad prueba cada caso: que **releer un trozo no lo reenvíe al PC** —la promesa de §145 de
 * enviar cada trozo una sola vez—, que un fallo de transporte no gaste intentos —con el PC apagado los
 * trozos esperan y no caducan—, que las filas de un texto salgan en el orden en que dependen unas de
 * otras, y que el SQL que la migración escribe a mano cree la misma tabla que Room crea desde la entidad.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SummaryDaoTest {
    private lateinit var db: LectioDatabase
    private val dao get() = db.summaryDao()

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    @Test
    fun sinNadaEncoladoNoHayColaNiResumenes() = runTest {
        dao.ofText(LIBRO).shouldBeEmpty()
        dao.observeOfText(LIBRO).first().shouldBeEmpty()
        dao.withStatus().shouldBeEmpty()
        dao.textIds().shouldBeEmpty()
        dao.allForExport().shouldBeEmpty()
    }

    @Test
    fun encolarUnaUnidadQueYaTieneFilaNoEscribeNadaNiPorSuIdNiPorSuTrio() = runTest {
        dao.enqueue(listOf(unidad(CHUNK, 0))).single() shouldNotBe IGNORADA

        val otraVez = dao.enqueue(
            listOf(
                unidad(CHUNK, 0),
                // La misma unidad con un id construido de otra forma: la frena el índice único.
                unidad(CHUNK, 0).copy(id = "otro-formato-de-id"),
                unidad(CHUNK, 1),
            ),
        )

        otraVez.take(2) shouldContainExactly listOf(IGNORADA, IGNORADA)
        withClue("en la misma llamada, la unidad que sí es nueva entra: -1 es por fila, no por lote") {
            otraVez.last() shouldNotBe IGNORADA
        }
        dao.ofText(LIBRO).map { it.id } shouldContainExactly listOf(idOf(CHUNK, 0), idOf(CHUNK, 1))
    }

    @Test
    fun releerUnTrozoYaResumidoNoLoVuelveAPonerEnLaCola() = runTest {
        // docs/10 §145: cada trozo se envía al PC una sola vez. Releerlo lo vuelve a encolar como
        // PENDING, y es el IGNORE lo que hace que eso no signifique nada.
        dao.enqueue(listOf(unidad(CHUNK, 0)))
        cerrar(idOf(CHUNK, 0)) shouldBe 1

        dao.enqueue(listOf(unidad(CHUNK, 0).copy(enqueuedAt = MAS_TARDE))) shouldContainExactly listOf(IGNORADA)

        val fila = dao.ofText(LIBRO).single()
        fila.status shouldBe SummaryStatus.DONE
        fila.summary shouldBe RESUMEN
        fila.enqueuedAt shouldBe ENCOLADA
        withClue("y no hay nada pendiente que la pasada pueda volver a mandar") {
            dao.withStatus().shouldBeEmpty()
        }
    }

    @Test
    fun cerrarUnaUnidadPendienteEscribeSuResumenYUnaSegundaVezNoLoCambia() = runTest {
        dao.enqueue(listOf(unidad(CHUNK, 0)))
        fallar(idOf(CHUNK, 0), attempts = 1)

        cerrar(idOf(CHUNK, 0)) shouldBe 1

        val cerrada = dao.ofText(LIBRO).single()
        cerrada.status shouldBe SummaryStatus.DONE
        cerrada.summary shouldBe RESUMEN
        cerrada.model shouldBe MODELO
        cerrada.promptVersion shouldBe PROMPTS
        cerrada.questionSetId shouldBe CONJUNTO
        cerrada.completedAt shouldBe CERRADA
        cerrada.lastAttemptAt shouldBe CERRADA
        withClue("el intento que salió bien no se cuenta y el motivo del anterior se borra") {
            cerrada.attempts shouldBe 1
            cerrada.lastError.shouldBeNull()
        }

        val segunda = dao.markDone(
            id = idOf(CHUNK, 0),
            summary = "Otro resumen del mismo trozo, de otra pasada.",
            model = "otro:modelo",
            promptVersion = "ollama-p2",
            questionSetId = "otro-conjunto",
            note = null,
            at = MAS_TARDE,
        )

        segunda shouldBe 0
        dao.ofText(LIBRO).single() shouldBe cerrada
    }

    @Test
    fun unaUnidadQueSeCierraSinPreguntasGuardaPorQueSeDescartaronTodas() = runTest {
        // «El modelo contestó y no quedó ninguna pregunta» es un resultado, no un error: la fila se
        // cierra, sin conjunto y con el motivo, y no se vuelve a intentar.
        dao.enqueue(listOf(unidad(CHAPTER, 0)))

        dao.markDone(
            id = idOf(CHAPTER, 0),
            summary = RESUMEN,
            model = MODELO,
            promptVersion = PROMPTS,
            questionSetId = null,
            note = "NO_QUESTIONS: KEY_MISMATCH=2, QUOTE_NOT_FOUND=1",
            at = CERRADA,
        ) shouldBe 1

        val cerrada = dao.ofText(LIBRO).single()
        cerrada.status shouldBe SummaryStatus.DONE
        cerrada.questionSetId.shouldBeNull()
        cerrada.lastError shouldBe "NO_QUESTIONS: KEY_MISMATCH=2, QUOTE_NOT_FOUND=1"
    }

    @Test
    fun unaUnidadCerradaNoLaTocaNingunaEscritura() = runTest {
        dao.enqueue(listOf(unidad(CHUNK, 0), unidad(CHUNK, 1)))
        cerrar(idOf(CHUNK, 0))
        fallar(idOf(CHUNK, 1), attempts = 3, status = SummaryStatus.FAILED)
        val antes = dao.ofText(LIBRO)
        antes.map { it.status } shouldContainExactly listOf(SummaryStatus.DONE, SummaryStatus.FAILED)

        listOf(idOf(CHUNK, 0), idOf(CHUNK, 1)).forEach { id ->
            withClue("$id: ni un intento de contenido, ni uno de transporte, ni una espera sin intento") {
                fallar(id, attempts = 1, at = MAS_TARDE) shouldBe 0
                dao.markWaiting(id, error = "UNREACHABLE: connection refused", at = MAS_TARDE) shouldBe 0
                dao.markBlocked(id, error = "CONTENT_MISSING") shouldBe 0
            }
        }
        withClue("y una FAILED no pasa a DONE: el cierre también exige que siga pendiente") {
            cerrar(idOf(CHUNK, 1)) shouldBe 0
        }

        dao.ofText(LIBRO) shouldBe antes
    }

    @Test
    fun unFalloDeTransporteNoGastaIntentoYUnoDeContenidoSi() = runTest {
        dao.enqueue(listOf(unidad(CHUNK, 0)))

        fallar(idOf(CHUNK, 0), attempts = 1) shouldBe 1
        withClue("el intento de contenido cuenta y la fila sigue en la cola") {
            val fila = dao.ofText(LIBRO).single()
            fila.attempts shouldBe 1
            fila.status shouldBe SummaryStatus.PENDING
            fila.lastError shouldBe "MALFORMED"
            fila.lastAttemptAt shouldBe INTENTO
        }

        dao.markWaiting(idOf(CHUNK, 0), error = "UNREACHABLE: connect timed out", at = MAS_TARDE) shouldBe 1
        withClue("con el PC apagado se apunta el motivo y el instante, y los intentos no se mueven") {
            val fila = dao.ofText(LIBRO).single()
            fila.attempts shouldBe 1
            fila.status shouldBe SummaryStatus.PENDING
            fila.lastError shouldBe "UNREACHABLE: connect timed out"
            fila.lastAttemptAt shouldBe MAS_TARDE
            fila.completedAt.shouldBeNull()
        }

        fallar(idOf(CHUNK, 0), attempts = 3, status = SummaryStatus.FAILED, at = CERRADA) shouldBe 1
        withClue("el último intento de contenido la deja FAILED, sin cierre: no se completó") {
            val fila = dao.ofText(LIBRO).single()
            fila.attempts shouldBe 3
            fila.status shouldBe SummaryStatus.FAILED
            fila.completedAt.shouldBeNull()
            fila.summary.shouldBeNull()
        }
    }

    @Test
    fun sinElCuerpoDelTextoSeApuntaElMotivoSinTocarNiLosIntentosNiElInstanteDelUltimo() = runTest {
        // R1: el cuerpo que falta tras una restauración no es un intento; con un instante nuevo, esta fila
        // pasaría por el último intento del libro y taparía lo que de verdad le pasó al último envío.
        dao.enqueue(listOf(unidad(CHUNK, 0)))
        fallar(idOf(CHUNK, 0), attempts = 1) shouldBe 1

        dao.markBlocked(idOf(CHUNK, 0), error = "CONTENT_MISSING") shouldBe 1

        val fila = dao.ofText(LIBRO).single()
        fila.lastError shouldBe "CONTENT_MISSING"
        fila.lastAttemptAt shouldBe INTENTO
        fila.attempts shouldBe 1
        fila.status shouldBe SummaryStatus.PENDING
        withClue("una fila que no existe no prende") {
            dao.markBlocked(idOf(CHUNK, 9), error = "CONTENT_MISSING") shouldBe 0
        }
    }

    @Test
    fun lasFilasDeUnTextoSalenPorNivelYDentroDeCadaNivelPorOrden() = runTest {
        // Desordenadas a propósito: por orderIndex solo, el capítulo 0 y el libro irían entre los trozos,
        // y por el nombre del nivel el libro iría primero (BOOK < CHAPTER < CHUNK).
        dao.enqueue(
            listOf(
                unidad(BOOK, 0),
                unidad(CHAPTER, 1),
                unidad(CHUNK, 2),
                unidad(CHUNK, 0, textId = OTRO),
                unidad(CHUNK, 0),
                unidad(CHAPTER, 0),
                unidad(CHUNK, 1),
            ),
        )

        dao.ofText(LIBRO).map { it.id } shouldContainExactly ORDEN_DEL_LIBRO
        withClue("el libro no tiene segmento: es el texto entero") {
            dao.ofText(LIBRO).last().segmentId.shouldBeNull()
        }
        dao.ofText(OTRO).map { it.id } shouldContainExactly listOf(idOf(CHUNK, 0, textId = OTRO))
    }

    @Test
    fun observeOfTextVuelveAEmitirAlEncolar() = runTest {
        val vistas = Channel<List<String>>(Channel.UNLIMITED)
        backgroundScope.launch(Dispatchers.Default) {
            dao.observeOfText(LIBRO).collect { filas -> vistas.send(filas.map { it.id }) }
        }
        withClue("la primera emisión es la de antes de encolar") {
            vistas.receive().shouldBeEmpty()
        }

        dao.enqueue(listOf(unidad(CHAPTER, 0), unidad(CHUNK, 0)))

        withClue("y encolar la hace volver a emitir, con las filas nuevas y en su orden") {
            val tras = vistas.receiveAsFlow().first { it.isNotEmpty() }
            tras shouldContainExactly listOf(idOf(CHUNK, 0), idOf(CHAPTER, 0))
        }
    }

    @Test
    fun sinArgumentoWithStatusDaSoloLasPendientes() = runTest {
        dao.enqueue(listOf(unidad(CHUNK, 0), unidad(CHUNK, 1), unidad(CHUNK, 2), unidad(CHUNK, 0, textId = OTRO)))
        cerrar(idOf(CHUNK, 0))
        fallar(idOf(CHUNK, 2), attempts = 3, status = SummaryStatus.FAILED)

        dao.withStatus().map { it.id } shouldContainExactly listOf(idOf(CHUNK, 1), idOf(CHUNK, 0, textId = OTRO))
        dao.withStatus(SummaryStatus.DONE).map { it.id } shouldContainExactly listOf(idOf(CHUNK, 0))
        dao.withStatus(SummaryStatus.FAILED).map { it.id } shouldContainExactly listOf(idOf(CHUNK, 2))
    }

    @Test
    fun elVolcadoSaleEnUnOrdenEstableYLosTextosSinRepetir() = runTest {
        dao.enqueue(
            listOf(
                unidad(BOOK, 0, textId = OTRO),
                unidad(CHUNK, 1),
                unidad(CHUNK, 1, textId = OTRO),
                unidad(BOOK, 0),
                unidad(CHUNK, 0),
                unidad(CHUNK, 0, textId = OTRO),
            ),
        )

        dao.allForExport().map { it.id } shouldContainExactly listOf(
            idOf(CHUNK, 0),
            idOf(CHUNK, 1),
            idOf(BOOK, 0),
            idOf(CHUNK, 0, textId = OTRO),
            idOf(CHUNK, 1, textId = OTRO),
            idOf(BOOK, 0, textId = OTRO),
        )
        dao.textIds() shouldContainExactly listOf(LIBRO, OTRO)
    }

    @Test
    fun laRestauracionNoPisaUnaUnidadQueYaEstaba() = runTest {
        // Regla 3, y además §145: una fila DONE que vuelve de una copia como PENDING volvería a mandar el
        // trozo al PC.
        dao.enqueue(listOf(unidad(CHUNK, 0)))
        cerrar(idOf(CHUNK, 0))
        val deAqui = dao.ofText(LIBRO).single()

        val escritas = dao.restoreSummaries(
            listOf(
                unidad(CHUNK, 0),
                unidad(CHUNK, 1).copy(status = SummaryStatus.DONE, summary = "De la copia.", completedAt = CERRADA),
                unidad(CHAPTER, 0),
            ),
        )

        escritas.count { it == IGNORADA } shouldBe 1
        dao.ofText(LIBRO).first() shouldBe deAqui
        dao.ofText(LIBRO).map { it.id } shouldContainExactly listOf(idOf(CHUNK, 0), idOf(CHUNK, 1), idOf(CHAPTER, 0))
        withClue("y lo que entra de la copia entra tal cual, cerrado si venía cerrado") {
            dao.ofText(LIBRO)[1].summary shouldBe "De la copia."
        }
    }

    /**
     * `MIGRATION_10_11` crea la tabla con el SQL escrito a mano de `SummarySchema.kt`, y una base nueva
     * la crea Room desde la entidad: las dos tienen que ser la misma tabla, o una base migrada y una
     * recién instalada serían dos esquemas distintos. `MigrationTest` lo comprueba contra el `11.json`;
     * este lo dice aquí, con la tabla delante, en cuanto el SQL o la entidad se separan.
     */
    @Test
    fun elSqlDeLaMigracionCreaLaMismaTablaQueLaEntidad() {
        val deRoom = db.openHelper.writableDatabase
        val aMano = SQLiteDatabase.create(null)
        try {
            (CREATE_V11_SUMMARY + INDEX_V11_SUMMARY).forEach(aMano::execSQL)

            val esperado = esquemaDe { deRoom.query(it) }
            withClue("sin la tabla de Room delante este test no compara nada") {
                esperado.columnas.size shouldBe COLUMNAS
                esperado.indices[INDICE_UNICO] shouldBe listOf("1", "c", "textId", "level", "orderIndex")
            }
            esquemaDe { aMano.rawQuery(it, null) } shouldBe esperado
        } finally {
            aMano.close()
        }
    }

    /**
     * Que una fila cerrada no se toque lo garantizan las consultas y no una bandera, así que la guarda
     * lee el código de los DAO, como `ExperimentDaoTest` hace con el preregistro: las anotaciones de Room
     * no llegan al tiempo de ejecución y no se pueden buscar por reflexión.
     *
     * Vigila tres caminos: un `@Update` o un `@Upsert` en `SummaryDao`, que escribirían la fila entera
     * esté como esté; un `REPLACE` en `SummaryDao` o un `REPLACE INTO text_summary` en cualquier DAO, que
     * la borraría y la volvería a escribir; y un `UPDATE text_summary` en cualquier DAO sin
     * `status = :pending` en su `WHERE`. No vigila un `DELETE` seguido de volver a encolar: eso ya no es
     * reescribir una fila, es decidir que el trozo se vuelva a enviar, y tendría que decirlo quien lo haga.
     */
    @Test
    fun ningunaConsultaPuedeReescribirUnaUnidadCerrada() {
        val sources = daoSources()
        val propia = sources[DAO_FILE].shouldNotBeNull()

        withClue("$DAO_FILE: un @Update o un @Upsert reescriben la fila entera, esté cerrada o no") {
            ROW_WRITING_ANNOTATION.findAll(propia).map { it.value }.toList().shouldBeEmpty()
        }
        withClue("$DAO_FILE: un REPLACE, escrito como se escriba, sustituiría una fila DONE por otra") {
            REPLACE_WORD.findAll(propia).map { it.value }.toList().shouldBeEmpty()
        }
        sources.forEach { (file, code) ->
            withClue("$file: un REPLACE INTO text_summary sustituiría una fila DONE por otra") {
                REPLACE_INTO_SUMMARIES.findAll(code).map { it.value }.toList().shouldBeEmpty()
            }
        }
        val updates = sources.flatMap { (file, code) ->
            UPDATE_SUMMARIES.findAll(code).map { file to it.groupValues[1] }.toList()
        }
        withClue("sin las escrituras de $DAO_FILE delante este test no comprueba nada") {
            updates.shouldNotBeEmpty()
        }
        updates.forEach { (file, statement) ->
            withClue("$file: todo UPDATE de text_summary actúa solo sobre filas PENDING\n$statement") {
                PENDING_ONLY.containsMatchIn(statement) shouldBe true
            }
        }
    }

    /**
     * Un intento de contenido fallido, como lo apunta la pasada de la cola: [attempts] es el total ya
     * gastado, y [status] FAILED si era el último.
     */
    private suspend fun fallar(
        id: String,
        attempts: Int,
        status: SummaryStatus = SummaryStatus.PENDING,
        at: Instant = INTENTO,
    ): Int = dao.markAttempt(id, attempts = attempts, status = status, error = "MALFORMED", at = at)

    /** Cierra una unidad con el resumen de siempre, como lo haría la pasada de la cola. */
    private suspend fun cerrar(id: String): Int = dao.markDone(
        id = id,
        summary = RESUMEN,
        model = MODELO,
        promptVersion = PROMPTS,
        questionSetId = CONJUNTO,
        note = null,
        at = CERRADA,
    )

    /**
     * Una unidad recién encolada: PENDING, sin intentos y sin nada de lo que deja el modelo. El id y el
     * segmento siguen la forma de `SummaryPlanner.idOf` y de los trozos de la biblioteca; el libro no
     * tiene segmento.
     */
    private fun unidad(
        level: SummaryLevel,
        orderIndex: Int,
        textId: String = LIBRO,
    ) = TextSummaryEntity(
        id = idOf(level, orderIndex, textId),
        textId = textId,
        level = level,
        segmentId = if (level == BOOK) null else "$textId-${level.name.lowercase()}-$orderIndex",
        orderIndex = orderIndex,
        segmentHash = "sha256-$textId-${level.name}-$orderIndex",
        status = SummaryStatus.PENDING,
        attempts = 0,
        lastError = null,
        summary = null,
        model = null,
        promptVersion = null,
        enqueuedAt = ENCOLADA,
        lastAttemptAt = null,
        completedAt = null,
        questionSetId = null,
    )

    /** `SummaryPlanner.idOf`, que vive en `:domain`: `"$textId/$level/$orderIndex"`, el nivel por su nombre. */
    private fun idOf(
        level: SummaryLevel,
        orderIndex: Int,
        textId: String = LIBRO,
    ): String = "$textId/${level.name}/$orderIndex"

    /** Lo que `PRAGMA` dice de `text_summary`: las columnas, cada índice con sus columnas y las claves ajenas. */
    private fun esquemaDe(consulta: (String) -> Cursor): Esquema = Esquema(
        columnas = consulta("PRAGMA table_info(`text_summary`)").filas(),
        // `index_list` da (seq, name, unique, origin, partial); de cada índice, si es único, de dónde
        // sale —«c» si lo declara el CREATE INDEX, «pk» el de la clave primaria— y sus columnas en orden.
        indices = consulta("PRAGMA index_list(`text_summary`)").filas().associate { fila ->
            val nombre = fila[1].orEmpty()
            nombre to (listOf(fila[2], fila[3]) + consulta("PRAGMA index_info(`$nombre`)").filas().map { it[2] })
        },
        clavesAjenas = consulta("PRAGMA foreign_key_list(`text_summary`)").filas(),
    )

    private fun Cursor.filas(): List<List<String?>> = use { cursor ->
        buildList {
            while (cursor.moveToNext()) add((0 until cursor.columnCount).map(cursor::getString))
        }
    }

    /**
     * El código —sin comentarios— de todos los DAO de la base, por su nombre de fichero. Son todos y no
     * solo [DAO_FILE] porque una escritura sobre `text_summary` vale igual escrita en otro DAO, y el KDoc
     * se quita porque ahí `@Update` y `REPLACE` salen justo para decir que no se usan.
     */
    private fun daoSources(): Map<String, String> {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").isFile) {
            dir = dir.parentFile ?: error("no se encontró settings.gradle.kts desde ${File("").absolutePath}")
        }
        val daos = File(dir, DAO_DIR).listFiles { file: File -> file.extension == "kt" }
        withClue("el directorio de los DAO tiene que estar donde dice $DAO_DIR") {
            daos.shouldNotBeNull()
        }
        return daos!!.associate { it.name to withoutComments(it.readText()) }
    }

    private fun withoutComments(source: String): String = source
        .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), " ")
        .replace(Regex("""//[^\n]*"""), " ")

    /** Lo que se compara de las dos tablas: todo lo que `PRAGMA` dice de ellas. */
    private data class Esquema(
        val columnas: List<List<String?>>,
        val indices: Map<String, List<String?>>,
        val clavesAjenas: List<List<String?>>,
    )

    private companion object {
        /** Lo que devuelve un `INSERT … ON CONFLICT IGNORE` por la fila que no escribió. */
        const val IGNORADA = -1L

        const val LIBRO = "libro-1"
        const val OTRO = "libro-2"

        const val RESUMEN = "El capítulo cuenta cómo llegó la imprenta a la península y qué cambió."
        const val MODELO = "qwen3.5:9b"
        const val PROMPTS = "ollama-p1"
        const val CONJUNTO = "qs-libro-1-chunk-0"

        /** Las dieciséis columnas de `TextSummaryEntity`. */
        const val COLUMNAS = 16
        const val INDICE_UNICO = "index_text_summary_textId_level_orderIndex"

        val ENCOLADA: Instant = Instant.parse("2026-09-30T08:00:00Z")
        val INTENTO: Instant = Instant.parse("2026-09-30T08:05:00Z")
        val CERRADA: Instant = Instant.parse("2026-09-30T08:10:00Z")
        val MAS_TARDE: Instant = Instant.parse("2026-09-30T12:00:00Z")

        /** Trozos, capítulos y libro, y dentro de cada nivel por su orden. */
        val ORDEN_DEL_LIBRO = listOf(
            "$LIBRO/CHUNK/0",
            "$LIBRO/CHUNK/1",
            "$LIBRO/CHUNK/2",
            "$LIBRO/CHAPTER/0",
            "$LIBRO/CHAPTER/1",
            "$LIBRO/BOOK/0",
        )

        const val DAO_DIR = "core/database/src/main/kotlin/app/lectio/core/database/dao"
        const val DAO_FILE = "SummaryDao.kt"

        /** Las dos anotaciones de Room que escriben una fila entera. */
        val ROW_WRITING_ANNOTATION = Regex("""@(Update|Upsert)\b""")

        /** `REPLACE` escrito de cualquier forma: la estrategia, la constante importada o el SQL. */
        val REPLACE_WORD = Regex("""\bREPLACE\b""")

        /** Un `REPLACE INTO` —o `INSERT OR REPLACE INTO`— sobre la tabla, en cualquier DAO. */
        val REPLACE_INTO_SUMMARIES = Regex("""\bREPLACE\s+INTO\s+`?text_summary\b""", RegexOption.IGNORE_CASE)

        /**
         * Un `UPDATE text_summary` hasta la función que anota: la consulta entera, esté escrita en un
         * literal o en varios concatenados.
         */
        val UPDATE_SUMMARIES = Regex(
            """\bUPDATE\s+`?text_summary`?\s(.*?)\bfun\b""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )

        /** Un `WHERE` que exige que la fila siga pendiente. */
        val PENDING_ONLY = Regex(
            """\bWHERE\b.*\bstatus\s*=\s*:pending\b""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
    }
}
