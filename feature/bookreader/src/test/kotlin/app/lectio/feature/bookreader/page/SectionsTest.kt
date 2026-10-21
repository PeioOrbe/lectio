package app.lectio.feature.bookreader.page

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeSingleton
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

/**
 * Las secciones de cálculo (ajuste 13): un capítulo de hasta 12.000 palabras es una; uno más largo se parte
 * en tramos de unas 6.000 por límites de trozo, llevados al principio de un párrafo. Cubren cada capítulo
 * entero, seguidas y en orden; dónde se parta no cambia ni los bloques ni las páginas, y eso lo prueban
 * [RichBlocksTest] y [PageBreakerTest].
 */
class SectionsTest : StringSpec({

    "un capítulo de hasta 12.000 palabras es una sola sección, con su tramo entero" {
        val body = paragraphs(20)
        val chapter = ChapterRange(0, "c1", "Capítulo 1", 0, body.length)
        val chunks = chunksAt(body, words = 600) // 20 × 600 = 12.000, justo el tope
        Sections.of(body, listOf(chapter), chunks).shouldBeSingleton {
            it shouldBe SectionRange(SectionKey(0, 0), 0, body.length)
        }
    }

    "un texto sin capítulos es un solo capítulo, el cuerpo entero" {
        val body = paragraphs(3)
        Sections.of(body, emptyList(), chunksAt(body, words = 100)) shouldBe
            listOf(SectionRange(SectionKey(0, 0), 0, body.length))
    }

    "uno más largo se corta en el primer límite de trozo que pasa de cada múltiplo de 6.000" {
        // treinta trozos de un párrafo y 1.000 palabras: se pasa de 6.000 al llegar al trozo 7 (7.000), de
        // 12.000 en el 13, de 18.000 en el 19 y de 24.000 en el 25; el capítulo acaba en 30.000
        val body = paragraphs(30)
        val chunks = chunksAt(body, words = 1_000)
        val chapter = ChapterRange(0, "c1", "Capítulo 1", 0, body.length)
        val sections = Sections.of(body, listOf(chapter), chunks)
        sections.map { it.bodyStart } shouldBe listOf(0, 7, 13, 19, 25).map { chunks[it].bodyStart }
        sections.map { it.key } shouldBe (0..4).map { SectionKey(0, it) }
        sections.last().bodyEnd shouldBe body.length
    }

    "un trozo que empieza a mitad de párrafo corta en el principio del párrafo siguiente" {
        val first = "a".repeat(40)
        val body = "$first\nsegundo párrafo, el de partir\ntercero\n"
        val middle = first.length + 1 + 8 // dentro del segundo párrafo
        val chunks = listOf(ChunkRange(0, 7_000), ChunkRange(middle, 7_000))
        val chapter = ChapterRange(2, "c3", "Capítulo 3", 0, body.length)
        Sections.of(body, listOf(chapter), chunks).map { it.bodyStart } shouldBe
            listOf(0, body.indexOf("tercero"))
    }

    "dos límites que llevan al mismo principio de párrafo cortan una vez, sin dejar una sección vacía" {
        val body = "uno\n" + "dos, un párrafo largo con dos límites de trozo dentro\n" + "tres\n"
        val chunks = listOf(
            ChunkRange(0, 7_000),
            ChunkRange(body.indexOf("un párrafo"), 6_000),
            ChunkRange(body.indexOf("con dos"), 1_000),
        )
        val chapter = ChapterRange(0, null, "", 0, body.length)
        Sections.of(body, listOf(chapter), chunks).map { it.bodyStart } shouldBe listOf(0, body.indexOf("tres"))
    }

    "un trozo enorme no deja varios cortes seguidos: el siguiente espera al múltiplo de 6.000 de encima" {
        // siete trozos de 1.000, uno de 20.000 y tres de 1.000: se corta al llegar al enorme (7.000) y tras él
        // (27.000); el siguiente corte pediría pasar de 30.000, y el capítulo acaba ahí
        val body = paragraphs(11)
        val starts = paragraphStarts(body)
        val chunks = starts.mapIndexed { i, start -> ChunkRange(start, if (i == 7) 20_000 else 1_000) }
        val chapter = ChapterRange(0, null, "", 0, body.length)
        Sections.of(body, listOf(chapter), chunks).map { it.bodyStart } shouldBe listOf(0, starts[7], starts[8])
    }

    "sin un principio de párrafo detrás del límite, dentro del capítulo, no se corta" {
        val body = "uno\n" + "dos sin salto hasta el final"
        val chunks = listOf(ChunkRange(0, 7_000), ChunkRange(body.indexOf("sin"), 7_000))
        val chapter = ChapterRange(0, null, "", 0, body.length)
        Sections.of(body, listOf(chapter), chunks).shouldBeSingleton()
    }

    "cada capítulo se parte por sus trozos, y las secciones llevan el número de su capítulo" {
        val body = paragraphs(40)
        val chunks = chunksAt(body, words = 1_000)
        val split = chunks[20].bodyStart
        val chapters = listOf(
            ChapterRange(0, "c1", "Uno", 0, split),
            ChapterRange(1, "c2", "Dos", split, body.length),
        )
        val sections = Sections.of(body, chapters, chunks)
        sections.map { it.key.chapter }.distinct() shouldBe listOf(0, 1)
        sections.filter { it.key.chapter == 0 }.last().bodyEnd shouldBe split
        sections.first { it.key.chapter == 1 }.bodyStart shouldBe split
        // en cada capítulo, 20.000 palabras: cortes al pasar de 6.000 y de 12.000, como si fuera solo
        sections.count { it.key.chapter == 0 } shouldBe sections.count { it.key.chapter == 1 }
    }

    "las secciones cubren cada capítulo entero, seguidas, y las que no son la primera empiezan un párrafo" {
        checkAll(PropTestConfig(seed = SEED, iterations = 300), Arb.long()) { seed ->
            val random = Random(seed)
            val body = paragraphs(random.nextInt(1, 120), random)
            val chunks = randomChunks(body, random)
            val chapters = randomChapters(body, chunks, random)
            val sections = Sections.of(body, chapters, chunks)
            for (chapter in chapters) {
                val own = sections.filter { it.key.chapter == chapter.index }
                val words = chunks.filter { it.bodyStart in chapter.bodyStart until chapter.bodyEnd }.sumOf { it.words }
                withClue("capítulo ${chapter.index} con $words palabras") {
                    own.map { it.key.index } shouldBe own.indices.toList()
                    own.first().bodyStart shouldBe chapter.bodyStart
                    own.last().bodyEnd shouldBe chapter.bodyEnd
                    own.zipWithNext().forEach { (a, b) -> a.bodyEnd shouldBe b.bodyStart }
                    own.drop(1).forEach { body[it.bodyStart - 1] shouldBe '\n' }
                    own.forEach { it.bodyEnd shouldBeGreaterThan it.bodyStart }
                    val long = words > Sections.SINGLE_SECTION_MAX_WORDS
                    own.size shouldBeLessThanOrEqual if (long) ceilDiv(words, Sections.SECTION_WORDS) else 1
                }
            }
        }
    }
}) {
    private companion object {
        /** Los módulos Android no fijan la semilla de kotest como los motores: va aquí. */
        const val SEED = 20261016L

        /** [count] párrafos con números distintos, separados por un salto de línea. */
        fun paragraphs(
            count: Int,
            random: Random? = null,
        ): String = (0 until count).joinToString("\n") { i ->
            val extra = random?.let { " otra frase más con ñ y tildes".repeat(it.nextInt(0, 4)) } ?: ""
            "Párrafo $i: «una línea» de prueba$extra."
        }

        /** Un trozo por párrafo, todos de [words] palabras. */
        fun chunksAt(
            body: String,
            words: Int,
        ): List<ChunkRange> = paragraphStarts(body).map { ChunkRange(it, words) }

        fun paragraphStarts(body: String): List<Int> =
            listOf(0) + body.indices.filter { body[it] == '\n' && it + 1 < body.length }.map { it + 1 }

        /** Trozos que empiezan en párrafos o a mitad de uno, de 1 a 3.000 palabras. */
        fun randomChunks(
            body: String,
            random: Random,
        ): List<ChunkRange> {
            val starts = (paragraphStarts(body) + List(random.nextInt(0, 5)) { random.nextInt(0, body.length) })
                .filter { it == 0 || random.nextInt(3) > 0 }
                .distinct()
                .sorted()
            return starts.map { ChunkRange(it, random.nextInt(1, 3_001)) }
        }

        /** Capítulos seguidos que empiezan en trozos; el primero en 0 y el último hasta el final. */
        fun randomChapters(
            body: String,
            chunks: List<ChunkRange>,
            random: Random,
        ): List<ChapterRange> {
            val starts = (listOf(0) + chunks.map { it.bodyStart }.filter { it > 0 && random.nextInt(8) == 0 })
                .distinct()
                .sorted()
            val ends = starts.drop(1) + body.length
            return starts.indices.map { ChapterRange(it, "c$it", "Capítulo $it", starts[it], ends[it]) }
        }

        fun ceilDiv(
            a: Int,
            b: Int,
        ): Int = (a + b - 1) / b
    }
}
