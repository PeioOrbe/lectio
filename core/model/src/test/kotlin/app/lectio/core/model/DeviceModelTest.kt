package app.lectio.core.model

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

/**
 * El nombre del móvil que se guarda (docs/03 §2.3): fabricante, un espacio y modelo, el mismo formato que
 * ya tienen todas las sesiones. «Todas las filas tienen que describir la misma máquina de la misma
 * manera» (KDoc de `deviceContext`): si este formato cambiara, la restauración en el mismo móvil
 * avisaría de otro dispositivo (docs/10 §25d) y las sesiones nuevas no casarían con las viejas.
 */
class DeviceModelTest : StringSpec({
    "fabricante y modelo separados por un espacio" {
        DeviceModel.of("Google", "Pixel 7") shouldBe "Google Pixel 7"
    }

    "el mismo móvil da siempre la misma cadena, y otro modelo da otra" {
        DeviceModel.of("Google", "Pixel 7") shouldBe DeviceModel.of("Google", "Pixel 7")
        DeviceModel.of("Google", "Pixel 7") shouldNotBe DeviceModel.of("Google", "Pixel 6")
    }

    "no recorta ni cambia mayúsculas: lo que dice el sistema es lo que se guarda" {
        // Las filas que ya existen se escribieron con la cadena del sistema tal cual; normalizarla aquí
        // haría que las nuevas dejaran de casar con ellas.
        DeviceModel.of("samsung", "SM-S918B") shouldBe "samsung SM-S918B"
    }
})
