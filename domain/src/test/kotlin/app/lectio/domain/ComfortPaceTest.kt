package app.lectio.domain

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

/**
 * «quedan aprox. N min del capítulo» (fase 11, G608): al ritmo de lo leído en páginas de este libro, con al menos 600
 * palabras, sin los fragmentos fuera de 50–1.000 palabras por minuto, redondeado hacia arriba y nunca como un WPM.
 */
class ComfortPaceTest : StringSpec({

    "sin fragmentos no sale nada" {
        ComfortPace.minutesLeft(emptyList(), wordsLeft = 1_000).shouldBeNull()
    }

    "con menos de 600 palabras leídas no sale; con 600, sí" {
        // 250 palabras por minuto en los dos casos
        ComfortPace.minutesLeft(listOf(ComfortPaceSample(599, 143_760)), wordsLeft = 1_000).shouldBeNull()
        ComfortPace.minutesLeft(listOf(ComfortPaceSample(600, 144_000)), wordsLeft = 1_000) shouldBe 4
        ComfortPace.minutesLeft(
            listOf(ComfortPaceSample(300, 72_000), ComfortPaceSample(300, 72_000)),
            wordsLeft = 1_000,
        ) shouldBe 4
    }

    "un fragmento fuera de 50–1.000 palabras por minuto no se usa, y los dos bordes sí" {
        val steady = ComfortPaceSample(600, 144_000) // 250 por minuto
        val tooFast = ComfortPaceSample(500, 1_000) // 30.000 por minuto: no pudo leerse
        val tooSlow = ComfortPaceSample(10, 60_000) // 10 por minuto: la página se quedó a la vista
        ComfortPace.minutesLeft(listOf(tooFast, steady, tooSlow), wordsLeft = 1_000) shouldBe 4
        ComfortPace.minutesLeft(listOf(tooFast, tooSlow), wordsLeft = 1_000).shouldBeNull()

        // 1.000 por minuto justos cuenta; una palabra más en el mismo tiempo, no
        ComfortPace.minutesLeft(listOf(ComfortPaceSample(1_000, 60_000)), wordsLeft = 2_000) shouldBe 2
        ComfortPace.minutesLeft(listOf(ComfortPaceSample(1_001, 60_000)), wordsLeft = 2_000).shouldBeNull()
        // 50 por minuto justos cuenta; un milisegundo más, no
        ComfortPace.minutesLeft(listOf(ComfortPaceSample(600, 720_000)), wordsLeft = 100) shouldBe 2
        ComfortPace.minutesLeft(listOf(ComfortPaceSample(600, 720_001)), wordsLeft = 100).shouldBeNull()
        // sin palabras o sin tiempo, tampoco
        ComfortPace.minutesLeft(listOf(ComfortPaceSample(0, 60_000), ComfortPaceSample(700, 0)), 100).shouldBeNull()
    }

    "redondea hacia arriba, y como poco es un minuto" {
        val pace = listOf(ComfortPaceSample(600, 144_000)) // 250 por minuto
        listOf(1 to 1, 10 to 1, 250 to 1, 251 to 2, 500 to 2, 501 to 3, 25_000 to 100).forEach { (left, minutes) ->
            ComfortPace.minutesLeft(pace, wordsLeft = left) shouldBe minutes
        }
    }

    "el ritmo es el de todo lo leído junto, palabras entre tiempo, y no la media de los ritmos" {
        // 400 palabras en un minuto y 200 en dos: 600 en tres, 200 por minuto (la media de los ritmos daría 250)
        val samples = listOf(ComfortPaceSample(400, 60_000), ComfortPaceSample(200, 120_000))
        ComfortPace.minutesLeft(samples, wordsLeft = 1_000) shouldBe 5
        ComfortPace.minutesLeft(samples, wordsLeft = 1_001) shouldBe 6
    }

    "si no queda nada que leer no sale nada" {
        val pace = listOf(ComfortPaceSample(600, 144_000))
        ComfortPace.minutesLeft(pace, wordsLeft = 0).shouldBeNull()
        ComfortPace.minutesLeft(pace, wordsLeft = -5).shouldBeNull()
    }

    "el orden de los fragmentos no cambia nada, ni añadir uno increíble (propiedad)" {
        checkAll(config, samples, Arb.int(1..20_000), Arb.long()) { history, left, seed ->
            val minutes = ComfortPace.minutesLeft(history, left)
            ComfortPace.minutesLeft(history.shuffled(Random(seed)), left) shouldBe minutes
            val withNoise = history + ComfortPaceSample(900, 1_000) + ComfortPaceSample(5, 600_000)
            ComfortPace.minutesLeft(withNoise.shuffled(Random(seed)), left) shouldBe minutes
        }
    }

    "son los minutos de leer lo que queda a ese ritmo, hacia arriba, y crecen con lo que queda (propiedad)" {
        checkAll(config, samples, Arb.int(1..20_000)) { history, left ->
            val credible = history.filter {
                it.words > 0 && it.activeMillis > 0 && it.words * 60_000.0 / it.activeMillis in 50.0..1_000.0
            }
            val words = credible.sumOf { it.words.toLong() }
            val minutes = ComfortPace.minutesLeft(history, left)
            if (words < 600) {
                minutes.shouldBeNull()
            } else {
                minutes.shouldNotBeNull()
                minutes shouldBeGreaterThanOrEqual 1
                val exact = left.toDouble() * credible.sumOf { it.activeMillis } / (words * 60_000.0)
                (minutes >= exact && (minutes == 1 || minutes - 1 < exact)) shouldBe true
                ComfortPace.minutesLeft(history, left + 1).shouldNotBeNull() shouldBeGreaterThanOrEqual minutes
            }
        }
    }
})

private val config = PropTestConfig(seed = 20_261_017L, iterations = 300)

/** Fragmentos de 1 a 400 palabras en hasta diez minutos: muchos creíbles, algunos demasiado lentos o rápidos. */
private val samples: Arb<List<ComfortPaceSample>> = Arb.list(
    Arb.bind(Arb.int(1..400), Arb.long(1L..600_000L)) { words, millis -> ComfortPaceSample(words, millis) },
    0..12,
)
