package app.lectio.feature.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.SessionPlanKind
import app.lectio.engine.adaptive.LevelTable
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Lo que el inicio emite y dice de la sesión con plan (docs/02 §4 y docs/10 §103): «Retomar» de su
 * tarjeta es [HomeIntent.ResumePlan] y no el de la lectura de un texto, «Ejercicios» es
 * [HomeIntent.OpenDrills], y cada clase de plan se nombra como es.
 *
 * Y las dos entradas que no dependen de que haya sesión ninguna: el panel, en la barra superior
 * (docs/07 §8, 26-09-2026), y **Experimentos** (docs/02 §4, fase 8), que es un destino de primer nivel.
 *
 * Y la barra con la letra al 200 % (docs/07 §10): el nombre se ve entero y las tres entradas siguen a
 * un toque más, en «⋮»; con la letra normal, la barra no cambia.
 */
@RunWith(AndroidJUnit4::class)
// La barra del inicio decide con `rememberTextMeasurer` si las tres entradas caben (HomeTopBar). Sin
// gráficos nativos, Robolectric mide todo el texto como ancho cero y la barra creería que siempre caben,
// así que el caso de la letra grande pasaría sin probar nada. Es el mismo modo que usan las capturas.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp")
class HomeScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun retomarLaSesionConPlanEmiteResumePlanYEjerciciosOpenDrills() {
        val intents = mutableListOf<HomeIntent>()
        show(planCard(SessionPlanKind.FULL, nextStep = 5, stepCount = 11)) { intents += it }

        compose.onNodeWithText("Retomar").performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Ejercicios"))
        compose.onNodeWithText("Ejercicios").performClick()

        intents shouldContainExactly listOf(HomeIntent.ResumePlan, HomeIntent.OpenDrills)
    }

    /**
     * La entrada al panel está en la barra **y sin ninguna sesión por medio**: el estado es el de una app
     * recién instalada —sin sesión abierta, sin textos— y «Estadísticas» sigue ahí, que es exactamente lo
     * que faltaba (docs/07 §8). Con la otra entrada, el «Ver detalle» del resumen, este estado no tenía
     * ninguna.
     */
    @Test
    fun estadisticasEstaEnLaBarraReciénInstaladaLaApp() {
        val intents = mutableListOf<HomeIntent>()
        show(HomeUiState(loading = false, train = TrainCard(LevelTable()[1]))) { intents += it }

        compose.onNodeWithText("Estadísticas").performClick()

        intents shouldContainExactly listOf(HomeIntent.OpenStats)
    }

    /**
     * «Experimentos» también está recién instalada la app, y es su **única** entrada (docs/02 §4, fase 8):
     * el destino llevaba registrado desde la fase 0 sobre una pantalla vacía, y colgarlo de otra pantalla
     * lo dejaría alcanzable sin ser usable, que es el tercer paso del defecto de G293 y G326.
     */
    @Test
    fun experimentosEstaEnElInicioReciénInstaladaLaApp() {
        val intents = mutableListOf<HomeIntent>()
        show(HomeUiState(loading = false, train = TrainCard(LevelTable()[1]))) { intents += it }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Experimentos"))
        compose.onNodeWithText("Experimentos").performClick()

        intents shouldContainExactly listOf(HomeIntent.OpenExperiments)
    }

    @Test
    fun unaLineaBaseSeLlamaLineaBaseYNoSesionCompleta() {
        show(planCard(SessionPlanKind.BASELINE, nextStep = 3, stepCount = 6)) {}

        compose.onNodeWithText("Línea base · paso 3 de 6").assertExists()
    }

    @Test
    fun laCompletaYLaCortaConservanSuNombre() {
        show(planCard(SessionPlanKind.SHORT, nextStep = 2, stepCount = 4)) {}

        compose.onNodeWithText("Sesión corta · paso 2 de 4").assertExists()
    }

    /**
     * Con la letra al 200 % el perfil, las estadísticas y los ajustes no caben junto al nombre: se recogen en
     * «⋮» y cada uno emite lo suyo desde el menú. El nombre se ve, y entero, sin puntos suspensivos; antes
     * se quedaba en nada y «Ajustes» se partía sílaba a sílaba (docs/07 §10: controles alcanzables con la
     * letra al 200 %).
     */
    @Test
    fun conLaLetraGrandeElNombreSeVeYLasTresEntradasEstanEnElMenu() {
        val intents = mutableListOf<HomeIntent>()
        show(HomeUiState(loading = false, train = TrainCard(LevelTable()[1])), fontScale = LARGE_FONT_SCALE) {
            intents += it
        }

        compose.onNodeWithText("Lectio").assertIsDisplayed()
        withClue("el nombre de la app no se corta") { titleEllipsized() shouldBe false }
        withClue("fuera del menú no queda ninguna de las tres") {
            compose.onNodeWithText("Ajustes").assertDoesNotExist()
        }
        listOf("Perfil y niveles", "Estadísticas", "Ajustes").forEach { label ->
            compose.onNodeWithContentDescription(MORE).performClick()
            compose.onNodeWithText(label).performClick()
            compose.waitForIdle()
        }

        intents shouldContainExactly listOf(HomeIntent.OpenProfile, HomeIntent.OpenStats, HomeIntent.OpenSettings)
    }

    /**
     * Con la letra normal en el ancho de un teléfono las tres caben: no hay menú y cada una se pulsa en la
     * barra (docs/07 §8). `estadisticasEstaEnLaBarraReciénInstaladaLaApp` lo comprueba para una; esto, para
     * las tres.
     */
    @Test
    fun conLaLetraNormalLasTresEntradasEstanEnLaBarraSinMenu() {
        val intents = mutableListOf<HomeIntent>()
        show(HomeUiState(loading = false, train = TrainCard(LevelTable()[1]))) { intents += it }

        compose.onNodeWithContentDescription(MORE).assertDoesNotExist()
        compose.onNodeWithText("Perfil y niveles").performClick()
        compose.onNodeWithText("Estadísticas").performClick()
        compose.onNodeWithText("Ajustes").performClick()

        intents shouldContainExactly listOf(HomeIntent.OpenProfile, HomeIntent.OpenStats, HomeIntent.OpenSettings)
        withClue("el nombre de la app no se corta") { titleEllipsized() shouldBe false }
    }

    /** Si el nombre de la app sale con puntos suspensivos: lo que ocupa su texto dibujado. */
    private fun titleEllipsized(): Boolean {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Lectio").fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single().isLineEllipsized(0)
    }

    private fun planCard(
        kind: SessionPlanKind,
        nextStep: Int,
        stepCount: Int,
    ) = HomeUiState(
        loading = false,
        train = TrainCard(LevelTable()[2]),
        resumePlan = PlanResumeCard(sessionId = "p", kind = kind, nextStep = nextStep, stepCount = stepCount),
    )

    /**
     * [fontScale] multiplica la escala de letra del sistema: no es un cualificador de recursos y se emula con
     * la densidad, como en las capturas.
     */
    private fun show(
        state: HomeUiState,
        fontScale: Float = 1f,
        onIntent: (HomeIntent) -> Unit,
    ) {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale * base.fontScale)) {
                LectioTheme(dynamicColor = false) {
                    HomeScreen(state = state, onIntent = onIntent)
                }
            }
        }
        compose.waitForIdle()
    }

    private companion object {
        /** La descripción del botón «⋮», que es lo que se lee en voz alta en lugar del glifo. */
        const val MORE = "Más opciones"

        /** El tamaño de letra grande de Android (200 %). */
        const val LARGE_FONT_SCALE = 2f
    }
}
