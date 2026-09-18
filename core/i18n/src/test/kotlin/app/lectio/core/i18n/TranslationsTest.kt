package app.lectio.core.i18n

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * Español e inglés desde el primer día, sin claves a medias (docs/07 §10). Se comprueba
 * módulo a módulo: una pantalla que añada cadenas en uno solo de los dos idiomas rompe aquí.
 */
class TranslationsTest : StringSpec({

    "ningún módulo con cadenas se queda sin los dos idiomas" {
        val byModule = StringResources.files().groupBy { StringResources.moduleOf(it) }

        withClue("No se encontró ningún strings.xml: el test estaría pasando en vacío") {
            byModule.isEmpty() shouldBe false
        }

        byModule.forEach { (module, files) ->
            val spanish = files.firstOrNull { it.parentFile?.name == "values" }
            val english = files.firstOrNull { it.parentFile?.name == "values-en" }

            withClue("$module no tiene values/strings.xml") { (spanish != null) shouldBe true }
            withClue("$module no tiene values-en/strings.xml") { (english != null) shouldBe true }

            val spanishKeys = StringResources.stringsIn(spanish!!).keys
            val englishKeys = StringResources.stringsIn(english!!).keys

            withClue("$module, sin traducir al inglés: ${spanishKeys - englishKeys}") {
                (spanishKeys - englishKeys).isEmpty() shouldBe true
            }
            withClue("$module, sin traducir al español: ${englishKeys - spanishKeys}") {
                (englishKeys - spanishKeys).isEmpty() shouldBe true
            }
        }
    }
})
