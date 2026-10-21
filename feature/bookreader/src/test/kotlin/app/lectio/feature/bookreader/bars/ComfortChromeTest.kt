package app.lectio.feature.bookreader.bars

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.lectio.core.designsystem.theme.colors
import app.lectio.core.model.ReaderTheme
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe

/**
 * El cromo del lector cómodo —las barras, los paneles y la tarjeta de las páginas de fin— se lee en los cuatro temas
 * (§5, «Los objetivos táctiles» y WCAG AA, como `ReaderColorsTest` con el texto de la página y `ComfortColorsTest` con
 * los subrayados):
 *
 * - el texto y el texto secundario, con el 4,5:1 sobre la barra, sobre el panel y sobre la página (las páginas de fin
 *   y el rótulo de «Fin» van sobre la página);
 * - lo que va encima del acento (la píldora, los botones rellenos), con el 4,5:1;
 * - el acento como texto sobre el panel (los botones perfilados, «Preguntas (N)»), con el 4,5:1;
 * - y el acento sobre la barra, que solo pinta iconos, el marcador y el deslizador, con el 3:1 de lo que no es texto.
 *
 * Contraste según WCAG 2: (L1 + 0,05) / (L2 + 0,05).
 */
class ComfortChromeTest : StringSpec({

    "el texto y el texto secundario se leen sobre la barra, el panel y la página, en los cuatro temas" {
        ReaderTheme.entries.forEach { theme ->
            val page = theme.colors().background
            val chrome = ComfortChrome.of(theme.colors())
            listOf("BARRA" to chrome.bar, "PANEL" to chrome.sheet, "PÁGINA" to page).forEach { (where, under) ->
                withClue("$theme, texto sobre $where") {
                    contrast(chrome.content, under) shouldBeGreaterThanOrEqual AA
                }
                withClue("$theme, secundario sobre $where") {
                    contrast(chrome.muted, under) shouldBeGreaterThanOrEqual AA
                }
            }
        }
    }

    "lo que va encima del acento y el acento como texto sobre el panel pasan del 4,5:1" {
        ReaderTheme.entries.forEach { theme ->
            val chrome = ComfortChrome.of(theme.colors())
            withClue("$theme, sobre el acento") {
                contrast(chrome.onAccent, chrome.accent) shouldBeGreaterThanOrEqual AA
            }
            withClue("$theme, acento sobre el panel") {
                contrast(chrome.accent, chrome.sheet) shouldBeGreaterThanOrEqual AA
            }
            withClue("$theme, elegido") { contrast(chrome.sheet, chrome.content) shouldBeGreaterThanOrEqual AA }
        }
    }

    "el acento se distingue sobre la barra: iconos, marcador y deslizador, con el 3:1 de lo que no es texto" {
        ReaderTheme.entries.forEach { theme ->
            val chrome = ComfortChrome.of(theme.colors())
            withClue(theme) { contrast(chrome.accent, chrome.bar) shouldBeGreaterThanOrEqual NON_TEXT }
        }
    }

    "el texto y el acento son los del tema, y lo de encima del acento es el fondo de la página" {
        ReaderTheme.entries.forEach { theme ->
            val colors = theme.colors()
            val chrome = ComfortChrome.of(colors)
            withClue(theme) {
                chrome.content shouldBe colors.onBackground
                chrome.accent shouldBe colors.anchor
                chrome.onAccent shouldBe colors.background
            }
        }
    }

    "la barra se separa de la página hacia el texto: más oscura en los temas claros y más clara en los oscuros" {
        ReaderTheme.entries.forEach { theme ->
            val page = theme.colors().background
            val bar = ComfortChrome.of(theme.colors()).bar
            val darkPage = page.luminance() < HALF
            withClue(theme) { (bar.luminance() > page.luminance()) shouldBe darkPage }
        }
    }

    "la mezcla es componente a componente en sRGB y opaca" {
        val mixed = mix(Color(0xFF000000), Color(0xFFFFFFFF), 0.25f)
        mixed.red shouldBe (0.25f plusOrMinus CHANNEL_STEP)
        mixed.green shouldBe (0.25f plusOrMinus CHANNEL_STEP)
        mixed.blue shouldBe (0.25f plusOrMinus CHANNEL_STEP)
        mixed.alpha shouldBe 1f
    }
})

/** El contraste mínimo de WCAG AA para el texto. */
private const val AA = 4.5

/** El de WCAG para lo que no es texto (iconos, controles). */
private const val NON_TEXT = 3.0

/** La frontera entre fondo claro y oscuro, en luminancia relativa. */
private const val HALF = 0.5f

/** Lo que se pierde al guardar un canal en 8 bits. */
private const val CHANNEL_STEP = 1f / 255f

private fun contrast(
    a: Color,
    b: Color,
): Double {
    val lighter = maxOf(a.luminance(), b.luminance()).toDouble()
    val darker = minOf(a.luminance(), b.luminance()).toDouble()
    return (lighter + 0.05) / (darker + 0.05)
}
