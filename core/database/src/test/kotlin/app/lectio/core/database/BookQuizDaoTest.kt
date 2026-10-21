package app.lectio.core.database

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.dao.BOOK_QUESTION_MARK
import app.lectio.core.database.dao.BookQuizSummaryRow
import app.lectio.core.database.entity.BookQuizEntity
import app.lectio.core.database.entity.BookQuizItemEntity
import app.lectio.core.database.entity.QuestionEntity
import app.lectio.core.database.entity.QuestionSetEntity
import app.lectio.core.model.BookQuizScope
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SummaryLevel
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El cuestionario del libro (v11, fase 9): se crea entero con sus preguntas congeladas, se retoma el
 * abierto, se entrega una sola vez, se cuenta en recuento y se vuelca y restaura sin pisar nada.
 *
 * Lo que de verdad prueba cada caso: que el cuestionario **no sea una medida por construcción** —sus
 * respuestas se escriben en `book_quiz_item` y en ningún otro sitio—, que un doble toque **no corrija dos
 * veces**, que una en blanco **no sea un acierto** ni un «sin corregir», y que la lista de preguntas
 * elegibles sea la del libro de **este** texto y nada más (ni la heurística, ni el corpus, ni un
 * `REMOTE_LLM` sin la marca del libro, ni las trampas, ni otro texto).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BookQuizDaoTest {
    private lateinit var db: LectioDatabase
    private val dao get() = db.bookQuizDao()

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    @Test
    fun crearEscribeElCuestionarioYSusPreguntasEnElOrdenEnsenado() = runTest {
        val items = itemsOf("b1")
        dao.create(quizEntity("b1"), items.reversed())

        dao.quiz("b1") shouldBe quizEntity("b1")
        withClue("en el orden enseñado, y cada una tal como se congeló: opciones, permutación, nulos incluidos") {
            dao.itemsOf("b1") shouldContainExactly items
        }
        dao.allQuizzesForExport().map { it.id } shouldContainExactly listOf("b1")
    }

    @Test
    fun unaPreguntaRepetidaEnElMismoCuestionarioNoDejaNadaEscrito() = runTest {
        // El índice único (quizId, questionId): preguntar dos veces lo mismo en un cuestionario no es un
        // cuestionario de quince, es uno de catorce con una repetida. Y la transacción se lleva la fila del
        // cuestionario con ella: uno a medias no sería el que eligió su semilla.
        val repeated = itemsOf("b1").let { it + it.first().copy(orderIndex = it.size) }

        shouldThrow<SQLiteConstraintException> { dao.create(quizEntity("b1"), repeated) }

        dao.quiz("b1").shouldBeNull()
        dao.itemsOf("b1").shouldBeEmpty()
    }

    @Test
    fun unaPreguntaDeOtroCuestionarioSeRechazaAntesDeEscribir() = runTest {
        dao.create(quizEntity("b0"), itemsOf("b0"))

        shouldThrow<IllegalArgumentException> { dao.create(quizEntity("b1"), itemsOf("b1") + itemEntity("b0", 9)) }

        dao.quiz("b1").shouldBeNull()
        withClue("y el otro cuestionario no gana una pregunta que no se le enseñó") {
            dao.itemsOf("b0") shouldContainExactly itemsOf("b0")
        }
    }

    @Test
    fun elAbiertoEsElMasRecienteSinEntregarYNoHayNingunoSiTodosEstanEntregados() = runTest {
        dao.create(quizEntity("viejo", createdAt = EN_ENERO), itemsOf("viejo"))
        dao.create(quizEntity("nuevo", createdAt = EN_MARZO), itemsOf("nuevo"))
        dao.create(quizEntity("de-otro", textId = "t2", createdAt = EN_MAYO), itemsOf("de-otro"))

        dao.openOf("t1", BookQuizScope.BOOK, chapterSegmentId = null)?.id shouldBe "nuevo"

        dao.complete("nuevo", answeredAll("nuevo"), EN_MAYO).shouldBeTrue()
        withClue("uno abandonado porque se leyó más sigue sin entregar: es un hecho, no se borra") {
            dao.openOf("t1", BookQuizScope.BOOK, chapterSegmentId = null)?.id shouldBe "viejo"
        }

        dao.complete("viejo", answeredAll("viejo"), EN_MAYO).shouldBeTrue()
        dao.openOf("t1", BookQuizScope.BOOK, chapterSegmentId = null).shouldBeNull()
        dao.openOf("t2", BookQuizScope.BOOK, chapterSegmentId = null)?.id shouldBe "de-otro"
    }

    /**
     * El abierto se busca **por alcance** (v12, G595): el del libro no es el de un capítulo, ni el de un
     * capítulo el de otro, aunque sea más reciente. Sin esto se retomarían preguntas que no son de lo que se
     * pide. El alcance se guarda por su nombre y vuelve tal cual.
     */
    @Test
    fun elAbiertoSeBuscaPorAlcanceYElDeUnCapituloNoSaleComoElDelLibro() = runTest {
        dao.create(quizEntity("libro", createdAt = EN_ENERO), itemsOf("libro"))
        dao.create(quizEntity("cap-0", createdAt = EN_MARZO, chapter = "t1-chapter-0"), itemsOf("cap-0"))
        dao.create(quizEntity("cap-1", createdAt = EN_MAYO, chapter = "t1-chapter-1"), itemsOf("cap-1"))

        dao.quiz("cap-0") shouldBe quizEntity("cap-0", createdAt = EN_MARZO, chapter = "t1-chapter-0")
        withClue("el del libro, aunque los de capítulo sean más recientes") {
            dao.openOf("t1", BookQuizScope.BOOK, chapterSegmentId = null)?.id shouldBe "libro"
        }
        withClue("el de cada capítulo, el suyo") {
            dao.openOf("t1", BookQuizScope.CHAPTER, chapterSegmentId = "t1-chapter-0")?.id shouldBe "cap-0"
            dao.openOf("t1", BookQuizScope.CHAPTER, chapterSegmentId = "t1-chapter-1")?.id shouldBe "cap-1"
        }
        withClue("de un capítulo sin cuestionario, o sin decir cuál, ninguno") {
            dao.openOf("t1", BookQuizScope.CHAPTER, chapterSegmentId = "t1-chapter-9").shouldBeNull()
            dao.openOf("t1", BookQuizScope.CHAPTER, chapterSegmentId = null).shouldBeNull()
        }

        dao.complete("cap-0", answeredAll("cap-0"), EN_MAYO).shouldBeTrue()
        withClue("entregar el de un capítulo no toca ni el del libro ni el del otro capítulo") {
            dao.openOf("t1", BookQuizScope.CHAPTER, chapterSegmentId = "t1-chapter-0").shouldBeNull()
            dao.openOf("t1", BookQuizScope.CHAPTER, chapterSegmentId = "t1-chapter-1")?.id shouldBe "cap-1"
            dao.openOf("t1", BookQuizScope.BOOK, chapterSegmentId = null)?.id shouldBe "libro"
        }
    }

    /**
     * Un alcance incoherente no se escribe (v12): uno de capítulo sin capítulo no lo encontraría nunca
     * `openOf`, y uno del libro con capítulo no saldría como el del libro. Se rechaza antes de escribir,
     * preguntas incluidas.
     */
    @Test
    fun unCuestionarioConUnAlcanceIncoherenteNoSeEscribe() = runTest {
        val chapterWithoutChapter = quizEntity("a", scope = BookQuizScope.CHAPTER, chapter = null)
        val bookWithChapter = quizEntity("b", scope = BookQuizScope.BOOK, chapter = "t1-chapter-0")

        shouldThrow<IllegalArgumentException> { dao.create(chapterWithoutChapter, itemsOf("a")) }
        shouldThrow<IllegalArgumentException> { dao.create(bookWithChapter, itemsOf("b")) }

        dao.allQuizzesForExport().shouldBeEmpty()
        dao.allItemsForExport().shouldBeEmpty()
    }

    @Test
    fun entregarCorrigeUnaSolaVezYElSegundoToqueNoCambiaNinguna() = runTest {
        dao.create(quizEntity("b1"), itemsOf("b1"))
        val delivered = answeredAll("b1")

        dao.complete("b1", delivered, EN_MARZO).shouldBeTrue()

        dao.quiz("b1")?.completedAt shouldBe EN_MARZO
        dao.itemsOf("b1") shouldContainExactly delivered

        withClue("un doble toque, o volver a la pantalla, no corrige dos veces ni mueve la fecha") {
            val second = itemsOf("b1").map { it.answered(selected = it.correctIndex, at = EN_MAYO) }
            dao.complete("b1", second, EN_MAYO).shouldBeFalse()
            dao.quiz("b1")?.completedAt shouldBe EN_MARZO
            dao.itemsOf("b1") shouldContainExactly delivered
        }
        withClue("y una pregunta ya corregida tampoco se recorrige por la puerta de atrás") {
            val touched = dao.answer(
                quizId = "b1",
                orderIndex = 0,
                selectedIndex = 3,
                isCorrect = false,
                responseMillis = 1L,
                answeredAt = EN_MAYO,
            )
            touched shouldBe 0
            dao.itemsOf("b1").first() shouldBe delivered.first()
        }
        dao.complete("no-existe", emptyList(), EN_MARZO).shouldBeFalse()
    }

    @Test
    fun unaEntregaQueNoSePuedeEscribirEnteraDejaElCuestionarioAbierto() = runTest {
        // Lo que promete la pantalla al fallar: «el cuestionario sigue abierto, al volver verás las mismas
        // preguntas». Una posición que no existe se descubre ya dentro de la transacción, después de
        // marcarlo entregado, y la marca se deshace con ella.
        dao.create(quizEntity("b1"), itemsOf("b1"))
        val stray = itemsOf("b1").first().copy(orderIndex = 99).answered(selected = 0, at = EN_MARZO)

        shouldThrow<IllegalStateException> { dao.complete("b1", answeredAll("b1") + stray, EN_MARZO) }

        dao.quiz("b1")?.completedAt.shouldBeNull()
        dao.itemsOf("b1") shouldContainExactly itemsOf("b1")
    }

    @Test
    fun unaRespuestaSinCorregirOUnaEnBlancoDadaPorAcertadaNoSeEntrega() = runTest {
        dao.create(quizEntity("b1"), itemsOf("b1"))

        withClue("sin corregir: no hay veredicto que guardar") {
            shouldThrow<IllegalArgumentException> { dao.complete("b1", itemsOf("b1"), EN_MARZO) }
        }
        withClue("una en blanco no puede ser un acierto") {
            val blankButRight = itemsOf("b1").first().answered(selected = null, at = EN_MARZO).copy(isCorrect = true)
            shouldThrow<IllegalArgumentException> { dao.complete("b1", listOf(blankButRight), EN_MARZO) }
        }

        dao.quiz("b1")?.completedAt.shouldBeNull()
        dao.itemsOf("b1") shouldContainExactly itemsOf("b1")
    }

    @Test
    fun elRecuentoCuentaPreguntasYAciertosYEnBlancoNoEsAcierto() = runTest {
        dao.create(quizEntity("viejo", createdAt = EN_ENERO), itemsOf("viejo"))
        dao.create(quizEntity("nuevo", createdAt = EN_MARZO), itemsOf("nuevo"))
        dao.create(quizEntity("de-otro", textId = "t2"), itemsOf("de-otro"))
        dao.complete("viejo", answeredMixed("viejo"), EN_MARZO).shouldBeTrue()

        val rows = dao.observeSummariesOf("t1").first()

        withClue("los de este texto, el más reciente primero") {
            rows.map { it.quiz.id } shouldContainExactly listOf("nuevo", "viejo")
        }
        withClue("sin corregir no hay aciertos, y no es un cero de «falló todas»: lo dice completedAt") {
            rows[0].asked shouldBe 3
            rows[0].correct shouldBe 0
            rows[0].quiz.completedAt.shouldBeNull()
        }
        withClue("una acertada, una fallada y una en blanco: un acierto de tres") {
            rows[1].asked shouldBe 3
            rows[1].correct shouldBe 1
        }
    }

    @Test
    fun elRecuentoVuelveAEmitirAlEntregar() = runTest {
        dao.create(quizEntity("b1"), itemsOf("b1"))
        var beforeDelivery: BookQuizSummaryRow? = null

        // Una sola suscripción: la primera emisión entrega el cuestionario y se espera la siguiente. Si el
        // flujo no se pusiera al día, esto se quedaría esperando y el plazo lo pondría en rojo. Se espera en
        // tiempo real porque Room consulta en sus propios hilos.
        val afterDelivery = withContext(Dispatchers.Default) {
            withTimeout(FLOW_TIMEOUT_MILLIS) {
                dao.observeSummariesOf("t1")
                    .onEach { rows ->
                        if (beforeDelivery == null) {
                            beforeDelivery = rows.single()
                            dao.complete("b1", answeredMixed("b1"), EN_MARZO).shouldBeTrue()
                        }
                    }
                    .first { rows -> rows.single().quiz.completedAt != null }
                    .single()
            }
        }

        beforeDelivery.shouldNotBeNull().correct shouldBe 0
        afterDelivery.quiz.completedAt shouldBe EN_MARZO
        afterDelivery.asked shouldBe 3
        afterDelivery.correct shouldBe 1
    }

    @Test
    fun cuantasVecesSalioCadaPreguntaSoloEnLosCuestionariosDeEseTexto() = runTest {
        dao.create(quizEntity("b1"), listOf(itemEntity("b1", 0, "q-a"), itemEntity("b1", 1, "q-b")))
        dao.create(quizEntity("b2", createdAt = EN_MARZO), listOf(itemEntity("b2", 0, "q-a")))
        dao.create(quizEntity("de-otro", textId = "t2"), listOf(itemEntity("de-otro", 0, "q-a")))
        dao.create(quizEntity("cap", chapter = "t1-chapter-0"), listOf(itemEntity("cap", 0, "q-b")))

        val times = dao.timesAskedIn("t1").associate { it.questionId to it.times }

        withClue("entregados o no, y del libro o de un capítulo: salir en un cuestionario ya es haberla visto") {
            times shouldBe mapOf("q-a" to 2, "q-b" to 2)
        }
        dao.timesAskedIn("sin-cuestionarios").shouldBeEmpty()
    }

    @Test
    fun lasPreguntasDelLibroSonLasDelModeloDelPcConSuMarcaDeLosTrozosCapitulosYLibroDeEsteTexto() = runTest {
        insertTwoTexts()
        val questions = db.questionDao()
        // Las que entran: de un trozo, de un capítulo y del libro entero, con la marca de cada nivel.
        val included = listOf(
            bookSet("trozo", "t1-chunk-0", SummaryLevel.CHUNK, createdAt = 1_000),
            bookSet("capitulo", "t1-chapter-0", SummaryLevel.CHAPTER, createdAt = 2_000),
            bookSet("libro", null, SummaryLevel.BOOK, createdAt = 3_000, segmentHash = T1_HASH),
        )
        // Las que no: otro texto (por trozo y por libro), la heurística, el corpus y un REMOTE_LLM sin marca,
        // que no es del libro aunque lo haya escrito el mismo modelo.
        val excluded = listOf(
            bookSet("otro-trozo", "t2-chunk-0", SummaryLevel.CHUNK),
            bookSet("otro-libro", null, SummaryLevel.BOOK, segmentHash = T2_HASH),
            bookSet("heuristica", "t1-chunk-1", SummaryLevel.CHUNK).copy(generatorId = "LOCAL_HEURISTIC"),
            bookSet("curado", "t1-chunk-1", SummaryLevel.CHUNK).copy(generatorId = "CURATED", generatorVersion = "1.1"),
            bookSet("sin-marca", "t1-chunk-1", SummaryLevel.CHUNK).copy(generatorVersion = "ollama-p1/qwen3.5:9b"),
        )
        // Cada conjunto lleva una trampa al final, que no entra nunca.
        (included + excluded).forEach { set -> questions.upsert(set, itemsOfSet(set.id, withTrap = true)) }

        val rows = dao.observeRemoteQuestionsOf("t1", T1_HASH, REMOTE_LLM).first()

        withClue("las del libro de este texto, por llegada del conjunto y en su orden; la trampa, fuera") {
            rows.map { it.question.id } shouldContainExactly listOf(
                "trozo#0",
                "trozo#1",
                "capitulo#0",
                "capitulo#1",
                "libro#0",
                "libro#1",
            )
        }
        withClue("el nivel sale del segmento del conjunto: su tipo, o ninguno en las del libro entero") {
            rows.map { it.setSegmentId } shouldContainExactly listOf(
                "t1-chunk-0",
                "t1-chunk-0",
                "t1-chapter-0",
                "t1-chapter-0",
                null,
                null,
            )
            rows.map { it.segmentKind } shouldContainExactly listOf(
                SegmentKind.CHUNK,
                SegmentKind.CHUNK,
                SegmentKind.CHAPTER,
                SegmentKind.CHAPTER,
                null,
                null,
            )
        }
        withClue("la pregunta viaja entera: es de donde se congela lo que se enseña") {
            rows.first().question shouldBe itemsOfSet("trozo").first()
        }

        questions.upsert(bookSet("trozo-2", "t1-chunk-1", SummaryLevel.CHUNK, createdAt = 4_000), itemsOfSet("trozo-2"))
        withClue("al día: un conjunto que llega después entra") {
            dao.observeRemoteQuestionsOf("t1", T1_HASH, REMOTE_LLM).first().map { it.question.id }
                .takeLast(2) shouldContainExactly listOf("trozo-2#0", "trozo-2#1")
        }
    }

    @Test
    fun elVolcadoLoLlevaTodoYLaRestauracionNoPisaLoQueYaEstaba() = runTest {
        // Regla 3: una fila que vuelve de una copia no es más reciente que la que hay, es más vieja. Aquí el
        // caso que importa: un cuestionario entregado en este móvil no vuelve a estar sin entregar porque la
        // copia se hiciera antes de entregarlo.
        dao.create(quizEntity("b1"), itemsOf("b1"))
        dao.complete("b1", answeredMixed("b1"), EN_MARZO).shouldBeTrue()

        val quizzes = dao.restoreQuizzes(listOf(quizEntity("b1"), quizEntity("b2", createdAt = EN_MARZO)))
        quizzes.count { it == IGNORADA } shouldBe 1
        dao.quiz("b1")?.completedAt shouldBe EN_MARZO

        val items = dao.restoreItems(itemsOf("b1") + itemsOf("b2"))
        items.count { it == IGNORADA } shouldBe itemsOf("b1").size
        dao.itemsOf("b1") shouldContainExactly answeredMixed("b1")
        dao.itemsOf("b2") shouldContainExactly itemsOf("b2")

        dao.allQuizzesForExport().map { it.id } shouldContainExactly listOf("b1", "b2")
        dao.allItemsForExport().map { it.quizId to it.orderIndex } shouldContainExactly listOf(
            "b1" to 0,
            "b1" to 1,
            "b1" to 2,
            "b2" to 0,
            "b2" to 1,
            "b2" to 2,
        )
    }

    /**
     * Lo que lee la copia diaria (docs/10 §24c), que no miraba el cuestionario desde la fase 9: un día en que
     * solo se respondió el de un libro también es actividad. Crear, entregar y corregir cuentan, y un
     * cuestionario sin entregar —`completedAt` nulo— no deja la respuesta en nulo.
     */
    @Test
    fun loUltimoEscritoDelCuestionarioCuentaCrearloEntregarloYCorregirSusPreguntas() = runTest {
        dao.lastWrittenAt().shouldBeNull()

        dao.create(quizEntity("b1"), itemsOf("b1"))
        withClue("uno recién creado y sin entregar cuenta por su createdAt, aunque su completedAt sea nulo") {
            dao.lastWrittenAt() shouldBe EN_ENERO
        }

        dao.complete("b1", answeredAll("b1"), EN_MARZO).shouldBeTrue()
        withClue("entregarlo cuenta por su completedAt") {
            dao.lastWrittenAt() shouldBe EN_MARZO
        }

        dao.create(quizEntity("b2", createdAt = EN_MARZO), itemsOf("b2"))
        val correctedLater = itemsOf("b2").map { it.answered(selected = it.correctIndex, at = EN_MAYO) }
        dao.complete("b2", correctedLater, EN_MARZO).shouldBeTrue()
        withClue("y una pregunta que trae su propio instante, posterior a la entrega, cuenta por él") {
            dao.lastWrittenAt() shouldBe EN_MAYO
        }
    }

    @Test
    fun laMarcaDelLibroSeBuscaLiteral() {
        // Un `%` o un `_` en la marca serían comodines del LIKE y casarían con conjuntos que no son del
        // libro. La igualdad con `BookQuestionMarks.MARK` la comprueba quien ve los dos módulos.
        withClue("sin comodines de LIKE") {
            BOOK_QUESTION_MARK.any { it == '%' || it == '_' }.shouldBeFalse()
        }
    }

    /** `t1` con un capítulo y dos trozos, y `t2` con un trozo: los dos textos del caso de las preguntas del libro. */
    private suspend fun insertTwoTexts() {
        db.textDao().insertWithSegments(
            textEntity(id = "t1", contentHash = T1_HASH),
            listOf(
                segmentEntity("t1", SegmentKind.CHAPTER, 0),
                segmentEntity("t1", SegmentKind.CHUNK, 0),
                segmentEntity("t1", SegmentKind.CHUNK, 1),
            ),
        )
        db.textDao().insertWithSegments(
            textEntity(id = "t2", contentHash = T2_HASH),
            listOf(segmentEntity("t2", SegmentKind.CHUNK, 0)),
        )
    }

    /**
     * Un cuestionario de [textId] con su alcance congelado: dos trozos leídos de cinco, uno sin procesar. Del
     * libro, o de [chapter] si se nombra uno; [scope] solo se pasa para escribir uno incoherente.
     */
    private fun quizEntity(
        id: String,
        textId: String = "t1",
        createdAt: Instant = EN_ENERO,
        chapter: String? = null,
        scope: BookQuizScope = if (chapter == null) BookQuizScope.BOOK else BookQuizScope.CHAPTER,
    ) = BookQuizEntity(
        id = id,
        textId = textId,
        seed = 7L,
        selectionId = "book_quiz_v1",
        createdAt = createdAt,
        completedAt = null,
        bookFinished = false,
        chunksRead = 2,
        chunkCount = 5,
        chunksPending = 1,
        scope = scope,
        chapterSegmentId = chapter,
    )

    /**
     * Una pregunta sin corregir, congelada como se enseñó. Las de trozo llevan su evidencia; las de
     * capítulo y libro no tienen pasaje, y las del libro tampoco capítulo.
     */
    private fun itemEntity(
        quizId: String,
        orderIndex: Int,
        questionId: String = "$quizId-q$orderIndex",
        level: SummaryLevel = SummaryLevel.CHUNK,
    ) = BookQuizItemEntity(
        quizId = quizId,
        orderIndex = orderIndex,
        questionId = questionId,
        questionSetId = "set-$questionId",
        level = level,
        chapterSegmentId = "t1-chapter-0".takeUnless { level == SummaryLevel.BOOK },
        chapterOrder = 0.takeUnless { level == SummaryLevel.BOOK },
        chapterLabel = if (level == SummaryLevel.BOOK) "" else "Capítulo 1 · «La marea»",
        evidenceSegmentId = "t1-chunk-0".takeIf { level == SummaryLevel.CHUNK },
        type = QuestionType.INFERENCE,
        stem = "¿Por qué el puerto se vacía dos veces al día?",
        options = listOf("Por la marea", "Por el viento", "Por la pesca", "Por las lluvias"),
        optionOrder = "2,0,3,1",
        correctIndex = 0,
        sourceCharStart = 120.takeIf { level == SummaryLevel.CHUNK },
        sourceCharEnd = 184.takeIf { level == SummaryLevel.CHUNK },
        selectedIndex = null,
        isCorrect = null,
        responseMillis = null,
        answeredAt = null,
    )

    /** Tres preguntas de [quizId]: de trozo, de capítulo y del libro entero, en el orden de la selección. */
    private fun itemsOf(quizId: String) = listOf(
        itemEntity(quizId, 0, level = SummaryLevel.CHUNK),
        itemEntity(quizId, 1, level = SummaryLevel.CHAPTER),
        itemEntity(quizId, 2, level = SummaryLevel.BOOK),
    )

    /** Todas acertadas. */
    private fun answeredAll(quizId: String) =
        itemsOf(quizId).map { it.answered(selected = it.correctIndex, at = EN_MARZO) }

    /** Una acertada, una fallada y una en blanco: un acierto de tres. */
    private fun answeredMixed(quizId: String) = itemsOf(quizId).let { (right, wrong, blank) ->
        listOf(
            right.answered(selected = right.correctIndex, at = EN_MARZO),
            wrong.answered(selected = (wrong.correctIndex + 1) % 4, at = EN_MARZO),
            blank.answered(selected = null, at = EN_MARZO),
        )
    }

    /** La corrección de una pregunta: en blanco es `false`, no un «sin corregir». */
    private fun BookQuizItemEntity.answered(
        selected: Int?,
        at: Instant,
    ) = copy(
        selectedIndex = selected,
        isCorrect = selected != null && selected == correctIndex,
        responseMillis = if (selected == null) 0L else 4_200L,
        answeredAt = at,
    )

    /**
     * Un conjunto del modelo del PC con la marca de [level], como lo guarda la cola del área 2: segmento
     * del trozo o del capítulo, y el del libro sin segmento y con el hash del texto.
     */
    private fun bookSet(
        id: String,
        segmentId: String?,
        level: SummaryLevel,
        createdAt: Long = 500,
        segmentHash: String = "segment-hash-$segmentId",
    ) = QuestionSetEntity(
        id = id,
        segmentId = segmentId,
        segmentHash = segmentHash,
        // El literal y no `GeneratorIds.REMOTE_LLM`: `:core:database` no depende de `:qgen:api`.
        generatorId = REMOTE_LLM,
        generatorVersion = "ollama-p1/qwen3.5:9b$BOOK_QUESTION_MARK${level.name.lowercase()}",
        qualityTier = QualityTier.B,
        variant = null,
        createdAt = Instant.ofEpochMilli(createdAt),
        language = "es",
    )

    /** Dos preguntas del conjunto [setId] y, si se pide, una trampa al final, que no entra nunca. */
    private fun itemsOfSet(
        setId: String,
        withTrap: Boolean = false,
    ): List<QuestionEntity> = List(if (withTrap) 3 else 2) { index ->
        QuestionEntity(
            id = "$setId#$index",
            questionSetId = setId,
            orderIndex = index,
            type = if (index == 0) QuestionType.MAIN_IDEA else QuestionType.CAUSAL,
            stem = "¿Qué cuenta el pasaje $index de $setId?",
            options = listOf("Una cosa", "Otra", "Una tercera", "Ninguna de ellas"),
            correctIndex = index % 4,
            optionCount = 4,
            sourceCharStart = if (index == 0) null else 10,
            sourceCharEnd = if (index == 0) null else 40,
            isTrap = index == 2,
            discriminationHint = null,
        )
    }

    private companion object {
        /** Lo que devuelve un `INSERT … ON CONFLICT IGNORE` por la fila que no escribió. */
        const val IGNORADA = -1L

        const val REMOTE_LLM = "REMOTE_LLM"

        const val T1_HASH = "hash-t1"
        const val T2_HASH = "hash-t2"

        /** Lo que se espera, en tiempo real, a que Room vuelva a emitir: holgado, no es una medida. */
        const val FLOW_TIMEOUT_MILLIS = 10_000L

        val EN_ENERO: Instant = Instant.parse("2026-01-15T10:00:00Z")
        val EN_MARZO: Instant = Instant.parse("2026-03-01T18:30:00Z")
        val EN_MAYO: Instant = Instant.parse("2026-05-20T09:00:00Z")
    }
}
