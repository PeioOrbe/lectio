package app.lectio.feature.drills.run

import android.util.DisplayMetrics
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Los grados del campo visual salen de la densidad física de la pantalla, `xdpi`, y no de la agrupada de
 * los dp (docs/fase-6-diseno.md §6, docs/07 §4). En Robolectric las dos coinciden por defecto: aquí se
 * separan a mano, como en un móvil de 403 ppp reales que Android agrupa en 420.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SurfaceMetricsTest {
    @Test
    fun losMilimetrosSalenDeLaDensidadFisicaNoDeLaDeLosDp() {
        val display = DisplayMetrics().apply {
            xdpi = 403f
            ydpi = 403f
            densityDpi = 420
            density = 2.625f
        }
        val metrics = surfaceMetrics(widthPx = 1_080, display = display, marginPx = 42, charWidthPx = 44.0)
        metrics.pxPerMm shouldBe (403.0 / 25.4 plusOrMinus 1e-9)
        metrics.widthPx shouldBe 1_080
        metrics.marginPx shouldBe 42
        metrics.charWidthPx shouldBe 44.0
    }
}
