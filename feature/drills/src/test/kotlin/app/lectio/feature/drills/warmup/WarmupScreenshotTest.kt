package app.lectio.feature.drills.warmup

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.engine.drills.warmup.WarmupScript
import app.lectio.feature.drills.Screenshots
import app.lectio.feature.drills.Screenshots.capture
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El calentamiento (docs/10 §120 b+d y §121d): antes de empezar, en una sesión —con «Saltar»—, también con
 * la letra al 200 %; y en marcha, fijado a los 5 s del seguimiento del punto.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = Screenshots.QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WarmupScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun antesDeEmpezarEnUnaSesion() {
        compose.capture("drills_warmup_ready") { WarmupScreen(READY, onIntent = {}) }
    }

    @Test
    fun antesDeEmpezarConLetraGrande() {
        compose.capture("drills_warmup_ready_large_font", fontScale = Screenshots.LARGE_FONT_SCALE) {
            WarmupScreen(READY, onIntent = {})
        }
    }

    @Test
    fun enMarchaSiguiendoElPunto() {
        compose.capture("drills_warmup_running") {
            WarmupScreen(
                WarmupUiState.Running(2, inSession = true, script = WarmupScript.full(), frozenAtNanos = FIVE_SECONDS),
                onIntent = {},
            )
        }
    }

    private companion object {
        val READY = WarmupUiState.Ready(2, inSession = true)
        const val FIVE_SECONDS = 5_000_000_000L
    }
}
