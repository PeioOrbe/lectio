package app.lectio.core.i18n

import app.lectio.core.i18n.StringFixtures.inRepo
import app.lectio.core.i18n.StringFixtures.write
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe

/**
 * El lector de cadenas ve **todos** los ficheros de cadenas de un módulo, no solo su `strings.xml`
 * (G624): `strings_tools.xml` y `strings_marks.xml` llegan en la fase 11, y sin esto sus frases quedarían
 * fuera de `ForbiddenClaimsTest` (regla 5) y sus claves fuera de `TranslationsTest`.
 */
class StringResourcesTest : StringSpec({

    "encuentra los strings_*.xml de cualquier values*, además de strings.xml" {
        inRepo { root ->
            val main = write(root, "feature/x/src/main/res/values/strings.xml", "a" to "A")
            val tools = write(root, "feature/x/src/main/res/values/strings_tools.xml", "b" to "B")
            val toolsEn = write(root, "feature/x/src/main/res/values-en/strings_tools.xml", "b" to "B")
            val marks = write(root, "core/i18n/src/main/res/values-en/strings_marks.xml", "c" to "C")

            StringResources.files(root) shouldContainExactlyInAnyOrder listOf(main, tools, toolsEn, marks)
        }
    }

    "no toma por fichero de cadenas lo que no lo es" {
        inRepo { root ->
            // otro fichero de valores, el nombre fuera de una carpeta values*, otra extensión y lo compilado
            write(root, "feature/x/src/main/res/values/colors.xml", "a" to "A")
            write(root, "feature/x/src/main/res/values/mystrings.xml", "a" to "A")
            write(root, "feature/x/src/main/res/xml/strings_tools.xml", "a" to "A")
            write(root, "feature/x/src/main/res/values/strings_tools.txt", "a" to "A")
            write(root, "feature/x/build/intermediates/res/values/strings_tools.xml", "a" to "A")

            StringResources.files(root).shouldBeEmpty()
        }
    }

    "las cadenas de un strings_*.xml entran en la guarda, con su fichero en la clave" {
        inRepo { root ->
            write(root, "feature/x/src/main/res/values/strings.xml", "same" to "Uno")
            // Android no compilaría el mismo nombre en dos ficheros de un módulo, pero la guarda no se apoya
            // en eso: con el fichero en la clave, ninguna de las dos se pierde en el mapa
            write(root, "feature/x/src/main/res/values/strings_tools.xml", "same" to "Dos", "tool" to "Buscar")

            StringResources.all(root) shouldBe mapOf(
                "feature/x/values/strings.xml/same" to "Uno",
                "feature/x/values/strings_tools.xml/same" to "Dos",
                "feature/x/values/strings_tools.xml/tool" to "Buscar",
            )
        }
    }

    "en el repositorio de verdad sigue encontrando los strings.xml de :core:i18n" {
        val own = StringResources.files().filter { StringResources.moduleOf(it) == "core/i18n" }
        val languages = own.filter { it.name == "strings.xml" }.map { it.parentFile?.name }
        languages shouldContainExactlyInAnyOrder listOf("values", "values-en")
    }
})
