package app.lectio.feature.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.TextGenre
import app.lectio.core.testing.LectioScreenshots
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.engine.adaptive.LevelTable
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Capturas de la pantalla de inicio (docs/10 §156b): «Entrenar» con su nivel, la sesión que se puede
 * retomar —una lectura de un texto o una sesión con plan—, el trozo con el que seguir, las entradas y los
 * textos recientes; el inicio recién instalado, sin textos y en el nivel 1; un libro propio que sigue de
 * corrido, con su lugar en el libro (fase 9); y con la letra al 200 %, con el perfil, las estadísticas y los
 * ajustes recogidos en «⋮» y su menú abierto. Ningún WPM en ninguna (docs/07 §8).
 * Roborazzi las compara con `src/test/screenshots`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun inicioConSesionParaRetomarTrozoPendienteYTextosRecientes() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                HomeScreen(
                    state = HomeUiState(
                        loading = false,
                        train = TrainCard(LevelTable()[3]),
                        resume = ResumeCard(
                            sessionId = "s",
                            textId = "1",
                            title = "El aprendizaje rápido",
                            wordsRead = 380,
                        ),
                        continueReading = ContinueCard(
                            textId = "2",
                            segmentId = "k1",
                            title = "Sobre la memoria",
                            chapter = "Capítulo 3",
                            chunkNumber = 2,
                            chunkCount = 5,
                        ),
                        recent = listOf(
                            recent("1", "El aprendizaje rápido", words = 1_240, difficulty = 0.35),
                            recent("2", "Sobre la memoria", words = 4_800, difficulty = 0.7),
                            recent("3", "Cómo leemos", words = 9_600, difficulty = 0.55),
                        ),
                    ),
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/home.png", roborazziOptions = LectioScreenshots.options)
    }

    @Test
    fun inicioSinNingunTexto() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                HomeScreen(state = HomeUiState(loading = false, train = TrainCard(LevelTable()[1])), onIntent = {})
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/home_empty.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /**
     * Una sesión completa a medias: la tarjeta de retomar dice qué es y por dónde va, «paso 5 de 11», y
     * que la ventana cuenta desde la última actividad; debajo, la entrada «Ejercicios» con las demás.
     */
    @Test
    fun inicioConUnaSesionConPlanParaRetomar() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                HomeScreen(state = planState(), onIntent = {})
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/home_resume_plan.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /**
     * Lo mismo con la letra del sistema al 200 % (docs/07 §10): las tarjetas crecen y la lista rueda, y en la
     * barra el nombre se ve entero, con las tres entradas recogidas en «⋮».
     */
    @Test
    fun inicioConLetraGrande() {
        compose.setContent {
            val base = LocalDensity.current
            // la escala de fuente no es un cualificador de recursos: se emula con la densidad
            CompositionLocalProvider(LocalDensity provides Density(base.density, LARGE_FONT_SCALE * base.fontScale)) {
                LectioTheme(dynamicColor = false) {
                    HomeScreen(state = planState(), onIntent = {})
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/home_large_font.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /**
     * El menú «⋮» abierto con la letra al 200 %: las tres entradas, cada una en una línea y sin partir. El
     * menú es una ventana aparte, y se captura con la pantalla entera.
     */
    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    fun inicioConLetraGrandeYElMenuDeLaBarraAbierto() {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, LARGE_FONT_SCALE * base.fontScale)) {
                LectioTheme(dynamicColor = false) {
                    HomeScreen(state = planState(), onIntent = {})
                }
            }
        }
        compose.onNodeWithContentDescription("Más opciones").performClick()
        compose.waitForIdle()
        captureScreenRoboImage(
            "src/test/screenshots/home_large_font_menu.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /**
     * Un libro propio a medias (fase 9): «Seguir leyendo» lee de corrido y la tarjeta dice el lugar del
     * libro por el que sigue —capítulo, página y porcentaje— en lugar del trozo. Un lugar, sin WPM.
     */
    @Test
    fun inicioConUnLibroQueSigueDeCorrido() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                HomeScreen(state = continuousState(), onIntent = {})
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/home_continuous.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /** Lo mismo con la letra al 200 % (docs/07 §10): la línea del lugar es más larga que la del trozo. */
    @Test
    fun inicioConUnLibroQueSigueDeCorridoYLetraGrande() {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, LARGE_FONT_SCALE * base.fontScale)) {
                LectioTheme(dynamicColor = false) {
                    HomeScreen(state = continuousState(), onIntent = {})
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/home_continuous_large_font.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /** Una lectura libre del libro abierta para retomar y la tarjeta de seguir de corrido, en la página 132 de 300. */
    private fun continuousState() = HomeUiState(
        loading = false,
        train = TrainCard(LevelTable()[3]),
        resume = ResumeCard(
            sessionId = "s",
            textId = "2",
            title = "Sobre la memoria",
            wordsRead = 380,
            continuous = true,
        ),
        continueReading = ContinueCard(
            textId = "2",
            segmentId = "k14",
            title = "Sobre la memoria",
            chapter = "Parte I · La memoria de trabajo",
            chunkNumber = 15,
            chunkCount = 34,
            continuous = true,
            place = BookPlaceLabel(
                chapter = "Parte I · La memoria de trabajo",
                page = 132,
                pageCount = 300,
                percent = 44,
                finished = false,
            ),
        ),
        recent = listOf(recent("2", "Sobre la memoria", words = 16_800, difficulty = 0.7)),
    )

    private fun planState() = HomeUiState(
        loading = false,
        train = TrainCard(LevelTable()[2]),
        resumePlan = PlanResumeCard(sessionId = "p", kind = SessionPlanKind.FULL, nextStep = 5, stepCount = 11),
        continueReading = ContinueCard(
            textId = "2",
            segmentId = "k4",
            title = "Sobre la memoria",
            chapter = "Capítulo 3",
            chunkNumber = 5,
            chunkCount = 8,
        ),
        recent = listOf(recent("2", "Sobre la memoria", words = 4_800, difficulty = 0.7)),
    )

    private fun recent(
        id: String,
        title: String,
        words: Int,
        difficulty: Double,
    ) = RecentText(
        textId = id,
        title = title,
        author = "Autor",
        genre = TextGenre.DIVULGACION,
        words = words,
        difficulty = difficulty,
    )
}

/** El tamaño de letra grande de Android (200 %), el mayor que ofrece el sistema sin accesibilidad. */
private const val LARGE_FONT_SCALE = 2f
