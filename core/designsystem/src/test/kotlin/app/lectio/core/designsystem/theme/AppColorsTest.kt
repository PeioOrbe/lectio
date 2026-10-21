package app.lectio.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

/**
 * La paleta de la app fuera de los lectores (G638) con los umbrales de docs/07 §1.1, como números comprobables y
 * no como adjetivos, igual que `ReaderColorsTest` y `ClaimColorsTest`. Los tres esquemas: claro, oscuro y alto
 * contraste.
 *
 * Contraste según WCAG 2: (L1 + 0,05) / (L2 + 0,05) sobre luminancias relativas.
 */
class AppColorsTest : StringSpec({

    "el texto supera el 4,5:1 de WCAG AA sobre su fondo en los tres esquemas" {
        SCHEMES.forEach { (scheme, colors) ->
            TEXT_ON_GROUND.forEach { pair ->
                withClue("$scheme: ${pair.name}") {
                    contrast(pair.text(colors), pair.ground(colors)) shouldBeGreaterThanOrEqual 4.5
                }
            }
        }
    }

    "el alto contraste supera el 7:1 de WCAG AAA en el texto sobre el fondo" {
        val colors = appColorScheme(darkTheme = true, highContrast = true)
        contrast(colors.onSurface, colors.surface) shouldBeGreaterThanOrEqual 7.0
        contrast(colors.onBackground, colors.background) shouldBeGreaterThanOrEqual 7.0
    }

    "los papeles que fija la capa E tienen el valor de su tabla" {
        // capa E §3.1; el claro es el de las maquetas: papel, tinta y teja
        TABLE.forEach { row ->
            withClue(row.role) {
                row.of(appColorScheme(darkTheme = false)) shouldBe Color(row.light)
                row.of(appColorScheme(darkTheme = true)) shouldBe Color(row.dark)
                row.of(appColorScheme(darkTheme = true, highContrast = true)) shouldBe Color(row.highContrast)
            }
        }
    }

    "ningún papel se queda en el color por defecto de Material" {
        // Los morados de Material salen en cuanto un papel se olvida. Negro y blanco pueden coincidir con los de
        // Material sin ser un olvido: el texto sobre la teja del claro es blanco en los dos.
        val defaults = mapOf(false to lightColorScheme(), true to darkColorScheme())
        SCHEMES.forEach { (scheme, colors) ->
            val material = defaults.getValue(colors.background.luminance() < HALF)
            ROLES.forEach { (role, of) ->
                val color = of(colors)
                if (color != Color.Black && color != Color.White) {
                    withClue("$scheme: $role") { color shouldNotBe of(material) }
                }
            }
        }
    }

    "alto contraste tiene su esquema y manda sobre el claro y el oscuro" {
        // Sin él, apagar el color dinámico dejaba «Alto contraste» idéntico a «Oscuro» (capa E, punto 15)
        val highContrast = appColorScheme(darkTheme = true, highContrast = true)
        highContrast.background shouldNotBe appColorScheme(darkTheme = true).background
        appColorScheme(darkTheme = false, highContrast = true) shouldBe highContrast
    }
})

private const val HALF = 0.5f

private val SCHEMES = listOf(
    "claro" to appColorScheme(darkTheme = false),
    "oscuro" to appColorScheme(darkTheme = true),
    "alto contraste" to appColorScheme(darkTheme = true, highContrast = true),
)

private class TextOnGround(
    val name: String,
    val text: ColorScheme.() -> Color,
    val ground: ColorScheme.() -> Color,
)

/**
 * Los pares de capa E §3.1 y los que la tabla no nombra pero la app pinta: una tarjeta de Material sin colores
 * propios va sobre `surfaceContainerHighest` y un diálogo sobre `surfaceContainerHigh`, y los dos llevan texto
 * secundario y botones de texto en el color primario; `tertiary` y `error` son texto de avisos sobre el fondo.
 */
private val TEXT_ON_GROUND = listOf(
    TextOnGround("onSurface/surface", { onSurface }, { surface }),
    TextOnGround("onBackground/background", { onBackground }, { background }),
    TextOnGround("onSurfaceVariant/surface", { onSurfaceVariant }, { surface }),
    TextOnGround("onSurfaceVariant/surfaceContainerLow", { onSurfaceVariant }, { surfaceContainerLow }),
    TextOnGround("onSurfaceVariant/surfaceContainerLowest", { onSurfaceVariant }, { surfaceContainerLowest }),
    TextOnGround("onSurfaceVariant/surfaceContainer", { onSurfaceVariant }, { surfaceContainer }),
    TextOnGround("onSurfaceVariant/surfaceContainerHigh", { onSurfaceVariant }, { surfaceContainerHigh }),
    TextOnGround("onSurfaceVariant/surfaceContainerHighest", { onSurfaceVariant }, { surfaceContainerHighest }),
    TextOnGround("onSurfaceVariant/surfaceVariant", { onSurfaceVariant }, { surfaceVariant }),
    TextOnGround("primary/surface", { primary }, { surface }),
    TextOnGround("primary/surfaceContainerLow", { primary }, { surfaceContainerLow }),
    TextOnGround("primary/surfaceContainerLowest", { primary }, { surfaceContainerLowest }),
    TextOnGround("primary/surfaceContainer", { primary }, { surfaceContainer }),
    TextOnGround("primary/surfaceContainerHigh", { primary }, { surfaceContainerHigh }),
    TextOnGround("primary/surfaceContainerHighest", { primary }, { surfaceContainerHighest }),
    TextOnGround("onPrimary/primary", { onPrimary }, { primary }),
    TextOnGround("onPrimaryContainer/primaryContainer", { onPrimaryContainer }, { primaryContainer }),
    TextOnGround("onSecondary/secondary", { onSecondary }, { secondary }),
    TextOnGround("onSecondaryContainer/secondaryContainer", { onSecondaryContainer }, { secondaryContainer }),
    TextOnGround("tertiary/surface", { tertiary }, { surface }),
    TextOnGround("onTertiary/tertiary", { onTertiary }, { tertiary }),
    TextOnGround("onTertiaryContainer/tertiaryContainer", { onTertiaryContainer }, { tertiaryContainer }),
    TextOnGround("error/surface", { error }, { surface }),
    TextOnGround("onError/error", { onError }, { error }),
    TextOnGround("onErrorContainer/errorContainer", { onErrorContainer }, { errorContainer }),
    TextOnGround("inverseOnSurface/inverseSurface", { inverseOnSurface }, { inverseSurface }),
    TextOnGround("inversePrimary/inverseSurface", { inversePrimary }, { inverseSurface }),
)

private class TableRow(
    val role: String,
    val of: ColorScheme.() -> Color,
    val light: Long,
    val dark: Long,
    val highContrast: Long,
)

/** La tabla de capa E §3.1, fila por fila: claro, oscuro 🟦 y alto contraste 🟦. */
private val TABLE = listOf(
    TableRow("background", { background }, 0xFFF4F2ED, 0xFF161519, 0xFF000000),
    TableRow("surface", { surface }, 0xFFF4F2ED, 0xFF161519, 0xFF000000),
    TableRow("surfaceContainerLowest", { surfaceContainerLowest }, 0xFFFBFAF7, 0xFF1E1D21, 0xFF000000),
    TableRow("surfaceContainerLow", { surfaceContainerLow }, 0xFFFBFAF7, 0xFF1E1D21, 0xFF000000),
    TableRow("surfaceContainer", { surfaceContainer }, 0xFFF8F6F1, 0xFF232227, 0xFF0A0A0A),
    TableRow("surfaceVariant", { surfaceVariant }, 0xFFE9E4D8, 0xFF2C2A2F, 0xFF262626),
    TableRow("onBackground", { onBackground }, 0xFF1A1A1E, 0xFFECE8E0, 0xFFFFFFFF),
    TableRow("onSurface", { onSurface }, 0xFF1A1A1E, 0xFFECE8E0, 0xFFFFFFFF),
    TableRow("onSurfaceVariant", { onSurfaceVariant }, 0xFF5C5A55, 0xFFB5AFA4, 0xFFFFFFFF),
    TableRow("outline", { outline }, 0xFFC9C4B8, 0xFF5A564F, 0xFFFFFFFF),
    TableRow("outlineVariant", { outlineVariant }, 0xFFDDD9D0, 0xFF34322E, 0xFF8A8A8A),
    TableRow("primary", { primary }, 0xFFC0432A, 0xFFE8806A, 0xFFE06C4A),
    TableRow("onPrimary", { onPrimary }, 0xFFFFFFFF, 0xFF2A0E07, 0xFF000000),
    TableRow("primaryContainer", { primaryContainer }, 0xFFF6DED6, 0xFF6E2617, 0xFFE06C4A),
    TableRow("onPrimaryContainer", { onPrimaryContainer }, 0xFF5A1B0E, 0xFFFFDBD1, 0xFF000000),
    TableRow("secondaryContainer", { secondaryContainer }, 0xFF1A1A1E, 0xFFECE8E0, 0xFFFFFFFF),
    TableRow("onSecondaryContainer", { onSecondaryContainer }, 0xFFF4F2ED, 0xFF161519, 0xFF000000),
)

/** Todos los papeles del esquema de Material 3, con su nombre para el mensaje. */
private val ROLES: List<Pair<String, ColorScheme.() -> Color>> = listOf(
    "primary" to { primary },
    "onPrimary" to { onPrimary },
    "primaryContainer" to { primaryContainer },
    "onPrimaryContainer" to { onPrimaryContainer },
    "inversePrimary" to { inversePrimary },
    "secondary" to { secondary },
    "onSecondary" to { onSecondary },
    "secondaryContainer" to { secondaryContainer },
    "onSecondaryContainer" to { onSecondaryContainer },
    "tertiary" to { tertiary },
    "onTertiary" to { onTertiary },
    "tertiaryContainer" to { tertiaryContainer },
    "onTertiaryContainer" to { onTertiaryContainer },
    "background" to { background },
    "onBackground" to { onBackground },
    "surface" to { surface },
    "onSurface" to { onSurface },
    "surfaceVariant" to { surfaceVariant },
    "onSurfaceVariant" to { onSurfaceVariant },
    "surfaceTint" to { surfaceTint },
    "inverseSurface" to { inverseSurface },
    "inverseOnSurface" to { inverseOnSurface },
    "error" to { error },
    "onError" to { onError },
    "errorContainer" to { errorContainer },
    "onErrorContainer" to { onErrorContainer },
    "outline" to { outline },
    "outlineVariant" to { outlineVariant },
    "scrim" to { scrim },
    "surfaceBright" to { surfaceBright },
    "surfaceDim" to { surfaceDim },
    "surfaceContainer" to { surfaceContainer },
    "surfaceContainerHigh" to { surfaceContainerHigh },
    "surfaceContainerHighest" to { surfaceContainerHighest },
    "surfaceContainerLow" to { surfaceContainerLow },
    "surfaceContainerLowest" to { surfaceContainerLowest },
    "primaryFixed" to { primaryFixed },
    "primaryFixedDim" to { primaryFixedDim },
    "onPrimaryFixed" to { onPrimaryFixed },
    "onPrimaryFixedVariant" to { onPrimaryFixedVariant },
    "secondaryFixed" to { secondaryFixed },
    "secondaryFixedDim" to { secondaryFixedDim },
    "onSecondaryFixed" to { onSecondaryFixed },
    "onSecondaryFixedVariant" to { onSecondaryFixedVariant },
    "tertiaryFixed" to { tertiaryFixed },
    "tertiaryFixedDim" to { tertiaryFixedDim },
    "onTertiaryFixed" to { onTertiaryFixed },
    "onTertiaryFixedVariant" to { onTertiaryFixedVariant },
)

private fun contrast(
    a: Color,
    b: Color,
): Double {
    val lighter = maxOf(a.luminance(), b.luminance()).toDouble()
    val darker = minOf(a.luminance(), b.luminance()).toDouble()
    return (lighter + 0.05) / (darker + 0.05)
}
