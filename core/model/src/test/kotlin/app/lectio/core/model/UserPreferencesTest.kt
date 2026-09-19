package app.lectio.core.model

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/**
 * Los ajustes coherentes: lo que la pantalla de ajustes guarda y lo que el lector lee cumplen
 * `minWpm < maxWpm`, el WPM inicial entre los dos y `minWordMillis < 60 000 / maxWpm`, que es
 * la condición de la renormalización de docs/04 §2.2. Y el tamaño de trozo (docs/10 §68d), con
 * los límites de [ChunkSizeLimits].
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

    "el trozo es de 400 a 600 palabras por defecto (docs/10 §68d)" {
        UserPreferences().chunkMinWords shouldBe 400
        UserPreferences().chunkMaxWords shouldBe 600
    }

    "cualquier tamaño de trozo se recorta a uno coherente, y volver a recortar no cambia nada" {
        checkAll(Arb.int(), Arb.int()) { min, max ->
            val c = UserPreferences(chunkMinWords = min, chunkMaxWords = max).coherent()
            c.chunkMinWords shouldBeInRange ChunkSizeLimits.MIN_WORDS_FLOOR..ChunkSizeLimits.MIN_WORDS_CEILING
            c.chunkMaxWords shouldBeGreaterThanOrEqual c.chunkMinWords + ChunkSizeLimits.MIN_SPAN
            c.chunkMaxWords shouldBeLessThanOrEqual ChunkSizeLimits.MAX_WORDS_CEILING
            c.coherent() shouldBe c
        }
    }

    "un tamaño de trozo ya coherente no se toca" {
        checkAll(
            Arb.int(ChunkSizeLimits.MIN_WORDS_FLOOR..ChunkSizeLimits.MIN_WORDS_CEILING),
            Arb.int(0..ChunkSizeLimits.MAX_WORDS_CEILING),
        ) { min, extra ->
            val max = (min + ChunkSizeLimits.MIN_SPAN + extra).coerceAtMost(ChunkSizeLimits.MAX_WORDS_CEILING)
            val c = UserPreferences(chunkMinWords = min, chunkMaxWords = max).coherent()
            c.chunkMinWords shouldBe min
            c.chunkMaxWords shouldBe max
        }
    }

    "manda el mínimo: si el máximo no cabe por encima, sube el máximo" {
        // (mínimo, máximo) pedidos -> (mínimo, máximo) que quedan
        listOf(
            (400 to 600) to (400 to 600),
            (400 to 450) to (400 to 500),
            (50 to 60) to (100 to 200),
            (-5 to 0) to (100 to 200),
            (3_000 to 100) to (2_000 to 2_100),
            (2_000 to 2_050) to (2_000 to 2_100),
            (400 to 10_000) to (400 to 4_000),
            (800 to 700) to (800 to 900),
        ).forEach { (asked, expected) ->
            val c = UserPreferences(chunkMinWords = asked.first, chunkMaxWords = asked.second).coherent()
            withClue(asked) { (c.chunkMinWords to c.chunkMaxWords) shouldBe expected }
        }
    }
})
