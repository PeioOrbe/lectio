package app.lectio.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.UserPreferences
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La sesión que «Entrenar» ofrece primero (docs/07 §9): tocar la que está elegida pasa a la
 * otra, y lo que se guarda es esa otra. Lo que se comprueba es el cambio que emite la pantalla, aplicado a
 * los ajustes que se enseñan.
 *
 * Y dos cosas de las sondas diferidas (fase 7): la constancia del apagado automático (docs/10 §96d), que
 * se enseña **solo** cuando fue la app quien las apagó, y el aviso de que en esta versión no se piden,
 * que se enseña **siempre** (P1, docs/00; docs/08 §8).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp")
class SettingsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun tocarLaCompletaGuardaLaCorta() {
        saved(SessionPlanKind.FULL, tap = "Completa, unos 27 min") shouldBe SessionPlanKind.SHORT
    }

    @Test
    fun tocarLaCortaGuardaLaCompleta() {
        saved(SessionPlanKind.SHORT, tap = "Corta, unos 8 min") shouldBe SessionPlanKind.FULL
    }

    /**
     * docs/10 §96d: la desactivación automática «deja constancia en Ajustes, para que no desaparezca en
     * silencio», con la fecha y diciendo que fue la aplicación.
     */
    @Test
    fun elApagadoAutomaticoDejaConstancia() {
        show(
            UserPreferences(
                deferredRetentionEnabled = false,
                deferredRetentionAutoDisabledAt = Instant.parse("2026-09-20T07:30:00Z"),
            ),
        )
        compose.onNodeWithText(AUTO_DISABLED, substring = true).assertExists()
    }

    /** Y al revés, que es lo que vigila P1: unas sondas que apagó el lector no las apagó la aplicación. */
    @Test
    fun apagadasAManoNoDicenQueLasApagoLaApp() {
        show(UserPreferences(deferredRetentionEnabled = false))
        compose.onNodeWithText(AUTO_DISABLED, substring = true).assertDoesNotExist()
    }

    /**
     * P1 (docs/00) aplicado a una función que **no está**: en esta versión nadie llama a
     * `ScheduleRetention` (docs/08 §8, «Por qué las sondas no se cablean todavía»), así que la pantalla
     * lo dice. Se comprueba con el interruptor **encendido**, que es como sale de fábrica y el caso en
     * que la pantalla prometía una pregunta para mañana que no iba a llegar.
     */
    @Test
    fun conElInterruptorEncendidoSeDiceQueTodaviaNoSePiden() {
        show(UserPreferences(deferredRetentionEnabled = true))
        compose.onNodeWithText(NOT_WIRED, substring = true).assertExists()
    }

    /**
     * Y apagadas también: el aviso no es un estado del lector ni una bandera de [SettingsUiState], es un
     * hecho de esta versión. Una bandera podría quedarse en `false` y devolver la promesa a la pantalla.
     */
    @Test
    fun apagadasTambienSeDiceQueTodaviaNoSePiden() {
        show(UserPreferences(deferredRetentionEnabled = false))
        compose.onNodeWithText(NOT_WIRED, substring = true).assertExists()
    }

    /**
     * Y la descripción no vuelve al presente. «Vuelven a preguntar a las 24 horas…» afirmaba que ocurre
     * algo que no ocurre: es la cadena que la revisión marcó, y si alguien deshace el condicional este
     * test lo dice sin depender de cómo esté redactado el resto.
     */
    @Test
    fun laDescripcionNoAfirmaEnPresenteQueSeVuelvaAPreguntar() {
        show(UserPreferences())
        compose.onNodeWithText(PRESENT_CLAIM, substring = true).assertDoesNotExist()
    }

    /** Ajustes con Entrenamiento desplegado y [preferences] en pantalla. */
    private fun show(preferences: UserPreferences) {
        val state = SettingsUiState(
            loading = false,
            preferences = preferences,
            expanded = setOf(SettingsSection.TRAINING),
        )
        compose.setContent { LectioTheme(dynamicColor = false) { SettingsScreen(state, onIntent = {}) } }
        compose.waitForIdle()
    }

    /** La sesión que queda guardada tras tocar [tap] con [current] elegida. */
    private fun saved(
        current: SessionPlanKind,
        tap: String,
    ): SessionPlanKind {
        val shown = UserPreferences(defaultSessionKind = current)
        val intents = mutableListOf<SettingsIntent>()
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                SettingsScreen(
                    SettingsUiState(loading = false, preferences = shown, expanded = setOf(SettingsSection.TRAINING)),
                    onIntent = { intents += it },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(tap).performScrollTo().performClick()
        compose.waitForIdle()
        val change = intents.single().shouldBeInstanceOf<SettingsIntent.Change>()
        return change.transform(shown).defaultSessionKind
    }
}

/** El principio de la constancia de docs/10 §96d en español, sin la fecha, que depende de la zona. */
private const val AUTO_DISABLED = "La aplicación las desactivó sola"

/** El hecho de `settings_retention_probes_not_wired`, la frase que no admite otra lectura. */
private const val NOT_WIRED = "Esta versión no pide ninguna prueba diferida"

/** Lo que decía `settings_retention_probes_desc` antes, en presente, y no puede volver. */
private const val PRESENT_CLAIM = "Vuelven a preguntar"
