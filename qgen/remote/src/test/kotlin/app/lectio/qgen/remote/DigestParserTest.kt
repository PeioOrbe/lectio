package app.lectio.qgen.remote

import app.lectio.core.model.QuestionType
import io.kotest.assertions.withClue
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/**
 * La lectura de la respuesta del modelo y los pasos (a)–(c) de la criba de cada pregunta: el tipo, la forma
 * y las marcas de las opciones (docs/10 §146).
 */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que fija la semilla y las iteraciones
class DigestParserTest : StringSpec({

    "quita la marca de la opción solo cuando es la de su posición" {
        DigestParser.stripOptionMarker("a) El agua baja", 0) shouldBe "El agua baja"
        DigestParser.stripOptionMarker("A) El agua baja", 0) shouldBe "El agua baja"
        DigestParser.stripOptionMarker("b. El agua baja", 1) shouldBe "El agua baja"
        DigestParser.stripOptionMarker("(c) El agua baja", 2) shouldBe "El agua baja"
        DigestParser.stripOptionMarker("d - El agua baja", 3) shouldBe "El agua baja"
        DigestParser.stripOptionMarker("1) El agua baja", 0) shouldBe "El agua baja"
        withClue("«A) » en la posición 2 no es su marca: es parte del texto") {
            DigestParser.stripOptionMarker("A) El agua baja", 2) shouldBe "A) El agua baja"
        }
        withClue("sin marca, o una palabra que empieza por la letra, no se toca") {
            DigestParser.stripOptionMarker("El agua baja", 0) shouldBe "El agua baja"
            DigestParser.stripOptionMarker("A pesar del agua", 0) shouldBe "A pesar del agua"
        }
        withClue("si detrás de la marca no queda nada, se deja entera") {
            DigestParser.stripOptionMarker("a) ", 0) shouldBe "a) "
        }
    }

    "propiedad: la marca de su posición se quita siempre, y la de otra posición nunca" {
        val forms = listOf("#) ", "(#) ", "#. ", "# - ", "#: ")
        checkAll(
            PropTestConfig(seed = 20_260_930L, iterations = 200),
            Arb.int(0..3),
            Arb.int(0..3),
            Arb.element(forms),
            Arb.element(listOf("La presión baja", "¿Por qué cede el suelo?", "«Nunca» volvió", "—Ven —dijo")),
        ) { position, markedAs, form, text ->
            val marker = form.replace("#", "abcd"[markedAs].toString())
            val stripped = DigestParser.stripOptionMarker(marker + text, position)
            stripped shouldBe if (position == markedAs) text else marker + text
        }
    }

    "tolera la valla de código alrededor del JSON" {
        val content = "```json\n" + ANSWER + "\n```"

        val digest = DigestParser.parse(content, withQuote = true).shouldNotBeNull()

        digest.summary shouldBe "El bombeo hunde el terreno."
        digest.questions shouldHaveSize 3
    }

    "traduce los tres tipos, y cualquier otro es desconocido" {
        DigestParser.typeOf("IDEA_PRINCIPAL") shouldBe QuestionType.MAIN_IDEA
        DigestParser.typeOf("INFERENCIA") shouldBe QuestionType.INFERENCE
        DigestParser.typeOf("CAUSA") shouldBe QuestionType.CAUSAL
        DigestParser.typeOf(" causa ") shouldBe QuestionType.CAUSAL
        DigestParser.typeOf("DETALLE").shouldBeNull()

        val unknown = RawQuestion("DETALLE", "¿Qué pasa con el agua del pozo?", FOUR, 0, null)
        DigestParser.shape(unknown) shouldBe ShapedQuestion.Rejected(RemoteRejection.UNKNOWN_TYPE)
    }

    "una correcta fuera de 0..3 o un número de opciones distinto de cuatro es MALFORMED" {
        val base = RawQuestion("CAUSA", "¿Por qué baja el terreno al bombear?", FOUR, 0, null)

        DigestParser.shape(base.copy(correct = 4)) shouldBe ShapedQuestion.Rejected(RemoteRejection.MALFORMED)
        DigestParser.shape(base.copy(correct = -1)) shouldBe ShapedQuestion.Rejected(RemoteRejection.MALFORMED)
        DigestParser.shape(base.copy(options = FOUR.take(3))) shouldBe
            ShapedQuestion.Rejected(RemoteRejection.MALFORMED)
        DigestParser.shape(base).shouldBeInstanceOf<ShapedQuestion.Ready>()
    }

    "la forma buena sale con las opciones limpias y el enunciado recortado" {
        val raw = RawQuestion(
            type = "INFERENCIA",
            stem = "  ¿Qué se deduce del hundimiento?  ",
            options = listOf("a) Que es reversible", "b) Que es irreversible", "c) Que no existe", "d) Que sube"),
            correct = 1,
            quote = "cita",
        )

        val ready = DigestParser.shape(raw).shouldBeInstanceOf<ShapedQuestion.Ready>()

        ready.type shouldBe QuestionType.INFERENCE
        ready.stem shouldBe "¿Qué se deduce del hundimiento?"
        ready.options shouldBe listOf("Que es reversible", "Que es irreversible", "Que no existe", "Que sube")
        ready.quote shouldBe "cita"
    }

    "sin «preguntas» o sin «resumen» no hay respuesta que leer" {
        DigestParser.parse("""{"resumen": "Algo."}""", withQuote = true).shouldBeNull()
        DigestParser.parse("""{"preguntas": []}""", withQuote = true).shouldBeNull()
        DigestParser.parse("no es JSON", withQuote = true).shouldBeNull()
        withClue("una lista vacía sí es una respuesta: un resumen sin preguntas sigue sirviendo") {
            DigestParser.parse("""{"resumen": "Algo.", "preguntas": []}""", withQuote = true)
                .shouldNotBeNull().questions shouldHaveSize 0
        }
    }

    "una pregunta que no se puede leer se cuenta y no tumba las demás" {
        val digest = DigestParser.parse(ANSWER, withQuote = true).shouldNotBeNull()

        digest.questions shouldHaveSize 3
        withClue("la cuarta es un número y la quinta no trae opciones") { digest.unreadable shouldBe 2 }
    }

    "la cita solo se lee si se pidió" {
        val withQuote = DigestParser.parse(ANSWER, withQuote = true).shouldNotBeNull()
        val withoutQuote = DigestParser.parse(ANSWER, withQuote = false).shouldNotBeNull()

        withQuote.questions.first().quote shouldBe "el terreno pierde altura"
        withoutQuote.questions.first().quote.shouldBeNull()
    }

    "el resumen de una condensación y la respuesta de una verificación" {
        DigestParser.summaryOf("""{"resumen": "Juntos."}""") shouldBe "Juntos."
        DigestParser.summaryOf("nada").shouldBeNull()
        DigestParser.answerOf("""{"respuesta": 2}""") shouldBe 2
        DigestParser.answerOf("""{"respuesta": -1}""") shouldBe -1
        DigestParser.answerOf("""{"otra": 2}""").shouldBeNull()
    }
})

private val FOUR = listOf("Que el suelo baja", "Que el suelo sube", "Que nada cambia", "Que llueve más")

private val ANSWER = """
    {
      "resumen": "El bombeo hunde el terreno.",
      "preguntas": [
        {"tipo": "CAUSA", "enunciado": "¿Por qué baja?", "opciones": ["a", "b", "c", "d"], "correcta": 7,
         "cita": "el terreno pierde altura"},
        {"tipo": "IDEA_PRINCIPAL", "enunciado": "¿De qué trata?", "opciones": ["a", "b", "c", "d"],
         "correcta": 0, "cita": "x"},
        {"tipo": "OTRO", "enunciado": "¿Y esto?", "opciones": ["a", "b", "c", "d"], "correcta": 1},
        42,
        {"tipo": "CAUSA", "enunciado": "¿Sin opciones?", "correcta": 1}
      ]
    }
""".trimIndent()
