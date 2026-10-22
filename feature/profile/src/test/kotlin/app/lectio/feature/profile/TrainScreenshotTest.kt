package app.lectio.feature.profile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.UserPreferences
import app.lectio.core.testing.LectioScreenshots
import app.lectio.domain.ReadingRequirement
import app.lectio.domain.TextRequirement
import app.lectio.domain.TrainingPlan
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * «Entrenar» (docs/10 §156b): la completa y la corta con su plan, la corta primero por la racha de
 * fatiga, lo que falta para la completa sin un texto propio, lo que falta para el texto del nivel y la
 * completa con la letra al 200 % (docs/07 §10). Los únicos WPM son los de partida de cada paso, con su
 * procedencia: una consigna (docs/10 §179a). Los estados salen de [TrainMapping] sobre [TrainSamples].
 *
 * Las de un plan se capturan con una pantalla alta, para que se vean todos sus pasos: la completa tiene
 * once, y en la altura de un móvil solo se verían los tres primeros.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TrainScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = TALL)
    fun sesionCompletaConSuPlan() {
        capture("train_full", ready(TrainSamples.full(), streak = 0))
    }

    /** La misma en la tableta (G897): el contenido centrado, sin estirarse a lo ancho. */
    @Test
    @Config(qualifiers = TABLET)
    fun sesionCompletaConSuPlanEnLaTableta() {
        capture("train_tablet", ready(TrainSamples.full(), streak = 0))
    }

    @Test
    @Config(qualifiers = TALL)
    fun sesionCortaConUnSondeo() {
        capture("train_short", ready(TrainSamples.short(), streak = 0, chosen = SessionPlanKind.SHORT))
    }

    /**
     * La corta en el nivel 2: no tiene paso de grupos, que es donde actúa la palanca del nivel (G133), y
     * lo dice debajo del nivel en vez de darla por aplicada.
     */
    @Test
    fun laCortaEnUnNivelDeGrupos() {
        capture(
            "train_short_groups",
            ready(TrainSamples.short(levelId = 2), streak = 0, chosen = SessionPlanKind.SHORT),
        )
    }

    /** La racha de fatiga visual propone la corta antes que bajar la velocidad (docs/10 §137c). */
    @Test
    fun laCortaPrimeroPorLaFatiga() {
        capture("train_short_fatigue", ready(TrainSamples.short(), streak = 3))
    }

    /** La completa sin un texto propio con dos trozos seguidos sin leer: lo dice e invita a importar. */
    @Test
    fun laCompletaSinTextoPropioParaElPar() {
        capture(
            "train_missing_full",
            state(
                TrainingPlan.Missing(
                    SessionPlanKind.FULL,
                    Samples.table[1],
                    levelText = null,
                    reading = ReadingRequirement(chunks = 4, consecutive = 2),
                ),
                streak = 0,
            ),
        )
    }

    /**
     * Nivel 1, con trozos sin leer pero no tantos como lee la completa: los demás pasos se llevan cuatro y al
     * texto del nivel le falta el quinto. No dice que no haya ningún trozo sin leer.
     */
    @Test
    fun alTextoDelNivelLeFaltaElTrozoQueSeLlevanLosDemas() {
        capture(
            "train_missing_level_after_others",
            state(
                TrainingPlan.Missing(
                    SessionPlanKind.FULL,
                    Samples.table[1],
                    levelText = TextRequirement(chunk = true, minWords = 400, maxWords = 600, difficultyAbove = null),
                    reading = null,
                    levelTextAfterOthers = ReadingRequirement(chunks = 4, consecutive = 2),
                ),
                streak = 0,
            ),
        )
    }

    /** El nivel 6 sin un texto completo que cumpla: el requisito con los números del nivel. */
    @Test
    fun sinTextoParaElNivel() {
        capture(
            "train_no_text",
            state(
                TrainingPlan.Missing(
                    SessionPlanKind.SHORT,
                    Samples.table[6],
                    levelText = TextRequirement(chunk = false, minWords = 600, maxWords = 900, difficultyAbove = null),
                    reading = null,
                ),
                streak = 0,
                chosen = SessionPlanKind.SHORT,
            ),
        )
    }

    /**
     * Con la letra del sistema al 200 % (docs/07 §10), rodada hasta el final: los pasos crecen sin
     * cortarse y «Empezar» sigue al alcance.
     */
    @Test
    fun sesionCompletaConLetraGrande() {
        capture(
            "train_full_large_font",
            ready(TrainSamples.full(), streak = 0),
            fontScale = LARGE_FONT_SCALE,
            scrollTo = "Empezar",
        )
    }

    /**
     * Con un libro elegido en el menú que no puede dar el texto completo que pide el nivel 6: el paso del
     * nivel lee otro, y se dice encima del plan en vez de dejar creer que toda la sesión lee el elegido.
     */
    @Test
    fun unLibroElegidoQueNoDaElTextoDelNivel() {
        capture(
            "train_book",
            TrainUiState(
                choice = TrainMapping.choice(UserPreferences(), fatigueStreak = 0, chosen = SessionPlanKind.SHORT),
                book = BookChoice(
                    options = listOf(BookOption("t", "Sobre la memoria", 5, 8), BookOption("c", "El faro", 1, 1)),
                    selectedId = "t",
                ),
                content = TrainMapping.content(TrainSamples.short(), bookId = "t"),
            ),
        )
    }

    private fun ready(
        plan: TrainingPlan.Ready,
        streak: Int,
        chosen: SessionPlanKind? = null,
    ) = state(plan, streak, chosen)

    private fun state(
        plan: TrainingPlan,
        streak: Int,
        chosen: SessionPlanKind? = null,
    ) = TrainUiState(
        choice = TrainMapping.choice(UserPreferences(), streak, chosen),
        content = TrainMapping.content(plan),
    )

    private fun capture(
        name: String,
        state: TrainUiState,
        fontScale: Float = 1f,
        scrollTo: String? = null,
    ) {
        compose.setContent {
            LargeFont(fontScale) {
                LectioTheme(dynamicColor = false) {
                    TrainScreen(state = state, onIntent = {})
                }
            }
        }
        compose.waitForIdle()
        scrollTo?.let { compose.onNodeWithText(it).performScrollTo() }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    private companion object {
        /** Una pantalla alta, con los demás cualificadores de la clase, para ver el plan entero. */
        const val TALL = "es-rES-w411dp-h2400dp-normal-long-notround-any-420dpi-keyshidden-nonav"
    }
}

/**
 * El tamaño de letra del sistema, emulado con la densidad: la escala de fuente no es un cualificador de
 * recursos (docs/07 §10, el patrón de `LibraryScreenshotTest`).
 */
@Composable
internal fun LargeFont(
    fontScale: Float,
    content: @Composable () -> Unit,
) {
    val base = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale * base.fontScale)) { content() }
}

/** El tamaño de letra grande de Android (200 %), el mayor que ofrece el sistema sin accesibilidad. */
internal const val LARGE_FONT_SCALE = 2f

/** La tableta en vertical: la de las capturas de la biblioteca. */
private const val TABLET = "es-rES-w900dp-h1440dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
