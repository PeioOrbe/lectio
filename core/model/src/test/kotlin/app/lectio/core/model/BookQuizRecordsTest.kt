package app.lectio.core.model

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll
import java.time.Instant
import kotlinx.serialization.json.Json

/**
 * Lo que fija este test es lo que el volcado de docs/03 §5 tiene que conservar de un cuestionario del
 * libro: el alcance que congeló al crearse, lo enseñado tal como se enseñó y, sobre todo, **los nulos**.
 * En una pregunta del libro null no es un cero: «sin corregir», «en blanco» y «fallada» son tres
 * estados distintos, y una copia que los confundiera convertiría un cuestionario abandonado en uno
 * suspendido.
 */
class BookQuizRecordsTest : StringSpec({

    // Los dos formatos que importan: el compacto, que omite lo que vale su valor por defecto, y el del
    // volcado (`FullJson`, en :data:export), que lo escribe (`encodeDefaults = true`). Un nulo tiene
    // que volver nulo por los dos caminos: omitido y escrito.
    val compact = Json
    val dump = Json { encodeDefaults = true }
    val formats = mapOf("compacto" to compact, "volcado" to dump)

    fun BookQuizRecord.through(json: Json): BookQuizRecord {
        val encoded = json.encodeToString(BookQuizRecord.serializer(), this)
        return json.decodeFromString(BookQuizRecord.serializer(), encoded)
    }

    fun BookQuizItemRecord.through(json: Json): BookQuizItemRecord {
        val encoded = json.encodeToString(BookQuizItemRecord.serializer(), this)
        return json.decodeFromString(BookQuizItemRecord.serializer(), encoded)
    }

    "un cuestionario va y vuelve con su alcance, entregado o sin entregar" {
        formats.forEach { (name, json) ->
            listOf(OPEN_QUIZ, DELIVERED_QUIZ).forEach { quiz ->
                withClue("$name, completedAt = ${quiz.completedAt}") { quiz.through(json) shouldBe quiz }
            }
        }
    }

    // v12 (fase 11, G595): el alcance de capítulo es parte de lo congelado, y un cuestionario del libro
    // de la fase 9, escrito sin las dos claves, se lee como lo que era.
    "un cuestionario de capítulo va y vuelve con su alcance y su capítulo" {
        formats.forEach { (name, json) ->
            withClue(name) { CHAPTER_QUIZ.through(json) shouldBe CHAPTER_QUIZ }
        }
        val encoded = compact.encodeToString(BookQuizRecord.serializer(), CHAPTER_QUIZ)
        encoded shouldContain "\"scope\":\"CHAPTER\""
        encoded shouldContain "\"chapterSegmentId\":\"seg-ch4\""
    }

    "el alcance viaja por su nombre, y el volcado escribe también el del libro" {
        BookQuizScope.entries.map { it.name } shouldBe listOf("BOOK", "CHAPTER")
        BookQuizScope.entries.forEach { scope ->
            val quiz = OPEN_QUIZ.copy(scope = scope)
            withClue(scope) {
                dump.encodeToString(BookQuizRecord.serializer(), quiz) shouldContain "\"scope\":\"${scope.name}\""
                formats.values.forEach { json -> quiz.through(json) shouldBe quiz }
            }
        }
    }

    "una fila de la v11, sin alcance ni capítulo, es un cuestionario del libro" {
        val row = """
            {"id":"bq1","textId":"t1","seed":-7046029254386353131,"selectionId":"book_quiz_v1",
             "createdAt":"2026-09-30T18:00:00Z","completedAt":null,"bookFinished":false,
             "chunksRead":7,"chunkCount":12,"chunksPending":2}
        """.trimIndent()
        val quiz = compact.decodeFromString(BookQuizRecord.serializer(), row)
        quiz.scope shouldBe BookQuizScope.BOOK
        quiz.chapterSegmentId.shouldBeNull()
        quiz shouldBe OPEN_QUIZ
    }

    "un cuestionario sin entregar vuelve sin entregar, no con una fecha" {
        val encoded = compact.encodeToString(BookQuizRecord.serializer(), OPEN_QUIZ)
        withClue("el nulo se escribe: no tiene valor por defecto que lo sustituya al leer") {
            encoded shouldContain "\"completedAt\":null"
        }
        withClue("el instante viaja como texto ISO, como en el resto del volcado") {
            encoded shouldContain "\"createdAt\":\"2026-09-30T18:00:00Z\""
        }
        withClue("la semilla viaja entera: un número que pasara por double perdería las últimas cifras") {
            encoded shouldContain "\"seed\":-7046029254386353131"
        }
        OPEN_QUIZ.through(compact).completedAt.shouldBeNull()
    }

    "una pregunta sin corregir, una en blanco y una respondida vuelven cada una como era" {
        formats.forEach { (name, json) ->
            listOf(UNANSWERED, BLANK, ANSWERED, WHOLE_BOOK).forEach { item ->
                withClue("$name, $item") { item.through(json) shouldBe item }
            }
        }
    }

    "sin corregir, los nulos se conservan como nulos y no como 0 ni como false" {
        val encoded = dump.encodeToString(BookQuizItemRecord.serializer(), UNANSWERED)
        listOf("selectedIndex", "isCorrect", "responseMillis", "answeredAt").forEach { field ->
            withClue(field) { encoded shouldContain "\"$field\":null" }
        }
        encoded shouldNotContain "\"isCorrect\":false"
        encoded shouldNotContain "\"responseMillis\":0"

        formats.forEach { (name, json) ->
            withClue(name) {
                val restored = UNANSWERED.through(json)
                restored.selectedIndex.shouldBeNull()
                restored.isCorrect.shouldBeNull()
                restored.responseMillis.shouldBeNull()
                restored.answeredAt.shouldBeNull()
            }
        }
    }

    // En blanco es un veredicto (no acertada) sin opción elegida; sin corregir no es ningún veredicto.
    "en blanco vuelve con el false y sin opción, que no es lo mismo que sin corregir" {
        val encoded = dump.encodeToString(BookQuizItemRecord.serializer(), BLANK)
        encoded shouldContain "\"selectedIndex\":null"
        encoded shouldContain "\"isCorrect\":false"
        encoded shouldContain "\"responseMillis\":0"
        encoded shouldContain "\"answeredAt\":\"2026-09-30T18:12:30.123456789Z\""

        formats.forEach { (name, json) ->
            withClue(name) {
                val restored = BLANK.through(json)
                restored.selectedIndex.shouldBeNull()
                restored.isCorrect shouldBe false
                restored.responseMillis shouldBe 0L
            }
        }
    }

    "lo enseñado vuelve en el orden en que se enseñó, con su permutación" {
        val encoded = compact.encodeToString(BookQuizItemRecord.serializer(), ANSWERED)
        encoded shouldContain "\"optionOrder\":[2,0,3,1]"
        encoded shouldContain "\"correctIndex\":3"
        val restored = ANSWERED.through(compact)
        restored.options shouldBe ANSWERED.options
        restored.stem shouldBe ANSWERED.stem
        restored.chapterLabel shouldBe "II. La cigüeña y el año"
    }

    // La de todo el libro no tiene capítulo ni trozo, y la idea principal no lleva cita (docs/06 §2.2):
    // cada uno de esos nulos es un hecho de la pregunta, no un dato que falte.
    "una del libro entero vuelve sin capítulo y sin evidencia" {
        formats.forEach { (name, json) ->
            withClue(name) {
                val restored = WHOLE_BOOK.through(json)
                restored.level shouldBe SummaryLevel.BOOK
                restored.chapterSegmentId.shouldBeNull()
                restored.chapterOrder.shouldBeNull()
                restored.chapterLabel shouldBe ""
                restored.evidenceSegmentId.shouldBeNull()
                restored.sourceCharStart.shouldBeNull()
                restored.sourceCharEnd.shouldBeNull()
            }
        }
    }

    "el nivel y el tipo viajan por su nombre" {
        withClue("los tres niveles son también los valores de la exportación, y no cambian") {
            SummaryLevel.entries.map { it.name }.toSet() shouldBe setOf("CHUNK", "CHAPTER", "BOOK")
        }
        SummaryLevel.entries.forEach { level ->
            QuestionType.entries.forEach { type ->
                val item = UNANSWERED.copy(level = level, type = type)
                val encoded = compact.encodeToString(BookQuizItemRecord.serializer(), item)
                withClue("$level, $type") {
                    encoded shouldContain "\"level\":\"${level.name}\""
                    encoded shouldContain "\"type\":\"${type.name}\""
                    item.through(compact) shouldBe item
                }
            }
        }
    }

    "una fila escrita a mano con los nombres se lee" {
        val row = """
            {"quizId":"bq1","orderIndex":14,"questionId":"q-40","questionSetId":"qs-9","level":"BOOK",
             "chapterSegmentId":null,"chapterOrder":null,"chapterLabel":"","evidenceSegmentId":null,
             "type":"MAIN_IDEA","stem":"¿Qué defiende el libro?","options":["a","b","c","d"],
             "optionOrder":[0,1,2,3],"correctIndex":0,"sourceCharStart":null,"sourceCharEnd":null}
        """.trimIndent()
        val item = compact.decodeFromString(BookQuizItemRecord.serializer(), row)
        item.level shouldBe SummaryLevel.BOOK
        item.type shouldBe QuestionType.MAIN_IDEA
        withClue("sin las cuatro de la respuesta, es una pregunta sin corregir") {
            item.isCorrect.shouldBeNull()
            item.selectedIndex.shouldBeNull()
        }
    }

    "los valores por defecto son los de una pregunta sin corregir" {
        val fresh = BookQuizItemRecord(
            quizId = "bq1",
            orderIndex = 0,
            questionId = "q-7",
            questionSetId = "qs-3",
            level = SummaryLevel.CHAPTER,
            chapterSegmentId = "seg-ch2",
            chapterOrder = 2,
            chapterLabel = "II. La cigüeña y el año",
            evidenceSegmentId = null,
            type = QuestionType.CAUSAL,
            stem = "¿Qué provoca el cierre del puerto?",
            options = listOf("La tormenta", "La guerra", "La peste", "El hambre"),
            optionOrder = listOf(1, 3, 0, 2),
            correctIndex = 2,
            sourceCharStart = null,
            sourceCharEnd = null,
        )
        fresh.selectedIndex.shouldBeNull()
        fresh.isCorrect.shouldBeNull()
        fresh.responseMillis.shouldBeNull()
        fresh.answeredAt.shouldBeNull()
    }

    // La propiedad entera, sobre filas generadas: texto en español con tildes, eñes, signos de apertura,
    // comillas latinas y raya, instantes con nanosegundos y cada nulo encendido o apagado por separado.
    // La semilla la fija `lectio.jvm.engine` para todos los checkAll del módulo.
    "cualquier pregunta va y vuelve igual por los dos formatos" {
        checkAll(ITEMS) { item ->
            formats.forEach { (name, json) -> withClue(name) { item.through(json) shouldBe item } }
        }
    }
})

private val CREATED = Instant.parse("2026-09-30T18:00:00Z")

/** Con nanosegundos: `Instant` los guarda y el volcado no puede perderlos. */
private val DELIVERED_AT = Instant.parse("2026-09-30T18:12:30.123456789Z")

private val OPEN_QUIZ = BookQuizRecord(
    id = "bq1",
    textId = "t1",
    seed = -7_046_029_254_386_353_131L,
    selectionId = "book_quiz_v1",
    createdAt = CREATED,
    completedAt = null,
    bookFinished = false,
    chunksRead = 7,
    chunkCount = 12,
    chunksPending = 2,
)

/** El del capítulo 4, recién terminado de leer: sus trozos y él, nunca el libro (G595). */
private val CHAPTER_QUIZ = OPEN_QUIZ.copy(
    id = "bq2",
    selectionId = "book_quiz_chapter_v1",
    scope = BookQuizScope.CHAPTER,
    chapterSegmentId = "seg-ch4",
)

private val DELIVERED_QUIZ = OPEN_QUIZ.copy(
    completedAt = DELIVERED_AT,
    bookFinished = true,
    chunksRead = 12,
    chunksPending = 0,
)

/**
 * Una inferencia de trozo recién elegida. Las opciones originales eran `[o0, o1, o2, o3]` con la
 * correcta en 1; enseñadas en el orden `[2, 0, 3, 1]`, la correcta queda en la posición 3.
 */
private val UNANSWERED = BookQuizItemRecord(
    quizId = "bq1",
    orderIndex = 0,
    questionId = "q-7",
    questionSetId = "qs-3",
    level = SummaryLevel.CHUNK,
    chapterSegmentId = "seg-ch2",
    chapterOrder = 2,
    chapterLabel = "II. La cigüeña y el año",
    evidenceSegmentId = "seg-5",
    type = QuestionType.INFERENCE,
    stem = "¿Por qué dice el narrador que «nadie volvió»?",
    options = listOf(
        "—No lo sé —dijo el niño.",
        "Porque el puente cayó en 1,5 minutos",
        "¡Porque se fueron al sur!",
        "Porque era de noche",
    ),
    optionOrder = listOf(2, 0, 3, 1),
    correctIndex = 3,
    sourceCharStart = 0,
    sourceCharEnd = 41,
)

private val BLANK = UNANSWERED.copy(isCorrect = false, responseMillis = 0L, answeredAt = DELIVERED_AT)

private val ANSWERED = UNANSWERED.copy(
    selectedIndex = 3,
    isCorrect = true,
    responseMillis = 8_431L,
    answeredAt = DELIVERED_AT,
)

private val WHOLE_BOOK = UNANSWERED.copy(
    orderIndex = 14,
    questionId = "q-40",
    questionSetId = "qs-9",
    level = SummaryLevel.BOOK,
    chapterSegmentId = null,
    chapterOrder = null,
    chapterLabel = "",
    evidenceSegmentId = null,
    type = QuestionType.MAIN_IDEA,
    sourceCharStart = null,
    sourceCharEnd = null,
    selectedIndex = 1,
    isCorrect = false,
    responseMillis = 12_004L,
    answeredAt = DELIVERED_AT,
)

/** Trozos de español realista con los que se arman enunciados, opciones y títulos. */
private val SPANISH = listOf(
    "¿Por qué",
    "el niño",
    "«la cigüeña»",
    "—dijo—",
    "¡Ánimo!",
    "3,14",
    "año",
    "pingüino",
    "\"comillas\"",
    " espacio inicial",
    "",
)

private val ITEMS: Arb<BookQuizItemRecord> = arbitrary { rs ->
    val random = rs.random

    fun phrase(): String = List(random.nextInt(0, 6)) { SPANISH.random(random) }.joinToString(" ")

    fun <T> maybe(value: T): T? = value.takeIf { random.nextBoolean() }

    fun instant(): Instant = Instant.ofEpochSecond(
        random.nextLong(1_700_000_000L, 1_900_000_000L),
        random.nextLong(0L, 1_000_000_000L),
    )

    val start = random.nextInt(0, 2_000)
    BookQuizItemRecord(
        quizId = "bq${random.nextInt(0, 100)}",
        orderIndex = random.nextInt(0, 15),
        questionId = "q-${random.nextInt()}",
        questionSetId = "qs-${random.nextInt()}",
        level = SummaryLevel.entries.random(random),
        chapterSegmentId = maybe("seg-ch${random.nextInt(0, 40)}"),
        chapterOrder = maybe(random.nextInt(0, 40)),
        chapterLabel = phrase(),
        evidenceSegmentId = maybe("seg-${random.nextInt(0, 400)}"),
        type = QuestionType.entries.random(random),
        stem = phrase(),
        options = List(4) { phrase() },
        optionOrder = listOf(0, 1, 2, 3).shuffled(random),
        correctIndex = random.nextInt(0, 4),
        sourceCharStart = maybe(start),
        sourceCharEnd = maybe(start + random.nextInt(1, 300)),
        selectedIndex = maybe(random.nextInt(0, 4)),
        isCorrect = maybe(random.nextBoolean()),
        responseMillis = maybe(random.nextLong(0L, 600_000L)),
        answeredAt = maybe(instant()),
    )
}
