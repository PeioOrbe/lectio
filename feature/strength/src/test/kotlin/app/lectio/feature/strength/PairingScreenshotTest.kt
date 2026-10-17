package app.lectio.feature.strength

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * «El PC» (G750; contrato de la capa B §4.5), en la tableta: vacío, probando, y con cuatro de las respuestas de
 * «Probar conexión» —responde, responde sin token, token incorrecto y fuera de la red local—. El token que se ve es de
 * mentira.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = TABLET)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PairingScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun vacio() {
        capture("pairing_empty", PairingUiState())
    }

    /** Con la letra del sistema al 200 % (doc. 07 §10): los dos campos y los dos botones siguen a mano. */
    @Test
    fun conLaLetraGrande() {
        capture("pairing_large_font", filled(), fontScale = LARGE_FONT_SCALE)
    }

    @Test
    fun probando() {
        capture("pairing_testing", filled().copy(testing = true))
    }

    @Test
    fun elPcResponde() {
        capture("pairing_responds", filled().copy(result = PairingResult.RESPONDS))
    }

    @Test
    fun respondeSinToken() {
        capture(
            "pairing_responds_without_token",
            filled().copy(token = "", result = PairingResult.RESPONDS_WITHOUT_TOKEN),
        )
    }

    @Test
    fun tokenIncorrecto() {
        capture("pairing_wrong_token", filled().copy(result = PairingResult.WRONG_TOKEN))
    }

    @Test
    fun fueraDeLaRedLocal() {
        capture("pairing_not_local", filled().copy(address = "8.8.8.8", result = PairingResult.NOT_LOCAL))
    }

    private fun filled() = PairingUiState(address = "192.168.1.20:11435", token = "token-de-prueba-0123456789abcdef")

    private fun capture(
        name: String,
        state: PairingUiState,
        fontScale: Float = 1f,
    ) {
        compose.captureStrength(name, fontScale) { PairingScreen(state = state, onIntent = {}) }
    }
}
