package app.lectio.feature.reader

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioReaderTheme
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.ReaderTheme
import app.lectio.feature.reader.components.BlockSummaryScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El bloque de calibración **no deja sesión** (docs/timing-verification.md), así que ninguno de sus dos avisos
 * puede decir cómo cuenta una (P1, docs/00): ni el resumen con el timing no válido ni el aviso previo del ahorro
 * de batería. Una lectura de verdad sigue diciéndolo, porque en ella es cierto.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
class CalibrationNoticesTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun elResumenDeUnaCalibracionConTimingNoValidoNoHablaDeUnaSesion() {
        showSummary(calibration = true)
        compose.onNodeWithText(timing(I18nR.string.reader_calibration_timing_invalid)).assertExists()
        compose.onNodeWithText(timing(I18nR.string.reader_summary_timing_invalid)).assertDoesNotExist()
    }

    @Test
    fun elResumenDeUnaLecturaConTimingNoValidoSigueDiciendoComoCuentaLaSesion() {
        showSummary(calibration = false)
        compose.onNodeWithText(timing(I18nR.string.reader_summary_timing_invalid)).assertExists()
        compose.onNodeWithText(timing(I18nR.string.reader_calibration_timing_invalid)).assertDoesNotExist()
    }

    @Test
    fun conElAhorroDeBateriaElAvisoDeLaCalibracionNoHablaDeUnaSesion() {
        showWarnings(calibration = true)
        compose.onNodeWithText(context.getString(I18nR.string.reader_calibration_warning_power_save)).assertExists()
        compose.onNodeWithText(context.getString(I18nR.string.reader_warning_power_save)).assertDoesNotExist()
    }

    @Test
    fun conElAhorroDeBateriaElAvisoDeUnaLecturaSigueDiciendoComoCuentaLaSesion() {
        showWarnings(calibration = false)
        compose.onNodeWithText(context.getString(I18nR.string.reader_warning_power_save)).assertExists()
        compose.onNodeWithText(context.getString(I18nR.string.reader_calibration_warning_power_save))
            .assertDoesNotExist()
    }

    private fun showSummary(calibration: Boolean) {
        compose.setContent {
            LectioTheme(darkTheme = true, dynamicColor = false) {
                BlockSummaryScreen(
                    BlockSummary(
                        wordsPresented = 200,
                        activeMillis = 30_400,
                        nominalWpm = 400,
                        achievedWpm = 394.7,
                        backtrackCount = 0,
                        timingValid = false,
                        timingJitterFrames = JITTER,
                        completed = true,
                        timingErrorMeanFrames = 0.8,
                        calibration = calibration,
                    ),
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()
    }

    private fun showWarnings(calibration: Boolean) {
        compose.setContent {
            LectioReaderTheme(ReaderTheme.DARK) {
                ReaderScreen(
                    ReaderUiState.Warnings(
                        powerSaveActive = true,
                        animationsDisabled = false,
                        calibration = calibration,
                    ),
                    onIntent = {},
                    onOpenSettings = {},
                )
            }
        }
        compose.waitForIdle()
    }

    private fun timing(id: Int) = context.getString(id, JITTER)

    private companion object {
        const val JITTER = 2.31
    }
}
