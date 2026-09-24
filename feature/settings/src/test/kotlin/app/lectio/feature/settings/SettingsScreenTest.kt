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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La sesión que «Entrenar» ofrece primero (docs/fase-6-diseno.md §8): tocar la que está elegida pasa a la
 * otra, y lo que se guarda es esa otra. Lo que se comprueba es el cambio que emite la pantalla, aplicado a
 * los ajustes que se enseñan.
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
