package app.lectio.core.designsystem.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.shouldNotBe

/**
 * Las etiquetas de P2 (docs/00 §3) con los umbrales de contraste de docs/07 §1.1, como números
 * comprobables y no como adjetivos, igual que `ReaderColorsTest`.
 *
 * Contraste según WCAG 2: (L1 + 0,05) / (L2 + 0,05) sobre luminancias relativas.
 */
class ClaimColorsTest : StringSpec({

    "el texto de cada etiqueta supera el 4,5:1 de WCAG AA sobre su fondo, en claro y en oscuro" {
        ClaimKind.entries.forEach { kind ->
            listOf(false, true).forEach { dark ->
                val colors = kind.claimColors(dark)
                withClue("$kind, oscuro=$dark") {
                    contrast(colors.onContainer, colors.container) shouldBeGreaterThanOrEqual 4.5
                }
            }
        }
    }

    "las tres categorías no se confunden entre sí: ningún par comparte fondo ni texto" {
        // P2 pide un indicador visual **distinto** por categoría. El texto de la etiqueta ya las
        // separa para quien no distinga los colores; esto vigila que el color tampoco las iguale.
        listOf(false, true).forEach { dark ->
            ClaimKind.entries.forEach { one ->
                (ClaimKind.entries - one).forEach { other ->
                    withClue("$one y $other, oscuro=$dark") {
                        one.claimColors(dark).container shouldNotBe other.claimColors(dark).container
                        one.claimColors(dark).onContainer shouldNotBe other.claimColors(dark).onContainer
                    }
                }
            }
        }
    }

    "el tema oscuro no lleva fondos claros ni el claro fondos oscuros" {
        // Un fondo pastel en una pantalla oscura deslumbra, y al revés el cuadro se pierde: es la
        // razón de que [claimColors] reciba `dark` en lugar de dar un solo par (docs/07 §1.1).
        ClaimKind.entries.forEach { kind ->
            withClue("$kind, oscuro") { kind.claimColors(dark = true).container.luminance() shouldBeLessThan 0.2f }
            withClue("$kind, claro") { kind.claimColors(dark = false).container.luminance() shouldBeGreaterThan 0.5f }
        }
    }

    "ninguna etiqueta usa negro puro ni blanco puro" {
        // El contraste máximo produce halación y acelera la fatiga (docs/07 §1.1).
        ClaimKind.entries.forEach { kind ->
            listOf(false, true).forEach { dark ->
                val colors = kind.claimColors(dark)
                listOf(colors.container, colors.onContainer).forEach { color ->
                    withClue("$kind, oscuro=$dark") {
                        color shouldNotBe Color.Black
                        color shouldNotBe Color.White
                    }
                }
            }
        }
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
