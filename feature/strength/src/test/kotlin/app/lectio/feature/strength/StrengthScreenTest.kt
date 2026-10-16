package app.lectio.feature.strength

import android.content.Context
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.domain.strength.PcState
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Lo que se puede tocar en la sección (G750; contrato de la capa B §6.1): sin PC, el botón dice «Grabar sin PC» y
 * graba igual; sin permiso de cámara no se puede grabar y se ofrece pedirlo; y mientras se empieza, no se puede volver
 * a tocar.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h2400dp")
class StrengthScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun sinPcSeGrabaIgualConGrabarSinPc() {
        val intents = show(StrengthUiState(viewfinder = ViewfinderState.SHOWING, pc = PcState.Unreachable))

        compose.onNodeWithText(text(R.string.strength_record_without_pc)).performScrollTo().assertIsEnabled()
            .performClick()

        intents shouldContainExactly listOf(StrengthIntent.Record)
    }

    @Test
    fun sinPermisoDeCamaraNoSeGrabaYSeOfrecePedirlo() {
        val intents = show(StrengthUiState(viewfinder = ViewfinderState.PERMISSION_NEEDED, pc = PcState.Responds))

        compose.onNodeWithText(text(R.string.strength_record)).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.strength_camera_allow)).performClick()

        intents shouldContainExactly listOf(StrengthIntent.AllowCamera)
    }

    @Test
    fun mientrasSeEmpiezaNoSePuedeVolverATocar() {
        show(StrengthUiState(viewfinder = ViewfinderState.SHOWING, pc = PcState.Responds, starting = true))

        compose.onNodeWithText(text(R.string.strength_record_starting)).performScrollTo().assertIsNotEnabled()
    }

    private fun show(state: StrengthUiState): List<StrengthIntent> {
        val intents = mutableListOf<StrengthIntent>()
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                StrengthScreen(state = state, onIntent = { intents += it }, viewfinder = {})
            }
        }
        compose.waitForIdle()
        return intents
    }

    private fun text(id: Int): String = ApplicationProvider.getApplicationContext<Context>().getString(id)
}
