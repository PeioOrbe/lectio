package app.lectio.domain

import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.text.Normalizer
import kotlin.random.Random

/**
 * La búsqueda en el libro (fase 11, G611): sin mayúsculas ni tildes, la ñ como n, los saltos de línea como espacios,
 * los offsets exactos del cuerpo, el capítulo de cada acierto, su recorte y el tope.
 */
class BookSearchTest : StringSpec({

    "no distingue mayúsculas ni tildes, ni en el cuerpo ni en la consulta" {
        val body = "La acción del ÁRBOL. Una accion más, y otra ACCIÓN."
        val search = BookSearch(body)
        val expected = listOf(body.indexOf("acción"), body.indexOf("accion"), body.indexOf("ACCIÓN"))
        search.find("accion", ONE_CHAPTER).map { it.start } shouldBe expected
        search.find("ACCIÓN", ONE_CHAPTER).map { it.start } shouldBe expected
        search.find("Acción", ONE_CHAPTER).map { it.start } shouldBe expected
        search.find("arbol", ONE_CHAPTER).map { it.start } shouldBe listOf(body.indexOf("ÁRBOL"))
        search.find("pingüino", ONE_CHAPTER).shouldBeEmpty()
        BookSearch("Un pingüino y un PINGUINO.").find("pinguino", ONE_CHAPTER) shouldHaveSize 2
    }

    "la ñ cuenta como n" {
        val body = "El año y el ano, y la Ñandú del ñandú."
        val search = BookSearch(body)
        search.find("año", ONE_CHAPTER).map { it.start } shouldBe listOf(body.indexOf("año"), body.indexOf("ano"))
        search.find("ano", ONE_CHAPTER).map { it.start } shouldBe listOf(body.indexOf("año"), body.indexOf("ano"))
        search.find("nandu", ONE_CHAPTER) shouldHaveSize 2
    }

    "un salto de línea es un espacio, y los blancos de la consulta se recortan y no se repiten" {
        val body = "Llegó al fin del\ncapítulo primero."
        val search = BookSearch(body)
        val hit = search.find("del capitulo", ONE_CHAPTER).single()
        body.substring(hit.start, hit.end) shouldBe "del\ncapítulo"
        search.find("  del   capitulo ", ONE_CHAPTER).single() shouldBe hit
        hit.snippet shouldBe "Llegó al fin del capítulo primero."
    }

    "una consulta vacía, de blancos o de una tilde suelta no encuentra nada" {
        val search = BookSearch("Texto con algo dentro.")
        search.find("", ONE_CHAPTER).shouldBeEmpty()
        search.find(" \n ", ONE_CHAPTER).shouldBeEmpty()
        search.find(COMBINING_ACUTE, ONE_CHAPTER).shouldBeEmpty()
    }

    "una consulta descompuesta (NFD) encuentra lo mismo que la compuesta" {
        val search = BookSearch("Una acción y otra.")
        search.find("accio" + COMBINING_ACUTE + "n", ONE_CHAPTER).single().start shouldBe 4
    }

    "los offsets son los del cuerpo, uno a uno, aunque haya signos y tildes delante" {
        val body = "¿Qué día es? —Día de lluvia —dijo él—, el último día."
        val hits = BookSearch(body).find("dia", ONE_CHAPTER)
        hits.map { body.substring(it.start, it.end) } shouldBe listOf("día", "Día", "día")
        hits.map { it.start } shouldBe listOf(5, 14, body.lastIndexOf("día"))
    }

    "los aciertos van en orden y no se solapan" {
        BookSearch("aaaaa").find("aa", ONE_CHAPTER).map { it.start until it.end } shouldBe listOf(0 until 2, 2 until 4)
    }

    "el tope: como mucho los primeros 200, o los que se pidan" {
        val body = "eco ".repeat(300)
        val search = BookSearch(body)
        val all = search.find("eco", ONE_CHAPTER)
        all shouldHaveSize BookSearch.DEFAULT_LIMIT
        BookSearch.DEFAULT_LIMIT shouldBe 200
        all.map { it.start } shouldBe (0 until 200).map { 4 * it }
        search.find("eco", ONE_CHAPTER, limit = 5).map { it.start } shouldBe listOf(0, 4, 8, 12, 16)
        search.find("eco", ONE_CHAPTER, limit = 0).shouldBeEmpty()
        search.find("eco", ONE_CHAPTER, limit = 1_000) shouldHaveSize 300
    }

    "cada acierto lleva el capítulo que lo contiene, en el orden en que lleguen los capítulos" {
        val body = "Uno: la casa.\nDos: la casa.\nTres: la casa."
        val second = body.indexOf("Dos")
        val third = body.indexOf("Tres")
        val chapters = listOf(
            BookChapter(2, "c2", "Tres", third, body.length, 6, 9),
            BookChapter(0, "c0", "Uno", 0, second, 0, 3),
            BookChapter(1, "c1", "Dos", second, third, 3, 6),
        )
        BookSearch(body).find("casa", chapters).map { it.chapter } shouldBe listOf(0, 1, 2)
        BookSearch(body).find("casa", emptyList()).map { it.chapter } shouldBe List(3) { BookSearch.NO_CHAPTER }
    }

    "el recorte no sale del párrafo, no corta palabras, marca con … lo recortado y sitúa el acierto" {
        val before = "Era una tarde larga y gris en la que nadie quería salir de casa"
        val after = "y los perros dormían junto a la puerta sin moverse en horas enteras"
        val body = "Título\n$before, cuando sonó el timbre $after.\nOtro párrafo."
        val hit = BookSearch(body).find("timbre", ONE_CHAPTER).single()
        // «nadie» queda partido por los 40 caracteres y no entra; «puerta» cabe entera
        hit.snippet shouldBe "…quería salir de casa, cuando sonó el timbre y los perros dormían junto a la puerta…"
        hit.snippet.substring(hit.match) shouldBe "timbre"
        hit.snippet shouldNotContain "\n"
        // un párrafo corto entra entero, sin «…»
        val short = BookSearch(body).find("otro", ONE_CHAPTER).single()
        short.snippet shouldBe "Otro párrafo."
        short.match shouldBe (0 until 4)
    }

    "en textos al azar, cada acierto es la consulta plegada y ninguna aparición se queda sin acierto (propiedad)" {
        checkAll(SEARCH_CONFIG, SpanishText.text(80, 400), Arb.long()) { body, seed ->
            val random = Random(seed)
            val (start, query) = queryFrom(body, random)
            val needle = reference(query)
            val hits = BookSearch(body).find(query, ONE_CHAPTER, limit = Int.MAX_VALUE)
            hits.forEach { hit ->
                reference(body.substring(hit.start, hit.end)) shouldBe needle
                reference(hit.snippet.substring(hit.match)) shouldBe needle
                hit.snippet shouldNotContain "\n"
            }
            hits.zipWithNext().all { (a, b) -> a.end <= b.start }.shouldBeTrue()
            hits.any { start in it.start until it.end }.shouldBeTrue()
            hits.size shouldBeGreaterThanOrEqual 1
        }
    }
})

private val SEARCH_CONFIG = PropTestConfig(seed = 20_261_017L, iterations = 200)

/** Un libro sin capítulos: uno solo, con todo el cuerpo. */
private val ONE_CHAPTER = listOf(BookChapter(0, null, "", 0, Int.MAX_VALUE, 0, Int.MAX_VALUE))

/** La tilde aguda combinante, suelta. */
private val COMBINING_ACUTE = Char(0x301).toString()

private val MARKS = Regex("\\p{Mn}")
private val BLANK = Regex("\\s")

/** El plegado de referencia, escrito de otra forma: minúsculas, NFD sin marcas y cada blanco un espacio. */
private fun reference(text: String): String =
    Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(MARKS, "").replace(BLANK, " ")

/**
 * Un trozo de [body] como consulta, con su offset: de una a cuatro palabras que no empiezan ni acaban en blanco y
 * sin dos blancos seguidos, con mayúsculas y tildes cambiadas al azar y los saltos de línea como espacios.
 */
private fun queryFrom(
    body: String,
    random: Random,
): Pair<Int, String> {
    val starts = body.indices.filter { !body[it].isWhitespace() && (it == 0 || body[it - 1].isWhitespace()) }
    val start = starts[random.nextInt(starts.size)]
    var end = start
    repeat(random.nextInt(1, 5)) {
        while (end < body.length && !body[end].isWhitespace()) end++
        // un solo espacio o un solo salto de línea, y la palabra siguiente entra también
        val gap = end + 1 < body.length && (body[end] == ' ' || body[end] == '\n')
        if (gap && !body[end + 1].isWhitespace()) end++
    }
    val piece = body.substring(start, end).trimEnd()
    val query = piece.map { c ->
        when (random.nextInt(4)) {
            0 -> c.uppercaseChar()
            1 -> Normalizer.normalize(c.toString(), Normalizer.Form.NFD)[0]
            2 -> if (c == '\n') ' ' else c
            else -> c
        }
    }.joinToString("")
    return start to query
}
