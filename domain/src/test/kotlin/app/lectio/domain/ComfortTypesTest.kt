package app.lectio.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll

/**
 * Lo que los tipos del lector cómodo garantizan por sí mismos (fase 11): dónde cae cada palabra entre los trozos, el
 * tiempo mínimo de una página (G581) y lo que no puede ser una página, un fragmento o un cierre.
 */
class ComfortTypesTest : StringSpec({

    "chunkOf da el trozo de cada palabra; un trozo vacío no tiene ninguna, y lo de fuera del libro se acota" {
        // cuatro trozos de 3, 0, 7 y 2 palabras: el segundo está vacío
        val bounds = ChunkBounds(intArrayOf(0, 3, 3, 10), totalWords = 12)
        bounds.count shouldBe 4
        listOf(-4 to 0, 0 to 0, 2 to 0, 3 to 2, 9 to 2, 10 to 3, 11 to 3, 12 to 3, 50 to 3).forEach { (word, chunk) ->
            bounds.chunkOf(word) shouldBe chunk
        }
        (0 until 4).map { bounds.startOf(it) } shouldBe listOf(0, 3, 3, 10)
        (0 until 4).map { bounds.endOf(it) } shouldBe listOf(3, 3, 10, 12)
    }

    "cada palabra cae en el trozo que la contiene, y el total en el último (propiedad)" {
        checkAll(PropTestConfig(seed = 20_261_016L, iterations = 300), Arb.list(Arb.int(0..20), 1..12)) { sizes ->
            val bounds = ChunkBounds(sizes.runningFold(0) { at, n -> at + n }.dropLast(1).toIntArray(), sizes.sum())
            (0 until bounds.totalWords).filter { word ->
                val chunk = bounds.chunkOf(word)
                word < bounds.startOf(chunk) || word >= bounds.endOf(chunk)
            }.shouldBeEmpty()
            bounds.chunkOf(bounds.totalWords) shouldBe sizes.lastIndex
            sizes.indices.map { bounds.endOf(it) - bounds.startOf(it) } shouldBe sizes
        }
    }

    "los inicios de los trozos empiezan en 0, van en orden y no pasan del total" {
        shouldThrow<IllegalArgumentException> { ChunkBounds(intArrayOf(), totalWords = 0) }
        shouldThrow<IllegalArgumentException> { ChunkBounds(intArrayOf(1, 5), totalWords = 9) }
        shouldThrow<IllegalArgumentException> { ChunkBounds(intArrayOf(0, 5, 4), totalWords = 9) }
        shouldThrow<IllegalArgumentException> { ChunkBounds(intArrayOf(0, 5), totalWords = 4) }
        ChunkBounds(intArrayOf(0), totalWords = 0).endOf(0) shouldBe 0
    }

    "una página cuenta si estuvo a la vista lo que se tarda en leerla a 1.000 palabras por minuto (G581)" {
        val rules = ComfortRules()
        rules.maxWpm shouldBe 1_000
        rules.visitCapNanos shouldBe 600_000_000_000L // diez minutos por visita (G621)
        listOf(
            0 to 0L,
            1 to 60_000_000L,
            250 to 15_000_000_000L,
            1_000 to 60_000_000_000L,
        ).forEach { (words, nanos) -> rules.dwellNanos(words) shouldBe nanos }
        ComfortRules(maxWpm = 500).dwellNanos(250) shouldBe 30_000_000_000L
        shouldThrow<IllegalArgumentException> { ComfortRules(maxWpm = 0) }
        shouldThrow<IllegalArgumentException> { ComfortRules(visitCapNanos = 0L) }
    }

    "una página va de su primera palabra a la de la siguiente, y las de fin no tienen palabras" {
        PageSpan(5, 9).kind shouldBe PageKind.TEXT
        PageSpan(4, 4).end shouldBe 4 // un cambio de escena solo en su página: de texto y sin palabras
        PageSpan(12, 12, PageKind.CHAPTER_END).first shouldBe 12
        PageSpan(30, 30, PageKind.BOOK_END).end shouldBe 30
        shouldThrow<IllegalArgumentException> { PageSpan(9, 5) }
        shouldThrow<IllegalArgumentException> { PageSpan(-1, 2) }
        shouldThrow<IllegalArgumentException> { PageSpan(4, 6, PageKind.CHAPTER_END) }
        shouldThrow<IllegalArgumentException> { PageSpan(4, 6, PageKind.BOOK_END) }
    }

    "un fragmento tiene al menos una palabra, y su tiempo no es negativo" {
        ComfortEffect.Save(run = 1, chunk = 0, fromWord = 7, toWord = 7, activeNanos = 0L).toWord shouldBe 7
        shouldThrow<IllegalArgumentException> {
            ComfortEffect.Save(run = 1, chunk = 0, fromWord = 8, toWord = 7, activeNanos = 1L)
        }
        shouldThrow<IllegalArgumentException> {
            ComfortEffect.Save(run = 1, chunk = 0, fromWord = -1, toWord = 3, activeNanos = 1L)
        }
        shouldThrow<IllegalArgumentException> {
            ComfortEffect.Save(run = 1, chunk = 0, fromWord = 0, toWord = 3, activeNanos = -1L)
        }
    }

    "un trozo se completa o se continúa hasta el final, nunca las dos cosas" {
        ComfortEffect.Finish(run = 2, completed = true, continuedToEnd = false).completed shouldBe true
        ComfortEffect.Finish(run = 2, completed = false, continuedToEnd = true).continuedToEnd shouldBe true
        ComfortEffect.Finish(run = 2, completed = false, continuedToEnd = false).run shouldBe 2L
        shouldThrow<IllegalArgumentException> {
            ComfortEffect.Finish(run = 2, completed = true, continuedToEnd = true)
        }
    }
})
