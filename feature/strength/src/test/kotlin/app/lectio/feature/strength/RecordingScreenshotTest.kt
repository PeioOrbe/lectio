package app.lectio.feature.strength

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.domain.strength.CaptureFailure
import app.lectio.domain.strength.LiveLinkState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La pantalla de grabación (G750; maqueta «Grabando sin PC»), en oscuro y en la tableta: enviando al PC, sin enlace con
 * el aviso de atrás, con cortes, sin espacio en el PC pasada la hora, con un fallo de la cámara, parando, antes del
 * primer fotograma y con la letra al 200 % (docs/07 §10).
 *
 * En todas, la frase de que **todavía no hay recuento en vivo**: el sitio donde la maqueta ponía el recuento no se
 * queda vacío ni finge uno.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = TABLET)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecordingScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun enviandoAlPc() {
        capture("recording_sending", sending())
    }

    @Test
    fun sinEnlaceYDespuesDeTocarAtras() {
        capture("recording_offline_back_hint", sending().copy(link = LiveLinkState.OFFLINE, backHint = true))
    }

    @Test
    fun conCortesDelEnlace() {
        capture("recording_dropping", sending().copy(link = LiveLinkState.DROPPING, liveGapCount = 2))
    }

    @Test
    fun elPcSinEspacioPasadaLaHora() {
        capture(
            "recording_storage_full",
            sending().copy(
                link = LiveLinkState.PC_STORAGE_FULL,
                liveGapCount = 1,
                elapsedMicros = (3_600L + 2 * 60 + 3) * 1_000_000,
            ),
        )
    }

    @Test
    fun laCamaraFallaYSePara() {
        capture("recording_camera_failure", sending().copy(failure = CaptureFailure.Camera, stopping = true))
    }

    @Test
    fun parando() {
        capture("recording_stopping", sending().copy(stopping = true))
    }

    @Test
    fun antesDelPrimerFotograma() {
        capture("recording_not_started", sending().copy(elapsedMicros = null))
    }

    @Test
    fun conLetraGrande() {
        capture("recording_large_font", sending().copy(backHint = true), fontScale = LARGE_FONT_SCALE)
    }

    private fun sending() = RecordingUiState(
        elapsedMicros = (23L * 60 + 15) * 1_000_000,
        link = LiveLinkState.SENDING,
    )

    private fun capture(
        name: String,
        state: RecordingUiState,
        fontScale: Float = 1f,
    ) {
        compose.captureStrength(name, fontScale) { RecordingScreen(state = state, onIntent = {}) }
    }
}
