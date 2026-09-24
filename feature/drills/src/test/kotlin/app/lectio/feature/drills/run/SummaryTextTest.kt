package app.lectio.feature.drills.run

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.DrillType
import app.lectio.feature.drills.Bound
import app.lectio.feature.drills.R
import app.lectio.feature.drills.ThresholdKind
import app.lectio.feature.drills.ThresholdView
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Lo que el resumen **dice** de los aciertos y de la parada (docs/07 §4). Las capturas enseñan cómo se ve;
 * esto prueba que la explicación de la parada nombra la cifra que está en la pantalla, y que con ningún
 * ensayo que mueva la escalera no se pinta un porcentaje con denominador cero.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SummaryTextTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun laParadaDeUnEjercicioSinLadosHablaDeLaPasada() {
        show(STALLED)

        // en los siete ejercicios sin lados solo hay una cifra de aciertos: nombrar otra dejaría al lector
        // con una explicación sobre un número que no ha visto
        compose.onNodeWithText(context.getString(R.string.drills_level_stalled)).assertExists()
        compose.onNodeWithText(context.getString(R.string.drills_level_stalled_staircase)).assertDoesNotExist()
    }

    @Test
    fun laParadaDelCampoVisualHablaDeLosEnsayosQueMuevenLaEscalera() {
        show(field(correct = 16, counted = 37))

        compose.onNodeWithText(context.getString(R.string.drills_level_stalled_staircase)).assertExists()
        compose.onNodeWithText(context.getString(R.string.drills_level_stalled)).assertDoesNotExist()
    }

    @Test
    fun sinEnsayosQueMuevanLaEscaleraNoSePintaUnCeroDeCero() {
        show(field(correct = 0, counted = 0))

        compose.onNodeWithText(context.getString(R.string.drills_accuracy_staircase, 0, 0, 0))
            .assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.drills_level_stalled)).assertExists()
    }

    /** La misma pasada detenida, en el campo visual: 50 ensayos cuentan y [counted] mueven la escalera. */
    private fun field(
        correct: Int,
        counted: Int,
    ) = STALLED.copy(
        type = DrillType.VISUAL_FIELD,
        threshold = DEGREES,
        staircaseCorrect = correct,
        staircaseCounted = counted,
        leftCorrect = STALLED.correct - correct,
        leftCounted = STALLED.counted - counted,
    )

    private fun show(state: DrillRunUiState.Summary) {
        compose.setContent {
            LectioTheme(dynamicColor = false) { DrillRunScreen(state, null, onIntent = {}) }
        }
        compose.waitForIdle()
    }

    private companion object {
        /** Una pasada detenida del elemento distinto: sin lados, sus dos cifras de aciertos son la misma. */
        val STALLED = DrillRunUiState.Summary(
            type = DrillType.ODD_ONE_OUT,
            levelName = "2",
            threshold = ThresholdView(ThresholdKind.EXPOSURE_MS, 210.0, countedReversals = 12),
            correct = 30,
            counted = 50,
            staircaseCorrect = 30,
            staircaseCounted = 50,
            leftCorrect = 0,
            leftCounted = 0,
            flaggedByTiming = 0,
            flaggedByPause = 0,
            meanResponseMillis = 900,
            stoppedByTime = false,
            stoppedByFlags = false,
            timingValid = true,
            eyeDistanceCm = null,
            series = listOf(220.0, 210.0).map { ThresholdView(ThresholdKind.EXPOSURE_MS, it) },
            level = LevelNews.Stalled,
            inSession = false,
        )

        /** El límite del umbral de una pasada del campo visual, para el caso de los dos lados. */
        val DEGREES = ThresholdView(ThresholdKind.DEGREES, 3.5, Bound.AT_MOST, censoredAtHardEnd = false)
    }
}
