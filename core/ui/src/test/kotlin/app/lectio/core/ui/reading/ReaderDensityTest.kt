package app.lectio.core.ui.reading

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La letra del lector no sigue la escala del sistema (docs/07 §10): 18 sp congelados en la sesión son
 * 18 sp pintados, con la escala del sistema al 200 % también. Lo encontró la auditoría de datos de la
 * fase 4: la escala no se registraba y cambiaba lo que se medía.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ReaderDensityTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun conLaEscalaDelSistemaAlDobleElLectorMideComoAEscala1() {
        var inside = Float.NaN
        var measuredInside = 0
        var measuredAtScale1 = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(DENSITY, fontScale = 1f)) {
                measuredAtScale1 =
                    rememberTextMeasurer().measure("comprensión", TextStyle(fontSize = 18.sp)).size.height
            }
            CompositionLocalProvider(LocalDensity provides Density(DENSITY, fontScale = 2f)) {
                ReaderDensity {
                    inside = LocalDensity.current.fontScale
                    measuredInside =
                        rememberTextMeasurer().measure("comprensión", TextStyle(fontSize = 18.sp)).size.height
                }
            }
        }
        compose.waitForIdle()
        inside shouldBe 1f
        // y lo que mide dentro es lo mismo que a escala 1: la página y el RSVP maquetan con esto
        measuredInside shouldBe measuredAtScale1
    }

    private companion object {
        const val DENSITY = 2.625f
    }
}
