package app.lectio.engine.strength

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/**
 * El tope de preguntas en los descansos (encargo §3): hasta `maxRestDoubts` en los descansos, el resto al terminar,
 * y la sesión «poco fiable» en cuanto alguna se va al final.
 */
class DoubtBudgetTest : StringSpec({
    "con el tope de fábrica, 3: las tres primeras en los descansos y el resto al terminar" {
        DoubtBudget.place(doubtCount = 0, maxRest = 3) shouldBe Placement(inRest = 0, atEnd = 0, unreliable = false)
        DoubtBudget.place(doubtCount = 2, maxRest = 3) shouldBe Placement(inRest = 2, atEnd = 0, unreliable = false)
        DoubtBudget.place(doubtCount = 3, maxRest = 3) shouldBe Placement(inRest = 3, atEnd = 0, unreliable = false)
        DoubtBudget.place(doubtCount = 5, maxRest = 3) shouldBe Placement(inRest = 3, atEnd = 2, unreliable = true)
    }

    "con el tope a 0, todas al terminar, y una sola ya hace la sesión poco fiable" {
        DoubtBudget.place(doubtCount = 1, maxRest = 0) shouldBe Placement(inRest = 0, atEnd = 1, unreliable = true)
        DoubtBudget.place(doubtCount = 0, maxRest = 0) shouldBe Placement(inRest = 0, atEnd = 0, unreliable = false)
    }

    "las de los descansos más las del final son todas, y poco fiable es tener alguna al final" {
        checkAll(Arb.int(0..60), Arb.int(0..10)) { count, max ->
            val placement = DoubtBudget.place(count, max)
            placement.inRest + placement.atEnd shouldBe count
            placement.inRest shouldBeLessThanOrEqual max
            placement.unreliable shouldBe (placement.atEnd > 0)
        }
    }

    "ni dudas ni tope negativos" {
        shouldThrow<IllegalArgumentException> { DoubtBudget.place(doubtCount = -1, maxRest = 3) }
        shouldThrow<IllegalArgumentException> { DoubtBudget.place(doubtCount = 1, maxRest = -3) }
    }
})
