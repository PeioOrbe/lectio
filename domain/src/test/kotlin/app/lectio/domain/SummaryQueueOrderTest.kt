package app.lectio.domain

import app.lectio.core.model.SummaryLevel
import app.lectio.core.model.SummaryLevel.BOOK
import app.lectio.core.model.SummaryLevel.CHAPTER
import app.lectio.core.model.SummaryLevel.CHUNK
import app.lectio.core.model.SummaryStatus
import app.lectio.core.model.TextSummaryRecord
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.shuffle
import io.kotest.property.checkAll
import java.time.Instant

/**
 * El orden de la cola del modelo del PC (`SummaryQueueOrder`, docs/10 §148b): por texto, el que espera
 * desde antes; dentro de un texto, trozos, capítulos y libro, cada nivel por su orden. Es el de las
 * dependencias —un trozo necesita el resumen del anterior y un capítulo los de sus trozos—, no el de
 * llegada.
 */
class SummaryQueueOrderTest : StringSpec({

    val t0 = Instant.parse("2026-09-30T10:00:00Z")

    @Suppress("LongParameterList") // cada campo que un test cambia, con su valor neutro
    fun pending(
        textId: String,
        level: SummaryLevel,
        orderIndex: Int,
        enqueuedMinute: Long,
        status: SummaryStatus = SummaryStatus.PENDING,
        lastError: String? = null,
        attemptMinute: Long? = null,
    ) = TextSummaryRecord(
        id = SummaryPlanner.idOf(textId, level, orderIndex),
        textId = textId,
        level = level,
        segmentId = if (level == BOOK) null else "$textId-$level-$orderIndex",
        orderIndex = orderIndex,
        segmentHash = "hash-$textId-$level-$orderIndex",
        status = status,
        attempts = 0,
        lastError = lastError,
        summary = null,
        model = null,
        promptVersion = null,
        enqueuedAt = t0.plusSeconds(enqueuedMinute * 60),
        lastAttemptAt = attemptMinute?.let { t0.plusSeconds(it * 60) },
        completedAt = null,
        questionSetId = null,
    )

    /** Saca la cola entera pidiendo la siguiente y quitándola, como hace la pasada al cerrar cada fila. */
    fun drain(rows: List<TextSummaryRecord>): List<String> {
        val left = rows.toMutableList()
        return generateSequence { SummaryQueueOrder.next(left, emptySet())?.also { left.remove(it) } }
            .map { it.id }
            .toList()
    }

    "el texto con la pendiente más antigua va primero, aunque otro tenga unidades de nivel más bajo" {
        val rows = listOf(pending("b", CHUNK, 0, enqueuedMinute = 5), pending("a", BOOK, 0, enqueuedMinute = 1))

        SummaryQueueOrder.next(rows, emptySet())?.id shouldBe "a/BOOK/0"
    }

    "a igual antigüedad, por el id del texto" {
        val rows = listOf(pending("b", CHUNK, 0, enqueuedMinute = 1), pending("a", CHUNK, 3, enqueuedMinute = 1))

        SummaryQueueOrder.next(rows, emptySet())?.id shouldBe "a/CHUNK/3"
    }

    "dentro de un texto, los trozos antes que los capítulos y los capítulos antes que el libro" {
        val rows = listOf(
            pending("a", BOOK, 0, enqueuedMinute = 0),
            pending("a", CHAPTER, 0, enqueuedMinute = 0),
            pending("a", CHUNK, 9, enqueuedMinute = 0),
        )

        drain(rows) shouldContainExactly listOf("a/CHUNK/9", "a/CHAPTER/0", "a/BOOK/0")
    }

    "el trozo 4 va antes que el 5 aunque el 4 se encolara después: el 5 necesita su resumen" {
        val rows = listOf(pending("a", CHUNK, 5, enqueuedMinute = 1), pending("a", CHUNK, 4, enqueuedMinute = 9))

        SummaryQueueOrder.next(rows, emptySet())?.id shouldBe "a/CHUNK/4"
    }

    "skipTextIds salta ese texto entero y sigue con el siguiente" {
        val rows = listOf(pending("a", CHUNK, 0, enqueuedMinute = 0), pending("b", CHUNK, 0, enqueuedMinute = 5))

        SummaryQueueOrder.next(rows, setOf("a"))?.id shouldBe "b/CHUNK/0"
        SummaryQueueOrder.next(rows, setOf("a", "b")).shouldBeNull()
    }

    "sin pendientes no hay siguiente, y una fila que ya no es PENDING no se vuelve a pedir" {
        SummaryQueueOrder.next(emptyList(), emptySet()).shouldBeNull()

        val closed = listOf(
            pending("a", CHUNK, 0, enqueuedMinute = 0, status = SummaryStatus.DONE),
            pending("a", CHUNK, 1, enqueuedMinute = 0, status = SummaryStatus.FAILED),
            pending("b", CHUNK, 0, enqueuedMinute = 7),
        )
        SummaryQueueOrder.next(closed, emptySet())?.id shouldBe "b/CHUNK/0"
    }

    "una fila cerrada no cuenta para la antigüedad de su texto" {
        val rows = listOf(
            pending("a", CHUNK, 0, enqueuedMinute = 0, status = SummaryStatus.DONE),
            pending("a", CHUNK, 1, enqueuedMinute = 8),
            pending("b", CHUNK, 0, enqueuedMinute = 4),
        )

        SummaryQueueOrder.next(rows, emptySet())?.id shouldBe "b/CHUNK/0"
    }

    "R1: un texto cuyo último intento acabó en SERVER_ERROR va detrás, aunque espere desde antes" {
        // sin esto su texto tendría siempre la pendiente más antigua, y como SERVER_ERROR no gasta intentos,
        // una sola unidad que el PC no sabe atender pararía la cola de todos los libros
        val rows = listOf(
            pending("a", CHUNK, 0, enqueuedMinute = 0, lastError = "SERVER_ERROR: HTTP 500", attemptMinute = 30),
            pending("a", CHUNK, 1, enqueuedMinute = 0),
            pending("b", CHUNK, 0, enqueuedMinute = 9),
        )

        drain(rows) shouldContainExactly listOf("b/CHUNK/0", "a/CHUNK/0", "a/CHUNK/1")
    }

    "R1: entre dos textos relegados va antes el que falló hace más tiempo, y dentro de cada uno, su orden" {
        val rows = listOf(
            pending("a", CHUNK, 0, enqueuedMinute = 0, lastError = "SERVER_ERROR: TIMEOUT", attemptMinute = 50),
            pending("b", CHUNK, 1, enqueuedMinute = 5),
            pending("b", CHUNK, 0, enqueuedMinute = 5, lastError = "SERVER_ERROR: HTTP 503", attemptMinute = 40),
        )

        drain(rows) shouldContainExactly listOf("b/CHUNK/0", "b/CHUNK/1", "a/CHUNK/0")
    }

    "R1: solo relega el ÚLTIMO intento del texto, y solo si acabó en SERVER_ERROR" {
        val otherwise = listOf(
            "un SERVER_ERROR viejo seguido de otro motivo" to listOf(
                pending("a", CHUNK, 0, enqueuedMinute = 0, lastError = "SERVER_ERROR: HTTP 500", attemptMinute = 10),
                pending("a", CHUNK, 1, enqueuedMinute = 0, lastError = "UNREACHABLE: TIMEOUT", attemptMinute = 20),
            ),
            "un error del PC que no es SERVER_ERROR" to listOf(
                pending("a", CHUNK, 0, enqueuedMinute = 0, lastError = "MODEL_MISSING: qwen3.5:9b", attemptMinute = 10),
            ),
            "un detalle que dice SERVER_ERROR sin serlo" to listOf(
                pending("a", CHUNK, 0, enqueuedMinute = 0, lastError = "UNUSABLE: SERVER_ERROR", attemptMinute = 10),
            ),
        )
        otherwise.forEach { (why, rows) ->
            withClue(why) {
                val next = SummaryQueueOrder.next(rows + pending("b", CHUNK, 0, enqueuedMinute = 9), emptySet())
                next?.textId shouldBe "a"
            }
        }
    }

    "el orden no depende de cómo lleguen las filas, y cada texto va por su pendiente más antigua" {
        val rows = listOf(
            pending("b", CHUNK, 0, enqueuedMinute = 2),
            pending("b", CHUNK, 1, enqueuedMinute = 2),
            pending("a", CHUNK, 1, enqueuedMinute = 3),
            pending("a", CHUNK, 0, enqueuedMinute = 1),
            pending("a", CHAPTER, 0, enqueuedMinute = 4),
            pending("a", BOOK, 0, enqueuedMinute = 5),
            pending("c", CHUNK, 0, enqueuedMinute = 0),
        )
        // «c» espera desde el minuto 0 y «a» desde el 1; cerrado a/CHUNK/0, lo más antiguo de «a» pasa a ser
        // el minuto 3, y «b», que espera desde el 2, va antes que el resto de «a»
        val expected = listOf(
            "c/CHUNK/0",
            "a/CHUNK/0",
            "b/CHUNK/0",
            "b/CHUNK/1",
            "a/CHUNK/1",
            "a/CHAPTER/0",
            "a/BOOK/0",
        )

        checkAll(PropTestConfig(seed = 20_260_930, iterations = 100), Arb.shuffle(rows)) { shuffled ->
            drain(shuffled) shouldContainExactly expected
        }
    }
})
