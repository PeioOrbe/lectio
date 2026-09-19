package app.lectio.core.model

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/**
 * Los ajustes coherentes: lo que la pantalla de ajustes guarda y lo que el lector lee cumplen
 * `minWpm < maxWpm`, el WPM inicial entre los dos y `minWordMillis < 60 000 / maxWpm`, que es
 * la condición de la renormalización de docs/04 §2.2.
 */
class UserPreferencesTest : StringSpec({
    "los valores por defecto ya son coherentes" {
        UserPreferences().coherent() shouldBe UserPreferences()
    }

    "cualquier combinación se recorta a una coherente, y volver a recortar no cambia nada" {
        checkAll(
            Arb.int(-10, 2_000),
            Arb.int(-10, 2_000),
            Arb.int(-10, 2_000),
            Arb.int(-10, 500),
            Arb.int(-10, 200),
        ) { min, max, default, floor, step ->
            val c = UserPreferences(
                minWpm = min,
                maxWpm = max,
                defaultWpm = default,
                minWordMillis = floor,
                wpmStep = step,
            ).coherent()
            c.minWpm shouldBeLessThan c.maxWpm
            c.minWpm shouldBeGreaterThan 0
            c.defaultWpm shouldBeInRange c.minWpm..c.maxWpm
            c.wpmStep shouldBeGreaterThan 0
            c.minWordMillis shouldBeGreaterThan 0
            (c.maxWpm * c.minWordMillis) shouldBeLessThan 60_000
            c.coherent() shouldBe c
        }
    }

    "un suelo de palabra de 100 ms deja el tope en 599 WPM, no en 900" {
        UserPreferences(minWordMillis = 100).coherent().maxWpm shouldBe 599
    }
})
