package app.lectio.qgen.api

import app.lectio.core.model.QuestionType
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * La puerta de docs/06 §3.3. Cada test es uno de sus cinco filtros, y los tres últimos son los que
 * deciden si un bloque sale «sin medir» en vez de con preguntas malas.
 */
class QuestionQualityGateTest : StringSpec({

    fun q(
        stem: String = "¿Qué provoca que el aire se sature de vapor de agua?",
        options: List<String> = listOf("El enfriamiento", "La presión", "El viento", "La altitud"),
        correctIndex: Int = 0,
        type: QuestionType = QuestionType.DETAIL,
    ) = GeneratedQuestion(type = type, stem = stem, options = options, correctIndex = correctIndex)

    "un ítem corriente pasa" {
        QuestionQualityGate.reject(q()).shouldBe(null)
    }

    "dos opciones iguales dejan el ítem en tres, y el azar deja de ser 1/4" {
        val repetida = q(options = listOf("El enfriamiento", "La presión", "La presión", "La altitud"))

        QuestionQualityGate.reject(repetida) shouldBe Rejection.DUPLICATE_OPTIONS
    }

    "un enunciado de menos de quince caracteres no pregunta nada concreto" {
        QuestionQualityGate.reject(q(stem = "¿Y entonces?")) shouldBe Rejection.STEM_TOO_SHORT
    }

    "una opción de una letra no compite con las otras tres" {
        val coja = q(options = listOf("El enfriamiento", "La presión", "a", "La altitud"))

        QuestionQualityGate.reject(coja) shouldBe Rejection.OPTION_TOO_SHORT
    }

    "la correcta mucho más larga que las demás se responde por la forma" {
        val destaca = q(
            options = listOf(
                "El enfriamiento del aire por debajo de su punto de rocío",
                "La presión",
                "El viento",
                "La altitud",
            ),
        )

        QuestionQualityGate.reject(destaca) shouldBe Rejection.CORRECT_STANDS_OUT
    }

    "y la correcta mucho más corta también, aunque el documento solo mire el otro sentido" {
        // El informe del piloto lo dice expresamente: tres opciones largas y una corta delatan
        // igual que al revés. Es la primera de las dos diferencias declaradas con docs/06 §3.3.
        val destacaPorCorta = q(
            options = listOf(
                "El rocío",
                "La presión atmosférica de la capa superior",
                "El viento que sopla desde el mar por la tarde",
                "La altitud a la que se encuentra el observador",
            ),
        )

        QuestionQualityGate.reject(destacaPorCorta) shouldBe Rejection.CORRECT_STANDS_OUT
    }

    "entre opciones cortas la razón no significa nada y no se aplica" {
        // Segunda diferencia declarada: sin suelo, «mar» frente a «la montaña» daría 1,67 y
        // tiraría un ítem perfectamente controlado.
        val cortas = q(options = listOf("el mar", "la montaña", "el río", "el valle"))

        withClue("la más larga tiene diez caracteres, por debajo del suelo de veinticinco") {
            QuestionQualityGate.reject(cortas).shouldBe(null)
        }
    }

    "el enunciado que contiene su respuesta se responde solo" {
        val regalada = q(
            stem = "¿Por qué el enfriamiento del aire produce niebla en el valle?",
            options = listOf("El enfriamiento", "La presión", "El viento", "La altitud"),
        )

        QuestionQualityGate.reject(regalada) shouldBe Rejection.STEM_CONTAINS_ANSWER
    }

    "pero una respuesta que solo aparece dentro de otra palabra no cuenta" {
        val casual = q(
            stem = "¿Qué recorre el protagonista al bajar por el arenal hacia el agua?",
            options = listOf("arena", "cielo", "espuma", "musgo"),
        )

        withClue("«arena» está dentro de «arenal», y eso no es regalar la respuesta") {
            QuestionQualityGate.reject(casual).shouldBe(null)
        }
    }

    "las tildes distinguen: «practico» en el enunciado no regala «practicó»" {
        val conTilde = q(
            stem = "¿Qué hizo el protagonista mientras practico mis propias escalas?",
            options = listOf("practicó", "escribió", "esperó", "durmió"),
        )

        QuestionQualityGate.reject(conTilde).shouldBe(null)
    }

    "filtrar un conjunto devuelve los que pasan y por qué cayeron los demás" {
        val bueno = q()
        val corto = q(stem = "¿Y luego?")
        val repetido = q(options = listOf("El enfriamiento", "El enfriamiento", "El viento", "La altitud"))

        val (aceptados, rechazos) = listOf(bueno, corto, repetido).throughQualityGate()

        aceptados shouldBe listOf(bueno)
        rechazos shouldBe mapOf(Rejection.STEM_TOO_SHORT to 1, Rejection.DUPLICATE_OPTIONS to 1)
    }
})
