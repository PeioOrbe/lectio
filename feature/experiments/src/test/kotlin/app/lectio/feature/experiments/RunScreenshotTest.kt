package app.lectio.feature.experiments

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.testing.LectioScreenshots
import app.lectio.domain.ChunkFitNote
import app.lectio.domain.ConfigDivergence
import app.lectio.domain.ExperimentReport
import app.lectio.domain.FramePeriodNote
import app.lectio.domain.LeftOutReadings
import app.lectio.domain.OtherDeviceNote
import app.lectio.engine.metrics.CannotSayReason
import app.lectio.engine.metrics.PredictionVerdict
import app.lectio.engine.metrics.ScoreFormula
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El experimento con su informe (docs/10 §156b): recién preregistrado y sin nada medido, con las cinco
 * filas llenas, con una fila que no compara nada, con sesiones en una sola condición, con la plaza que
 * toca ya cumplida por otra lectura, cerrado con su conclusión, y con la letra al 200 % (docs/07 §10).
 * Y dos de lo que el informe no puede prometer: lecturas hechas en otro móvil (docs/10 §14a), y la
 * condición agrupada con un objetivo por encima del tope, lecturas con la temporización proporcional y la
 * desviación del periodo de fotograma medido (docs/08 §3.1 y §3.2).
 *
 * **Lo que estas capturas vigilan** es justo lo que la pantalla no puede hacer mal sin faltar a la
 * verdad: que el WPM real no salga nunca sin la comprensión al lado (regla 2), que ninguna cadena diga
 * cuál condición es mejor (docs/10 §132b), que el veredicto de la predicción y el «no distinguen» se
 * lean como dos frases distintas, que la fila que no compara se vea con su motivo y que sin ninguna
 * lectura medida no aparezca una tabla de ceros.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RunScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    /** Recién preregistrado: no hay tabla, y lo que se dice es que no se ha medido nada. */
    @Test
    @Config(qualifiers = TALL)
    fun recienPreregistradoNoHayTablaQueEnsenar() {
        capture("run_report_empty", state(RunSamples.report()))
    }

    /** Las cinco filas llenas, con la diferencia, la dispersión y el veredicto de la predicción. */
    @Test
    @Config(qualifiers = TALL)
    fun lasCincoFilasConSusDosCondiciones() {
        capture("run_report_full", state(full()))
    }

    /** La misma en la tableta (G897): el contenido centrado, sin estirarse a lo ancho. */
    @Test
    @Config(qualifiers = TABLET_TALL)
    fun lasCincoFilasConSusDosCondicionesEnLaTableta() {
        capture("run_tablet", state(full()))
    }

    /** Los retrocesos contra la lectura convencional: la fila se enseña igual, con su motivo. */
    @Test
    @Config(qualifiers = TALL)
    fun laFilaQueNoComparaSeEnsenaIgual() {
        capture("run_report_not_comparable", state(notComparable()))
    }

    /** Hay lecturas medidas y solo en una condición: no es «sin datos», y tampoco hay qué comparar. */
    @Test
    @Config(qualifiers = TALL)
    fun conSesionesEnUnaSolaCondicion() {
        capture("run_report_one_arm", state(oneArm()))
    }

    /** Cerrado y con la conclusión escrita: ya no se ofrece cerrarlo otra vez. */
    @Test
    @Config(qualifiers = TALL)
    fun cerradoYConSuConclusion() {
        capture(
            "run_report_closed",
            state(
                report = RunSamples.report(
                    run = ExperimentSamples.run(endedAt = ExperimentSamples.AT, conclusion = CONCLUSION),
                    done = ExperimentSamples.TOTAL_SLOTS,
                    rows = RunSamples.measuredRows(sessions = 12),
                    verdict = PredictionVerdict.Holds,
                ),
                next = null,
                conclusion = CONCLUSION,
            ),
        )
    }

    /**
     * La plaza que toca ya la cumplió otra lectura: el aviso **sustituye al botón**, porque reintentar
     * volvería a la misma plaza y esa sesión no contaría (`Started.SlotTaken`).
     */
    @Test
    @Config(qualifiers = TALL)
    fun laPlazaQueTocaYaEstaCumplida() {
        capture("run_report_slot_taken", state(full(), slotTaken = true))
    }

    /** Dos lecturas se hicieron en otro móvil: no entran en la comparación, y se dice en qué móviles. */
    @Test
    @Config(qualifiers = TALL)
    fun conLecturasDeOtroMovil() {
        capture(
            "run_report_other_device",
            state(full().copy(otherDevice = OtherDeviceNote(count = 2, models = listOf("Google Pixel 6")))),
        )
    }

    /**
     * La condición agrupada con el objetivo por encima del tope del coste fijo, una lectura con la
     * temporización proporcional y la mayor desviación del periodo medido, que va con un decimal.
     */
    @Test
    @Config(qualifiers = TALL)
    fun laCondicionAgrupadaPorEncimaDelTope() {
        capture(
            "run_report_chunk_over",
            state(
                full().copy(
                    run = full().run.copy(targetWpm = 800),
                    framePeriod = FramePeriodNote(measured = 5, readings = 6, worstRelativeDeviation = 0.003),
                    chunkFit = ChunkFitNote(
                        targetWpm = 800,
                        maxWpm = 750,
                        wordsPerFixation = 2,
                        fixedCostMillis = 80,
                        proportionalReadings = 1,
                        fixedCostReadings = 2,
                    ),
                ),
            ),
        )
    }

    @Test
    fun noEstaGuardado() {
        capture("run_report_not_found", RunUiState(RunContent.NotFound))
    }

    @Test
    fun noSePudoLeer() {
        capture("run_report_failed", RunUiState(RunContent.Failed))
    }

    @Test
    @Config(qualifiers = TALL)
    fun elInformeConLetraGrande() {
        capture("run_report_large_font", state(full()), fontScale = LARGE_FONT_SCALE)
    }

    /** Un experimento a medias, con todo lo que el informe tiene que contar de lo que deja fuera. */
    private fun full(): ExperimentReport = RunSamples.report(
        done = 6,
        rows = RunSamples.measuredRows(sessions = 3),
        verdict = PredictionVerdict.Fails,
        leftOut = LeftOutReadings(notMeasured = 1, excludedFromAnalysis = 1),
        scoreFormulaId = ScoreFormula.CHANCE_CORRECTED,
        otherScoreFormula = 1,
        divergence = ConfigDivergence(divergentFirst = 1),
        framePeriod = FramePeriodNote(measured = 5, readings = 6),
        chunkFit = ChunkFitNote(targetWpm = 350, maxWpm = 750, wordsPerFixation = 2, fixedCostReadings = 3),
    )

    /** Con una fila que no compara nada entre estas dos condiciones, y su predicción sobre ella. */
    private fun notComparable(): ExperimentReport = RunSamples.report(
        run = ExperimentSamples.run().copy(prediction = BACKTRACK_PREDICTION),
        done = 6,
        rows = RunSamples.rows(
            values = mapOf(
                ExperimentMetric.EFFECTIVE_WPM to (listOf(371.0, 365.0) to listOf(377.0, 380.0)),
                ExperimentMetric.ACHIEVED_WPM to (listOf(441.0, 430.0) to listOf(438.0, 445.0)),
                ExperimentMetric.COMPREHENSION_RAW to (listOf(0.84, 0.85) to listOf(0.86, 0.85)),
                ExperimentMetric.VISUAL_FATIGUE to (listOf(4.1, 4.3) to listOf(3.8, 3.9)),
            ),
            notComparable = setOf(ExperimentMetric.BACKTRACKS_PER_100_WORDS),
        ),
        verdict = PredictionVerdict.CannotSay(CannotSayReason.PREDICTION_NOT_COMPARABLE),
    )

    /** Sesiones medidas en una sola de las dos condiciones. */
    private fun oneArm(): ExperimentReport = RunSamples.report(
        done = 2,
        rows = RunSamples.rows(
            values = mapOf(
                ExperimentMetric.EFFECTIVE_WPM to (listOf(371.0, 365.0) to emptyList<Double>()),
                ExperimentMetric.ACHIEVED_WPM to (listOf(441.0, 430.0) to emptyList<Double>()),
                ExperimentMetric.COMPREHENSION_RAW to (listOf(0.84, 0.85) to emptyList<Double>()),
            ),
        ),
    )

    private fun state(
        report: ExperimentReport,
        next: NextSession? = NextSession.Ready(
            sessionNumber = report.done + 1,
            totalSessions = report.planned,
            arm = RunSamples.ARMS[0],
            drift = null,
        ),
        conclusion: String = "",
        slotTaken: Boolean = false,
    ) = RunUiState(
        content = RunMapping.content(report, ExperimentSamples.slots(done = report.done), next),
        conclusion = conclusion,
        slotTaken = slotTaken,
    )

    private fun capture(
        name: String,
        state: RunUiState,
        fontScale: Float = 1f,
    ) {
        compose.setContent {
            LargeFont(fontScale) {
                LectioTheme(dynamicColor = false) {
                    RunScreen(state = state, onIntent = {})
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
        /** Una pantalla alta, con los demás cualificadores de la clase: el informe es largo. */
        const val TALL = "es-rES-w411dp-h3600dp-normal-long-notround-any-420dpi-keyshidden-nonav"

        const val CONCLUSION = "Leyendo con RSVP entendí lo mismo, y me cansé algo más."

        /**
         * Una predicción sobre los retrocesos contra la lectura convencional: el caso que `coherentWith`
         * rechaza al preregistrar y que una fila restaurada sí puede traer. Su veredicto es «no se puede
         * decir», y nunca «no se cumple».
         */
        val BACKTRACK_PREDICTION = ExperimentSamples.NO_DIFFERENCE.copy(
            metric = ExperimentMetric.BACKTRACKS_PER_100_WORDS,
        )
    }
}

/** La tableta en vertical, alargada: la de las capturas de la biblioteca. */
private const val TABLET_TALL = "es-rES-w900dp-h2400dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
