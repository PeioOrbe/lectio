package app.lectio.feature.reader

import android.content.Context
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioReaderTheme
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.core.testing.LectioScreenshots
import app.lectio.domain.ReadingMaterial
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.feature.reader.block.BlockCompiler
import app.lectio.feature.reader.block.BlockRunner
import app.lectio.feature.reader.components.ControlSheetContent
import app.lectio.feature.reader.components.readerGeometry
import app.lectio.feature.reader.components.readerTextStyle
import app.lectio.feature.reader.components.textBounds
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El panel de una sesión del programa (docs/07 §6): la guía y las palabras por fijación las fija el
 * nivel, así que el panel no las ofrece —cambiarlas cerraría la sesión y el nivel las volvería a
 * imponer— y dice qué nivel fija la guía. En una lectura libre las dos filas siguen ahí.
 *
 * Y el de un paso de una sesión con plan (docs/02 §4): nada de lo que congela el snapshot,
 * y en el par tampoco la velocidad, con el porqué. La captura es la del par; no hay otra al 200 % de
 * letra porque el lector no sigue la escala del sistema (`ReaderDensity`, docs/07 §10).
 *
 * Desde la fase 8, el de un bloque de un experimento (docs/10 §179c): ahí no hay fila de velocidad, ni
 * con cifra ni sin ella.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProgramPanelTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun enUnaSesionDelProgramaLaGuiaYLasPalabrasSonDelNivel() {
        compose.setContent {
            LectioTheme(darkTheme = true, dynamicColor = false) {
                ControlSheetContent(readingState(programLevel = 3), onIntent = {}, onOpenSettings = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.reader_panel_guide_by_level, GUIDE, 3)).assertExists()
        compose.onNodeWithText(context.getString(I18nR.string.reader_panel_guide_level)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(I18nR.string.reader_panel_words_per_fixation)).assertDoesNotExist()
    }

    @Test
    fun enUnaLecturaLibreSeOfrecenLasDos() {
        compose.setContent {
            LectioTheme(darkTheme = true, dynamicColor = false) {
                ControlSheetContent(readingState(programLevel = null), onIntent = {}, onOpenSettings = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(I18nR.string.reader_panel_guide_level)).assertExists()
        compose.onNodeWithText(context.getString(I18nR.string.reader_panel_words_per_fixation)).assertExists()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun enUnPasoDelParNoSeOfreceNadaCongeladoNiLaVelocidad() {
        compose.setContent {
            LectioReaderTheme(ReaderTheme.DARK) {
                // sobre el fondo y con el color de texto de la hoja, como se ve en el lector
                Surface(color = BottomSheetDefaults.ContainerColor) {
                    ControlSheetContent(
                        readingState(programLevel = null, planned = true, speedLocked = true),
                        onIntent = {},
                        onOpenSettings = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.reader_panel_speed_locked)).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_panel_plan_note)).assertExists()
        listOf(
            I18nR.string.reader_panel_orp,
            I18nR.string.reader_panel_timing,
            I18nR.string.reader_panel_guide_level,
            I18nR.string.reader_panel_words_per_fixation,
            I18nR.string.reader_panel_font_size,
            I18nR.string.reader_panel_snapshot_note,
        ).forEach { compose.onNodeWithText(context.getString(it)).assertDoesNotExist() }
        compose.onNodeWithText(context.getString(I18nR.string.reader_panel_slower, WPM_STEP)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(I18nR.string.reader_panel_full_settings)).assertExists()
        compose.onNodeWithText(context.getString(I18nR.string.reader_panel_finish)).assertExists()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/control_sheet_step.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /**
     * docs/10 §179c: en un bloque de un experimento el panel **no tiene fila de velocidad**. Ni la
     * cifra —no se enseña mientras se mide— ni los botones —la fijó el preregistro, docs/08 §3.1—:
     * queda la frase que dice las dos cosas. Sin captura: lo que cambia es una cadena.
     */
    @Test
    fun enUnBloqueDeUnExperimentoNoHayFilaDeVelocidadNiCifra() {
        compose.setContent {
            LectioReaderTheme(ReaderTheme.DARK) {
                ControlSheetContent(
                    readingState(programLevel = null, planned = true, experiment = true),
                    onIntent = {},
                    onOpenSettings = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.reader_panel_speed_experiment)).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_panel_plan_note)).assertExists()
        listOf(
            context.getString(I18nR.string.reader_panel_speed),
            context.getString(I18nR.string.reader_wpm, WPM),
            context.getString(I18nR.string.reader_panel_slower, WPM_STEP),
            context.getString(I18nR.string.reader_panel_faster, WPM_STEP),
            context.getString(R.string.reader_panel_speed_locked),
        ).forEach { compose.onNodeWithText(it).assertDoesNotExist() }
    }

    @Test
    fun enUnPasoFueraDelParLaVelocidadSiSeCambia() {
        compose.setContent {
            LectioReaderTheme(ReaderTheme.DARK) {
                ControlSheetContent(
                    readingState(programLevel = null, planned = true, speedLocked = false),
                    onIntent = {},
                    onOpenSettings = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(I18nR.string.reader_panel_slower, WPM_STEP)).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_panel_speed_locked)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.reader_panel_plan_note)).assertExists()
        compose.onNodeWithText(context.getString(I18nR.string.reader_panel_orp)).assertDoesNotExist()
    }

    /** Un bloque del RSVP compilado con la geometría de esta pantalla, como lo prepara el ViewModel. */
    @Composable
    private fun readingState(
        programLevel: Int?,
        planned: Boolean = false,
        speedLocked: Boolean = false,
        experiment: Boolean = false,
    ): ReaderUiState.Reading {
        val measurer = rememberTextMeasurer(cacheSize = 0)
        val density = LocalDensity.current
        return remember(programLevel, planned, speedLocked, experiment) {
            val widthPx = WIDTH_DP * density.density
            val heightPx = HEIGHT_DP * density.density
            val margin = prefs.horizontalMarginDp
            val geometry = readerGeometry(widthPx, heightPx, density, orpEnabled = false, horizontalMarginDp = margin)
            val (left, right) = textBounds(widthPx, density, margin)
            val compiled = BlockCompiler(measurer, readerTextStyle(material.snapshot), left, right, geometry.anchorX)
                .compile(material)
            val runner = BlockRunner(compiled.items, material.tokens, WPM, FRAME_NANOS, firstItem = 0, Instant.EPOCH)
            ReaderUiState.Reading(
                compiled = compiled,
                runner = runner,
                phase = Phase.PANEL,
                wpm = WPM,
                snapshot = material.snapshot,
                minWpm = prefs.minWpm,
                maxWpm = material.snapshot.maxWpm,
                wpmStep = material.snapshot.wpmStep,
                started = true,
                programLevel = programLevel,
                planned = planned,
                speedLocked = speedLocked,
                experiment = experiment,
            )
        }
    }

    private companion object {
        const val WIDTH_DP = 411f
        const val HEIGHT_DP = 891f
        const val WPM = 300
        const val FRAME_NANOS = 16_666_667L
        const val GUIDE = 2

        val prefs = UserPreferences(guideLevel = GUIDE).coherent()

        /** El paso de velocidad de los botones del panel, el de los ajustes. */
        val WPM_STEP = prefs.wpmStep

        const val CONTENT = "La amplitud perceptiva es real pero limitada. Los lectores rápidos la aprovechan mejor."
        val material = ReadingMaterial(
            text = TextRecord(
                id = "t", title = "programa", author = null, source = TextSource.PASTED, originalUri = null,
                contentPath = "", contentHash = "h", language = "es", genre = TextGenre.DIVULGACION,
                genreAssignedBy = AssignedBy.USER, wordCount = 13, charCount = 0, syllableCount = 0,
                sentenceCount = 2, paragraphCount = 1, inflesz = null, fernandezHuerta = null, meanWordLength = 0.0,
                meanSentenceLength = 0.0, rareWordRatio = null, lexiconId = "NONE", difficultyScore = 0.0,
                ocrUsed = false, extractionQuality = 1.0, importedAt = Instant.EPOCH, lastOpenedAt = null,
                isCurated = false,
            ),
            content = CONTENT,
            tokens = Tokenizer().tokenize(CONTENT),
            snapshot = SessionConfigSnapshot.of(prefs, "NONE", null),
            preferences = prefs,
        )
    }
}
