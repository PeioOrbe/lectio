package app.lectio.feature.bookreader.tools

import androidx.compose.ui.text.font.FontWeight
import app.lectio.domain.BookSearch
import app.lectio.domain.SearchHit
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/**
 * Lo que las herramientas escriben, sin Android: la nota que se guarda de un borrador —en blanco es «sin nota»
 * (`HighlightRecord.note` null)—, lo seleccionado tal como lo dice el título del diccionario, el recorte de un
 * acierto de la búsqueda con su coincidencia en negrita y lo que la búsqueda dice de cuántos aciertos hay, que no
 * afirma nada de una consulta que todavía no se ha buscado (G611).
 */
class ToolTextsTest : StringSpec({

    "una nota en blanco se guarda como «sin nota», y los blancos de los extremos se quitan" {
        noteToSave("").shouldBeNull()
        noteToSave("  \n\t ").shouldBeNull()
        noteToSave("  ¿Qué es «adarga»?\n") shouldBe "¿Qué es «adarga»?"
        noteToSave("Dos líneas:\nla segunda.") shouldBe "Dos líneas:\nla segunda."
    }

    "el título del diccionario dice lo seleccionado entero si es corto, en una línea" {
        dictionaryTitleWord("vellorí") shouldBe "vellorí"
        dictionaryTitleWord(" lanza en\nastillero ") shouldBe "lanza en astillero"
    }

    "lo largo se recorta con «…», sin partir una letra de dos Char" {
        val long = "En un lugar de la Mancha, de cuyo nombre no quiero acordarme"
        dictionaryTitleWord(long) shouldBe "En un lugar de la Mancha, de cuyo nombre…"

        // un libro abierto, U+1F4D6: fuera del plano básico, dos Char
        val emoji = "a".repeat(39) + String(Character.toChars(OPEN_BOOK)) + " y más"
        dictionaryTitleWord(emoji) shouldBe "a".repeat(39) + "…"
    }

    "el recorte de un acierto lleva en negrita su coincidencia, y nada más" {
        val hit = SearchHit(start = 120, end = 125, chapter = 0, snippet = "…su rocín flaco…", match = 4..8)

        val snippet = snippetOf(hit)

        snippet.text shouldBe "…su rocín flaco…"
        snippet.spanStyles.map { Triple(it.item.fontWeight, it.start, it.end) } shouldContainExactly
            listOf(Triple(FontWeight.Bold, 4, 9))
    }

    "lo que todavía no se ha buscado no tiene «Ningún resultado» ni los resultados de la consulta de antes" {
        val rocin = List(ROCIN_HITS) { n ->
            SearchHit(start = n * HIT_GAP, end = n * HIT_GAP + 5, chapter = 0, snippet = "rocín", match = 0..4)
        }

        withClue("la primera búsqueda del libro, mientras se escribe: aún no se ha buscado nada") {
            searchStatusOf("r", emptyList(), searchedFor = null) shouldBe SearchStatus.SEARCHING
            searchStatusOf("r", emptyList(), searchedFor = "") shouldBe SearchStatus.SEARCHING
        }
        withClue("abierta desde la selección con otra palabra: los aciertos son de la anterior") {
            searchStatusOf("vellorí", rocin, searchedFor = "rocin") shouldBe SearchStatus.SEARCHING
        }
        withClue("ya buscada, dice lo que encontró") {
            searchStatusOf("r", emptyList(), searchedFor = "r") shouldBe SearchStatus.NONE
            searchStatusOf("rocin", rocin, searchedFor = "rocin") shouldBe SearchStatus.HITS
        }
        searchStatusOf("  ", rocin, searchedFor = "rocin") shouldBe SearchStatus.NOTHING
        val capped = List(BookSearch.DEFAULT_LIMIT) { rocin.first() }
        searchStatusOf("rocin", capped, searchedFor = "rocin") shouldBe SearchStatus.CAPPED
    }

    "un tramo que se sale del recorte se acota, y uno vacío no pone negrita" {
        val outside = SearchHit(start = 0, end = 5, chapter = 0, snippet = "rocín", match = 2..40)
        snippetOf(outside).spanStyles.map { it.start to it.end } shouldContainExactly listOf(2 to 5)

        val empty = SearchHit(start = 0, end = 0, chapter = 0, snippet = "rocín", match = IntRange.EMPTY)
        snippetOf(empty).spanStyles.shouldBeEmpty()
    }
}) {
    private companion object {
        const val OPEN_BOOK = 0x1F4D6
        const val ROCIN_HITS = 8
        const val HIT_GAP = 100
    }
}
