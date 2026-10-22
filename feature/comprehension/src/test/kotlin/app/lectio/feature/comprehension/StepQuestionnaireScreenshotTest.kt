package app.lectio.feature.comprehension

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.QuestionType
import app.lectio.core.testing.LectioScreenshots
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El cuestionario de un paso de una sesión con plan (docs/06 §7, docs/06 §7): la retención
 * con su retraso real antes de responder, su corrección en recuento y sin WPM, la corrección de un paso del
 * par —su WPM con «2 de 3», no un porcentaje (G51)—, la de unas inmediatas cuya retención no se mide, un
 * paso «sin medir» que sigue con «Continuar» y dice que su retención tampoco se hará, y la
 * retención con la letra del sistema al 200 % (docs/07 §10).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StepQuestionnaireScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val retention = StepContext(retention = true, delayMinutes = 13, paired = true)

    private val answeringRetention = ComprehensionUiState.Answering(
        questions = listOf(1, 3, 5).map { question(it, type = QuestionType.entries[it]) },
        index = 0,
        selected = mapOf("set-1#1" to 1),
        step = retention,
    )

    @Test
    fun retencionConSuRetrasoReal() {
        capture("comprehension_step_retention", answeringRetention)
    }

    @Test
    fun retencionConLetraGrande() {
        capture("comprehension_step_retention_large_font", answeringRetention, fontScale = LARGE_FONT_SCALE)
    }

    @Test
    fun correccionDeLaRetencionEnRecuentoYSinWpm() {
        capture(
            "comprehension_step_retention_reviewed",
            ComprehensionUiState.Reviewed(
                items = listOf(
                    ReviewedItem(question(1), selectedIndex = 0, isCorrect = true, evidence = "la tubería del pozo"),
                    ReviewedItem(question(3), selectedIndex = 2, isCorrect = false, evidence = null),
                ),
                result = null,
                trapFailed = false,
                step = retention.copy(delayMinutes = 14),
                tally = Tally(correct = 2, scoring = 3),
            ),
        )
    }

    @Test
    fun correccionDeUnPasoDelParConSuWpmYElRecuento() {
        capture(
            "comprehension_step_pair_reviewed",
            ComprehensionUiState.Reviewed(
                items = listOf(
                    ReviewedItem(question(0), selectedIndex = 0, isCorrect = true, evidence = "la tubería del pozo"),
                    ReviewedItem(question(2), selectedIndex = 1, isCorrect = false, evidence = null),
                ),
                result = result(comprehension = comprehensionOf(correct = 2)),
                trapFailed = false,
                step = StepContext(paired = true),
                tally = Tally(correct = 2, scoring = 3),
            ),
        )
    }

    /** La misma en la tableta (G897): el contenido centrado, sin estirarse a lo ancho. */
    @Test
    @Config(qualifiers = TABLET)
    fun correccionDeUnPasoDelParConSuWpmYElRecuentoEnLaTableta() {
        capture(
            "comprehension_step_tablet",
            ComprehensionUiState.Reviewed(
                items = listOf(
                    ReviewedItem(question(0), selectedIndex = 0, isCorrect = true, evidence = "la tubería del pozo"),
                    ReviewedItem(question(2), selectedIndex = 1, isCorrect = false, evidence = null),
                ),
                result = result(comprehension = comprehensionOf(correct = 2)),
                trapFailed = false,
                step = StepContext(paired = true),
                tally = Tally(correct = 2, scoring = 3),
            ),
        )
    }

    @Test
    fun correccionDeUnasInmediatasSinRetencion() {
        // un trozo de cuatro ítems: 3 + 1, y la retención no se mide
        capture(
            "comprehension_step_reviewed_no_retention",
            ComprehensionUiState.Reviewed(
                items = listOf(
                    ReviewedItem(question(0), selectedIndex = 0, isCorrect = true, evidence = "la tubería del pozo"),
                    ReviewedItem(question(2), selectedIndex = 1, isCorrect = false, evidence = null),
                ),
                result = result(comprehension = comprehensionOf(correct = 2)),
                trapFailed = false,
                step = StepContext(paired = true, retentionUnmeasured = UnmeasuredReason.NOT_ENOUGH_ITEMS),
                tally = Tally(correct = 2, scoring = 3),
            ),
        )
    }

    @Test
    fun pasoSinMedirQueSigue() {
        capture(
            "comprehension_step_unmeasured",
            ComprehensionUiState.Unmeasured(
                reason = UnmeasuredReason.BLOCK_INCOMPLETE,
                result = result(comprehension = null),
                // su retención se salta con él, y lo dice
                step = StepContext(paired = true, retentionUnmeasured = UnmeasuredReason.BLOCK_INCOMPLETE),
            ),
        )
    }

    /**
     * Un paso de **línea base** mientras el corpus no está revisado (A5, docs/10 §83b): la regla de oro no
     * admite corpus de calidad A, y el del MVP viaja como B: las dos variantes del texto siguen intactas
     * y lo que falta es la revisión, que es lo que el paso dice (`CURATED_UNSIGNED`, no «no quedan»).
     * El WPM de la lectura sale con su «sin medir» al lado (regla 2), y no hay retención de la que
     * hablar: la línea base no la tiene.
     */
    @Test
    fun pasoDeLineaBaseSinVarianteCurada() {
        capture(
            "comprehension_step_baseline_unmeasured",
            ComprehensionUiState.Unmeasured(
                reason = UnmeasuredReason.CURATED_UNSIGNED,
                result = result(comprehension = null),
                step = StepContext(),
            ),
        )
    }

    /** El mismo paso con la letra del sistema al 200 % (docs/07 §10): su motivo rueda sin cortarse. */
    @Test
    fun pasoDeLineaBaseSinVarianteCuradaConLetraGrande() {
        capture(
            "comprehension_step_baseline_unmeasured_large_font",
            ComprehensionUiState.Unmeasured(
                reason = UnmeasuredReason.CURATED_UNSIGNED,
                result = result(comprehension = null),
                step = StepContext(),
            ),
            fontScale = LARGE_FONT_SCALE,
        )
    }

    private fun capture(
        name: String,
        state: ComprehensionUiState,
        fontScale: Float = 1f,
    ) {
        compose.setContent {
            val base = LocalDensity.current
            // la escala de letra no es un cualificador de recursos: se emula con la densidad, como en la biblioteca
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale * base.fontScale)) {
                LectioTheme(dynamicColor = false) {
                    ComprehensionScreen(state = state, onIntent = {}, onDone = {})
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    private companion object {
        /** El tamaño de letra grande de Android (200 %), el mayor que ofrece el sistema sin accesibilidad. */
        const val LARGE_FONT_SCALE = 2f
    }
}

/** La tableta en vertical: la de las capturas de la biblioteca. */
private const val TABLET = "es-rES-w900dp-h1440dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
