package app.lectio.core.i18n

import app.lectio.core.i18n.StringFixtures.inRepo
import app.lectio.core.i18n.StringFixtures.write
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe

/**
 * Español e inglés desde el primer día, sin claves a medias (docs/07 §10). Se comprueba fichero a
 * fichero dentro de cada módulo (G624): una pantalla que añada cadenas en uno solo de los dos idiomas, o
 * un `strings_*.xml` sin su pareja, rompe aquí.
 */
class TranslationsTest : StringSpec({

    "ningún fichero de cadenas se queda sin los dos idiomas" {
        val files = StringResources.files()

        withClue("No se encontró ningún strings.xml: el test estaría pasando en vacío") {
            files.isEmpty() shouldBe false
        }

        val gaps = StringResources.translationGaps(files)
        withClue("Cadenas sin los dos idiomas (docs/07 §10):\n${gaps.joinToString("\n")}") {
            gaps.shouldBeEmpty()
        }
    }

    "los ficheros se emparejan por módulo y por nombre, no por módulo" {
        inRepo { root ->
            // «b» está en inglés, pero en el strings.xml: en el strings_tools.xml inglés falta
            write(root, "feature/x/src/main/res/values/strings.xml", "a" to "A")
            write(root, "feature/x/src/main/res/values-en/strings.xml", "a" to "A", "b" to "B")
            write(root, "feature/x/src/main/res/values/strings_tools.xml", "b" to "Buscar")
            write(root, "feature/x/src/main/res/values-en/strings_tools.xml")

            StringResources.translationGaps(StringResources.files(root), root) shouldContainExactlyInAnyOrder listOf(
                "feature/x/strings.xml, sin traducir al español: [b]",
                "feature/x/strings_tools.xml, sin traducir al inglés: [b]",
            )
        }
    }

    "un strings_*.xml sin su pareja en el otro idioma es un hueco, en las dos direcciones" {
        inRepo { root ->
            write(root, "feature/x/src/main/res/values/strings_tools.xml", "b" to "Buscar")
            write(root, "core/i18n/src/main/res/values-en/strings_marks.xml", "m" to "Bookmarks")

            StringResources.translationGaps(StringResources.files(root), root) shouldContainExactlyInAnyOrder listOf(
                "feature/x/strings_tools.xml: falta values-en/",
                "core/i18n/strings_marks.xml: falta values/",
            )
        }
    }

    "el mismo nombre de fichero en dos módulos no se empareja entre ellos" {
        inRepo { root ->
            write(root, "feature/a/src/main/res/values/strings_tools.xml", "t" to "Buscar")
            write(root, "feature/b/src/main/res/values-en/strings_tools.xml", "t" to "Search")

            StringResources.translationGaps(StringResources.files(root), root) shouldContainExactlyInAnyOrder listOf(
                "feature/a/strings_tools.xml: falta values-en/",
                "feature/b/strings_tools.xml: falta values/",
            )
        }
    }

    "con cada fichero en los dos idiomas no hay huecos, y los demás cualificadores no cuentan" {
        inRepo { root ->
            write(root, "feature/x/src/main/res/values/strings.xml", "a" to "A")
            write(root, "feature/x/src/main/res/values-en/strings.xml", "a" to "A")
            write(root, "feature/x/src/main/res/values/strings_tools.xml", "b" to "Buscar")
            write(root, "feature/x/src/main/res/values-en/strings_tools.xml", "b" to "Search")
            write(root, "feature/x/src/main/res/values-night/strings_tools.xml", "c" to "C")

            StringResources.translationGaps(StringResources.files(root), root).shouldBeEmpty()
        }
    }
})
