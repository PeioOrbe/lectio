package app.lectio.core.ui.presentation

import io.kotest.matchers.shouldBe
import org.junit.Test

/**
 * Qué modo de pantalla pide la ventana mientras se presenta (docs/02 §2.3, G8 y G933): el de más refresco
 * de la resolución actual, **también cuando ya es el actual**.
 */
class HighestRefreshModeTest {

    @Test
    fun `con el de mas refresco como actual lo pide igual, como en la SM-X620`() {
        // G933: Android da el de 90 como actual y el panel bajaba a 30 si no se pedía nada.
        val modes = listOf(mode(1, 90f), mode(2, 60f), mode(3, 48f), mode(4, 30f))

        highestRefreshModeId(current = modes[0], supported = modes) shouldBe 1
    }

    @Test
    fun `con uno mas rapido que el actual pide ese`() {
        val modes = listOf(mode(1, 60f), mode(2, 120f), mode(3, 90f))

        highestRefreshModeId(current = modes[0], supported = modes) shouldBe 2
    }

    @Test
    fun `no cambia de resolucion por tener mas refresco`() {
        val current = mode(1, 60f)
        val modes = listOf(current, mode(2, 120f, width = 720, height = 1280), mode(3, 90f))

        highestRefreshModeId(current, modes) shouldBe 3
    }

    @Test
    fun `sin modos no pide ninguno`() {
        highestRefreshModeId(mode(1, 60f), emptyList()) shouldBe 0
    }

    private fun mode(
        id: Int,
        hz: Float,
        width: Int = 1800,
        height: Int = 2880,
    ) = DisplayModeSpec(id, width, height, hz)
}
