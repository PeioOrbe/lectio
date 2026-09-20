package app.lectio.core.model.corpus

import app.lectio.core.model.QuestionType
import app.lectio.core.model.TextGenre
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

/**
 * El formato del corpus (docs/06 §2.2). Lo que fija este test es lo que distingue un esquema de
 * una convención: que una clave desconocida **falle** en vez de ignorarse, que los valores de la
 * lista cerrada de licencias se escriban como en el fichero, y que una versión posterior del
 * formato se rechace entera en vez de leerse a medias.
 */
class CorpusSchemaTest : StringSpec({

    "el ejemplo mínimo de §2.2 se lee entero" {
        val doc = CorpusSchema.parse(MINIMO)

        doc.id shouldBe "div-900"
        doc.genre shouldBe TextGenre.DIVULGACION
        doc.license shouldBe CorpusLicense.PROPIO
        doc.author shouldBe null
        doc.reservedFor shouldBe null
        doc.questionSets.map { it.variant } shouldContainExactly listOf("A")
        doc.questionSets.single().questions.map { it.type } shouldContainExactly
            listOf(QuestionType.LITERAL, QuestionType.MAIN_IDEA)
    }

    "una clave desconocida no se ignora: falla" {
        // El caso que hace falta que sea ruidoso. La trampa es un campo, `trap`, y no un séptimo
        // valor de QuestionType (docs/10 §78b): si `ignoreUnknownKeys` fuera cierto, un «tramp»
        // mal tecleado se leería como una pregunta normal y contaría en la comprensión, que es
        // justo lo que docs/06 §3.1 prohíbe.
        val conErrata = MINIMO.replace("\"trap\": true", "\"tramp\": true")

        val fallo = shouldThrowAny { CorpusSchema.parse(conErrata) }
        withClue("el mensaje tiene que nombrar la clave para que se pueda arreglar") {
            fallo.message!! shouldContain "tramp"
        }
    }

    "las claves que el piloto traía de más también fallan" {
        val conPendiente = MINIMO.replace(
            "\"text\":",
            "\"_pendiente\": \"lo calcula el integrador\", \"text\":",
        )
        shouldThrowAny { CorpusSchema.parse(conPendiente) }

        // wordCount y difficultyScore salen del formato a propósito: los mide :engine:difficulty.
        val conMetricas = MINIMO.replace("\"text\":", "\"wordCount\": 0, \"text\":")
        shouldThrowAny { CorpusSchema.parse(conMetricas) }
    }

    "una versión posterior del formato se rechaza entera" {
        val futuro = MINIMO.replace("\"schemaVersion\": 1", "\"schemaVersion\": 2")

        val fallo = shouldThrowAny { CorpusSchema.parse(futuro) }
        fallo.message!! shouldContain "schemaVersion"
    }

    "trap ausente vale false, y las notas son opcionales" {
        val sinTrampa = CorpusSchema.parse(MINIMO).questionSets.single().questions.first()

        sinTrampa.trap shouldBe false
        sinTrampa.notes shouldBe null
    }

    "las licencias se escriben en el fichero como las lee una persona" {
        val serializado = CorpusSchema.json.encodeToString(
            CorpusLicense.serializer(),
            CorpusLicense.CC_BY_4_0,
        )
        serializado shouldBe "\"CC-BY-4.0\""
        CorpusSchema.json.decodeFromString(
            CorpusLicense.serializer(),
            "\"DOMINIO-PUBLICO\"",
        ) shouldBe CorpusLicense.DOMINIO_PUBLICO
    }

    "una clave nulable tiene que estar escrita, aunque valga null" {
        // «Ausente» y «nulo» significan cosas distintas: es lo que sostiene la regla de que
        // sourceUrl no puede faltar cuando la licencia no es propia.
        val sinAutor = MINIMO.replace("\"author\": null,", "")

        shouldThrowAny { CorpusSchema.parse(sinAutor) }
    }

    "cada género tiene su prefijo y su rango, y el prefijo dice el género" {
        TextGenre.entries.forEach { genre ->
            val prefijo = CorpusSchema.prefixOf(genre)
            withClue("$genre → $prefijo") {
                prefijo.length shouldBe 3
                CorpusSchema.genreOfId("$prefijo-001") shouldBe genre
                val rango = CorpusSchema.wordRange(genre)
                (rango.first < rango.last) shouldBe true
            }
        }
        CorpusSchema.genreOfId("xxx-001") shouldBe null
        CorpusSchema.genreOfId("singuion") shouldBe null
    }

    "ningún rango de género baja del suelo duro de palabras" {
        // Si un rango cayera por debajo de MIN_WORDS, el error y el aviso se contradirían.
        TextGenre.entries.forEach { genre ->
            withClue("$genre") {
                (CorpusSchema.wordRange(genre).first >= CorpusSchema.MIN_WORDS) shouldBe true
            }
        }
    }
})

/**
 * El ejemplo mínimo del §2.2, recortado a dos preguntas para que quepa: el fichero real lleva
 * siete por conjunto y dos conjuntos, pero eso lo comprueba el validador, no el esquema.
 */
private val MINIMO = """
{
  "schemaVersion": 1,
  "revision": 1,
  "id": "div-900",
  "title": "Un texto de prueba",
  "author": null,
  "genre": "DIVULGACION",
  "language": "es",
  "license": "PROPIO",
  "attribution": "Escrito para el corpus de Lectio",
  "sourceUrl": null,
  "text": "El aire se satura de vapor de agua.\n\nY entonces se forma la niebla.",
  "questionSets": [
    {
      "variant": "A",
      "questions": [
        {
          "id": "div-900-A-1",
          "type": "LITERAL",
          "stem": "¿De qué se satura el aire antes de que se forme niebla?",
          "options": ["De vapor de agua", "De polvo fino", "De sal marina", "De humo"],
          "correctIndex": 0,
          "sourceCharStart": 0,
          "sourceCharEnd": 35,
          "answerableWithoutText": false
        },
        {
          "id": "div-900-A-2",
          "type": "MAIN_IDEA",
          "trap": true,
          "stem": "¿Qué decía el texto sobre la temperatura del suelo esa mañana?",
          "options": [
            "Que bajó cinco grados",
            "Que subió al amanecer",
            "Que se mantuvo estable",
            "Ninguna de las tres: eso no lo decía el texto"
          ],
          "correctIndex": 3,
          "answerableWithoutText": false
        }
      ]
    }
  ]
}
""".trimIndent()
