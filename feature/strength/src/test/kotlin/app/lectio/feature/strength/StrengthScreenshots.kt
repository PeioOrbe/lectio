package app.lectio.feature.strength

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.testing.LectioScreenshots
import com.github.takahirom.roborazzi.captureRoboImage

/*
 * Lo común de las capturas de la fuerza (docs/10 §156b). Se graban **en la tableta en vertical**, con el tamaño de las
 * maquetas que eligió el usuario (900 × 1440 dp) y no con el del móvil: la sección se usa en la Galaxy Tab S10 FE+ del
 * trípode (encargo §2). Es la cifra de las maquetas, **sin medir con `adb`** (encargo §0.4) 🟦: si la tableta da otra,
 * se cambia aquí y se regraban. A mdpi, para que cada PNG tenga los píxeles de la maqueta y no pese el triple.
 */

/** La tableta en vertical, con los cualificadores de la maqueta. */
internal const val TABLET = "es-rES-w900dp-h1440dp-xlarge-port-mdpi"

/** Un móvil, para ver que la sección no se rompe en una pantalla estrecha (la fila del PC y la batería se apila). */
internal const val PHONE = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav"

/** El tamaño de letra grande de Android (200 %), el mayor que ofrece el sistema sin accesibilidad. */
internal const val LARGE_FONT_SCALE = 2f

/**
 * El tamaño de letra del sistema, emulado con la densidad: la escala de fuente no es un cualificador de recursos (el
 * patrón de `ExperimentsScreenshotTest`).
 */
@Composable
internal fun LargeFont(
    fontScale: Float,
    content: @Composable () -> Unit,
) {
    val base = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale * base.fontScale)) { content() }
}

/** Pinta [content] con el tema de la app y lo guarda como `src/test/screenshots/[name].png`. */
internal fun ComposeContentTestRule.captureStrength(
    name: String,
    fontScale: Float = 1f,
    content: @Composable () -> Unit,
) {
    setContent {
        LargeFont(fontScale) {
            LectioTheme(dynamicColor = false) { content() }
        }
    }
    waitForIdle()
    onRoot().captureRoboImage("src/test/screenshots/$name.png", roborazziOptions = LectioScreenshots.options)
}
