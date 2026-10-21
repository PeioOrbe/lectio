package app.lectio.data.export

import app.lectio.core.model.BookQuizItemRecord
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain

/**
 * `book_quizzes.csv` y `book_quiz_items.csv`: el cuestionario del libro en el paquete (fase 9).
 *
 * Lo que se vigila es lo que un fichero de datos puede decir mal sin que nadie lo note: que una pregunta
 * **sin corregir** salga como fallada, que una **en blanco** salga como sin corregir, y que una opción se
 * pierda por el camino y desplace el sentido de `correct_index`.
 */
class BookQuizCsvTest : StringSpec({

    /** La celda de [columna] en la fila de [item], buscada por el nombre y no por la posición. */
    fun celda(
        item: BookQuizItemRecord,
        columna: String,
    ): String = BookQuizItemCsv.row(item)[BookQuizItemCsv.HEADER.indexOf(columna)]

    val respuesta = listOf("selected_index", "is_correct", "response_millis", "answered_at")

    "una pregunta sin corregir deja vacías sus cuatro columnas de respuesta, que no es un fallo" {
        // Es la de un cuestionario que no se entregó. Un 0 en `is_correct` la sumaría como fallada.
        val sinCorregir = FullExport.answeredItem().copy(
            selectedIndex = null,
            isCorrect = null,
            responseMillis = null,
            answeredAt = null,
        )

        respuesta.map { celda(sinCorregir, it) } shouldBe listOf("", "", "", "")
    }

    "una en blanco corregida deja vacía la elegida y pone is_correct a 0: no es lo mismo que sin corregir" {
        val enBlanco = FullExport.blankItem()

        celda(enBlanco, "selected_index") shouldBe ""
        celda(enBlanco, "is_correct") shouldBe "0"
        withClue("y lleva su tiempo y su instante, aunque el tiempo sea cero") {
            celda(enBlanco, "response_millis") shouldBe "0"
            celda(enBlanco, "answered_at") shouldBe "2026-09-28T11:28:20Z"
        }
    }

    "una respondida lleva la elegida y el veredicto, en el orden en que se enseñó" {
        val respondida = FullExport.answeredItem()

        respuesta.map { celda(respondida, it) } shouldBe listOf("1", "1", "5300", "2026-09-28T11:28:20Z")
        withClue("la correcta es la de la posición enseñada, no la de la pregunta original") {
            celda(respondida, "correct_index") shouldBe "1"
            celda(respondida, "option_1") shouldBe "Por la Luna"
        }
    }

    "las opciones van en el orden enseñado, con option_4 vacía, y la permutación en una celda sin comillas" {
        val fila = BookQuizItemCsv.row(FullExport.answeredItem())
        val opciones = (0..4).map { fila[BookQuizItemCsv.HEADER.indexOf("option_$it")] }

        opciones shouldBe listOf("Por los ríos", "Por la Luna", "Por el viento", "Por la sal", "")
        celda(FullExport.answeredItem(), "option_order") shouldBe "3|0|1|2"
        withClue("el `|` no es especial para CSV: la celda no se entrecomilla, como la de los modelos") {
            Csv.cell(celda(FullExport.answeredItem(), "option_order")) shouldNotContain "\""
        }
    }

    "una pregunta con más opciones de las que caben hace fallar la exportación en vez de perderlas" {
        val seis = FullExport.answeredItem().copy(
            options = listOf("a", "b", "c", "d", "e", "f"),
            optionOrder = listOf(0, 1, 2, 3, 4, 5),
        )

        val error = shouldThrow<IllegalArgumentException> { BookQuizItemCsv.file(listOf(seis)) }

        error.message.orEmpty() shouldContain "se perderían sin avisar"
    }

    "las columnas de las opciones son las mismas que las de questions.csv" {
        // Cinco, porque es lo que docs/10 §75 llegó a poner sobre la mesa: con otra cuenta, quien una los
        // dos ficheros leería una opción en la columna de otra.
        BookQuizItemCsv.HEADER.count { it.startsWith("option_") && it != "option_order" } shouldBe
            QuestionCsv.MAX_OPTIONS
        QuestionCsv.HEADER.filter { it.startsWith("option_") && it != "option_count" } shouldBe
            BookQuizItemCsv.HEADER.filter { it.startsWith("option_") && it != "option_order" }
    }

    "un capítulo sin título y una pregunta sin evidencia dejan sus celdas vacías" {
        // `chapter_label` vacío es «sin título», no «no se sabe»; los offsets vacíos, que la pregunta se
        // escribió con resúmenes y no tiene pasaje.
        val deCapitulo = FullExport.blankItem()

        celda(deCapitulo, "chapter_label") shouldBe ""
        celda(deCapitulo, "evidence_segment_id") shouldBe ""
        celda(deCapitulo, "source_char_start") shouldBe ""
        celda(deCapitulo, "level") shouldBe "CHAPTER"
    }

    "el cuestionario sin entregar deja completed_at vacío, y el alcance congelado va entero" {
        val entregado = FullExport.bookQuiz()
        val sinEntregar = entregado.copy(completedAt = null)

        BookQuizCsv.row(entregado) shouldBe listOf(
            "bq1", "t1", "1234567890123", "book_quiz_v1", "2026-09-28T11:23:20Z", "2026-09-28T11:28:20Z",
            "0", "1", "2", "0", "BOOK", "",
        )
        BookQuizCsv.row(sinEntregar)[BookQuizCsv.HEADER.indexOf("completed_at")] shouldBe ""
    }

    "el alcance de la v12 va en dos columnas AL FINAL: uno del libro sin capítulo, uno de capítulo con el suyo" {
        // Al final para no mover ninguna de las que ya leen los scripts por posición (G595). Y el capítulo
        // vacío en uno del libro es «no pregunta por ningún capítulo», no un dato que falte.
        BookQuizCsv.HEADER.takeLast(2) shouldBe listOf("scope", "chapter_segment_id")
        BookQuizCsv.HEADER.indexOf("chunks_pending") shouldBe 9

        BookQuizCsv.row(FullExport.bookQuiz()).takeLast(2) shouldBe listOf("BOOK", "")
        BookQuizCsv.row(FullExport.chapterQuiz()).takeLast(2) shouldBe listOf("CHAPTER", "t1-c0")
    }

    "los dos ficheros caben en su cabecera, con una fila por cuestionario y por pregunta" {
        val cuestionarios = BookQuizCsv.file(listOf(FullExport.bookQuiz(), FullExport.chapterQuiz()))
        val preguntas = BookQuizItemCsv.file(listOf(FullExport.answeredItem(), FullExport.blankItem()))

        cuestionarios.lines().first() shouldBe BookQuizCsv.HEADER.joinToString(",")
        cuestionarios.trimEnd('\n').lines().size shouldBe 3
        preguntas.lines().first() shouldBe BookQuizItemCsv.HEADER.joinToString(",")
        preguntas.trimEnd('\n').lines().size shouldBe 3
    }
})
