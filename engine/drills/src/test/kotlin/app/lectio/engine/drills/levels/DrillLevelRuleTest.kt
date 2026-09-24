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

    // una pasada con lo que cada caso cambia, cada cosa con su nombre
    @Suppress("LongParameterList")
    fun pass(
        accuracy: Double,
        reaches: Boolean,
        level: Int = 2,
        timingValid: Boolean = true,
        tooManyFlagged: Boolean = false,
        staircaseAccuracy: Double? = accuracy,
    ) = PassOutcome(level, accuracy, staircaseAccuracy, reaches, timingValid, tooManyFlagged)

    "filas: sube cuando la última pasada que cuenta alcanzó el umbral de subida, con el acierto que sea" {
        data class Row(val passes: List<PassOutcome>, val level: Int, val advanced: Boolean, val stalled: Boolean)
        listOf(
            // el umbral llegó al corte (o quedó censurado en el extremo difícil): sube
            Row(listOf(pass(0.84, reaches = true)), 3, advanced = true, stalled = false),
            // el acierto no entra: una escalera al 80 % da el 80 % por construcción
            Row(listOf(pass(0.78, reaches = true)), 3, advanced = true, stalled = false),
            // sin llegar al corte no sube, por alto que sea el acierto
            Row(listOf(pass(0.95, reaches = false)), 2, advanced = false, stalled = false),
            // cuenta la última, no una anterior
            Row(listOf(pass(0.9, reaches = true), pass(0.81, reaches = false)), 2, advanced = false, stalled = false),
            // dos por debajo del 70 %: detenida
            Row(listOf(pass(0.65, reaches = false), pass(0.6, reaches = false)), 2, advanced = false, stalled = true),
            // la parada la decide la tasa de la escalera, no el acierto de la pasada: dos pasadas de campo
            // visual como las que se esperan —la escalera al 80 %, la izquierda cerca del azar— no detienen
            Row(
                listOf(
                    pass(0.69, reaches = false, staircaseAccuracy = 0.80),
                    pass(0.68, reaches = true, staircaseAccuracy = 0.81),
                ),
                3,
                advanced = true,
                stalled = false,
            ),
            // y al contrario: con el acierto de la pasada por encima del corte, la escalera atascada detiene
            Row(
                listOf(
                    pass(0.75, reaches = false, staircaseAccuracy = 0.62),
                    pass(0.72, reaches = false, staircaseAccuracy = 0.65),
                ),
                2,
                advanced = false,
                stalled = true,
            ),
            // sin un ensayo que mueva la escalera no hay tasa, y «sin medir» no es un cero: no detiene
            Row(
                listOf(
                    pass(0.0, reaches = false, staircaseAccuracy = null),
                    pass(0.0, reaches = false, staircaseAccuracy = null),
                ),
                2,
                advanced = false,
                stalled = false,
            ),
            // …y tampoco tapa la parada que dejaron las dos anteriores: la ventana son las dos últimas
            // pasadas **medidas**, y una que no midió nada no pesa en el veredicto en ningún sentido
            Row(
                listOf(
                    pass(0.62, reaches = false),
                    pass(0.65, reaches = false),
                    pass(0.0, reaches = false, staircaseAccuracy = null),
                ),
                2,
                advanced = false,
                stalled = true,
            ),
            // el corte es «por debajo del 70 %» y la igualdad exacta es alcanzable (14 de 20 ensayos):
            // justo en el 70 % no detiene, y con el umbral en el corte se sube
            Row(
                listOf(
                    pass(0.5, reaches = false, staircaseAccuracy = 14.0 / 20),
                    pass(0.5, reaches = true, staircaseAccuracy = 14.0 / 20),
                ),
                3,
                advanced = true,
                stalled = false,
            ),
            // y un pelo por debajo, sí: entonces no sube aunque el umbral llegue al corte
            Row(
                listOf(
                    pass(0.5, reaches = false, staircaseAccuracy = 0.6999),
                    pass(0.5, reaches = true, staircaseAccuracy = 0.6999),
                ),
                2,
                advanced = false,
                stalled = true,
            ),
            // una sola por debajo no es «de forma sostenida»
            Row(listOf(pass(0.9, reaches = false), pass(0.6, reaches = false)), 2, advanced = false, stalled = false),
            // sin pasadas en el nivel, nada
            Row(emptyList(), 2, advanced = false, stalled = false),
            // una pasada con el timing no válido no cuenta: ni para subir…
            Row(listOf(pass(0.82, reaches = true, timingValid = false)), 2, advanced = false, stalled = false),
            // …ni tapa la última que sí cuenta
            Row(
                listOf(pass(0.82, reaches = true), pass(0.4, reaches = false, tooManyFlagged = true)),
                3,
                advanced = true,
                stalled = false,
            ),
            // ni para detener: la parada por marcados no es un mal día de quien entrena
            Row(
                listOf(pass(0.6, reaches = false), pass(0.3, reaches = false, tooManyFlagged = true)),
                2,
                advanced = false,
                stalled = false,
            ),
        ).forAll { row ->
            val verdict = DrillLevelRule.evaluate(currentLevel = 2, levelCount = 4, passes = row.passes)
            verdict.level shouldBe row.level
            verdict.advanced shouldBe row.advanced
            verdict.stalled shouldBe row.stalled
        }
    }

    "solo cuentan las pasadas del nivel actual" {
        val older = listOf(pass(0.6, reaches = false, level = 1), pass(0.6, reaches = false, level = 1))
        DrillLevelRule.evaluate(2, 4, older).stalled.shouldBeFalse()
        DrillLevelRule.evaluate(2, 4, listOf(pass(0.9, reaches = true, level = 1))).advanced.shouldBeFalse()
    }

    "del último no se pasa" {
        DrillLevelRule.evaluate(4, 4, listOf(pass(0.9, reaches = true, level = 4))).let {
            it.level shouldBe 4
            it.advanced.shouldBeFalse()
        }
        shouldThrow<IllegalArgumentException> { DrillLevelRule.evaluate(5, 4, emptyList()) }
    }

    "nunca baja solo, pase lo que pase" {
        val outcomes = Arb.bind(Arb.double(0.0, 1.0), Arb.boolean(), Arb.boolean()) { accuracy, reaches, valid ->
            pass(accuracy, reaches, 3, timingValid = valid)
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
