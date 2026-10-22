package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.dao.BOOK_QUESTION_MARK
import app.lectio.core.database.entity.TextSegmentEntity
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BookQuizItemRecord
import app.lectio.core.model.BookQuizRecord
import app.lectio.core.model.BookQuizScope
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SummaryLevel
import app.lectio.core.model.SummaryLevel.BOOK
import app.lectio.core.model.SummaryLevel.CHAPTER
import app.lectio.core.model.SummaryLevel.CHUNK
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.data.library.toEntity
import app.lectio.domain.BookQuizSummary
import app.lectio.domain.StoredBookQuestion
import app.lectio.qgen.api.BookQuestionMarks
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.GeneratorIds
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El cuestionario del libro sobre Room (`book_quiz` y `book_quiz_item`, v11, fase 9), visto desde el
 * puerto que usa `:domain`.
 *
 * `BookQuizDaoTest` ya prueba las consultas; aquí se vigila lo que solo se ve **con los dos lados del
 * módulo delante** —el repositorio de preguntas de siempre y el del cuestionario sobre la misma base—, y
 * cada caso dice qué se rompería:
 * - **La marca del libro está copiada** en `:core:database` y este es el primer sitio que ve las dos
 *   copias. Si se separaran, la caché del resolutor dejaría pasar a las preguntas inmediatas conjuntos que
 *   el cuestionario da por suyos, o al revés.
 * - **Los traductores son la única copia** (también los usa el volcado de docs/03 §5): un campo cruzado
 *   aquí, o la permutación mal leída, corregiría contra otra opción y se escribiría así en la copia.
 * - **El cuestionario no es una medida**, y por construcción: entregarlo no puede dejar ni una fila en
 *   `session`, `session_step` ni `answer`, que es de donde leen las medias, el adaptativo y la regla de
 *   oro.
 * - **Lo enseñado se congela**: como sus respuestas no están en `answer`, `RoomQuestionRepository.persist`
 *   sí reescribe el conjunto del que salieron, y el cuestionario tiene que seguir diciendo lo que se
 *   preguntó.
 * - **Regla 8**: un conjunto del modelo del PC es de calidad B y no llega nunca a lo que sirve la línea
 *   base, la transferencia ni los experimentos.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomBookQuizRepositoryTest {
    private lateinit var db: LectioDatabase
    private lateinit var repo: RoomBookQuizRepository
    private lateinit var questions: RoomQuestionRepository

    private val clock = Clock.fixed(Instant.parse("2026-09-30T08:00:00Z"), ZoneOffset.UTC)

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        repo = RoomBookQuizRepository(db.bookQuizDao())
        questions = RoomQuestionRepository(db.questionDao(), db.answerDao(), clock)
    }

    @After
    fun close() = db.close()

    // --- la marca ---

    @Test
    fun laMarcaDelLibroEsLaMismaEnLaBaseQueEnElContratoDeLosGeneradores() {
        // Son dos copias: `:core:database` no depende de `:qgen:api`. Solo este test las ata.
        BOOK_QUESTION_MARK shouldBe BookQuestionMarks.MARK
    }

    // --- ida y vuelta ---

    @Test
    fun unCuestionarioVaYVuelveConSusPreguntasCongeladasYSuPermutacion() = runTest {
        val cuestionario = cuestionario("b1")
        val preguntas = preguntasDe("b1")

        repo.create(cuestionario, preguntas.reversed())

        repo.quiz("b1") shouldBe cuestionario
        repo.openOf(LIBRO, BookQuizScope.BOOK, chapterSegmentId = null) shouldBe cuestionario
        withClue("en el orden enseñado, y cada una como se congeló: capítulo, evidencia, nulos incluidos") {
            repo.itemsOf("b1") shouldContainExactly preguntas
        }
        withClue("la permutación viaja como texto y vuelve como la lista que era") {
            db.bookQuizDao().itemsOf("b1").map { it.optionOrder } shouldContainExactly
                listOf("2,0,3,1", "3,2,1,0", "0,1,2,3")
        }
        withClue("salir en un cuestionario ya es haberla visto, aunque no se entregue") {
            repo.timesAskedIn(LIBRO) shouldBe preguntas.associate { it.questionId to 1 }
        }
        withClue("sin entregar no hay aciertos, y no es un «falló todas»: lo dice completedAt") {
            repo.observeSummariesOf(LIBRO).first() shouldContainExactly
                listOf(BookQuizSummary(quiz = cuestionario, asked = 3, correct = 0))
        }
        repo.quiz("no-existe").shouldBeNull()
        repo.timesAskedIn("otro-texto") shouldBe emptyMap<String, Int>()
    }

    /**
     * El alcance de la v12 (G595) va y vuelve: el traductor al registro **compila sin él**, porque el registro
     * le da `BOOK` y null por defecto, y olvidarlo devolvería como del libro uno de capítulo. Y `openOf` busca
     * por alcance: el abierto de un capítulo no sale al pedir el del libro, ni el de otro capítulo.
     */
    @Test
    fun elAlcanceDeUnCuestionarioDeCapituloVaYVuelveYOpenOfLoSeparaDelDelLibro() = runTest {
        val delCapitulo = cuestionario("c1").copy(scope = BookQuizScope.CHAPTER, chapterSegmentId = CAPITULO)
        repo.create(delCapitulo, preguntasDe("c1"))

        repo.quiz("c1") shouldBe delCapitulo
        repo.openOf(LIBRO, BookQuizScope.CHAPTER, chapterSegmentId = CAPITULO) shouldBe delCapitulo
        withClue("pedir el del libro no lo encuentra: es de otro alcance") {
            repo.openOf(LIBRO, BookQuizScope.BOOK, chapterSegmentId = null).shouldBeNull()
        }
        withClue("ni pedir el de otro capítulo") {
            repo.openOf(LIBRO, BookQuizScope.CHAPTER, chapterSegmentId = "otro-capitulo").shouldBeNull()
        }
        withClue("los resúmenes traen los dos alcances, cada uno con el suyo") {
            repo.create(cuestionario("b1"), preguntasDe("b1"))
            val alcances = repo.observeSummariesOf(LIBRO).first().map { it.quiz.scope to it.quiz.chapterSegmentId }
            alcances shouldContainExactlyInAnyOrder
                listOf(BookQuizScope.CHAPTER to CAPITULO, BookQuizScope.BOOK to null)
            repo.openOf(LIBRO, BookQuizScope.BOOK, chapterSegmentId = null) shouldBe cuestionario("b1")
        }
    }

    // --- entregar ---

    @Test
    fun entregarCorrigeUnaSolaVezYUnaEnBlancoNoEsUnAcierto() = runTest {
        repo.create(cuestionario("b1"), preguntasDe("b1"))
        val (acertada, fallada, enBlanco) = preguntasDe("b1")
        val entregadas = listOf(
            acertada.respondida(acertada.correctIndex, at = ANTES_DE_ENTREGAR),
            fallada.respondida((fallada.correctIndex + 1) % OPCIONES, at = null),
            enBlanco.respondida(null, at = null),
        )

        repo.complete("b1", entregadas, ENTREGADO).shouldBeTrue()

        repo.quiz("b1")?.completedAt shouldBe ENTREGADO
        repo.openOf(LIBRO, BookQuizScope.BOOK, chapterSegmentId = null).shouldBeNull()
        val guardadas = repo.itemsOf("b1")
        withClue("el answeredAt que falta es el de la entrega, y el que llega se respeta") {
            guardadas shouldContainExactly listOf(
                entregadas[0],
                entregadas[1].copy(answeredAt = ENTREGADO),
                entregadas[2].copy(answeredAt = ENTREGADO),
            )
        }
        withClue("en blanco es «sin elegir y no acertada», no «sin corregir»") {
            guardadas[2].selectedIndex.shouldBeNull()
            guardadas[2].isCorrect shouldBe false
            guardadas[2].responseMillis shouldBe 0L
        }
        withClue("una acertada de tres, en recuento") {
            val resumen = repo.observeSummariesOf(LIBRO).first().single()
            resumen.asked shouldBe 3
            resumen.correct shouldBe 1
        }

        withClue("un doble toque no corrige dos veces ni mueve la fecha") {
            val otraVez = preguntasDe("b1").map { it.respondida(it.correctIndex, at = MAS_TARDE) }
            repo.complete("b1", otraVez, MAS_TARDE).shouldBeFalse()
            repo.quiz("b1")?.completedAt shouldBe ENTREGADO
            repo.itemsOf("b1") shouldContainExactly guardadas
        }
    }

    @Test
    fun loQueNoLlegaCorregidoNoSeEntregaYElCuestionarioSigueAbierto() = runTest {
        // El repositorio no rellena un veredicto ni un tiempo que no llegan, ni cambia el cuestionario de
        // una pregunta: un `false` o un `0` inventados aquí serían una corrección que nadie hizo.
        repo.create(cuestionario("b1"), preguntasDe("b1"))

        withClue("sin veredicto") {
            val sinVeredicto = preguntasDe("b1").map { it.copy(selectedIndex = 0, responseMillis = 2_000L) }
            shouldThrow<IllegalArgumentException> { repo.complete("b1", sinVeredicto, ENTREGADO) }
        }
        withClue("sin su tiempo") {
            val sinTiempo = preguntasDe("b1").map { it.respondida(0, at = null).copy(responseMillis = null) }
            shouldThrow<IllegalArgumentException> { repo.complete("b1", sinTiempo, ENTREGADO) }
        }
        withClue("de otro cuestionario: su quizId no se reescribe con el del que se entrega") {
            val deOtro = preguntasDe("b0").map { it.respondida(it.correctIndex, at = null) }
            shouldThrow<IllegalArgumentException> { repo.complete("b1", deOtro, ENTREGADO) }
        }

        withClue("al volver se ven las mismas preguntas, sin tocar") {
            repo.openOf(LIBRO, BookQuizScope.BOOK, chapterSegmentId = null) shouldBe cuestionario("b1")
            repo.itemsOf("b1") shouldContainExactly preguntasDe("b1")
        }
    }

    // --- las preguntas entre las que se elige ---

    @Test
    fun lasPreguntasDelLibroSonLasDelModeloDelPcConLaMarcaYCadaUnaConSuNivel() = runTest {
        sembrarLibro()
        val trozo = questions.persist(conjuntoDelLibro(CHUNK, HASH_TROZO_0), segmentId = TROZO_0)
        val capitulo = questions.persist(conjuntoDelLibro(CHAPTER, HASH_CAPITULO), segmentId = CAPITULO)
        val libro = questions.persist(conjuntoDelLibro(BOOK, HASH_LIBRO), segmentId = null)
        // Las que no: el mismo modelo sin la marca del libro, y la marca sin el modelo del PC. Una sola de
        // las dos no basta, igual que en `BookQuestionMarks.isBookSet`.
        questions.persist(
            conjuntoDelLibro(CHUNK, HASH_TROZO_1).copy(generatorVersion = "$PROMPTS/$MODELO"),
            segmentId = TROZO_1,
        )
        questions.persist(
            conjuntoDelLibro(CHUNK, HASH_TROZO_1).copy(generatorId = GeneratorIds.LOCAL_HEURISTIC),
            segmentId = TROZO_1,
        )

        val guardadas = repo.observeRemoteQuestionsOf(LIBRO, HASH_LIBRO).first()

        withClue("las tres del libro, enteras: es de donde se congela lo que se enseña") {
            guardadas.map { it.question } shouldContainExactlyInAnyOrder
                trozo.questions + capitulo.questions + libro.questions
        }
        withClue("el nivel sale del segmento de su conjunto, y el del libro entero de no tener ninguno") {
            val niveles = trozo.questions.associate { it.id to CHUNK } +
                capitulo.questions.associate { it.id to CHAPTER } +
                libro.questions.associate { it.id to BOOK }
            guardadas.associate { it.question.id to it.level } shouldBe niveles
            guardadas.filter { it.level == CHUNK }.map { it.segmentId }.distinct() shouldContainExactly
                listOf(TROZO_0)
        }
        withClue("de otro texto no llega nada") {
            repo.observeRemoteQuestionsOf("otro-texto", "hash-otro").first().shouldBeEmpty()
        }
    }

    // --- no es una medida ---

    @Test
    fun entregarUnCuestionarioNoEscribeNadaDeLoQueMide() = runTest {
        sembrarLibro()
        val conjunto = questions.persist(conjuntoDelLibro(CHUNK, HASH_TROZO_0), segmentId = TROZO_0)
        val guardadas = repo.observeRemoteQuestionsOf(LIBRO, HASH_LIBRO).first()
        val preguntas = guardadas.mapIndexed { index, guardada -> guardada.congelada("b1", index, BARAJADO) }
        repo.create(cuestionario("b1"), preguntas)

        repo.complete("b1", preguntas.map { it.respondida(it.correctIndex, at = null) }, ENTREGADO).shouldBeTrue()

        withClue("las respuestas están, y solo en book_quiz_item") {
            filas("SELECT COUNT(*) FROM book_quiz_item WHERE isCorrect IS NOT NULL") shouldBe preguntas.size.toLong()
        }
        TABLAS_DE_LO_QUE_MIDE.forEach { tabla ->
            withClue("$tabla sigue vacía: ninguna media, serie, racha ni el adaptativo pueden contarlas") {
                filas("SELECT COUNT(*) FROM `$tabla`") shouldBe 0L
            }
        }
        withClue("y ninguna respuesta apunta al conjunto, así que persist lo sigue pudiendo reescribir") {
            db.questionDao().answerCount(conjunto.set.id) shouldBe 0
        }
    }

    // --- lo enseñado se congela ---

    @Test
    fun reescribirDespuesElConjuntoDelModeloNoCambiaLoQueSePregunto() = runTest {
        sembrarLibro()
        val original = questions.persist(conjuntoDelLibro(CHUNK, HASH_TROZO_0), segmentId = TROZO_0)
        val guardadas = repo.observeRemoteQuestionsOf(LIBRO, HASH_LIBRO).first()
        val preguntas = guardadas.mapIndexed { index, guardada -> guardada.congelada("b1", index, BARAJADO) }
        repo.create(cuestionario("b1"), preguntas)
        val entregadas = preguntas.map { it.respondida(it.correctIndex, at = ENTREGADO) }
        repo.complete("b1", entregadas, ENTREGADO).shouldBeTrue()

        // El mismo conjunto —mismo generador, versión, trozo y sin variante: el mismo id— con otras preguntas.
        val reescrito = questions.persist(
            conjuntoDelLibro(CHUNK, HASH_TROZO_0, enunciados = OTROS_ENUNCIADOS, opciones = OTRAS_OPCIONES),
            segmentId = TROZO_0,
        )

        withClue("precondición: sin filas en answer, persist reescribió el conjunto") {
            reescrito.set.id shouldBe original.set.id
            questions.load(original.set.id)?.questions?.map { it.stem } shouldBe OTROS_ENUNCIADOS
        }
        withClue("lo que se preguntó sigue siendo lo que se preguntó, con sus respuestas") {
            repo.itemsOf("b1") shouldContainExactly entregadas
            repo.itemsOf("b1").map { it.options }.distinct() shouldContainExactly
                listOf(BARAJADO.map { OPCIONES_DEL_MODELO[it] })
        }
        withClue("y lo nuevo es lo que llega ahora: si sale, será en el cuestionario siguiente") {
            repo.observeRemoteQuestionsOf(LIBRO, HASH_LIBRO).first().map { it.question.stem } shouldContainExactly
                OTROS_ENUNCIADOS
        }
    }

    // --- regla 8 ---

    @Test
    fun loQueSirveUnaMedidaNoIncluyeNuncaUnConjuntoDelLibro() = runTest {
        // Guardados como los guarda la cola (`ProcessSummaryQueue`): REMOTE_LLM, calidad B y la marca de su
        // nivel. La línea base, la transferencia y los experimentos solo sirven calidad A.
        sembrarLibro()
        questions.persist(conjuntoDelLibro(CHUNK, HASH_TROZO_0), segmentId = TROZO_0)
        questions.persist(conjuntoDelLibro(CHAPTER, HASH_CAPITULO), segmentId = CAPITULO)
        questions.persist(conjuntoDelLibro(BOOK, HASH_LIBRO), segmentId = null)
        val curado = questions.persist(conjuntoCurado(HASH_TROZO_0), segmentId = TROZO_0)

        withClue("control: en el mismo trozo sí encuentra el conjunto curado sin usar, y solo ese") {
            questions.unusedSetsFor(HASH_TROZO_0).map { it.set.id } shouldContainExactly listOf(curado.set.id)
        }
        withClue("ni el de un capítulo") {
            questions.unusedSetsFor(HASH_CAPITULO).shouldBeEmpty()
        }
        withClue("ni el del libro entero") {
            questions.unusedSetsFor(HASH_LIBRO).shouldBeEmpty()
        }
    }

    // --- datos ---

    /** Un cuestionario del libro terminado: los dos trozos leídos, nada pendiente en el PC. */
    private fun cuestionario(id: String) = BookQuizRecord(
        id = id,
        textId = LIBRO,
        // Una semilla que no cabe en un Int: tiene que volver entera.
        seed = -7_311_522_190_441_103_517L,
        selectionId = "book_quiz_v1",
        createdAt = CREADO,
        completedAt = null,
        bookFinished = true,
        chunksRead = 2,
        chunkCount = 2,
        chunksPending = 0,
    )

    /**
     * Tres preguntas sin corregir de [quizId], en el orden de la selección: una de trozo con su evidencia,
     * una de capítulo y una del libro entero, cada una con su permutación.
     */
    private fun preguntasDe(quizId: String) = listOf(
        BookQuizItemRecord(
            quizId = quizId,
            orderIndex = 0,
            questionId = "trozo#1",
            questionSetId = "trozo",
            level = CHUNK,
            chapterSegmentId = CAPITULO,
            chapterOrder = 0,
            chapterLabel = ETIQUETA,
            evidenceSegmentId = TROZO_0,
            type = QuestionType.CAUSAL,
            stem = "¿Por qué el puerto se vacía dos veces al día?",
            options = listOf("Por el viento", "Por la marea", "Por las lluvias", "Por la pesca"),
            optionOrder = listOf(2, 0, 3, 1),
            correctIndex = 1,
            sourceCharStart = 120,
            sourceCharEnd = 184,
        ),
        BookQuizItemRecord(
            quizId = quizId,
            orderIndex = 1,
            questionId = "capitulo#0",
            questionSetId = "capitulo",
            level = CHAPTER,
            chapterSegmentId = CAPITULO,
            chapterOrder = 0,
            chapterLabel = ETIQUETA,
            evidenceSegmentId = null,
            type = QuestionType.MAIN_IDEA,
            stem = "¿De qué trata sobre todo el capítulo?",
            options = listOf("De la pesca", "De los barcos", "Del faro", "De cómo la marea ordena el puerto"),
            optionOrder = listOf(3, 2, 1, 0),
            correctIndex = 3,
            sourceCharStart = null,
            sourceCharEnd = null,
        ),
        BookQuizItemRecord(
            quizId = quizId,
            orderIndex = 2,
            questionId = "libro#0",
            questionSetId = "libro",
            level = BOOK,
            chapterSegmentId = null,
            chapterOrder = null,
            chapterLabel = "",
            evidenceSegmentId = null,
            type = QuestionType.INFERENCE,
            stem = "¿Qué se puede deducir de la última decisión de la narradora?",
            options = listOf("Que se queda", "Que vende la barca", "Que vuelve al pueblo", "Que no cambia nada"),
            optionOrder = listOf(0, 1, 2, 3),
            correctIndex = 0,
            sourceCharStart = null,
            sourceCharEnd = null,
        ),
    )

    /** Su corrección: en blanco es `false` con tiempo 0, no un «sin corregir». */
    private fun BookQuizItemRecord.respondida(
        elegida: Int?,
        at: Instant?,
    ) = copy(
        selectedIndex = elegida,
        isCorrect = elegida != null && elegida == correctIndex,
        responseMillis = if (elegida == null) 0L else 3_800L,
        answeredAt = at,
    )

    /**
     * Una pregunta guardada, congelada como la congela la selección de `:domain`: opciones en el orden de
     * [orden], la correcta reindexada y la evidencia solo en las de trozo.
     */
    private fun StoredBookQuestion.congelada(
        quizId: String,
        orderIndex: Int,
        orden: List<Int>,
    ): BookQuizItemRecord {
        val nivel = checkNotNull(level) { "una pregunta sin nivel no se pregunta" }
        return BookQuizItemRecord(
            quizId = quizId,
            orderIndex = orderIndex,
            questionId = question.id,
            questionSetId = question.questionSetId,
            level = nivel,
            chapterSegmentId = CAPITULO.takeUnless { nivel == BOOK },
            chapterOrder = 0.takeUnless { nivel == BOOK },
            chapterLabel = if (nivel == BOOK) "" else ETIQUETA,
            evidenceSegmentId = segmentId.takeIf { nivel == CHUNK },
            type = question.type,
            stem = question.stem,
            options = orden.map { question.options[it] },
            optionOrder = orden,
            correctIndex = orden.indexOf(question.correctIndex),
            sourceCharStart = question.sourceCharStart.takeIf { nivel == CHUNK },
            sourceCharEnd = question.sourceCharEnd.takeIf { nivel == CHUNK },
        )
    }

    /**
     * Un conjunto del modelo del PC como lo guarda la cola: REMOTE_LLM, calidad B, sin variante y con la
     * marca de [nivel]. La idea principal nunca lleva evidencia; la causal, solo si es de un trozo.
     */
    private fun conjuntoDelLibro(
        nivel: SummaryLevel,
        segmentHash: String,
        enunciados: List<String> = ENUNCIADOS,
        opciones: List<String> = OPCIONES_DEL_MODELO,
    ) = GeneratedQuestionSet(
        segmentHash = segmentHash,
        generatorId = GeneratorIds.REMOTE_LLM,
        generatorVersion = BookQuestionMarks.versionOf(PROMPTS, MODELO, nivel, LIBRO),
        qualityTier = QualityTier.B,
        language = "es",
        questions = listOf(
            GeneratedQuestion(
                type = QuestionType.MAIN_IDEA,
                stem = enunciados[0],
                options = opciones,
                correctIndex = 1,
            ),
            GeneratedQuestion(
                type = QuestionType.CAUSAL,
                stem = enunciados[1],
                options = opciones,
                correctIndex = 2,
                sourceCharStart = 12.takeIf { nivel == CHUNK },
                sourceCharEnd = 58.takeIf { nivel == CHUNK },
            ),
        ),
        variant = null,
    )

    /** Un conjunto del corpus curado, de calidad A: el que sí puede servir una medida. */
    private fun conjuntoCurado(segmentHash: String) = GeneratedQuestionSet(
        segmentHash = segmentHash,
        generatorId = GeneratorIds.CURATED,
        generatorVersion = "1.2",
        qualityTier = QualityTier.A,
        language = "es",
        questions = listOf(
            GeneratedQuestion(
                type = QuestionType.LITERAL,
                stem = "¿Cuántas veces al día sube la marea?",
                options = listOf("Una", "Dos", "Tres", "Cuatro"),
                correctIndex = 1,
            ),
        ),
        variant = "A",
    )

    /** El libro con un capítulo y sus dos trozos. `question_set` no tiene clave ajena, pero el nivel sale del JOIN. */
    private suspend fun sembrarLibro() {
        db.textDao().insertWithSegments(
            libro().toEntity(),
            listOf(
                segmento(CAPITULO, SegmentKind.CHAPTER, orden = 0, hash = HASH_CAPITULO),
                segmento(TROZO_0, SegmentKind.CHUNK, orden = 0, hash = HASH_TROZO_0),
                segmento(TROZO_1, SegmentKind.CHUNK, orden = 1, hash = HASH_TROZO_1),
            ),
        )
    }

    private fun segmento(
        id: String,
        kind: SegmentKind,
        orden: Int,
        hash: String,
    ) = TextSegmentEntity(
        id = id,
        textId = LIBRO,
        kind = kind,
        label = ETIQUETA,
        orderIndex = orden,
        charStart = if (kind == SegmentKind.CHUNK) orden * CARACTERES_POR_TROZO else 0,
        charEnd = if (kind == SegmentKind.CHUNK) (orden + 1) * CARACTERES_POR_TROZO else 2 * CARACTERES_POR_TROZO,
        contentHash = hash,
        wordCount = 450,
        syllableCount = 900,
        charCount = 2_300,
        difficultyScore = 0.4,
        genreOverride = null,
        hasQuestionSet = false,
    )

    private fun libro() = TextRecord(
        id = LIBRO,
        title = "La marea",
        author = null,
        source = TextSource.PDF,
        originalUri = null,
        contentPath = "texts/$LIBRO.txt",
        contentHash = HASH_LIBRO,
        language = "es",
        genre = TextGenre.LITERATURA,
        genreAssignedBy = AssignedBy.USER,
        wordCount = 900,
        charCount = 5_000,
        syllableCount = 1_800,
        sentenceCount = 60,
        paragraphCount = 12,
        inflesz = null,
        fernandezHuerta = null,
        meanWordLength = 4.6,
        meanSentenceLength = 15.0,
        rareWordRatio = null,
        lexiconId = "lex-1",
        difficultyScore = 0.4,
        ocrUsed = false,
        extractionQuality = 1.0,
        importedAt = Instant.parse("2026-09-28T10:00:00Z"),
        lastOpenedAt = null,
        isCurated = false,
    )

    /** Las filas que devuelve [sql], una consulta de recuento. */
    private fun filas(sql: String): Long = db.openHelper.readableDatabase.query(sql).use { cursor ->
        cursor.moveToFirst()
        cursor.getLong(0)
    }

    private companion object {
        const val LIBRO = "t-libro"
        const val HASH_LIBRO = "hash-libro"
        const val CAPITULO = "t-libro-cap-0"
        const val HASH_CAPITULO = "hash-cap-0"
        const val TROZO_0 = "t-libro-trozo-0"
        const val HASH_TROZO_0 = "hash-trozo-0"
        const val TROZO_1 = "t-libro-trozo-1"
        const val HASH_TROZO_1 = "hash-trozo-1"
        const val ETIQUETA = "Capítulo 1 · «La marea»"
        const val CARACTERES_POR_TROZO = 2_500

        const val PROMPTS = "ollama-p1"
        const val MODELO = "qwen3.5:9b"
        const val OPCIONES = 4

        val ENUNCIADOS = listOf("¿Qué cuenta sobre todo el pasaje?", "¿Por qué se vacía el puerto?")
        val OTROS_ENUNCIADOS = listOf("¿Cuál es la idea del pasaje?", "¿Qué hace que el puerto se vacíe?")
        val OPCIONES_DEL_MODELO = listOf("La pesca", "La marea", "El viento", "El faro")
        val OTRAS_OPCIONES = listOf("El faro", "La luna", "Las lluvias", "Los barcos")

        /** Una permutación que no deja ninguna opción en su sitio: si se leyera al revés, se notaría. */
        val BARAJADO = listOf(2, 0, 3, 1)

        /** Donde se guarda lo que sí es una medida: tras entregar un cuestionario del libro, vacías. */
        val TABLAS_DE_LO_QUE_MIDE = listOf("session", "session_step", "session_block", "answer", "adaptive_update")

        val CREADO: Instant = Instant.parse("2026-09-30T07:40:00Z")
        val ANTES_DE_ENTREGAR: Instant = Instant.parse("2026-09-30T07:52:10Z")
        val ENTREGADO: Instant = Instant.parse("2026-09-30T07:55:00Z")
        val MAS_TARDE: Instant = Instant.parse("2026-09-30T09:00:00Z")
    }
}
