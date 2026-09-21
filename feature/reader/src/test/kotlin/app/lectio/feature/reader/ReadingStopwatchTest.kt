package app.lectio.feature.reader

import app.lectio.feature.reader.conventional.ReadingStopwatch
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe

/**
 * El cronómetro del modo 1: el tiempo en segundo plano no es lectura (docs/10 §104b). Con un reloj
 * de mentira en segundos, para que las cuentas se lean.
 */
class ReadingStopwatchTest : StringSpec({
    val second = 1_000_000_000L

    "sin salir de la app, el tiempo es el transcurrido" {
        var t = 10 * second
        val watch = ReadingStopwatch { t }
        watch.start()
        t += 120 * second
        watch.activeNanos() shouldBe 120 * second
    }

    "una llamada de cinco minutos a mitad de un trozo de dos no cuenta" {
        // la revisión de E: 500 palabras en 2 min con 5 min de llamada guardaban 71 WPM y no 250
        var t = 0L
        val watch = ReadingStopwatch { t }
        watch.start()
        t += 60 * second
        watch.wentAway().shouldBeTrue()
        t += 300 * second
        watch.cameBack().shouldBeTrue()
        t += 60 * second
        watch.activeNanos() shouldBe 120 * second
    }

    "mientras está fuera, el tiempo se queda donde se fue" {
        var t = 0L
        val watch = ReadingStopwatch { t }
        watch.start()
        t += 30 * second
        watch.wentAway()
        t += 90 * second
        watch.activeNanos() shouldBe 30 * second
    }

    "dos avisos seguidos de salir o de volver no cuentan dos veces" {
        var t = 0L
        val watch = ReadingStopwatch { t }
        watch.start()
        t += 10 * second
        watch.wentAway().shouldBeTrue()
        t += 5 * second
        watch.wentAway().shouldBeFalse()
        t += 5 * second
        watch.cameBack().shouldBeTrue()
        watch.cameBack().shouldBeFalse()
        t += 10 * second
        watch.activeNanos() shouldBe 20 * second
    }

    "antes de empezar, salir no hace nada: todavía no hay nada que medir" {
        var t = 0L
        val watch = ReadingStopwatch { t }
        watch.started.shouldBeFalse()
        watch.wentAway().shouldBeFalse()
        t += 50 * second
        watch.cameBack().shouldBeFalse()
        watch.start()
        t += 7 * second
        watch.activeNanos() shouldBe 7 * second
    }
})
