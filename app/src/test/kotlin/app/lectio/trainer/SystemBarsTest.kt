package app.lectio.trainer

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.AppThemeMode
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * **Los iconos de las barras del sistema siguen el tema de la app, no el modo nocturno del sistema**
 * (docs/10 §108c): [applySystemBars] con `dark = true` deja los iconos claros (fondo oscuro detrás) y con
 * `dark = false` los deja oscuros, **con el sistema en claro y con el sistema en oscuro**. Las cuatro
 * combinaciones son las que demuestran que manda la app: con el sistema y la app de acuerdo, el defecto
 * no se veía.
 *
 * El defecto que vigila: `enableEdgeToEdge()` sin argumentos decidía por el sistema, y con «Oscuro» en
 * Ajustes y el sistema en claro la barra de estado salía con iconos oscuros sobre el fondo oscuro.
 * [sinElArregloMandaElSistema] lo reproduce, para que se vea que el cualificador del sistema llega de
 * verdad a la Activity y que las cuatro de arriba no pasan en vacío.
 *
 * Las cinco primeras prueban la función sobre una `ComponentActivity` a secas, sin Hilt ni Compose. Las
 * de [AppChrome] prueban lo que `MainActivity` pone de verdad en `setContent`: que el modo de Ajustes llega
 * a las barras —«Oscuro» y alto contraste las dejan oscuras con el sistema en claro, «Claro» las deja
 * claras con el sistema en oscuro, «Sistema» sigue al cualificador— y que cambiar de tema las vuelve a
 * aplicar. Sin ellas, borrar el efecto, pasarle `isSystemInDarkTheme()` o sacar alto contraste de lo
 * oscuro dejaría las cinco primeras en verde con el defecto de vuelta.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class SystemBarsTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "night")
    fun appOscuraConElSistemaEnOscuro() {
        barsAfter(dark = true).shouldHaveLightAppearance(false)
    }

    @Test
    @Config(qualifiers = "notnight")
    fun appOscuraConElSistemaEnClaro() {
        barsAfter(dark = true).shouldHaveLightAppearance(false)
    }

    @Test
    @Config(qualifiers = "night")
    fun appClaraConElSistemaEnOscuro() {
        barsAfter(dark = false).shouldHaveLightAppearance(true)
    }

    @Test
    @Config(qualifiers = "notnight")
    fun appClaraConElSistemaEnClaro() {
        barsAfter(dark = false).shouldHaveLightAppearance(true)
    }

    /**
     * Probado en negativo: con el sistema en oscuro, el `enableEdgeToEdge()` de serie deja los iconos claros
     * sea cual sea el tema de la app. Con la app en «Claro» ese es justo el defecto (iconos claros sobre fondo
     * claro), y es lo contrario de lo que pide [appClaraConElSistemaEnOscuro].
     */
    @Test
    @Config(qualifiers = "night")
    fun sinElArregloMandaElSistema() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.enableEdgeToEdge()
        withClue("el cualificador night del sistema tiene que llegar a la Activity: si no, la guarda no mira") {
            controllerOf(activity).isAppearanceLightStatusBars shouldBe false
        }
    }

    @Test
    @Config(qualifiers = "notnight")
    fun oscuroEnAjustesConElSistemaEnClaro() {
        chromeBars(AppThemeMode.DARK).shouldHaveLightAppearance(false)
    }

    @Test
    @Config(qualifiers = "notnight")
    fun altoContrasteCuentaComoOscuro() {
        chromeBars(AppThemeMode.HIGH_CONTRAST).shouldHaveLightAppearance(false)
    }

    @Test
    @Config(qualifiers = "night")
    fun claroEnAjustesConElSistemaEnOscuro() {
        chromeBars(AppThemeMode.LIGHT).shouldHaveLightAppearance(true)
    }

    @Test
    @Config(qualifiers = "night")
    fun sistemaEnAjustesSigueAlSistemaEnOscuro() {
        chromeBars(AppThemeMode.SYSTEM).shouldHaveLightAppearance(false)
    }

    @Test
    @Config(qualifiers = "notnight")
    fun sistemaEnAjustesSigueAlSistemaEnClaro() {
        chromeBars(AppThemeMode.SYSTEM).shouldHaveLightAppearance(true)
    }

    /** Cambiar el tema en Ajustes con la app abierta vuelve a fijar las barras: el efecto lleva el tema de clave. */
    @Test
    @Config(qualifiers = "night")
    fun cambiarDeTemaVuelveAFijarLasBarras() {
        val activity = compose.activity
        val mode = mutableStateOf(AppThemeMode.DARK)
        compose.setContent { AppChrome(activity = activity, mode = mode.value) {} }
        compose.waitForIdle()
        controllerOf(activity).shouldHaveLightAppearance(false)

        compose.runOnIdle { mode.value = AppThemeMode.LIGHT }
        compose.waitForIdle()
        controllerOf(activity).shouldHaveLightAppearance(true)
    }

    private fun chromeBars(mode: AppThemeMode): WindowInsetsControllerCompat {
        val activity = compose.activity
        compose.setContent { AppChrome(activity = activity, mode = mode) {} }
        compose.waitForIdle()
        return controllerOf(activity)
    }

    private fun barsAfter(dark: Boolean): WindowInsetsControllerCompat {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.applySystemBars(dark)
        return controllerOf(activity)
    }

    private fun controllerOf(activity: ComponentActivity): WindowInsetsControllerCompat =
        WindowCompat.getInsetsController(activity.window, activity.window.decorView)

    /** Aspecto claro (`light = true`) es iconos **oscuros**, para un fondo claro; el oscuro, iconos claros. */
    private fun WindowInsetsControllerCompat.shouldHaveLightAppearance(light: Boolean) {
        withClue("barra de estado: el aspecto lo decide el tema de la app (docs/10 §108c)") {
            isAppearanceLightStatusBars shouldBe light
        }
        withClue("barra de navegación: el mismo tema que la de estado") {
            isAppearanceLightNavigationBars shouldBe light
        }
    }
}
