package app.lectio.feature.drills.run

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.DrillType
import app.lectio.engine.drills.DrillConfig
import app.lectio.feature.drills.Bound
import app.lectio.feature.drills.DrillFixtures
import app.lectio.feature.drills.R
import app.lectio.feature.drills.Screenshots
import app.lectio.feature.drills.Screenshots.capture
import app.lectio.feature.drills.ThresholdKind
import app.lectio.feature.drills.ThresholdView
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Una pasada tal como se ve (docs/07 §4–§5, docs/10 §156b): la introducción de cada familia con sus avisos
 * de P2 —el campo visual con la distancia y sin ella, las columnas, los de procesamiento en una sesión—, un
 * estímulo del campo visual y uno de las columnas, fijados por la fase del ensayo en el estado, la respuesta
 * de elegir, de teclear, de marcar y de dar una posición —en una fila de un renglón y en una partida—, y el
 * resumen normal, censurado —el de una pasada de verdad, pasado por `SummaryMapping`—, detenido —el del
 * campo visual, con sus dos cifras de aciertos— y sin umbral. Las pantallas que no presentan, también con la
 * letra al 200 % (docs/07 §10).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = Screenshots.QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DrillRunScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun introduccionDelCampoVisualConLaDistancia() {
        compose.capture("drills_intro_field") { DrillRunScreen(FIELD_INTRO, null, onIntent = {}) }
    }

    @Test
    fun introduccionDelCampoVisualPidiendoLaDistancia() {
        compose.capture("drills_intro_field_distance") {
            DrillRunScreen(FIELD_INTRO.copy(eyeDistanceCm = 0, fieldMaxDeg = null), null, onIntent = {})
        }
    }

    @Test
    fun introduccionDeLasColumnas() {
        compose.capture("drills_intro_columns") {
            DrillRunScreen(
                FIELD_INTRO.copy(type = DrillType.COLUMN_SWITCH, levelName = "1", levelCount = 4, columnsDeg = 7.4),
                null,
                onIntent = {},
            )
        }
    }

    @Test
    fun introduccionDeUnoDeProcesamientoEnUnaSesion() {
        compose.capture("drills_intro_processing") { DrillRunScreen(PROCESSING_INTRO, null, onIntent = {}) }
    }

    /**
     * Con un lector de pantalla que explora al tacto, la nota de que no puede decir los estímulos, justo antes
     * de «Empezar» (docs/07 §10): tiene que estar, y la captura la enseña. Sin él, las demás introducciones
     * no cambian.
     */
    @Test
    fun introduccionConLectorDePantalla() {
        val note = ApplicationProvider.getApplicationContext<Context>()
            .getString(R.string.drills_screen_reader)
        compose.capture("drills_intro_screen_reader", before = { onNodeWithText(note).performScrollTo() }) {
            DrillRunScreen(PROCESSING_INTRO, null, screenReaderActive = true, onIntent = {})
        }
    }

    @Test
    fun introduccionConLetraGrande() {
        compose.capture("drills_intro_large_font", fontScale = Screenshots.LARGE_FONT_SCALE) {
            DrillRunScreen(PROCESSING_INTRO, null, onIntent = {})
        }
    }

    @Test
    fun estimuloDelCampoVisual() {
        compose.capture("drills_stimulus_field") { Presenting(DrillType.VISUAL_FIELD, level = 3, item = 1) }
    }

    @Test
    fun estimuloDeLasColumnas() {
        compose.capture("drills_stimulus_columns") { Presenting(DrillType.COLUMN_SWITCH, level = 1, item = 4) }
    }

    @Test
    fun mascaraDelElementoDistinto() {
        compose.capture("drills_mask_odd_one_out") { Presenting(DrillType.ODD_ONE_OUT, level = 4, item = MASK) }
    }

    @Test
    fun respuestaDeElegir() {
        compose.capture("drills_response_choice") { Responding(DrillType.VISUAL_FIELD, level = 3) }
    }

    @Test
    fun respuestaTecleada() {
        compose.capture("drills_response_digits") { Responding(DrillType.NUMBER_FLASH, typed = "47") }
    }

    @Test
    fun respuestaDeMarcar() {
        compose.capture("drills_response_group") { Responding(DrillType.WORD_GROUP_FLASH, selectFirst = true) }
    }

    @Test
    fun respuestaDePosicionEnUnRenglon() {
        compose.capture("drills_response_positions_target") { Responding(DrillType.TARGET_DETECTION, level = 2) }
    }

    @Test
    fun respuestaDePosicionEnVariosRenglones() {
        compose.capture("drills_response_positions_odd") { Responding(DrillType.ODD_ONE_OUT, level = 4) }
    }

    @Test
    fun introduccionDeLaConcordancia() {
        compose.capture("drills_intro_agreement") {
            DrillRunScreen(PROCESSING_INTRO.copy(type = DrillType.AGREEMENT, levelName = "3"), null, onIntent = {})
        }
    }

    @Test
    fun estimuloDeLaConcordancia() {
        compose.capture("drills_stimulus_agreement") { Presenting(DrillType.AGREEMENT, level = 3, item = 1) }
    }

    @Test
    fun estimuloDeLaSerieDispersa() {
        compose.capture("drills_stimulus_scattered") { Presenting(DrillType.SCATTERED_SERIES, level = 2, item = 3) }
    }

    @Test
    fun respuestaDeLaConcordancia() {
        compose.capture("drills_response_agreement") { Responding(DrillType.AGREEMENT, level = 3) }
    }

    @Test
    fun respuestaDeCualNoSalio() {
        compose.capture("drills_response_absent") { Responding(DrillType.COUNTING, level = 5) }
    }

    @Test
    fun resumenDeLaConcordancia() {
        compose.capture("drills_summary_agreement") { DrillRunScreen(AGREEMENT_SUMMARY, null, onIntent = {}) }
    }

    @Test
    fun resumen() {
        compose.capture("drills_summary") { DrillRunScreen(SUMMARY, null, onIntent = {}) }
    }

    @Test
    fun resumenCensurado() {
        compose.capture("drills_summary_censored") { DrillRunScreen(CENSORED, null, onIntent = {}) }
    }

    @Test
    fun resumenDetenido() {
        compose.capture("drills_summary_stalled") { DrillRunScreen(STALLED, null, onIntent = {}) }
    }

    @Test
    fun resumenSinUmbral() {
        compose.capture("drills_summary_no_threshold") { DrillRunScreen(NO_THRESHOLD, null, onIntent = {}) }
    }

    @Test
    fun resumenConLetraGrande() {
        compose.capture("drills_summary_large_font", fontScale = Screenshots.LARGE_FONT_SCALE) {
            DrillRunScreen(SUMMARY, null, onIntent = {})
        }
    }

    /** El del campo visual, que es el único con dos cifras de aciertos, también con la letra al 200 %. */
    @Test
    fun resumenDelCampoVisualConLetraGrande() {
        compose.capture("drills_summary_field_large_font", fontScale = Screenshots.LARGE_FONT_SCALE) {
            DrillRunScreen(STALLED, null, onIntent = {})
        }
    }

    /** El primer ensayo de una pasada de [type], quieto en su ítem [item]; [MASK] es la máscara. */
    @Composable
    private fun Presenting(
        type: DrillType,
        level: Int = 1,
        item: Int,
    ) {
        val density = LocalDensity.current.density
        val state = remember {
            val trial = Screenshots.firstTrial(type, level, density)
            val frozen = if (item == MASK) trial.timeline.maskItem else item
            DrillRunUiState.Presenting(trial, trial.newRun(), trialNumber = 1, frozenItem = frozen)
        }
        DrillRunScreen(state, Screenshots.compiled(state.trial), onIntent = {})
    }

    @Composable
    private fun Responding(
        type: DrillType,
        level: Int = 1,
        typed: String = "",
        selectFirst: Boolean = false,
    ) {
        val density = LocalDensity.current.density
        val state = remember {
            val trial = Screenshots.firstTrial(type, level, density)
            val selected = if (selectFirst) setOf(trial.answer.options.first()) else emptySet()
            DrillRunUiState.Responding(trial, trialNumber = 7, typed = typed, selected = selected)
        }
        DrillRunScreen(state, Screenshots.compiled(state.trial), onIntent = {})
    }

    private companion object {
        const val MASK = -1

        val FIELD_INTRO = DrillRunUiState.Intro(
            type = DrillType.VISUAL_FIELD,
            levelName = "C",
            levelCount = 7,
            inSession = false,
            eyeDistanceCm = 35,
            editingDistance = false,
            fieldMaxDeg = 5.0,
            tooNarrow = false,
            columnsDeg = null,
            timeLimitMinutes = null,
        )

        val PROCESSING_INTRO = FIELD_INTRO.copy(
            type = DrillType.ODD_ONE_OUT,
            levelName = "2",
            levelCount = 4,
            inSession = true,
            fieldMaxDeg = null,
            timeLimitMinutes = 3,
        )

        val SUMMARY = DrillRunUiState.Summary(
            type = DrillType.ODD_ONE_OUT,
            levelName = "2",
            threshold = ThresholdView(ThresholdKind.EXPOSURE_MS, 83.3, countedReversals = 12),
            correct = 41,
            counted = 52,
            staircaseCorrect = 41,
            staircaseCounted = 52,
            leftCorrect = 0,
            leftCounted = 0,
            flaggedByTiming = 2,
            flaggedByPause = 0,
            meanResponseMillis = 812,
            stoppedByTime = false,
            stoppedByFlags = false,
            timingValid = true,
            eyeDistanceCm = null,
            series = listOf(116.7, 100.0, 83.3).map { ThresholdView(ThresholdKind.EXPOSURE_MS, it) },
            level = LevelNews.Stay("2", ThresholdView(ThresholdKind.EXPOSURE_MS, 70.0, Bound.AT_MOST)),
            inSession = false,
        )

        /** Una pasada de las cifras acertada entera, que acaba en el tope: la de verdad, no montada a mano. */
        val CENSORED: DrillRunUiState.Summary = runBlocking {
            val pass = DrillFixtures.pass(DrillType.NUMBER_FLASH)
            val saved = DrillFixtures.saved(pass, second = 10)
            SummaryMapping.summary(pass, saved, listOf(saved), inSession = false)
        }

        val STALLED = SUMMARY.copy(
            type = DrillType.VISUAL_FIELD,
            levelName = "C",
            threshold = ThresholdView(ThresholdKind.DEGREES, 3.5, Bound.AT_MOST, censoredAtHardEnd = false),
            correct = 23,
            counted = 50,
            // los 37 de la derecha, los que mueven la escalera: 16 de 37, la cifra que decide la parada
            staircaseCorrect = 16,
            staircaseCounted = 37,
            leftCorrect = 7,
            leftCounted = 13,
            flaggedByTiming = 1,
            flaggedByPause = 1,
            stoppedByTime = true,
            eyeDistanceCm = 35,
            // la última es esta pasada: el mismo límite que el umbral de arriba
            series = listOf(4.1, 3.9, 4.2, 3.6, 3.5).map { ThresholdView(ThresholdKind.DEGREES, it) } +
                ThresholdView(ThresholdKind.DEGREES, 3.5, Bound.AT_MOST),
            level = LevelNews.Stalled,
            inSession = true,
        )

        /** Quien responde «sí» cuando duda: las que concuerdan, casi todas; las que no, menos. */
        val AGREEMENT_SUMMARY = SUMMARY.copy(
            type = DrillType.AGREEMENT,
            levelName = "3",
            threshold = ThresholdView(ThresholdKind.EXPOSURE_MS, 216.7, countedReversals = 14),
            series = listOf(266.7, 233.3, 216.7).map { ThresholdView(ThresholdKind.EXPOSURE_MS, it) },
            level = LevelNews.Stay("3", ThresholdView(ThresholdKind.EXPOSURE_MS, 150.0, Bound.AT_MOST)),
            agreement = AgreementSplit(
                agreeingCorrect = 25,
                agreeingCounted = 26,
                disagreeingCorrect = 16,
                disagreeingCounted = 26,
            ),
        )

        /** Pocas reversiones para un umbral: el bloque de una sesión se acabó antes. */
        val NO_THRESHOLD = SUMMARY.copy(
            type = DrillType.LETTER_FLASH,
            levelName = "1",
            threshold = ThresholdView(ThresholdKind.LETTERS, null, countedReversals = 2),
            correct = 14,
            counted = 18,
            staircaseCorrect = 14,
            staircaseCounted = 18,
            flaggedByTiming = 0,
            meanResponseMillis = 1_430,
            stoppedByTime = true,
            series = emptyList(),
            level = LevelNews.Stay(
                levelName = "1",
                cut = checkNotNull(ThresholdView.cutOf(DrillConfig.defaultFor(DrillType.LETTER_FLASH))),
            ),
            inSession = true,
        )
    }
}
