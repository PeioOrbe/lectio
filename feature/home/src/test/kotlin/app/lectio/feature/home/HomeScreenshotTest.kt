package app.lectio.feature.home

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.core.testing.LectioScreenshots
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Captura de la pantalla de inicio (docs/10 §156b): la sesión que se puede retomar, la entrada
 * a pegar texto y dos textos de la biblioteca. Roborazzi la compara con
 * `src/test/screenshots/home.png`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun inicioConSesionParaRetomarYBiblioteca() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                HomeScreen(
                    state = HomeUiState(
                        loading = false,
                        texts = listOf(
                            text("1", "El aprendizaje rápido", words = 1_240, difficulty = 0.35),
                            text("2", "Sobre la memoria", words = 4_800, difficulty = 0.7),
                        ),
                        resumable = session(textId = "1", wordsPresented = 380),
                        resumableTitle = "El aprendizaje rápido",
                    ),
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/home.png", roborazziOptions = LectioScreenshots.options)
    }

    private fun text(
        id: String,
        title: String,
        words: Int,
        difficulty: Double,
    ) = TextRecord(
        id = id, title = title, author = "Autor", source = TextSource.PASTED, originalUri = null,
        contentPath = "", contentHash = id, language = "es", genre = TextGenre.DIVULGACION,
        genreAssignedBy = AssignedBy.USER, wordCount = words, charCount = words * 5, syllableCount = words * 2,
        sentenceCount = words / 15, paragraphCount = words / 80, inflesz = 60.0, fernandezHuerta = null,
        meanWordLength = 5.0, meanSentenceLength = 15.0, rareWordRatio = null, lexiconId = "NONE",
        difficultyScore = difficulty, ocrUsed = false, extractionQuality = 1.0, importedAt = Instant.EPOCH,
        lastOpenedAt = null, isCurated = false,
    )

    private fun session(
        textId: String,
        wordsPresented: Int,
    ) = SessionRecord(
        id = "s", profileId = "local", startedAt = Instant.EPOCH, endedAt = null, mode = ReadingMode.RSVP,
        textId = textId, segmentId = null, levelId = null, plannedBy = SessionOrigin.FREE, experimentRunId = null,
        experimentArm = null, textGenre = TextGenre.DIVULGACION, textDifficultyScore = 0.4,
        wordsPresented = wordsPresented, charsPresented = wordsPresented * 5,
        syllablesPresented = wordsPresented * 2, activeMillis = 76_000, nominalWpm = 300, nominalMillis = 76_000,
        achievedWpm = 297.5,
        comprehension = null, comprehensionCorrected = null, effectiveWpm = null, scoreFormulaId = "NONE",
        retentionImmediate = null, backtrackCount = 0, pauseCount = 1, speedAdjustCount = 0, completed = false,
        timingValid = true, extractionQualityLow = false, powerSaveActive = false, excludedFromAnalysis = false,
        timingJitterP95Nanos = 0, displayRefreshHz = 60f, deviceModel = "test", appVersionCode = 1,
        config = SessionConfigSnapshot.of(UserPreferences(), "NONE", null),
    )
}
