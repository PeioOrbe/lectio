package app.lectio.core.i18n

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * El test que vigila la honestidad del producto (docs/00 §4, docs/08 §6.2, CLAUDE.md regla 5).
 * Rompe el build, con lista de excepciones explícita (docs/10 §158d).
 */
class ForbiddenClaimsTest : StringSpec({

    val forbidden = listOf(
        // La negación está excluida: «No amplían tu campo visual» es un aviso obligatorio
        // (docs/07 §4), no una afirmación prohibida. Sin el lookbehind, el test rompería el
        // build con el copy honesto.
        Regex("(?<!\\bno )(?<!\\bnunca )ampl[íi]a?\\w* (tu |el )?campo visual", RegexOption.IGNORE_CASE),
        Regex("garantiza\\w* (una )?(mejor|mayor)", RegexOption.IGNORE_CASE),
        Regex("cient[íi]ficamente (demostrado|probado)", RegexOption.IGNORE_CASE),
        Regex("\\b[123][.,]?\\d{3} (palabras por minuto|wpm)", RegexOption.IGNORE_CASE),
        Regex("como una foto(graf[íi]a)? de la p[áa]gina", RegexOption.IGNORE_CASE),
    )

    /**
     * Excepciones explícitas, clave → motivo (docs/10 §158). El caso legítimo es un texto
     * 🟩 EVIDENCIA que cite el techo de velocidad de la literatura: niega la cifra, no la
     * promete. Hoy no hay ninguna.
     */
    val allowed: Map<String, String> = emptyMap()

    "ninguna cadena de la app hace afirmaciones prohibidas" {
        val strings = StringResources.all()
        withClue("No se encontró ningún strings.xml: el test estaría pasando en vacío") {
            strings.isEmpty() shouldBe false
        }
        strings.filterKeys { key -> allowed.keys.none { key.endsWith("/$it") } }
            .forEach { (key, value) ->
                forbidden.forEach { pattern ->
                    withClue("$key → «$value» coincide con $pattern") {
                        pattern.containsMatchIn(value) shouldBe false
                    }
                }
            }
    }

    "el aviso de campo visual no dispara el test" {
        forbidden.none { it.containsMatchIn("No amplían tu campo visual") } shouldBe true
    }

    "una afirmación prohibida sí lo dispara" {
        forbidden.any { it.containsMatchIn("Amplía tu campo visual") } shouldBe true
        forbidden.any { it.containsMatchIn("Está científicamente demostrado") } shouldBe true
        forbidden.any { it.containsMatchIn("Leerás 1.000 palabras por minuto") } shouldBe true
    }
})
