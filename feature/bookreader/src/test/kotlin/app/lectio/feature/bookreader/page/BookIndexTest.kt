package app.lectio.feature.bookreader.page

import app.lectio.core.model.TextStyles
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * Lo que el paginador sabe del libro sin medir nada: de qué capítulo es cada offset, en qué sección cae, los
 * bloques de un capítulo en el orden del flujo y cuántas palabras hay entre dos sitios, contadas por trozos.
 * Y un texto sin capítulos, que es uno solo. Más la caché de las más recientes que usan las páginas y los
 * bloques medidos. Kotlin puro.
 */
class BookIndexTest : StringSpec({

    "cada offset es del último capítulo que empieza en él o antes, y fuera, del primero" {
        val index = BookIndex(BOOK)
        index.chapterAt(0) shouldBe 0
        index.chapterAt(CHAPTER_2 - 1) shouldBe 0
        index.chapterAt(CHAPTER_2) shouldBe 1
        index.chapterAt(BOOK.body.length) shouldBe 1
        index.chapterAt(-3) shouldBe 0
        index.positionOf(7) shouldBe 0
        index.positionOf(9) shouldBe 1
        index.keyOf(1) shouldBe 9
        index.positionOf(42) shouldBe 0
    }

    "la sección es la última del capítulo que empieza en el offset o antes" {
        val index = BookIndex(BOOK)
        index.sectionAt(0, 0) shouldBe SectionKey(7, 0)
        index.sectionAt(1, CHAPTER_2) shouldBe SectionKey(9, 0)
        index.sectionAt(1, BOOK.body.length) shouldBe SectionKey(9, 0)
        index.sections shouldBe Sections.of(BOOK.body, BOOK.chapters, BOOK.chunks)
    }

    "los bloques de un capítulo son los de sus secciones, uno detrás de otro" {
        val index = BookIndex(BOOK)
        BOOK.chapters.forEachIndexed { position, chapter ->
            val expected = Sections.of(BOOK.body, BOOK.chapters, BOOK.chunks)
                .filter { it.key.chapter == chapter.index }
                .flatMap { RichBlocks.of(BOOK.body, it, BOOK.styles, chapter) }
            index.blocksOf(position) shouldBe expected
        }
        index.blocksOf(0).first() shouldBe RichBlock.Heading("Capítulo 1", HeadingRole.TITLE, 1, 0)
    }

    "las palabras entre dos sitios se cuentan por los trozos que empiezan entre ellos" {
        val index = BookIndex(BOOK)
        index.wordsBetween(0, BOOK.body.length) shouldBe 12L
        index.wordsBetween(0, CHAPTER_2) shouldBe 7L
        index.wordsBetween(1, CHAPTER_2) shouldBe 4L
        index.wordsBetween(CHAPTER_2, CHAPTER_2 + 1) shouldBe 5L
        index.wordsBetween(CHAPTER_2, 0) shouldBe 0L
    }

    "un texto sin capítulos es un solo capítulo sin título, el mismo que usan las secciones" {
        val index = BookIndex(BOOK.copy(chapters = emptyList()))
        index.chapters shouldBe listOf(ChapterRange(0, null, "", 0, BOOK.body.length))
        index.chapterAt(CHAPTER_2) shouldBe 0
        index.sectionAt(0, CHAPTER_2) shouldBe SectionKey(0, 0)
        index.blocksOf(0).filterIsInstance<RichBlock.Heading>() shouldBe emptyList()
    }

    "la caché suelta la que lleva más tiempo sin usarse" {
        val cache = Lru<String, Int>(2)
        cache.getOrPut("a") { 1 } shouldBe 1
        cache.getOrPut("b") { 2 } shouldBe 2
        cache["a"] shouldBe 1
        cache.getOrPut("c") { 3 } shouldBe 3
        ("b" in cache) shouldBe false
        ("a" in cache) shouldBe true
        cache.getOrPut("a") { 99 } shouldBe 1
        cache.size shouldBe 2
        cache.clear()
        cache.size shouldBe 0
    }
}) {
    private companion object {
        const val TEXT_1 = "Era de noche.\nLlovía sin parar."
        const val TEXT_2 = "Otra parte empieza.\nY acaba."
        val CHAPTER_2 = TEXT_1.length + 1

        /**
         * Dos capítulos con índices que no son su posición (7 y 9), tres trozos —de 3, 4 y 5 palabras— y los
         * títulos de la etiqueta.
         */
        val BOOK = BookLayoutInput(
            body = "$TEXT_1\n$TEXT_2",
            styles = TextStyles.EMPTY,
            chapters = listOf(
                ChapterRange(7, "c1", "Capítulo 1", 0, CHAPTER_2),
                ChapterRange(9, "c2", "Capítulo 2", CHAPTER_2, TEXT_1.length + 1 + TEXT_2.length),
            ),
            chunks = listOf(ChunkRange(0, 3), ChunkRange(TEXT_1.indexOf("Llovía"), 4), ChunkRange(CHAPTER_2, 5)),
            language = "es",
        )
    }
}
