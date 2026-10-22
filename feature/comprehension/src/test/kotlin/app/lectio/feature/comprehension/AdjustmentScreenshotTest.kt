package app.lectio.feature.comprehension

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.core.testing.LectioScreenshots
import app.lectio.engine.adaptive.AdjustmentReason
import app.lectio.engine.adaptive.Estimate
import app.lectio.engine.adaptive.FatigueAdvice
import app.lectio.engine.adaptive.Lever
import app.lectio.engine.adaptive.PlateauAdvice
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Las caras del resumen con «Qué cambia» (docs/07 §7.4): por reglas, con la curva y su
 * sostenible «±», sin medir, con un nivel desbloqueado y con la propuesta de bajar. En todas, los
 * tres números juntos, los retrocesos y la fatiga declarada debajo, y el motivo en una frase.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AdjustmentScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val thresholds = thresholdsOf(SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null))

    @Suppress("LongParameterList") // cada parte del ajuste con su nombre; cada captura pone solo las suyas
    private fun change(
        reason: AdjustmentReason,
        before: Int,
        after: Int,
        sustainable: Estimate? = null,
        curveActive: Boolean = false,
        observations: Int = 3,
        probeWpm: Int? = null,
        fatigue: FatigueAdvice = FatigueAdvice.NONE,
        plateau: List<PlateauAdvice> = emptyList(),
    ) = TargetChange(
        reason = reason, targetBefore = before, targetAfter = after, sustainable = sustainable,
        curveActive = curveActive, observationCount = observations, probeWpm = probeWpm,
        fatigueAdvice = fatigue, plateauAdvice = plateau, thresholds = thresholds,
    )

    /**
     * Una sesión libre del RSVP, o una del programa si lleva [level]: esa es siempre del modo 5
     * (`ProgramPlan.PROGRAM_MODE`, G131). Las dos con retrocesos; la subvocalización, solo donde se
     * pregunta (`scalesFor`), que es en el RSVP y no sobre la página.
     */
    private fun ready(
        change: TargetChange?,
        figures: ResultFigures = ResultFigures(420.0, 0.83, 300.0),
        level: LevelStatus? = null,
        mode: ReadingMode = if (level == null) ReadingMode.RSVP else ReadingMode.GUIDED_FIXATIONS,
    ) = AdjustmentUiState.Ready(
        title = "El suelo que baja",
        mode = mode,
        genre = TextGenre.DIVULGACION,
        levelId = level?.levelId,
        figures = figures,
        backtracks = Backtracks(count = 4, per100Words = 4 * 100.0 / 440),
        fatigue = DeclaredFatigue(
            visual = 3,
            mental = 5,
            perceivedDifficulty = 6,
            concentration = 7,
            subvocalization = 2.takeIf { FatigueScale.SUBVOCALIZATION in scalesFor(mode) },
        ),
        change = change,
        level = level,
    )

    private fun capture(
        name: String,
        state: AdjustmentUiState,
    ) {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                AdjustmentScreen(state = state, onIntent = {}, onDone = {})
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    @Test
    fun porReglasAntesDeQueLaCurvaGobierne() {
        capture(
            "adjustment_rules",
            ready(change(AdjustmentReason.RULE_INCREASE, before = 420, after = 441, observations = 3)),
        )
    }

    @Test
    fun conLaCurvaLaSostenibleLlevaSuIncertidumbreYElSondeoSeAnuncia() {
        capture(
            "adjustment_curve",
            ready(
                change(
                    AdjustmentReason.CURVE, before = 420, after = 435, sustainable = Estimate(435, 38),
                    curveActive = true, observations = 12, probeWpm = 500, fatigue = FatigueAdvice.SHORTEN_SESSION,
                    plateau = listOf(
                        PlateauAdvice.Probe,
                        PlateauAdvice.ChangeLever(Lever.WORDS_PER_FIXATION, 1, 2),
                        PlateauAdvice.ChangeGenre,
                    ),
                ),
            ),
        )
    }

    /** La misma en la tableta (G897): el contenido centrado, sin estirarse a lo ancho. */
    @Test
    @Config(qualifiers = TABLET)
    fun conLaCurvaLaSostenibleLlevaSuIncertidumbreYElSondeoSeAnunciaEnLaTableta() {
        capture(
            "adjustment_curve_tablet",
            ready(
                change(
                    AdjustmentReason.CURVE, before = 420, after = 435, sustainable = Estimate(435, 38),
                    curveActive = true, observations = 12, probeWpm = 500, fatigue = FatigueAdvice.SHORTEN_SESSION,
                    plateau = listOf(
                        PlateauAdvice.Probe,
                        PlateauAdvice.ChangeLever(Lever.WORDS_PER_FIXATION, 1, 2),
                        PlateauAdvice.ChangeGenre,
                    ),
                ),
            ),
        )
    }

    @Test
    fun sinMedirNoSeMueveNadaYSeDice() {
        capture(
            "adjustment_not_measured",
            ready(
                change(AdjustmentReason.NOT_MEASURED, before = 300, after = 300, observations = 2),
                figures = ResultFigures(760.0, null, null),
            ),
        )
    }

    @Test
    fun conElNivelSiguienteDesbloqueado() {
        capture(
            "adjustment_level_unlocked",
            ready(
                change(AdjustmentReason.RULE_HOLD, before = 300, after = 300, observations = 3),
                level = LevelStatus(
                    levelId = 2, qualifying = 3, needed = 3, minComprehensionRaw = 0.85, distinctGenres = 1,
                    genresNeeded = 1, transferMissing = false, unlockedLevelId = 3, demotion = null,
                ),
            ),
        )
    }

    @Test
    fun conLaPropuestaDeBajarYSusDosBotones() {
        capture(
            "adjustment_level_demotion",
            ready(
                change(AdjustmentReason.RULE_DECREASE, before = 300, after = 278, observations = 5),
                figures = ResultFigures(300.0, 0.62, 148.0),
                level = LevelStatus(
                    levelId = 4, qualifying = 1, needed = 4, minComprehensionRaw = 0.85, distinctGenres = 1,
                    genresNeeded = 1, transferMissing = false, unlockedLevelId = null,
                    demotion = DemotionProposal(toLevelId = 3, thresholdRaw = 0.70, streak = 3),
                ),
            ),
        )
    }
}

/** La tableta en vertical: la de las capturas de la biblioteca. */
private const val TABLET = "es-rES-w900dp-h1440dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
