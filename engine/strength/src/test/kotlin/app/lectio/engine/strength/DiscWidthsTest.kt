package app.lectio.engine.strength

import app.lectio.core.model.DiscSpec
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

/**
 * Lo que el ancho de las pilas puede separar con las medidas del usuario (capa C2a): qué falta para que el PC lea la
 * carga —con la misma regla que el PC, solo los pesos de los que hay dos o más— y qué parejas de cargas ocupan casi lo
 * mismo en la barra, con los tres inventarios de ejemplo del contrato.
 */
class DiscWidthsTest : StringSpec({
    /** Dos de cada, de 5, 10, 15 y 20 kg, con el mismo diámetro y los grosores en mm de [thickness], en ese orden. */
    fun inventory(vararg thickness: Int): List<DiscSpec> =
        listOf(5.0, 10.0, 15.0, 20.0).zip(thickness.toList()) { kg, mm ->
            DiscSpec(weightKg = kg, count = 2, colorName = "", colorArgb = null, diameterMm = 450, thicknessMm = mm)
        }

    "con los tres inventarios de ejemplo, el ancho no separa 50 de 60 kg ni 80 de 90 kg, y nada más" {
        listOf(intArrayOf(25, 37, 49, 61), intArrayOf(30, 45, 60, 75), intArrayOf(27, 38, 52, 65)).forEach { mm ->
            withClue(mm.toList()) {
                val check = DiscWidths.check(barKg = 20.0, discs = inventory(*mm))
                check.diameterMissing.shouldBeFalse()
                check.diametersDiffer.shouldBeFalse()
                check.thicknessMissingKg.shouldBeEmpty()
                check.confusable.map { it.lighterKg to it.heavierKg } shouldBe listOf(50.0 to 60.0, 80.0 to 90.0)
            }
        }
    }

    "de cada pareja, las dos composiciones más cercanas: 15 kg en dos discos frente a 20 en uno" {
        // 25/37/49/61: 10 + 5 ocupan 37 + 25 + 0,5 de hueco = 62,5 mm, y un 20, 61 mm.
        val first = DiscWidths.check(barKg = 20.0, discs = inventory(25, 37, 49, 61)).confusable.first()
        first shouldBe ConfusableLoads(lighterKg = 50.0, heavierKg = 60.0, lighterSideMm = 62.5, heavierSideMm = 61.0)
    }

    "lo que falta, y entonces ninguna pareja: el PC no lee ninguna carga" {
        val measured = inventory(25, 37, 49, 61)
        val noDiameter = measured.map { if (it.weightKg == 10.0) it.copy(diameterMm = null) else it }
        DiscWidths.check(20.0, noDiameter).let { check ->
            check.diameterMissing.shouldBeTrue()
            check.confusable.shouldBeEmpty()
        }
        val differ = measured.map { if (it.weightKg == 5.0) it.copy(diameterMm = 456) else it }
        DiscWidths.check(20.0, differ).let { check ->
            check.diametersDiffer.shouldBeTrue()
            check.confusable.shouldBeEmpty()
        }
        withClue("5 mm de diferencia todavía son el mismo diámetro: el PC pide más de 5") {
            DiscWidths.check(20.0, measured.map { if (it.weightKg == 5.0) it.copy(diameterMm = 455) else it })
                .diametersDiffer.shouldBeFalse()
        }
        val noThickness = measured.map { if (it.weightKg >= 15.0) it.copy(thicknessMm = null) else it }
        DiscWidths.check(20.0, noThickness).let { check ->
            check.thicknessMissingKg shouldBe listOf(15.0, 20.0)
            check.confusable.shouldBeEmpty()
        }
    }

    "un disco de count 1, sin diámetro o con otro, no cambia nada: no cabe en una carga simétrica, como en el PC" {
        val measured = inventory(25, 37, 49, 61)
        val loose = DiscSpec(2.5, count = 1, colorName = "", colorArgb = null, diameterMm = null, thicknessMm = null)
        val other = loose.copy(diameterMm = 200, thicknessMm = 15)
        listOf(loose, other).forEach { extra ->
            withClue(extra) { DiscWidths.check(20.0, measured + extra) shouldBe DiscWidths.check(20.0, measured) }
        }
    }

    "la tolerancia decide: con una más pequeña que lo que separa a las dos parejas, ninguna" {
        DiscWidths.check(barKg = 20.0, discs = inventory(25, 37, 49, 61), toleranceMm = 1.0).confusable.shouldBeEmpty()
    }
})
