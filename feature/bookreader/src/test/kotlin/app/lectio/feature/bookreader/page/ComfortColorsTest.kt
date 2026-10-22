package app.lectio.feature.bookreader.page

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import app.lectio.core.designsystem.theme.colors
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.ReaderTheme
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import kotlin.math.abs

/**
 * Los colores que la página rica pinta junto al texto (§4 «Dibujo»), como números comprobables: el texto se
 * sigue leyendo sobre cualquier subrayado y sobre la selección con el 4,5:1 de WCAG AA, en los cuatro temas.
 * Cada capa se compone sobre el fondo del tema con su transparencia, que es lo que se ve de verdad, y **sola**:
 * el lienzo nunca pone dos bajo la misma letra (S5, `PageCanvasTest`), así que no hace falta componerlas
 * entre sí. Contraste según WCAG 2, como en `ReaderColorsTest`: (L1 + 0,05) / (L2 + 0,05).
 */
class ComfortColorsTest : StringSpec({

    "el texto supera el 4,5:1 sobre cada subrayado, en cada tema y con cada color" {
        ReaderTheme.entries.forEach { theme ->
            val colors = theme.colors()
            HighlightColor.entries.forEach { color ->
                val under = highlightColor(color, theme).compositeOver(colors.background)
                withClue("$theme, $color") { contrast(colors.onBackground, under) shouldBeGreaterThanOrEqual 4.5 }
            }
        }
    }

    "un subrayado va al 35 % en los temas claros y al 45 % en los oscuros" {
        HighlightColor.entries.forEach { color ->
            withClue(color) {
                highlightColor(color, ReaderTheme.LIGHT).alpha shouldBe (0.35f plusOrMinus ALPHA_STEP)
                highlightColor(color, ReaderTheme.SEPIA).alpha shouldBe (0.35f plusOrMinus ALPHA_STEP)
                highlightColor(color, ReaderTheme.DARK).alpha shouldBe (0.45f plusOrMinus ALPHA_STEP)
                highlightColor(color, ReaderTheme.HIGH_CONTRAST).alpha shouldBe (0.45f plusOrMinus ALPHA_STEP)
            }
        }
    }

    "una página es oscura cuando su fondo lo es" {
        ReaderTheme.entries.forEach { theme ->
            withClue(theme) { theme.isDarkPage() shouldBe (theme.colors().background.luminance() < 0.5f) }
        }
    }

    "con la capa que haya bajo una letra —fondo, subrayado o selección— el texto pasa del 4,5:1" {
        ReaderTheme.entries.forEach { theme ->
            val colors = theme.colors()
            val layers = listOf("FONDO" to colors.background) +
                HighlightColor.entries.map { it.name to highlightColor(it, theme).compositeOver(colors.background) } +
                ("SELECCIÓN" to selectionColor(colors.onBackground).compositeOver(colors.background))
            layers.forEach { (name, under) ->
                withClue("$theme, $name") { contrast(colors.onBackground, under) shouldBeGreaterThanOrEqual 4.5 }
            }
        }
    }

    "la selección, sola sobre el fondo, deja el texto por encima del 4,5:1 en los cuatro temas" {
        ReaderTheme.entries.forEach { theme ->
            val colors = theme.colors()
            val under = selectionColor(colors.onBackground).compositeOver(colors.background)
            withClue(theme) { contrast(colors.onBackground, under) shouldBeGreaterThanOrEqual 4.5 }
        }
    }

    "los cuatro subrayados y la selección se distinguen entre sí en cada tema" {
        ReaderTheme.entries.forEach { theme ->
            val colors = theme.colors()
            val seen = HighlightColor.entries.associate { color ->
                color.name to highlightColor(color, theme).compositeOver(colors.background)
            } + ("SELECCIÓN" to selectionColor(colors.onBackground).compositeOver(colors.background))
            seen.forEach { (one, a) ->
                seen.filterKeys { it > one }.forEach { (other, b) ->
                    withClue("$theme: $one y $other") { channelDistance(a, b) shouldBeGreaterThanOrEqual MIN_DISTANCE }
                }
            }
        }
    }

    "el adorno del cambio de escena es el color del texto al 60 %" {
        ReaderTheme.entries.forEach { theme ->
            val text = theme.colors().onBackground
            val decor = decorationColor(text)
            withClue(theme) {
                decor.copy(alpha = 1f) shouldBe text
                decor.alpha shouldBe (0.6f plusOrMinus ALPHA_STEP)
            }
        }
    }
})

/** Lo que se pierde al guardar la transparencia en 8 bits. */
private const val ALPHA_STEP = 1f / 255f

/** La diferencia mínima en algún canal entre dos colores que tienen que distinguirse: unos 20 de 255. */
private const val MIN_DISTANCE = 0.08f

private fun contrast(
    a: Color,
    b: Color,
): Double {
    val lighter = maxOf(a.luminance(), b.luminance()).toDouble()
    val darker = minOf(a.luminance(), b.luminance()).toDouble()
    return (lighter + 0.05) / (darker + 0.05)
}

private fun channelDistance(
    a: Color,
    b: Color,
): Float = maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue))
