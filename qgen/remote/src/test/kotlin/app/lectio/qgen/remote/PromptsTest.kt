package app.lectio.qgen.remote

import app.lectio.core.model.SummaryLevel
import app.lectio.qgen.api.ChunkDigestRequest
import app.lectio.qgen.api.DigestPart
import app.lectio.qgen.api.DigestRequest
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Lo que se envía al PC (docs/10 §148b) y los esquemas que fuerzan la respuesta (docs/10 §146).
 *
 * Lo que importa de verdad es lo que **no** se envía: un capítulo o el libro se resumen desde resúmenes y
 * sus plantillas no tienen dónde recibir texto.
 */
class PromptsTest : StringSpec({

    "el prompt de trozo lleva el cuerpo tal cual y los resúmenes anteriores" {
        val body = "\n\n|Una línea que empieza por barra\n  y otra sangrada, con «comillas» y —raya—.\n"
        val request = chunk(body, previous = listOf("Primero pasó esto.", "Luego lo otro."))

        val prompt = Prompts.chunk(request)

        withClue("el cuerpo exacto, sin recortar y sin tocar la barra ni la sangría") { prompt shouldContain body }
        prompt shouldContain "Primero pasó esto.\n\nLuego lo otro."
        prompt shouldContain "Capítulo: Las aguas"
        prompt shouldContain "cita"
    }

    "un trozo que abre el capítulo y un texto sin títulos lo dicen" {
        val prompt = Prompts.chunk(chunk("Cuerpo del trozo.", previous = emptyList(), label = ""))

        prompt shouldContain "(el fragmento abre el capítulo)"
        prompt shouldContain "Capítulo: (sin título)"
        withClue("si había resúmenes y se quitaron por no caber, no se dice que el trozo abre el capítulo") {
            val trimmed = Prompts.chunk(chunk("Cuerpo del trozo.", previous = emptyList()), previousOmitted = true)
            trimmed shouldNotContain "abre el capítulo"
            trimmed shouldContain "(no cabe aquí: resume solo este fragmento)"
        }
    }

    "los de capítulo y de libro llevan los resúmenes y ningún texto" {
        val parts = listOf(DigestPart("Trozo 1", "Resumen uno."), DigestPart("Trozo 2", "Resumen dos."))
        val chapter = DigestRequest(SummaryLevel.CHAPTER, "El libro", "Las aguas", parts, "es", "h", 0)
        val book = chapter.copy(level = SummaryLevel.BOOK, chapterLabel = "")

        Prompts.chapter(chapter) shouldContain "1. Resumen uno.\n2. Resumen dos."
        Prompts.book(book) shouldContain "1. Trozo 1: Resumen uno.\n2. Trozo 2: Resumen dos."
        Prompts.digest(chapter) shouldBe Prompts.chapter(chapter)
        Prompts.digest(book) shouldBe Prompts.book(book)
        withClue("ni fragmento ni cita: no hay texto del que citar") {
            listOf(Prompts.chapter(chapter), Prompts.book(book)).forEach { prompt ->
                prompt shouldNotContain "Fragmento"
                prompt shouldNotContain "cita"
            }
        }
        withClue("DigestRequest no tiene ningún campo para un cuerpo") {
            DigestRequest::class.java.declaredFields.map { it.name } shouldNotContain "body"
        }
    }

    "el sistema pide escribir en el idioma del texto" {
        Prompts.system("es") shouldContain "en español"
        Prompts.system("en") shouldContain "en inglés"
        Prompts.system("en-GB") shouldContain "en inglés"
        Prompts.system("eu") shouldContain "en el idioma del texto"
    }

    "la verificación enseña las opciones numeradas desde 0" {
        val prompt = Prompts.verify("El texto.", "¿Qué pasa?", listOf("Uno", "Dos", "Tres", "Cuatro"))

        prompt shouldContain "Pregunta: ¿Qué pasa?\n0: Uno\n1: Dos\n2: Tres\n3: Cuatro"
        prompt shouldContain "<<<\nEl texto.\n>>>"
    }

    "los esquemas: hasta dos preguntas, cuatro opciones exactas y la correcta entre 0 y 3" {
        listOf(Prompts.CHUNK_SCHEMA, Prompts.DIGEST_SCHEMA).forEach { schema ->
            val questions = schema.property(FIELD_QUESTIONS)
            questions["minItems"]!!.jsonPrimitive.int shouldBe 1
            questions["maxItems"]!!.jsonPrimitive.int shouldBe 2
            val item = questions["items"]!!.jsonObject
            val options = item.property(FIELD_OPTIONS)
            options["minItems"]!!.jsonPrimitive.int shouldBe 4
            options["maxItems"]!!.jsonPrimitive.int shouldBe 4
            item.property(FIELD_CORRECT)["enum"]!!.jsonArray.map { it.jsonPrimitive.int } shouldContainExactly
                listOf(0, 1, 2, 3)
            schema.required() shouldContainExactly listOf(FIELD_SUMMARY, FIELD_QUESTIONS)
        }
    }

    "la cita es obligatoria en el esquema de trozo y no existe en el de capítulo y libro" {
        val chunkItem = Prompts.CHUNK_SCHEMA.property(FIELD_QUESTIONS)["items"]!!.jsonObject
        val digestItem = Prompts.DIGEST_SCHEMA.property(FIELD_QUESTIONS)["items"]!!.jsonObject

        chunkItem.required() shouldContain FIELD_QUOTE
        chunkItem["properties"]!!.jsonObject.keys shouldContain FIELD_QUOTE
        digestItem.required() shouldNotContain FIELD_QUOTE
        digestItem["properties"]!!.jsonObject.keys shouldNotContain FIELD_QUOTE
    }

    "la verificación admite de -1 a 3" {
        val answers = Prompts.VERIFY_SCHEMA.property(FIELD_ANSWER)["enum"]!!.jsonArray.map { it.jsonPrimitive.int }
        answers shouldContainExactly listOf(-1, 0, 1, 2, 3)
        Prompts.CONDENSE_SCHEMA.required() shouldContainExactly listOf(FIELD_SUMMARY)
    }
})

private fun chunk(
    body: String,
    previous: List<String>,
    label: String = "Las aguas",
) = ChunkDigestRequest(body, label, previous, "es", "hash", 0)

private fun JsonObject.property(name: String): JsonObject = this["properties"]!!.jsonObject[name]!!.jsonObject

private fun JsonObject.required(): List<String> = (this["required"] as JsonArray).map { it.jsonPrimitive.content }
