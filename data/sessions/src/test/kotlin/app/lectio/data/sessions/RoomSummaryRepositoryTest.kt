package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.entity.TextSummaryEntity
import app.lectio.core.model.SummaryLevel
import app.lectio.core.model.SummaryLevel.BOOK
import app.lectio.core.model.SummaryLevel.CHAPTER
import app.lectio.core.model.SummaryLevel.CHUNK
import app.lectio.core.model.SummaryStatus
import app.lectio.core.model.TextSummaryRecord
import app.lectio.domain.SummaryPlanner
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.lang.reflect.Modifier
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
 * La cola del modelo del PC sobre Room (`text_summary`, v11, docs/10 §145–§148), vista desde el puerto
 * que usa `:domain`.
 *
 * `SummaryDaoTest` ya prueba las consultas; aquí se vigila **lo que esta capa puede romper sin que el DAO
 * se entere**, que son cuatro traducciones y ninguna es de adorno:
 * - Que [RoomSummaryRepository.enqueue] cuente **solo las unidades nuevas**, a partir del -1 del
 *   `IGNORE`. Contar las filas pasadas diría a la pasada de la cola que ha encolado un capítulo que ya
 *   estaba, y releer un trozo parecería volver a mandarlo al PC (§145).
 * - Que las cuatro escrituras digan `false` cuando la fila ya estaba cerrada: es la única señal que tiene
 *   la pasada de que su resultado **no** se guardó.
 * - Que el `failed` de un intento de contenido acabe en FAILED o en PENDING y en nada más.
 * - Que los traductores lleven **cada columna a su campo**. Son la única copia: los usan también el
 *   volcado y la restauración de docs/03 §5, así que un campo cruzado aquí se escribiría cruzado en la
 *   copia de seguridad, y al restaurarla ya no se podría deshacer.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomSummaryRepositoryTest {
    private lateinit var db: LectioDatabase
    private lateinit var repo: RoomSummaryRepository

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        repo = RoomSummaryRepository(db.summaryDao())
    }

    @After
    fun close() = db.close()

    // --- encolar ---

    @Test
    fun encolarCuentaSoloLasUnidadesNuevas() = runTest {
        repo.enqueue(listOf(unidad(CHUNK, 0), unidad(CHUNK, 1))) shouldBe 2

        val otraVez = repo.enqueue(
            listOf(
                unidad(CHUNK, 0),
                // La misma unidad con un id construido de otra forma: la frena el índice único del trío,
                // y tampoco cuenta.
                unidad(CHUNK, 1).copy(id = "otro-formato-de-id"),
                unidad(CHUNK, 2),
            ),
        )

        withClue("de tres, dos ya tenían fila: la cuenta es por unidad, no por lote") {
            otraVez shouldBe 1
        }
        repo.ofText(LIBRO).map { it.id } shouldContainExactly listOf(idOf(CHUNK, 0), idOf(CHUNK, 1), idOf(CHUNK, 2))
        withClue("y un lote vacío no encola nada") {
            repo.enqueue(emptyList()) shouldBe 0
        }
    }

    @Test
    fun releerUnTrozoYaResumidoNoLoVuelveAPonerEnLaCola() = runTest {
        // docs/10 §145: cada trozo se envía al PC una sola vez. Releerlo lo vuelve a encolar, y es el
        // IGNORE lo que hace que eso no signifique nada; la cuenta a 0 es lo que se lo dice a quien llama.
        repo.enqueue(listOf(unidad(CHUNK, 0)))
        cerrar(idOf(CHUNK, 0)) shouldBe true

        repo.enqueue(listOf(unidad(CHUNK, 0).copy(enqueuedAt = MAS_TARDE))) shouldBe 0

        val fila = repo.ofText(LIBRO).single()
        fila.status shouldBe SummaryStatus.DONE
        fila.summary shouldBe RESUMEN
        fila.enqueuedAt shouldBe ENCOLADA
        withClue("y no queda nada pendiente que la pasada pueda volver a mandar") {
            repo.pending().shouldBeEmpty()
        }
    }

    // --- cerrar una unidad ---

    @Test
    fun cerrarUnaUnidadEscribeCadaDatoEnSuSitioYUnaSegundaVezNoLaCambia() = runTest {
        repo.enqueue(listOf(unidad(CHUNK, 0)))
        repo.markAttempt(idOf(CHUNK, 0), attempts = 1, failed = false, error = "MALFORMED", at = INTENTO)

        cerrar(idOf(CHUNK, 0)) shouldBe true

        val cerrada = repo.ofText(LIBRO).single()
        cerrada.status shouldBe SummaryStatus.DONE
        cerrada.summary shouldBe RESUMEN
        cerrada.model shouldBe MODELO
        cerrada.promptVersion shouldBe PROMPTS
        cerrada.questionSetId shouldBe CONJUNTO
        cerrada.completedAt shouldBe CERRADA
        cerrada.lastAttemptAt shouldBe CERRADA
        withClue("el intento que salió bien no se cuenta, y el motivo del anterior se borra") {
            cerrada.attempts shouldBe 1
            cerrada.lastError.shouldBeNull()
        }

        val segunda = repo.markDone(
            id = idOf(CHUNK, 0),
            summary = "Otro resumen del mismo trozo, de otra pasada.",
            model = "otro:modelo",
            promptVersion = "ollama-p2",
            questionSetId = "otro-conjunto",
            note = null,
            at = MAS_TARDE,
        )

        withClue("false es lo que le dice a la pasada que su resumen no se guardó") {
            segunda shouldBe false
        }
        repo.ofText(LIBRO).single() shouldBe cerrada
    }

    @Test
    fun unaUnidadQueSeCierraSinPreguntasGuardaPorQueSeDescartaronTodas() = runTest {
        // «El modelo contestó y no quedó ninguna pregunta» es un resultado y no un error: la fila se
        // cierra, sin conjunto, con el motivo, y no vuelve a la cola.
        repo.enqueue(listOf(unidad(CHAPTER, 0)))

        repo.markDone(
            id = idOf(CHAPTER, 0),
            summary = RESUMEN,
            model = MODELO,
            promptVersion = PROMPTS,
            questionSetId = null,
            note = SIN_PREGUNTAS,
            at = CERRADA,
        ) shouldBe true

        val cerrada = repo.ofText(LIBRO).single()
        cerrada.status shouldBe SummaryStatus.DONE
        cerrada.questionSetId.shouldBeNull()
        cerrada.lastError shouldBe SIN_PREGUNTAS
        repo.pending().shouldBeEmpty()
    }

    // --- los intentos que no salen ---

    @Test
    fun unIntentoDeContenidoDejaLaFilaPendienteOFallidaSegunFailed() = runTest {
        repo.enqueue(listOf(unidad(CHUNK, 0)))

        repo.markAttempt(idOf(CHUNK, 0), attempts = 1, failed = false, error = "MALFORMED", at = INTENTO) shouldBe true
        withClue("con intentos por delante, el intento cuenta y la fila sigue en la cola") {
            val fila = repo.ofText(LIBRO).single()
            fila.status shouldBe SummaryStatus.PENDING
            fila.attempts shouldBe 1
            fila.lastError shouldBe "MALFORMED"
            fila.lastAttemptAt shouldBe INTENTO
            repo.pending().map { it.id } shouldContainExactly listOf(idOf(CHUNK, 0))
        }

        repo.markAttempt(idOf(CHUNK, 0), attempts = 3, failed = true, error = "MALFORMED", at = CERRADA) shouldBe true
        withClue("el último la deja FAILED, sin resumen y sin cierre: no se completó") {
            val fila = repo.ofText(LIBRO).single()
            fila.status shouldBe SummaryStatus.FAILED
            fila.attempts shouldBe 3
            fila.lastAttemptAt shouldBe CERRADA
            fila.summary.shouldBeNull()
            fila.completedAt.shouldBeNull()
            repo.pending().shouldBeEmpty()
        }
    }

    @Test
    fun esperarAlPcNoGastaIntentos() = runTest {
        // Con el PC apagado los trozos esperan y no caducan: se apunta el motivo y el instante, que es lo
        // que deja decir «no se pudo conectar con tu PC», y los intentos no se mueven.
        repo.enqueue(listOf(unidad(CHUNK, 0)))
        repo.markAttempt(idOf(CHUNK, 0), attempts = 1, failed = false, error = "MALFORMED", at = INTENTO)

        repo.markWaiting(idOf(CHUNK, 0), error = SIN_PC, at = MAS_TARDE) shouldBe true

        val fila = repo.ofText(LIBRO).single()
        fila.status shouldBe SummaryStatus.PENDING
        fila.attempts shouldBe 1
        fila.lastError shouldBe SIN_PC
        fila.lastAttemptAt shouldBe MAS_TARDE
        fila.completedAt.shouldBeNull()
    }

    @Test
    fun sinElCuerpoDelTextoLaFilaEsperaSinInstanteDeIntento() = runTest {
        // R1: el cuerpo del texto que falta tras una restauración no es un intento —no salió nada hacia el
        // PC—, y un instante de intento haría pasar esta fila por el último intento del libro, que es de donde
        // la ficha saca qué decir del último envío.
        repo.enqueue(listOf(unidad(CHUNK, 0)))
        repo.markWaiting(idOf(CHUNK, 0), error = SIN_PC, at = INTENTO)

        repo.markBlocked(idOf(CHUNK, 0), error = SIN_CUERPO) shouldBe true

        val fila = repo.ofText(LIBRO).single()
        fila.status shouldBe SummaryStatus.PENDING
        fila.attempts shouldBe 0
        fila.lastError shouldBe SIN_CUERPO
        withClue("el instante sigue siendo el del último intento de verdad") { fila.lastAttemptAt shouldBe INTENTO }
        fila.completedAt.shouldBeNull()
    }

    @Test
    fun ningunaEscrituraTocaUnaUnidadCerradaYTodasLoDicen() = runTest {
        repo.enqueue(listOf(unidad(CHUNK, 0), unidad(CHUNK, 1)))
        cerrar(idOf(CHUNK, 0))
        repo.markAttempt(idOf(CHUNK, 1), attempts = 1, failed = true, error = "TOO_LONG: 3400/2944", at = INTENTO)
        val antes = repo.ofText(LIBRO)
        antes.map { it.status } shouldContainExactly listOf(SummaryStatus.DONE, SummaryStatus.FAILED)

        listOf(idOf(CHUNK, 0), idOf(CHUNK, 1)).forEach { id ->
            withClue("$id: ni un cierre, ni un intento de contenido, ni uno de transporte") {
                cerrar(id, at = MAS_TARDE) shouldBe false
                repo.markAttempt(id, attempts = 2, failed = false, error = "MALFORMED", at = MAS_TARDE) shouldBe false
                repo.markWaiting(id, error = SIN_PC, at = MAS_TARDE) shouldBe false
                repo.markBlocked(id, error = SIN_CUERPO) shouldBe false
            }
        }
        withClue("y volver a encolarlas tampoco: una FAILED es final en la fase 9, no vuelve a la cola") {
            repo.enqueue(listOf(unidad(CHUNK, 0), unidad(CHUNK, 1))) shouldBe 0
            repo.pending().shouldBeEmpty()
        }

        repo.ofText(LIBRO) shouldBe antes
    }

    @Test
    fun unaEscrituraSobreUnaUnidadQueNoExisteNoPrende() = runTest {
        // Una fila que ya no está —una restauración a medias, un id mal construido— no es una fila
        // cerrada, pero para quien escribe es lo mismo: su resultado no se guardó, y tiene que saberlo.
        cerrar(idOf(CHUNK, 7)) shouldBe false
        repo.markAttempt(idOf(CHUNK, 7), attempts = 1, failed = true, error = "MALFORMED", at = INTENTO) shouldBe false
        repo.markWaiting(idOf(CHUNK, 7), error = SIN_PC, at = INTENTO) shouldBe false
        repo.markBlocked(idOf(CHUNK, 7), error = SIN_CUERPO) shouldBe false

        repo.ofText(LIBRO).shouldBeEmpty()
    }

    // --- leer la cola ---

    @Test
    fun pendingDaLasPendientesDeTodosLosTextosYNadaMas() = runTest {
        repo.enqueue(listOf(unidad(CHUNK, 0), unidad(CHUNK, 1), unidad(CHUNK, 2), unidad(CHUNK, 0, textId = OTRO)))
        cerrar(idOf(CHUNK, 0))
        repo.markAttempt(idOf(CHUNK, 2), attempts = 3, failed = true, error = "MALFORMED", at = INTENTO)

        repo.pending().map { it.id } shouldContainExactlyInAnyOrder
            listOf(idOf(CHUNK, 1), idOf(CHUNK, 0, textId = OTRO))
        withClue("y salen enteras: la pasada construye la petición desde ellas") {
            repo.pending().first { it.textId == OTRO } shouldBe unidad(CHUNK, 0, textId = OTRO)
        }
    }

    @Test
    fun losTextosConFilasSalenUnaVezCadaUno() = runTest {
        repo.textIds().shouldBeEmpty()

        repo.enqueue(listOf(unidad(CHUNK, 0, textId = OTRO), unidad(CHUNK, 0), unidad(CHUNK, 1), unidad(BOOK, 0)))

        repo.textIds() shouldContainExactlyInAnyOrder listOf(LIBRO, OTRO)
    }

    @Test
    fun lasUnidadesDeUnTextoSalenPorNivelYDentroDeCadaNivelPorOrden() = runTest {
        // Desordenadas a propósito: por orderIndex solo, el capítulo 0 y el libro irían entre los trozos,
        // y por el nombre del nivel el libro iría primero (BOOK < CHAPTER < CHUNK).
        repo.enqueue(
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

        repo.ofText(LIBRO).map { it.id } shouldContainExactly listOf(
            idOf(CHUNK, 0),
            idOf(CHUNK, 1),
            idOf(CHUNK, 2),
            idOf(CHAPTER, 0),
            idOf(CHAPTER, 1),
            idOf(BOOK, 0),
        )
    }

    @Test
    fun observeOfTextVuelveAEmitirAlEncolarYAlCerrar() = runTest {
        // Es lo que mira `ObserveBookGeneration` para la ficha y el cuestionario del libro: si no volviera
        // a emitir, la pantalla se quedaría diciendo que un trozo espera cuando ya está resumido.
        val vistas = Channel<List<TextSummaryRecord>>(Channel.UNLIMITED)
        backgroundScope.launch(Dispatchers.Default) {
            repo.observeOfText(LIBRO).collect { vistas.send(it) }
        }
        withClue("la primera emisión es la de antes de encolar") {
            vistas.receive().shouldBeEmpty()
        }

        repo.enqueue(listOf(unidad(CHUNK, 0)))
        withClue("encolar la hace volver a emitir, con la fila traducida entera") {
            vistas.receiveAsFlow().first { it.isNotEmpty() } shouldContainExactly listOf(unidad(CHUNK, 0))
        }

        cerrar(idOf(CHUNK, 0))
        withClue("y cerrarla también, con el resumen ya dentro") {
            val tras = vistas.receiveAsFlow().first { filas -> filas.any { it.status == SummaryStatus.DONE } }
            tras.single().summary shouldBe RESUMEN
        }
    }

    // --- los traductores ---

    /**
     * Un traductor que cruzara dos campos del mismo tipo —`summary` con `model`, `lastAttemptAt` con
     * `completedAt`— pasaría un viaje de ida y vuelta si los cruzara igual en los dos sentidos, así que
     * aquí se compara **campo a campo por su nombre**, entre el registro y la entidad, con un valor
     * distinto en cada campo. Y como se compara el mapa entero, una columna nueva en un lado sin su
     * campo en el otro también lo pone en rojo.
     */
    @Test
    fun losTraductoresLlevanCadaColumnaASuCampoConElMismoNombre() {
        val registro = registroLleno()

        withClue("los dieciséis campos y cada uno con su valor: si dos coincidieran, cruzarlos no se notaría") {
            camposDe(registro).size shouldBe COLUMNAS
            camposDe(registro).values.toSet().size shouldBe COLUMNAS
        }
        withClue("registro -> entidad") {
            camposDe(registro.toEntity()) shouldBe camposDe(registro)
        }
        withClue("entidad -> registro, desde una entidad escrita a mano y no desde el otro traductor") {
            val entidad = entidadLlena()
            camposDe(entidad.toRecord()) shouldBe camposDe(entidad)
        }
    }

    @Test
    fun unaUnidadVaYVuelveDeLaBaseConSusNulosYSinEllos() = runTest {
        // La recién encolada tiene nulos en siete campos, y cada uno es un hecho: no hubo resumen, ni
        // modelo, ni intento. Un valor por defecto por el camino diría que sí los hubo.
        val fresca = unidad(CHUNK, 0)
        repo.enqueue(listOf(fresca))
        repo.ofText(LIBRO).single() shouldBe fresca

        // La cerrada, por el camino de la restauración (`restoreSummaries` con este mismo traductor), que
        // es por donde vuelve una copia de seguridad.
        val llena = registroLleno()
        db.summaryDao().restoreSummaries(listOf(llena.toEntity()))
        repo.ofText(llena.textId).single() shouldBe llena
    }

    /** Cierra una unidad con el resumen de siempre, como lo haría la pasada de la cola. */
    private suspend fun cerrar(
        id: String,
        at: Instant = CERRADA,
    ): Boolean = repo.markDone(
        id = id,
        summary = RESUMEN,
        model = MODELO,
        promptVersion = PROMPTS,
        questionSetId = CONJUNTO,
        note = null,
        at = at,
    )

    /**
     * Una unidad recién encolada, como la escribe `SummaryPlanner.missingRows`: PENDING, sin intentos y
     * sin nada de lo que deja el modelo. El libro no tiene segmento.
     */
    private fun unidad(
        level: SummaryLevel,
        orderIndex: Int,
        textId: String = LIBRO,
    ) = TextSummaryRecord(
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

    /**
     * Una fila cerrada con **un valor distinto en cada campo**, también entre los del mismo tipo: los
     * tres instantes son distintos aunque en una fila real `lastAttemptAt` y `completedAt` coincidan, y
     * `orderIndex` no es igual a `attempts`. Si dos coincidieran, cruzarlos no se notaría.
     */
    private fun registroLleno() = TextSummaryRecord(
        id = idOf(CHAPTER, 2, OTRO),
        textId = OTRO,
        level = CHAPTER,
        segmentId = "$OTRO-chapter-2",
        orderIndex = 2,
        segmentHash = "sha256-capitulo-2",
        status = SummaryStatus.DONE,
        attempts = 1,
        lastError = SIN_PREGUNTAS,
        summary = RESUMEN,
        model = MODELO,
        promptVersion = PROMPTS,
        enqueuedAt = ENCOLADA,
        lastAttemptAt = INTENTO,
        completedAt = CERRADA,
        questionSetId = CONJUNTO,
    )

    /** [registroLleno] escrita como entidad a mano, campo a campo, para probar el traductor de vuelta. */
    private fun entidadLlena() = TextSummaryEntity(
        id = idOf(CHAPTER, 2, OTRO),
        textId = OTRO,
        level = CHAPTER,
        segmentId = "$OTRO-chapter-2",
        orderIndex = 2,
        segmentHash = "sha256-capitulo-2",
        status = SummaryStatus.DONE,
        attempts = 1,
        lastError = SIN_PREGUNTAS,
        summary = RESUMEN,
        model = MODELO,
        promptVersion = PROMPTS,
        enqueuedAt = ENCOLADA,
        lastAttemptAt = INTENTO,
        completedAt = CERRADA,
        questionSetId = CONJUNTO,
    )

    /**
     * Los campos de una data class por su nombre. Se quedan fuera los estáticos —el `Companion` y los
     * serializadores que añade `@Serializable`— y los sintéticos, que puede añadir la instrumentación de
     * la cobertura.
     */
    private fun camposDe(objeto: Any): Map<String, Any?> = objeto.javaClass.declaredFields
        .filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
        .associate { campo ->
            campo.isAccessible = true
            campo.name to campo.get(objeto)
        }

    /** `SummaryPlanner.idOf`: el mismo formato que escribe la cola de verdad. */
    private fun idOf(
        level: SummaryLevel,
        orderIndex: Int,
        textId: String = LIBRO,
    ): String = SummaryPlanner.idOf(textId, level, orderIndex)

    private companion object {
        const val LIBRO = "libro-1"
        const val OTRO = "libro-2"

        const val RESUMEN = "El capítulo cuenta cómo llegó la imprenta a la península y qué cambió."
        const val MODELO = "qwen3.5:9b"
        const val PROMPTS = "ollama-p1"
        const val CONJUNTO = "qs-libro-1-chunk-0"
        const val SIN_PREGUNTAS = "NO_QUESTIONS: KEY_MISMATCH=2, QUOTE_NOT_FOUND=1"
        const val SIN_PC = "UNREACHABLE: connect timed out"
        const val SIN_CUERPO = "CONTENT_MISSING"

        /** Las dieciséis columnas de `text_summary`. */
        const val COLUMNAS = 16

        val ENCOLADA: Instant = Instant.parse("2026-09-30T08:00:00Z")
        val INTENTO: Instant = Instant.parse("2026-09-30T08:05:00Z")
        val CERRADA: Instant = Instant.parse("2026-09-30T08:10:00Z")
        val MAS_TARDE: Instant = Instant.parse("2026-09-30T12:00:00Z")
    }
}
