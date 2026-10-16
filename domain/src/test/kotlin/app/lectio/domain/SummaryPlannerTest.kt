package app.lectio.domain

import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SummaryLevel
import app.lectio.core.model.SummaryLevel.BOOK
import app.lectio.core.model.SummaryLevel.CHAPTER
import app.lectio.core.model.SummaryLevel.CHUNK
import app.lectio.core.model.SummaryStatus
import app.lectio.core.model.SummaryStatus.DONE
import app.lectio.core.model.SummaryStatus.FAILED
import app.lectio.core.model.SummaryStatus.PENDING
import app.lectio.core.model.TextSummaryRecord
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.qgen.api.DigestPart
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

/**
 * Qué se encola y con qué se pide (`SummaryPlanner`, docs/10 §145–§148b). La regla que lo gobierna es
 * la del encargo, literal: un capítulo se resume cuando **todos** sus trozos están leídos y resumidos
 * —con fila terminal y al menos una DONE—, y el libro cuando lo están todas sus unidades. Un trozo sin
 * leer bloquea su capítulo, y eso está decidido (decisiones de la fase 9), no es un fallo.
 */
class SummaryPlannerTest : StringSpec({

    val now = Instant.parse("2026-09-30T10:00:00Z")
    val text = TestRecords.text("t")

    fun chapter(
        index: Int,
        start: Int,
        end: Int,
        label: String,
    ) = TestRecords.segment("c$index", "t", SegmentKind.CHAPTER, index, start, end, label)

    /** El trozo [index], de 100 caracteres: [100·index, 100·index + 100). */
    fun chunk(index: Int) =
        TestRecords.segment("k$index", "t", SegmentKind.CHUNK, index, index * 100, (index + 1) * 100)

    /** Dos capítulos de dos trozos: «Uno» con k0 y k1, y uno sin título con k2 y k3. */
    val book = BookOutline(listOf(chapter(0, 0, 200, "Uno"), chapter(1, 200, 400, "")), (0..3).map(::chunk))

    /** Los mismos cuatro trozos, sin títulos. */
    val flat = BookOutline(emptyList(), (0..3).map(::chunk))

    fun row(
        level: SummaryLevel,
        orderIndex: Int,
        status: SummaryStatus,
    ) = TextSummaryRecord(
        id = SummaryPlanner.idOf("t", level, orderIndex),
        textId = "t",
        level = level,
        segmentId = when (level) {
            CHUNK -> "k$orderIndex"
            CHAPTER -> "c$orderIndex"
            BOOK -> null
        },
        orderIndex = orderIndex,
        segmentHash = "hash-$level-$orderIndex",
        status = status,
        attempts = if (status == FAILED) 3 else 0,
        lastError = if (status == FAILED) "TOO_LONG: 5000/2944" else null,
        summary = if (status == DONE) "resumen de $level $orderIndex" else null,
        model = if (status == DONE) "qwen3.5:9b" else null,
        promptVersion = if (status == DONE) "ollama-p1" else null,
        enqueuedAt = now.minusSeconds(3_600),
        lastAttemptAt = null,
        completedAt = null,
        questionSetId = null,
    )

    fun done(
        level: SummaryLevel,
        vararg orders: Int,
    ) = orders.map { row(level, it, DONE) }

    fun missing(
        outline: BookOutline,
        completed: Set<String>,
        existing: List<TextSummaryRecord>,
    ) = SummaryPlanner.missingRows(text, outline, completed, existing, now)

    fun List<TextSummaryRecord>.ids() = map { it.id }

    val allRead = setOf("k0", "k1", "k2", "k3")

    "solo los trozos leídos enteros reciben fila: PENDING, sin intentos, con su segmento y su hash" {
        val rows = missing(book, setOf("k0", "k2"), emptyList())

        rows.ids() shouldContainExactly listOf("t/CHUNK/0", "t/CHUNK/2")
        rows.forEach {
            it.status shouldBe PENDING
            it.attempts shouldBe 0
            it.enqueuedAt shouldBe now
            it.segmentId shouldBe "k${it.orderIndex}"
            it.segmentHash shouldBe "hash-k${it.orderIndex}"
            it.lastError.shouldBeNull()
            it.summary.shouldBeNull()
            it.model.shouldBeNull()
            it.promptVersion.shouldBeNull()
            it.lastAttemptAt.shouldBeNull()
            it.completedAt.shouldBeNull()
            it.questionSetId.shouldBeNull()
        }
    }

    "los ids son deterministas: el texto, el nivel por su nombre y el orden" {
        SummaryPlanner.idOf("t", CHUNK, 3) shouldBe "t/CHUNK/3"
        SummaryPlanner.idOf("t", CHAPTER, 1) shouldBe "t/CHAPTER/1"
        SummaryPlanner.idOf("t", BOOK, 0) shouldBe "t/BOOK/0"
        missing(book, allRead, emptyList()) shouldBe missing(book, allRead, emptyList())
    }

    "un texto curado, reservado para la línea base o la transferencia, o quitado, no recibe ninguna" {
        val reserved = listOf(
            "curado" to TestRecords.text("t", curated = true),
            "línea base" to text.copy(reservedFor = CorpusReservation.BASELINE.name),
            "transferencia" to text.copy(reservedFor = CorpusReservation.TRANSFER.name),
            "quitado" to TestRecords.text("t", removedAt = now),
        )
        reserved.forEach { (why, excluded) ->
            withClue(why) {
                SummaryPlanner.isEligible(excluded).shouldBeFalse()
                SummaryPlanner.missingRows(excluded, book, allRead, emptyList(), now).shouldBeEmpty()
            }
        }
        withClue("sin reserva, o de antes de que se preguntara, es un texto propio") {
            SummaryPlanner.isEligible(text.copy(reservedFor = ImportProvenance.NO_RESERVATION)).shouldBeTrue()
            SummaryPlanner.isEligible(text.copy(reservedFor = ImportProvenance.UNKNOWN)).shouldBeTrue()
        }
    }

    "el capítulo no se encola con un trozo sin leer" {
        val rows = missing(book, setOf("k0"), done(CHUNK, 0))

        rows.shouldBeEmpty()
    }

    "ni con un trozo todavía PENDING" {
        val rows = missing(book, setOf("k0", "k1"), done(CHUNK, 0) + row(CHUNK, 1, PENDING))

        rows.shouldBeEmpty()
    }

    "ni con un trozo encolado en la misma llamada, que nace PENDING" {
        val rows = missing(book, setOf("k0", "k1"), done(CHUNK, 0))

        rows.ids() shouldContainExactly listOf("t/CHUNK/1")
    }

    "sí con todos sus trozos terminales y uno DONE: un trozo fallido no bloquea su capítulo" {
        val rows = missing(book, setOf("k0", "k1"), done(CHUNK, 0) + row(CHUNK, 1, FAILED))

        rows shouldHaveSize 1
        val chapter = rows.single()
        chapter.id shouldBe "t/CHAPTER/0"
        chapter.level shouldBe CHAPTER
        chapter.segmentId shouldBe "c0"
        chapter.orderIndex shouldBe 0
        chapter.segmentHash shouldBe "hash-c0"
        chapter.status shouldBe PENDING
    }

    "pero no si fallaron todos: no hay nada con qué resumirlo" {
        val rows = missing(book, setOf("k0", "k1"), listOf(row(CHUNK, 0, FAILED), row(CHUNK, 1, FAILED)))

        rows.shouldBeEmpty()
    }

    "sin nivel de capítulo nunca hay filas CHAPTER, tampoco con un solo capítulo" {
        val single = BookOutline(listOf(chapter(0, 0, 400, "Único")), (0..3).map(::chunk))

        listOf(flat, single).forEach { outline ->
            val rows = missing(outline, allRead, done(CHUNK, 0, 1, 2, 3))
            rows.none { it.level == CHAPTER }.shouldBeTrue()
            rows.ids() shouldContainExactly listOf("t/BOOK/0")
        }
    }

    "el libro se encola cuando sus capítulos son terminales, con el hash del texto y sin segmento" {
        val chunks = done(CHUNK, 0, 1, 2, 3)

        withClue("un capítulo sin fila todavía: se encola él, y el libro espera") {
            missing(book, allRead, chunks + done(CHAPTER, 0)).ids() shouldContainExactly listOf("t/CHAPTER/1")
        }
        withClue("un capítulo PENDING: el libro espera") {
            missing(book, allRead, chunks + done(CHAPTER, 0) + row(CHAPTER, 1, PENDING)).shouldBeEmpty()
        }

        val rows = missing(book, allRead, chunks + done(CHAPTER, 0) + row(CHAPTER, 1, FAILED))
        rows shouldHaveSize 1
        val whole = rows.single()
        whole.id shouldBe "t/BOOK/0"
        whole.level shouldBe BOOK
        whole.segmentId.shouldBeNull()
        whole.orderIndex shouldBe 0
        whole.segmentHash shouldBe text.contentHash
        whole.status shouldBe PENDING
    }

    "sin capítulos, el libro se encola cuando lo son los trozos" {
        missing(flat, allRead, done(CHUNK, 0, 1, 2) + row(CHUNK, 3, PENDING)).shouldBeEmpty()

        missing(flat, allRead, done(CHUNK, 0, 1, 2) + row(CHUNK, 3, FAILED)).ids() shouldContainExactly
            listOf("t/BOOK/0")
    }

    "un trozo sin leer bloquea también el libro" {
        missing(flat, setOf("k0", "k1", "k2"), done(CHUNK, 0, 1, 2)).shouldBeEmpty()
    }

    "un texto de un solo trozo solo tiene preguntas de trozo" {
        val one = BookOutline(emptyList(), listOf(chunk(0)))

        missing(one, setOf("k0"), emptyList()).ids() shouldContainExactly listOf("t/CHUNK/0")
        missing(one, setOf("k0"), done(CHUNK, 0)).shouldBeEmpty()
    }

    "una fila existente no se duplica, esté como esté: lo enviado no se reenvía y FAILED es final" {
        val existing = listOf(row(CHUNK, 0, DONE), row(CHUNK, 1, FAILED), row(CHUNK, 2, PENDING))

        missing(book, allRead, existing).ids() shouldContainExactly listOf("t/CHUNK/3", "t/CHAPTER/0")
        val everything = done(CHUNK, 0, 1, 2, 3) + done(CHAPTER, 0, 1) + done(BOOK, 0)
        missing(book, allRead, everything).shouldBeEmpty()
    }

    "las filas de otro texto no cuentan" {
        val other = row(CHUNK, 0, DONE).copy(id = SummaryPlanner.idOf("otro", CHUNK, 0), textId = "otro")

        missing(book, setOf("k0"), listOf(other)).ids() shouldContainExactly listOf("t/CHUNK/0")
    }

    "de principio a fin: trozos, luego capítulos, luego el libro, cada uno cuando le toca" {
        val first = missing(book, allRead, emptyList())
        first.map { it.level }.distinct() shouldContainExactly listOf(CHUNK)
        first shouldHaveSize 4

        val chunksDone = first.map { it.copy(status = DONE, summary = "r") }
        val second = missing(book, allRead, chunksDone)
        second.ids() shouldContainExactly listOf("t/CHAPTER/0", "t/CHAPTER/1")

        val chaptersDone = second.map { it.copy(status = DONE, summary = "r") }
        missing(book, allRead, chunksDone + chaptersDone).ids() shouldContainExactly listOf("t/BOOK/0")
    }

    // --- el contexto de un trozo y las partes de un capítulo o del libro ---

    /** «A» con k0 y k1; «B» con k2 a k7. */
    val long = BookOutline(listOf(chapter(0, 0, 200, "A"), chapter(1, 200, 800, "B")), (0..7).map(::chunk))
    val history = done(CHUNK, 0, 1, 2) + row(CHUNK, 3, FAILED) + done(CHUNK, 4, 5, 6) + row(CHUNK, 7, PENDING)

    "previousSummaries: las DONE anteriores del mismo capítulo, tres como mucho y de la más antigua a la última" {
        SummaryPlanner.previousSummaries(row(CHUNK, 7, PENDING), long, history) shouldContainExactly
            listOf("resumen de CHUNK 4", "resumen de CHUNK 5", "resumen de CHUNK 6")
        withClue("el 3 falló y deja un hueco; los del capítulo A son otra historia") {
            SummaryPlanner.previousSummaries(row(CHUNK, 4, PENDING), long, history) shouldContainExactly
                listOf("resumen de CHUNK 2")
        }
        withClue("el primero de su capítulo no lleva ninguno") {
            SummaryPlanner.previousSummaries(row(CHUNK, 2, PENDING), long, history).shouldBeEmpty()
        }
        withClue("uno posterior DONE no es «lo anterior»") {
            SummaryPlanner.previousSummaries(row(CHUNK, 5, PENDING), long, history) shouldContainExactly
                listOf("resumen de CHUNK 2", "resumen de CHUNK 4")
        }
    }

    "previousSummaries sin capítulos: los del texto entero, con el mismo tope" {
        val all = done(CHUNK, 0, 1, 2)

        SummaryPlanner.previousSummaries(row(CHUNK, 3, PENDING), flat, all) shouldContainExactly
            listOf("resumen de CHUNK 0", "resumen de CHUNK 1", "resumen de CHUNK 2")
        SummaryPlanner.MAX_PREVIOUS_SUMMARIES shouldBe 3
    }

    "previousSummaries es solo de trozos" {
        shouldThrow<IllegalArgumentException> {
            SummaryPlanner.previousSummaries(row(CHAPTER, 0, PENDING), book, history)
        }
    }

    "partsOf de un capítulo: los resúmenes de sus trozos DONE, «Parte n» por su posición en el capítulo" {
        SummaryPlanner.partsOf(row(CHAPTER, 1, PENDING), long, history) shouldContainExactly listOf(
            DigestPart("Parte 1", "resumen de CHUNK 2"),
            DigestPart("Parte 3", "resumen de CHUNK 4"),
            DigestPart("Parte 4", "resumen de CHUNK 5"),
            DigestPart("Parte 5", "resumen de CHUNK 6"),
        )
    }

    "partsOf del libro usa los capítulos, con su título o «Capítulo n», y salta los fallidos" {
        val rows = done(CHUNK, 0, 1, 2, 3) + done(CHAPTER, 0, 1) + row(BOOK, 0, PENDING)

        SummaryPlanner.partsOf(row(BOOK, 0, PENDING), book, rows) shouldContainExactly listOf(
            DigestPart("Uno", "resumen de CHAPTER 0"),
            DigestPart("Capítulo 2", "resumen de CHAPTER 1"),
        )
        val oneFailed = done(CHUNK, 0, 1, 2, 3) + done(CHAPTER, 0) + row(CHAPTER, 1, FAILED)
        SummaryPlanner.partsOf(row(BOOK, 0, PENDING), book, oneFailed) shouldContainExactly
            listOf(DigestPart("Uno", "resumen de CHAPTER 0"))
    }

    "partsOf del libro sin capítulos usa los trozos" {
        val rows = done(CHUNK, 0) + row(CHUNK, 1, FAILED) + done(CHUNK, 2, 3)

        SummaryPlanner.partsOf(row(BOOK, 0, PENDING), flat, rows) shouldContainExactly listOf(
            DigestPart("Parte 1", "resumen de CHUNK 0"),
            DigestPart("Parte 3", "resumen de CHUNK 2"),
            DigestPart("Parte 4", "resumen de CHUNK 3"),
        )
    }

    "partsOf sin ninguna parte DONE es vacío: no hay nada que resumir" {
        SummaryPlanner.partsOf(row(CHAPTER, 0, PENDING), book, listOf(row(CHUNK, 0, FAILED))).shouldBeEmpty()
    }

    "partsOf no es de trozos: un trozo se resume desde su cuerpo" {
        shouldThrow<IllegalArgumentException> { SummaryPlanner.partsOf(row(CHUNK, 0, PENDING), book, history) }
    }
})
