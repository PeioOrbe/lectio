package app.lectio.engine.drills.field

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.DrillConfig
import app.lectio.engine.drills.DrillPass
import app.lectio.engine.drills.Fixtures
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlin.math.atan
import kotlin.math.tan

/**
 * La geometría del campo visual (docs/10 §115 y §117b): grados → `d·tan θ` → píxeles con la
 * densidad física, el punto de fijación a la izquierda y el tope que cabe a cada lado.
 */
class FieldGeometryTest : StringSpec({
    val phone = Fixtures.PHONE // 1080 px a 420 ppp, 35 cm, márgenes de 24 px, 40 px por carácter

    "filas a mano: 5° a 35 cm son 30,62 mm; a 420 ppp, 506,3 px" {
        phone.millimetresFor(5.0) shouldBe (350 * tan(Math.toRadians(5.0)) plusOrMinus 1e-9)
        phone.millimetresFor(5.0) shouldBe (30.621 plusOrMinus 0.001)
        phone.pxFor(5.0) shouldBe (30.621 * 420 / 25.4 plusOrMinus 0.05)
        FieldGeometry.pxPerMmFromDpi(25.4) shouldBe 1.0
        // a 70 cm, el mismo ángulo ocupa el doble
        phone.copy(eyeDistanceCm = 70.0).pxFor(5.0) shouldBe (2 * phone.pxFor(5.0) plusOrMinus 1e-9)
    }

    "de grados a píxeles y vuelta, con signo" {
        checkAll(Arb.double(-40.0, 40.0, includeNaNs = false), Arb.int(20..80)) { degrees, cm ->
            val g = phone.copy(eyeDistanceCm = cm.toDouble())
            g.degreesFor(g.pxFor(degrees)) shouldBe (degrees plusOrMinus 1e-9)
            (g.pxFor(-degrees)) shouldBe (-g.pxFor(degrees) plusOrMinus 1e-9)
        }
    }

    "el punto de fijación a la izquierda deja más recorrido a la derecha; en el centro, el mismo" {
        checkAll(Arb.double(0.1, 0.49, includeNaNs = false), Arb.int(3..8)) { fraction, chars ->
            val g = phone.copy(fixationFraction = fraction)
            g.maxEccentricityDeg(Side.RIGHT, chars) shouldBeGreaterThan g.maxEccentricityDeg(Side.LEFT, chars)
        }
        val centred = phone.copy(fixationFraction = 0.5)
        centred.maxEccentricityDeg(Side.RIGHT, 6) shouldBe (centred.maxEccentricityDeg(Side.LEFT, 6) plusOrMinus 1e-9)
        phone.fixationXPx shouldBe 378.0
    }

    "el tope es justo lo que cabe: el centro de la palabra más su mitad llega al margen" {
        checkAll(Arb.int(3..8)) { chars ->
            val right = phone.maxEccentricityDeg(Side.RIGHT, chars)
            (phone.fixationXPx + phone.pxFor(right) + phone.wordWidthPx(chars) / 2) shouldBe
                ((phone.widthPx - phone.marginPx).toDouble() plusOrMinus 1e-6)
            val left = phone.maxEccentricityDeg(Side.LEFT, chars)
            (phone.fixationXPx - phone.pxFor(left) - phone.wordWidthPx(chars) / 2) shouldBe
                (phone.marginPx.toDouble() plusOrMinus 1e-6)
        }
        // con palabras de 6: 558 px = 33,75 mm a la derecha (5,51°) y 234 px = 14,15 mm a la izquierda (2,31°)
        phone.maxEccentricityDeg(Side.RIGHT, 6) shouldBe
            (Math.toDegrees(atan(558 / (420 / 25.4) / 350)) plusOrMinus 1e-9)
        phone.maxEccentricityDeg(Side.RIGHT, 6) shouldBe (5.51 plusOrMinus 0.01)
        phone.maxEccentricityDeg(Side.LEFT, 6) shouldBe (2.31 plusOrMinus 0.01)
        phone.maxEccentricityDeg(Side.CENTER, 6) shouldBe 0.0
        // una palabra más ancha que el hueco de la izquierda no cabe
        phone.copy(fixationFraction = 0.1).maxEccentricityDeg(Side.LEFT, 8) shouldBe 0.0
    }

    "el salto entre columnas: el ángulo que abarca la separación centrada delante del ojo" {
        phone.subtendedDegrees(2 * phone.pxFor(3.0)) shouldBe (6.0 plusOrMinus 1e-9)
    }

    "una geometría imposible no se construye" {
        shouldThrow<IllegalArgumentException> { phone.copy(pxPerMm = 0.0) }
        shouldThrow<IllegalArgumentException> { phone.copy(eyeDistanceCm = 0.0) }
        shouldThrow<IllegalArgumentException> { phone.copy(marginPx = 600) }
        shouldThrow<IllegalArgumentException> { phone.copy(charWidthPx = 0.0) }
        shouldThrow<IllegalArgumentException> { phone.copy(fixationFraction = 1.0) }
    }

    "la escalera no pasa de lo que cabe: el tope de la pasada es el de la pantalla, en su rejilla" {
        (1..7).toList().forAll { level ->
            val config = DrillConfig.defaultFor(DrillType.VISUAL_FIELD, level, phone)
            val range = DrillPass.eccentricityRange(config).shouldNotBeNull()
            val pass = DrillPass(config, 1L, Fixtures.POOL, Fixtures.frameNanosOf(60))
            pass.maxEccentricityDeg shouldBe range.endInclusive
            range.endInclusive shouldBeLessThanOrEqual 5.51
            ((range.endInclusive - 0.5) % 0.5) shouldBe (0.0 plusOrMinus 1e-9)
        }
        DrillPass.eccentricityRange(DrillConfig.defaultFor(DrillType.VISUAL_FIELD, 1, phone))!!.endInclusive shouldBe
            5.5
        // D empieza donde el grupo de la sonda deja de pisar la palabra del centro
        DrillPass.eccentricityRange(DrillConfig.defaultFor(DrillType.VISUAL_FIELD, 4, phone))!!.start shouldBe 4.0
        // una pantalla demasiado estrecha para D: no hay rejilla, y la pasada no se puede construir
        val narrow = phone.copy(widthPx = 700)
        DrillPass.eccentricityRange(DrillConfig.defaultFor(DrillType.VISUAL_FIELD, 4, narrow)).shouldBeNull()
        shouldThrow<IllegalArgumentException> {
            DrillPass(DrillConfig.defaultFor(DrillType.VISUAL_FIELD, 4, narrow), 1L, Fixtures.POOL, 16_666_666L)
        }
        DrillPass.eccentricityRange(DrillConfig.defaultFor(DrillType.ODD_ONE_OUT)).shouldBeNull()
        (phone.maxEccentricityDeg(Side.RIGHT, 6) > 5.5).shouldBeTrue()
    }
})
