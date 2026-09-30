package app.lectio.domain

import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextSegmentRecord
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlin.random.Random

/**
 * Cómo se reparte un libro en unidades para la cola del modelo del PC (`BookOutline`, docs/10 §148b):
 * en qué capítulo cae cada trozo y qué niveles de resumen existen. El nivel de capítulo pide dos
 * capítulos y el de libro dos unidades, para no preguntar dos veces lo mismo.
 */
class BookOutlineTest : StringSpec({

    fun chapter(
        index: Int,
        start: Int,
        end: Int,
        label: String = "Capítulo $index",
    ) = TestRecords.segment("c$index", "t", SegmentKind.CHAPTER, index, start, end, label)

    fun chunk(
        index: Int,
        start: Int,
        end: Int,
    ) = TestRecords.segment("k$index", "t", SegmentKind.CHUNK, index, start, end)

    /** Tres capítulos —[0, 100), [100, 250) y [250, 400)— con dos, uno y dos trozos. */
    val chapters = listOf(chapter(0, 0, 100, "Uno"), chapter(1, 100, 250, "Dos"), chapter(2, 250, 400, "Tres"))
    val chunks = listOf(
        chunk(0, 0, 50),
        chunk(1, 50, 100),
        chunk(2, 100, 250),
        chunk(3, 250, 320),
        chunk(4, 320, 400),
    )

    fun List<TextSegmentRecord>.ids() = map { it.id }

    "con tres capítulos, cada trozo cae en el suyo y hay nivel de capítulo y de libro" {
        val outline = BookOutline(chapters, chunks)

        outline.hasChapterLevel.shouldBeTrue()
        outline.hasBookLevel.shouldBeTrue()
        chunks.map(outline::chapterIndexOf) shouldContainExactly listOf(0, 0, 1, 2, 2)
        outline.chunksOfChapter(0).ids() shouldContainExactly listOf("k0", "k1")
        outline.chunksOfChapter(1).ids() shouldContainExactly listOf("k2")
        outline.chunksOfChapter(2).ids() shouldContainExactly listOf("k3", "k4")
        outline.chapterLabel(2) shouldBe "Tres"
    }

    "un trozo que empieza justo donde acaba un capítulo es del siguiente" {
        val outline = BookOutline(chapters, chunks)

        outline.chapterIndexOf(chunk(9, 100, 120)) shouldBe 1
        outline.chapterIndexOf(chunk(9, 99, 100)) shouldBe 0
    }

    "sin capítulos no hay nivel de capítulo: todos los trozos son del 0 y sin etiqueta" {
        val outline = BookOutline(emptyList(), chunks)

        outline.hasChapterLevel.shouldBeFalse()
        outline.hasBookLevel.shouldBeTrue()
        chunks.map(outline::chapterIndexOf) shouldContainExactly List(chunks.size) { 0 }
        outline.chunksOfChapter(0).ids() shouldContainExactly chunks.ids()
        outline.chunksOfChapter(1).shouldBeEmpty()
        outline.chapterLabel(0) shouldBe ""
    }

    "con un solo capítulo tampoco: el capítulo sería el libro, y el libro sale de los trozos" {
        val outline = BookOutline(listOf(chapter(0, 0, 400, "Único")), chunks)

        outline.hasChapterLevel.shouldBeFalse()
        outline.hasBookLevel.shouldBeTrue()
        outline.chapterIndexOf(chunks.last()) shouldBe 0
        outline.chunksOfChapter(0).ids() shouldContainExactly chunks.ids()
        withClue("sin nivel de capítulo la etiqueta es la de «sin títulos», aunque el capítulo tenga una") {
            outline.chapterLabel(0) shouldBe ""
        }
    }

    "un texto de un solo trozo no tiene nivel de libro; dos capítulos de un trozo cada uno, sí" {
        BookOutline(emptyList(), listOf(chunk(0, 0, 400))).hasBookLevel.shouldBeFalse()
        BookOutline(listOf(chapter(0, 0, 400)), listOf(chunk(0, 0, 400))).hasBookLevel.shouldBeFalse()

        val twoChapters = BookOutline(
            listOf(chapter(0, 0, 200), chapter(1, 200, 400)),
            listOf(chunk(0, 0, 200), chunk(1, 200, 400)),
        )
        twoChapters.hasChapterLevel.shouldBeTrue()
        twoChapters.hasBookLevel.shouldBeTrue()
    }

    "ordena capítulos y trozos por orderIndex aunque lleguen desordenados" {
        val outline = BookOutline(chapters.reversed(), chunks.shuffled(Random(20_260_930)))

        outline.chapters.ids() shouldContainExactly listOf("c0", "c1", "c2")
        outline.chunks.ids() shouldContainExactly chunks.ids()
        outline.chunksOfChapter(2).ids() shouldContainExactly listOf("k3", "k4")
    }

    "un trozo fuera de todo capítulo no se mete en ninguno: ni espera ni se le espera" {
        // el primer capítulo empieza en 10 y el trozo 0 va de 0 a 10: SegmentPlanner no lo deja pasar
        val outline = BookOutline(
            chapters = listOf(chapter(0, 10, 100), chapter(1, 100, 200)),
            chunks = listOf(chunk(0, 0, 10), chunk(1, 10, 100)),
        )

        outline.chapterIndexOf(outline.chunks.first()) shouldBe BookOutline.NO_CHAPTER
        outline.chunksOfChapter(0).ids() shouldContainExactly listOf("k1")
        outline.chunksOfChapter(BookOutline.NO_CHAPTER).ids() shouldContainExactly listOf("k0")
        outline.chapterLabel(BookOutline.NO_CHAPTER) shouldBe ""
    }

    "of separa los segmentos de un texto por su tipo" {
        val outline = BookOutline.of((chunks + chapters).shuffled(Random(7)))

        outline.chapters.ids() shouldContainExactly listOf("c0", "c1", "c2")
        outline.chunks.ids() shouldContainExactly chunks.ids()
    }

    "un trozo en la lista de capítulos, o al revés, es un error de quien llama" {
        shouldThrow<IllegalArgumentException> { BookOutline(chunks, emptyList()) }
        shouldThrow<IllegalArgumentException> { BookOutline(emptyList(), chapters) }
    }

    "cualquier libro: los capítulos reparten todos los trozos, en orden y sin repetir" {
        // cada elemento es un capítulo y su valor, cuántos trozos tiene; los capítulos cubren el cuerpo
        checkAll(PropTestConfig(seed = 20_260_930, iterations = 300), Arb.list(Arb.int(1..4), 1..6)) { sizes ->
            var at = 0
            var next = 0
            val built = sizes.mapIndexed { c, size ->
                val start = at
                val parts = List(size) { chunk(next++, at, at + 10).also { at += 10 } }
                chapter(c, start, at) to parts
            }
            val outline = BookOutline(built.map { it.first }, built.flatMap { it.second })

            outline.hasChapterLevel shouldBe (sizes.size >= 2)
            // con un capítulo, el libro sale de sus trozos
            outline.hasBookLevel shouldBe (sizes.size >= 2 || sizes.single() >= 2)
            val chapterCount = if (outline.hasChapterLevel) sizes.size else 1
            (0 until chapterCount).flatMap { outline.chunksOfChapter(it) } shouldContainExactly outline.chunks
            outline.chunks.forEach { outline.chunksOfChapter(outline.chapterIndexOf(it)).contains(it).shouldBeTrue() }
        }
    }
})
