package app.lectio.feature.profile

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.testing.LectioScreenshots
import app.lectio.domain.BASELINE_ROUND_GAP
import app.lectio.domain.MeasuredBaseline
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Las dos caras del perfil (docs/10 §156b): recién instalado, en el nivel 1 con todo a cero y la
 * línea base sin hacer; y en el nivel 3 con progreso, dos niveles superados y los totales.
 * En ninguna aparece un WPM de resultado. Roborazzi las compara con `src/test/screenshots`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProfileScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun capture(
        name: String,
        state: ProfileUiState,
        fontScale: Float = 1f,
    ) {
        compose.setContent {
            LargeFont(fontScale) {
                LectioTheme(dynamicColor = false) {
                    ProfileScreen(state = state, onIntent = {}, onBack = {})
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    @Test
    fun nivelUnoRecienInstalado() {
        capture("profile_level1_fresh", ProfileMapping.state(Samples.fresh()))
    }

    @Test
    fun nivelTresConProgreso() {
        capture("profile_level3_progress", ProfileMapping.state(Samples.atLevel3()))
    }

    /** La misma en la tableta (G897): el contenido centrado, sin estirarse a lo ancho. */
    @Test
    @Config(qualifiers = TABLET)
    fun nivelTresConProgresoEnLaTableta() {
        capture("profile_tablet", ProfileMapping.state(Samples.atLevel3()))
    }

    /**
     * El nivel 2, el de grupos, con la propuesta de bajar y los números de la regla. Desde la fase 6 su
     * palanca la aplica el paso de grupos de la sesión completa, y el perfil ya no dice lo contrario (G133).
     */
    @Test
    fun nivelDosDeGruposProponiendoBajar() {
        capture("profile_level2_demotion", ProfileMapping.state(Samples.atLevel2Demoting()))
    }

    /** Con la letra del sistema al 200 % (docs/07 §10): el nivel, su criterio y la lista ruedan sin cortarse. */
    @Test
    fun nivelTresConLetraGrande() {
        capture("profile_level3_large_font", ProfileMapping.state(Samples.atLevel3()), fontScale = LARGE_FONT_SCALE)
    }

    /**
     * La línea base como está hoy (docs/10 §83b): sin hacer, con textos para la primera ronda y con el
     * corpus sin revisar (A5). La tarjeta ofrece hacerla y dice **antes** que la comprensión saldrá «sin
     * medir» y que esta pasada no servirá como línea base; y que entrenar no está bloqueado mientras tanto.
     */
    @Test
    fun laLineaBaseSinHacerConElCorpusSinRevisar() {
        capture(
            "profile_baseline_unsigned",
            ProfileMapping.state(Samples.fresh(), Samples.baselineProgress()),
        )
    }

    /** Sin textos reservados sin leer no se puede hacer, y se dice cuántos hay de los que pide. */
    @Test
    fun laLineaBaseSinTextosReservados() {
        capture(
            "profile_baseline_missing",
            ProfileMapping.state(Samples.fresh(), Samples.baselineMissing(available = 1)),
        )
    }

    /**
     * Medida la primera ronda, la segunda espera siete días (docs/10 §85b) y se dice que se ha entrenado
     * entre medias. El WPM de la línea base sale **con** su comprensión (regla 2).
     */
    @Test
    fun laSegundaRondaEsperandoYContaminada() {
        val overview = Samples.atLevel3().let {
            it.copy(
                profile = it.profile.copy(
                    baselineWpm = 240,
                    baselineComprehension = 0.83,
                    baselineMeasuredAt = MEASURED_AT,
                ),
            )
        }
        capture("profile_baseline_second_round", ProfileMapping.state(overview, SECOND_ROUND))
    }

    /** La tarjeta de la línea base con la letra al 200 % (docs/07 §10): sus avisos ruedan sin cortarse. */
    @Test
    fun laLineaBaseConLetraGrande() {
        capture(
            "profile_baseline_large_font",
            ProfileMapping.state(Samples.fresh(), Samples.baselineProgress()),
            fontScale = LARGE_FONT_SCALE,
        )
    }

    private companion object {
        val MEASURED_AT: Instant = Instant.parse("2026-09-21T10:00:00Z")

        /** La primera ronda medida y la segunda pendiente, con entrenamiento entre medias. */
        val SECOND_ROUND = Samples.baselineProgress(
            round = 2,
            availableAt = MEASURED_AT.plus(BASELINE_ROUND_GAP),
            contaminated = true,
            measured = listOf(
                MeasuredBaseline(sessionId = "b1", measuredAt = MEASURED_AT, wpm = 240, comprehension = 0.83),
            ),
        )
    }
}

/** La tableta en vertical: la de las capturas de la biblioteca. */
private const val TABLET = "es-rES-w900dp-h1440dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
