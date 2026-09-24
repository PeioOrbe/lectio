package app.lectio.core.designsystem.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.lectio.core.model.ReaderTheme
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

/**
 * Los umbrales de contraste de docs/07 §1.1, como números comprobables y no como adjetivos.
 * Contraste según WCAG 2: (L1 + 0,05) / (L2 + 0,05) sobre luminancias relativas.
 */
class ReaderColorsTest : StringSpec({

    "el texto supera el 7:1 de WCAG AAA frente al fondo en todos los temas" {
        ReaderTheme.entries.forEach { theme ->
            val colors = theme.colors()
            withClue(theme) { contrast(colors.onBackground, colors.background) shouldBeGreaterThanOrEqual 7.0 }
        }
    }

    "el ancla del ORP supera el 4,5:1 de WCAG AA frente al fondo en todos los temas" {
        ReaderTheme.entries.forEach { theme ->
            val colors = theme.colors()
            withClue(theme) { contrast(colors.anchor, colors.background) shouldBeGreaterThanOrEqual 4.5 }
        }
    }

    "el texto de un botón relleno del lector supera el 4,5:1 sobre el acento, que es el ancla del tema" {
        // sin fijar onPrimary, Material ponía su morado sobre el ancla naranja (fase 6): 4,0:1 en el oscuro
        ReaderTheme.entries.forEach { theme ->
            val scheme = readerColorScheme(theme)
            withClue(theme) {
                scheme.primary shouldBe theme.colors().anchor
                contrast(scheme.onPrimary, scheme.primary) shouldBeGreaterThanOrEqual 4.5
            }
        }
    }

    "fuera del alto contraste, ni negro puro ni blanco puro" {
        // El contraste máximo produce halación y acelera la fatiga (docs/07 §1.1).
        (ReaderTheme.entries - ReaderTheme.HIGH_CONTRAST).forEach { theme ->
            val colors = theme.colors()
            listOf(colors.background, colors.onBackground).forEach { color ->
                withClue(theme) {
                    color shouldNotBe Color.Black
                    color shouldNotBe Color.White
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
