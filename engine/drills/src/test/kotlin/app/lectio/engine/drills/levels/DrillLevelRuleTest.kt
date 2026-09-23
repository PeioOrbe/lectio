package app.lectio.engine.drills.levels

import app.lectio.core.model.DrillType
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll

/** Cuándo sube de nivel un ejercicio (docs/07 §4) y los niveles como datos. */
class DrillLevelRuleTest : StringSpec({

    fun pass(
        accuracy: Double,
        censored: Boolean,
        level: Int = 2,
    ) = PassOutcome(level, accuracy, censored)

    "filas: sube solo si la última pasada se quedó corta con al menos el 80 %" {
        data class Row(val passes: List<PassOutcome>, val level: Int, val advanced: Boolean, val stalled: Boolean)
        listOf(
            // umbral censurado en el extremo difícil y 0,84: el nivel se quedó corto
            Row(listOf(pass(0.84, censored = true)), 3, advanced = true, stalled = false),
            // censurado pero por debajo del 80 %: se queda
            Row(listOf(pass(0.78, censored = true)), 2, advanced = false, stalled = false),
            // 80 % justo, sí
            Row(listOf(pass(0.80, censored = true)), 3, advanced = true, stalled = false),
            // un umbral normal no sube, por alto que sea el acierto
            Row(listOf(pass(0.95, censored = false)), 2, advanced = false, stalled = false),
            // cuenta la última, no una anterior
            Row(listOf(pass(0.9, censored = true), pass(0.81, censored = false)), 2, advanced = false, stalled = false),
            // dos por debajo del 70 %: detenida
            Row(listOf(pass(0.65, censored = false), pass(0.6, censored = false)), 2, advanced = false, stalled = true),
            // una sola por debajo no es «de forma sostenida»
            Row(listOf(pass(0.9, censored = false), pass(0.6, censored = false)), 2, advanced = false, stalled = false),
            // sin pasadas en el nivel, nada
            Row(emptyList(), 2, advanced = false, stalled = false),
        ).forAll { row ->
            val verdict = DrillLevelRule.evaluate(currentLevel = 2, levelCount = 4, passes = row.passes)
            verdict.level shouldBe row.level
            verdict.advanced shouldBe row.advanced
            verdict.stalled shouldBe row.stalled
        }
    }

    "solo cuentan las pasadas del nivel actual" {
        val older = listOf(pass(0.6, censored = false, level = 1), pass(0.6, censored = false, level = 1))
        DrillLevelRule.evaluate(2, 4, older).stalled.shouldBeFalse()
        DrillLevelRule.evaluate(2, 4, listOf(pass(0.9, censored = true, level = 1))).advanced.shouldBeFalse()
    }

    "del último no se pasa" {
        DrillLevelRule.evaluate(4, 4, listOf(pass(0.9, censored = true, level = 4))).let {
            it.level shouldBe 4
            it.advanced.shouldBeFalse()
        }
        shouldThrow<IllegalArgumentException> { DrillLevelRule.evaluate(5, 4, emptyList()) }
    }

    "nunca baja solo, pase lo que pase" {
        val outcomes = Arb.bind(Arb.double(0.0, 1.0), Arb.boolean()) { accuracy, censored ->
            pass(accuracy, censored, 3)
        }
        checkAll(Arb.list(outcomes, 0..10), Arb.int(3..7)) { passes, count ->
            val verdict = DrillLevelRule.evaluate(3, count, passes)
            verdict.level shouldBeGreaterThanOrEqual 3
            (verdict.level <= 4).shouldBeTrue()
        }
    }

    "los niveles como datos: el campo visual va de A a G y cada ejercicio tiene los suyos" {
        DrillLevels.count(DrillType.VISUAL_FIELD) shouldBe 7
        (1..7).map { DrillLevels.name(DrillType.VISUAL_FIELD, it) } shouldBe listOf("A", "B", "C", "D", "E", "F", "G")
        DrillLevels.name(DrillType.COUNTING, 2) shouldBe "2"
        DrillType.entries.forAll { type -> DrillLevels.count(type) shouldBeGreaterThanOrEqual 4 }
        (DrillLevels.params(DrillType.NUMBER_FLASH, 1) as SymbolFlashLevel).exposureMillis shouldBe 150
        shouldThrow<IllegalArgumentException> { DrillLevels.params(DrillType.ODD_ONE_OUT, 0) }
        shouldThrow<IllegalArgumentException> { DrillLevels.params(DrillType.ODD_ONE_OUT, 5) }
    }
})
