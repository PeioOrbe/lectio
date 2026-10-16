package app.lectio.qgen.remote

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/**
 * Las formas de pregunta que se aciertan sin haber entendido el texto (docs/10 §146): un dato, un nombre,
 * un sí o un no, «todas las anteriores». Son heurísticas 🟦: lo que se fija aquí es lo que el contrato
 * pide que cazan y, sobre todo, que no tiran preguntas normales de idea principal.
 */
class TriviaFilterTest : StringSpec({

    "dos opciones con cifras son una pregunta de datos" {
        val options = listOf("En 1936", "En 1939", "Cuando llegó el invierno", "Después de la guerra")

        TriviaFilter.reject(options) shouldBe RemoteRejection.NUMERIC_OPTIONS
        withClue("una sola cifra no basta") {
            val one = listOf("Unos 3,5 metros", "Casi nada de altura", "Lo que tarda en llover", "Menos que la arena")
            TriviaFilter.reject(one).shouldBeNull()
        }
    }

    "tres nombres propios sueltos" {
        val options = listOf("Andrés", "Sabina Ruiz", "Juan de Mairena", "Porque se quedó viuda")

        TriviaFilter.reject(options) shouldBe RemoteRejection.NAME_OPTIONS
        withClue("dos no bastan") {
            TriviaFilter.reject(listOf("Andrés", "Sabina", "Porque se quedó viuda", "Porque llovía")).shouldBeNull()
        }
    }

    "sí o no, verdadero o falso" {
        TriviaFilter.reject(listOf("Sí", "No", "Solo en invierno", "Solo en verano")) shouldBe RemoteRejection.YES_NO
        TriviaFilter.reject(listOf("Verdadero.", "Falso.", "Depende del suelo", "No se sabe")) shouldBe
            RemoteRejection.YES_NO
        TriviaFilter.reject(
            listOf("No, porque el agua vuelve", "Sí, porque el suelo cede", "Solo a veces", "Nunca"),
        ) shouldBe RemoteRejection.YES_NO
    }

    "«todas las anteriores» y «ninguna de las anteriores»" {
        TriviaFilter.reject(
            listOf("El agua baja", "El suelo cede", "Las arcillas se apilan", "Todas las anteriores"),
        ) shouldBe RemoteRejection.ALL_OR_NONE
        TriviaFilter.reject(
            listOf("El agua baja", "El suelo cede", "Las arcillas se apilan", "Ninguna de las anteriores."),
        ) shouldBe RemoteRejection.ALL_OR_NONE
    }

    "deja pasar las opciones normales de una pregunta de idea principal" {
        val options = listOf(
            "Que sacar agua deprisa hunde el terreno y en las arcillas no tiene vuelta",
            "Que las arenas se hunden más que las arcillas cuando llueve poco",
            "Que el terreno sube cuando se deja de bombear el acuífero",
            "Que las grietas de las casas vienen de los terremotos de la zona",
        )

        TriviaFilter.reject(options).shouldBeNull()
        withClue("«La memoria» empieza por mayúscula y no es un nombre propio") {
            TriviaFilter.reject(listOf("La memoria", "La costumbre", "El miedo al gato", "Lo que dijo")).shouldBeNull()
        }
        withClue("«no» dentro de una frase no es una respuesta de sí o no") {
            TriviaFilter.reject(listOf("No volvió nunca", "Se fue", "Se quedó", "Llamó")).shouldBeNull()
        }
    }
})
