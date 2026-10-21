package app.lectio.engine.strength

import app.lectio.core.model.DiscSpec
import app.lectio.engine.strength.StrengthFixtures.disc
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll
import kotlin.math.atan2

/**
 * Si los colores de los discos se distinguen (G823): ΔE2000 con la luz de la foto y con poca luz, con los colores de la
 * maqueta y con parejas que se confunden en una luz o en las dos, simétrico siempre; y CIEDE2000 contra los pares
 * publicados con la fórmula (Sharma, Wu y Dalal, 2005).
 */
class DiscColorsTest : StringSpec({
    // los cuatro colores de ejemplo de la maqueta «Discos», por peso
    val darkBlue = 0x2B4C9B
    val yellow = 0xF2C230
    val green = 0x2E8B57
    val white = 0xF4F2ED

    fun photographed(
        weightKg: Double,
        rgb: Int?,
    ): DiscSpec = disc(weightKg, count = 2).copy(colorArgb = rgb?.let { it or OPAQUE })

    fun DiscColorCheck.photo(): DiscColorCheck.Photographed = shouldBeInstanceOf<DiscColorCheck.Photographed>()

    "los cuatro de la maqueta se distinguen entre sí, también con poca luz" {
        val checks = DiscColors.check(
            listOf(
                photographed(20.0, darkBlue),
                photographed(15.0, yellow),
                photographed(10.0, green),
                photographed(5.0, white),
            ),
        )
        checks.map { it.weightKg } shouldBe listOf(20.0, 15.0, 10.0, 5.0)
        checks.forEach { check ->
            withClue(check.weightKg) {
                val result = check.photo()
                result.comparedWithKg shouldContainExactlyInAnyOrder listOf(20.0, 15.0, 10.0, 5.0).minus(check.weightKg)
                result.confusedWithKg.shouldBeEmpty()
                result.confusedInLowLightWithKg.shouldBeEmpty()
            }
        }
    }

    "dos azules casi iguales se confunden ya con la luz de la foto, los dos" {
        val checks = DiscColors.check(listOf(photographed(20.0, darkBlue), photographed(15.0, 0x24407F)))
        checks[0].photo().confusedWithKg shouldBe listOf(15.0)
        checks[1].photo().confusedWithKg shouldBe listOf(20.0)
        checks.forEach { it.photo().confusedInLowLightWithKg.shouldBeEmpty() }
    }

    "un azul oscuro y uno marino se distinguen con la luz de la foto y no con poca luz" {
        val checks = DiscColors.check(listOf(photographed(20.0, darkBlue), photographed(10.0, 0x151F3D)))
        checks[0].photo().confusedWithKg.shouldBeEmpty()
        checks[0].photo().confusedInLowLightWithKg shouldBe listOf(10.0)
        checks[1].photo().confusedInLowLightWithKg shouldBe listOf(20.0)
    }

    "sin foto no se compara ni está en lo de los demás; y uno solo fotografiado no se ha comparado con nada" {
        val checks = DiscColors.check(
            listOf(photographed(20.0, darkBlue), photographed(15.0, darkBlue), photographed(5.0, null)),
        )
        checks[2] shouldBe DiscColorCheck.NotPhotographed(weightKg = 5.0)
        checks[0].photo().comparedWithKg shouldBe listOf(15.0)
        checks[0].photo().confusedWithKg shouldBe listOf(15.0)
        val alone = DiscColors.check(listOf(photographed(20.0, darkBlue), photographed(15.0, null)))
        alone[0] shouldBe DiscColorCheck.Photographed(20.0, emptyList(), emptyList(), emptyList())
        DiscColors.check(emptyList()).shouldBeEmpty()
    }

    "el alfa no cuenta: el mismo color medio transparente es el mismo color" {
        val opaque = photographed(20.0, darkBlue)
        val faded = opaque.copy(weightKg = 15.0, colorArgb = darkBlue or (0x80 shl 24))
        DiscColors.check(listOf(opaque, faded))[0].photo().confusedWithKg shouldBe listOf(15.0)
    }

    "dos discos del mismo peso no se pueden nombrar, y se rechazan" {
        shouldThrow<IllegalArgumentException> {
            DiscColors.check(listOf(photographed(20.0, darkBlue), photographed(20.0, yellow)))
        }
    }

    "es simétrico, nadie se confunde consigo ni con uno sin foto, y cada pareja va a una sola lista" {
        val weights = listOf(1.25, 2.5, 5.0, 10.0, 15.0, 20.0, 25.0)
        val cases = arbitrary { rs ->
            weights.shuffled(rs.random).take(rs.random.nextInt(0, weights.size + 1)).map { kg ->
                // la mitad de las veces, un color cerca de otro de la lista: así salen parejas en las tres casillas
                val rgb = if (rs.random.nextBoolean()) rs.random.nextInt(0x1000000) else NEAR.random(rs.random)
                photographed(kg, rgb.takeIf { rs.random.nextInt(4) > 0 })
            }
        }
        checkAll(cases) { discs ->
            val checks = DiscColors.check(discs).associateBy { it.weightKg }
            val photographedKg = discs.filter { it.colorArgb != null }.map { it.weightKg }
            checks.values.filterIsInstance<DiscColorCheck.Photographed>().forEach { one ->
                one.comparedWithKg shouldContainExactlyInAnyOrder photographedKg.minus(one.weightKg)
                one.confusedWithKg shouldNotContain one.weightKg
                one.confusedWithKg.intersect(one.confusedInLowLightWithKg.toSet()).shouldBeEmpty()
                one.confusedWithKg.forEach { kg ->
                    checks.getValue(kg).photo().confusedWithKg shouldContain one.weightKg
                }
                one.confusedInLowLightWithKg.forEach { kg ->
                    checks.getValue(kg).photo().confusedInLowLightWithKg shouldContain one.weightKg
                }
            }
        }
    }

    "CIEDE2000 da lo publicado con la fórmula, también al dar la vuelta al tono y cerca del negro" {
        val pairs = listOf(
            Triple(Lab(50.0, 2.6772, -79.7751), Lab(50.0, 0.0, -82.7485), 2.0425),
            Triple(Lab(50.0, 0.0, 0.0), Lab(50.0, -1.0, 2.0), 2.3669),
            Triple(Lab(50.0, 2.49, -0.001), Lab(50.0, -2.49, 0.0009), 7.1792),
            Triple(Lab(50.0, 2.5, 0.0), Lab(73.0, 25.0, -18.0), 27.1492),
            Triple(Lab(60.2574, -34.0099, 36.2677), Lab(60.4626, -34.1751, 39.4387), 1.2644),
            Triple(Lab(2.0776, 0.0795, -1.135), Lab(0.9033, -0.0636, -0.5514), 0.9082),
        )
        pairs.forEach { (one, other, expected) ->
            withClue("$one / $other") {
                Cielab.deltaE2000(one, other) shouldBe (expected plusOrMinus 1e-4)
                Cielab.deltaE2000(other, one) shouldBe (expected plusOrMinus 1e-4)
            }
        }
    }

    "de sRGB a CIELAB: el blanco, el negro y el azul de la maqueta" {
        val whiteLab = Cielab.fromArgb(0xFFFFFF or OPAQUE)
        whiteLab.l shouldBe (100.0 plusOrMinus 1e-3)
        whiteLab.a shouldBe (0.0 plusOrMinus 1e-3)
        whiteLab.b shouldBe (0.0 plusOrMinus 1e-3)
        val blackLab = Cielab.fromArgb(OPAQUE)
        listOf(blackLab.l, blackLab.a, blackLab.b).forEach { it shouldBe (0.0 plusOrMinus 1e-9) }
        val blue = Cielab.fromArgb(darkBlue or OPAQUE)
        blue.l shouldBe (34.08 plusOrMinus 0.01)
        blue.a shouldBe (16.13 plusOrMinus 0.01)
        blue.b shouldBe (-46.70 plusOrMinus 0.01)
        // con una cuarta parte de la luz, más oscuro y con el mismo tono: la misma cromaticidad con menos luz
        val dim = Cielab.fromArgb(darkBlue or OPAQUE, light = 0.25)
        dim.l shouldBe (15.55 plusOrMinus 0.01)
        atan2(dim.b, dim.a) shouldBe (atan2(blue.b, blue.a) plusOrMinus 1e-9)
        shouldThrow<IllegalArgumentException> { Cielab.fromArgb(darkBlue, light = 0.0) }
    }
}) {
    private companion object {
        const val OPAQUE = 0xFF shl 24

        /** Colores cerca unos de otros: dos azules, dos verdes, dos grises oscuros y el blanco con un gris claro. */
        val NEAR = listOf(0x2B4C9B, 0x24407F, 0x151F3D, 0x2E8B57, 0x1F5F3B, 0x4C4C4C, 0x101010, 0xF4F2ED, 0xD8D6D0)
    }
}
