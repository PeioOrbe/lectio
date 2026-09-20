package app.lectio.feature.comprehension

import app.lectio.core.model.QuestionType
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/**
 * Lo que la pantalla deduce de su estado. Poco código y mucha consecuencia: de aquí sale si se
 * puede pasar de pregunta, qué botón se enseña y, sobre todo, si hay medida o no la hay.
 */
class ComprehensionUiStateTest : StringSpec({

    val siete = (0 until 7).map { question(it, trap = it == 6) }

    fun answering(
        index: Int = 0,
        selected: Map<String, Int> = emptyMap(),
    ) = ComprehensionUiState.Answering(questions = siete, index = index, selected = selected)

    "la última pregunta enseña «Corregir» y no «Siguiente»" {
        answering(index = 5).isLast shouldBe false
        answering(index = 6).isLast shouldBe true
    }

    "se puede avanzar sin haber respondido: dejarla en blanco es una respuesta" {
        // No es permisividad: un blanco y un fallo se distinguen en la fila guardada, y una tanda
        // de blancos al final dice que se acabó la paciencia, no que no se entendiera.
        val estado = answering(index = 3)

        estado.currentSelection.shouldBeNull()
        estado.answeredCount shouldBe 0
    }

    "lo respondido se lleva por identificador, así que volver atrás lo recuerda" {
        val estado = answering(index = 2, selected = mapOf(siete[0].id to 1, siete[2].id to 3))

        estado.currentSelection shouldBe 3
        estado.copy(index = 0).currentSelection shouldBe 1
        estado.answeredCount shouldBe 2
    }

    "sin comprensión no hay velocidad efectiva, y se dice: no se pone un cero" {
        // docs/00 P1: un cero significaría que no entendió nada, y eso es una medida inventada.
        val sinMedir = result(comprehension = null)

        sinMedir.comprehension.shouldBeNull()
        sinMedir.effectiveWpm.shouldBeNull()
        withClue("el WPM se sigue viendo: lo que la regla 2 prohíbe es enseñarlo **solo**") {
            sinMedir.achievedWpm shouldBe (420.0 plusOrMinus 0.01)
        }
    }

    "con comprensión, los tres números salen y la efectiva queda por debajo del WPM real" {
        // Cuatro aciertos de seis, uno por tipo y en el orden de `QuestionType.entries`: pesan
        // 1,0 + 1,5 + 1,5 + 1,3 = 5,3 sobre los 7,3 de docs/06 §6, así que la bruta es el 72,6 %.
        // Descontado el azar con cuatro opciones, (0,726 − 0,25) / 0,75 = 0,635; y sobre 420 WPM
        // reales, la velocidad efectiva son 267.
        val medido = result()

        medido.comprehension!!.raw shouldBe (0.726 plusOrMinus 0.001)
        medido.comprehension!!.corrected shouldBe (0.635 plusOrMinus 0.001)
        medido.effectiveWpm!! shouldBe (266.6 plusOrMinus 0.5)
        withClue("ninguna fórmula devuelve más efectivo que real: eso premiaría no entender") {
            (medido.effectiveWpm!! < medido.achievedWpm) shouldBe true
        }
    }

    "la trampa no entra en el porcentaje pero sí en el aviso" {
        val conTrampaFallada = comprehensionOf(correct = 6, trapFailed = true)!!

        conTrampaFallada.raw shouldBe 1.0
        conTrampaFallada.scoredItems shouldBe 6
        conTrampaFallada.trapFailed shouldBe true
    }

    "los tipos que faltan se declaran, porque un 100 % no siempre es el mismo 100 %" {
        val revisado = ComprehensionUiState.Reviewed(
            items = emptyList(),
            result = result(),
            trapFailed = false,
            missingTypes = mapOf(QuestionType.INFERENCE to 2),
        )

        revisado.missingTypes[QuestionType.INFERENCE] shouldBe 2
    }
})
