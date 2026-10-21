package app.lectio.core.ui.cover

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.kotest.assertions.withClue
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.util.Locale

/**
 * La portada generada (docs/05 §6, G640): «color derivado del hash del título». Lo que hay que probar es que sea
 * **estable** —el mismo título, el mismo color— y que caiga siempre dentro de la paleta; que el papel se lea encima
 * de cada color; y que el pie diga el autor corto de las maquetas.
 */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que es donde va la semilla
class CoverArtTest : StringSpec({

    /*
     * El color tiene que ser el mismo «hoy y dentro de un año», y eso no lo prueba llamar dos veces a la misma
     * función: hace falta fijar los valores. Esta tabla se calculó a mano con la regla que promete el KDoc de
     * CoverArt —el hashCode del título normalizado, que la especificación de Java fija, módulo el tamaño de la
     * paleta, los ocho colores de G640—, así que cambiar la normalización o la paleta la rompe, que es justo lo que
     * tiene que pasar: todas las portadas cambiarían de color.
     */
    "el color de cada título es el que era: valores fijados a mano" {
        listOf(
            "El aprendizaje rápido" to 1,
            "Sobre la memoria" to 4,
            "Sentencia 214/2019" to 6,
            "Cuentos de la meseta" to 6,
            "Historia de la lectura" to 3,
            "Fisiología del ojo" to 1,
            "Manual de estilo" to 3,
            "La ciudad y los perros" to 5,
        ).forEach { (title, expected) ->
            withClue(title) { CoverArt.indexOf(title) shouldBe expected }
        }
    }

    "una paleta de otro tamaño reparte por otro módulo, y también está fijado" {
        CoverArt.indexOf("El aprendizaje rápido", paletteSize = OTHER_PALETTE) shouldBe 3
        CoverArt.indexOf("Sobre la memoria", paletteSize = OTHER_PALETTE) shouldBe 0
    }

    "indexOf es pura: dos llamadas seguidas dan lo mismo" {
        checkAll(PropTestConfig(seed = SEED), Arb.string(0, 80)) { title ->
            CoverArt.indexOf(title) shouldBe CoverArt.indexOf(title)
        }
    }

    "el color no se sale de la paleta, sea cual sea el título" {
        checkAll(PropTestConfig(seed = SEED), Arb.string(0, 80)) { title ->
            withClue(title) {
                CoverArt.indexOf(title) shouldBeInRange CoverArt.PALETTE.indices
            }
        }
    }

    "el título no cambia de color por un espacio de más ni por una mayúscula" {
        val index = CoverArt.indexOf("El aprendizaje rápido")
        CoverArt.indexOf("  El aprendizaje rápido ") shouldBe index
        CoverArt.indexOf("EL APRENDIZAJE RÁPIDO") shouldBe index
    }

    "la paleta se reparte: varios títulos distintos no caen todos en el mismo color" {
        val titles = listOf(
            "El aprendizaje rápido",
            "Sobre la memoria",
            "Sentencia 214/2019",
            "Cuentos de la meseta",
            "Historia de la lectura",
            "Fisiología del ojo",
            "Manual de estilo",
            "La ciudad y los perros",
        )

        titles.map { CoverArt.indexOf(it) }.distinct().size shouldBeGreaterThan 1
    }

    "una paleta de otro tamaño reparte igual de bien" {
        checkAll(PropTestConfig(seed = SEED), Arb.string(0, 40)) { title ->
            CoverArt.indexOf(title, paletteSize = OTHER_PALETTE) shouldBeInRange (0 until OTHER_PALETTE)
        }
    }

    "la inicial es la primera letra o cifra, en mayúscula" {
        CoverArt.initialOf("el aprendizaje") shouldBe "E"
        CoverArt.initialOf("  ¿Y ahora?") shouldBe "Y"
        CoverArt.initialOf("214/2019") shouldBe "2"
        CoverArt.initialOf("«Ñandú»") shouldBe "Ñ"
    }

    "un título sin letras ni cifras no tiene inicial" {
        CoverArt.initialOf("—···—") shouldBe ""
        CoverArt.initialOf("") shouldBe ""
    }

    /**
     * «El mismo color en este móvil y en el siguiente» incluye un móvil configurado en turco, donde `lowercase()`
     * con el idioma del sistema convierte la «I» en «ı» y la «i» en «İ». Con eso, el mismo título daría otro hash y
     * otra inicial. Lo encontró la revisión automática del PR #5.
     */
    "el color y la inicial no dependen del idioma del sistema" {
        val titles = listOf("Isla", "INVIERNO", "irene", "Ítaca", "La ciudad y los perros")
        val esperado = titles.map { CoverArt.indexOf(it) to CoverArt.initialOf(it) }
        val antes = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            titles.forEachIndexed { i, title ->
                withClue("$title en turco") {
                    (CoverArt.indexOf(title) to CoverArt.initialOf(title)) shouldBe esperado[i]
                }
            }
        } finally {
            Locale.setDefault(antes)
        }
    }

    /** El título y el pie de la generada van en papel encima de su color: con el 4,5:1 de WCAG AA en los ocho. */
    "el papel se lee encima de cada color de la paleta" {
        CoverArt.PALETTE.forEach { color ->
            withClue(color) { contrast(CoverArt.PAPER, color) shouldBeGreaterThanOrEqual AA }
        }
    }

    "el autor corto de las cinco maquetas" {
        CoverArt.shortAuthor("Benito Pérez Galdós") shouldBe "B. Pérez Galdós"
        CoverArt.shortAuthor("Leopoldo Alas «Clarín»") shouldBe "Clarín"
        CoverArt.shortAuthor("Emilia Pardo Bazán") shouldBe "E. Pardo Bazán"
        CoverArt.shortAuthor("Miguel de Cervantes") shouldBe "M. de Cervantes"
        CoverArt.shortAuthor("Miguel de Unamuno") shouldBe "M. de Unamuno"
    }

    "un alias, varios autores y una sola palabra" {
        CoverArt.shortAuthor("José Martínez Ruiz «Azorín»") shouldBe "Azorín"
        CoverArt.shortAuthor("Benito Pérez Galdós y Leopoldo Alas «Clarín»") shouldBe "B. Pérez Galdós"
        CoverArt.shortAuthor("Ana López, Juan Ruiz y Eva Gil") shouldBe "A. López"
        // un « y » seguido de una sola palabra une dos apellidos, no dos autores
        CoverArt.shortAuthor("José Ortega y Gasset") shouldBe "J. Ortega y Gasset"
        CoverArt.shortAuthor("Pérez Galdós, Benito") shouldBe "B. Pérez Galdós"
        CoverArt.shortAuthor("Homero") shouldBe "Homero"
        CoverArt.shortAuthor("   ") shouldBe ""
    }
})

private fun contrast(
    a: Color,
    b: Color,
): Double {
    val lighter = maxOf(a.luminance(), b.luminance()).toDouble()
    val darker = minOf(a.luminance(), b.luminance()).toDouble()
    return (lighter + 0.05) / (darker + 0.05)
}

private const val SEED = 20_260_920L
private const val OTHER_PALETTE = 6
private const val AA = 4.5
