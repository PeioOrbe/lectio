package app.lectio.tools.simulator

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/** El recorrido por los niveles de docs/07 §6 sobre comprensiones hechas a mano. */
class LevelWalkTest : StringSpec({

    "con todas las sesiones perfectas, cada nivel tarda justo lo que pide: 3, 3, 3, 4, 4, 5, 5, 5" {
        LevelWalk.sessionsPerLevel(List(40) { 1.0 }) shouldBe listOf(3, 3, 3, 4, 4, 5, 5, 5)
    }

    "cinco de seis (0,833) no llega al 85 % del nivel 1: ningún nivel se desbloquea" {
        LevelWalk.sessionsPerLevel(List(60) { 5.0 / 6 }) shouldBe List(8) { null }
    }

    "el desbloqueo es acumulado: tres sesiones buenas entre malas desbloquean igual" {
        // Nivel 1: buenas en la 1, 4 y 7 → 7 sesiones. Nivel 2: las tres siguientes buenas seguidas.
        val raw = listOf(1.0, 0.5, 0.5, 1.0, 0.5, 0.5, 1.0) + List(3) { 1.0 } + List(30) { 0.5 }

        LevelWalk.sessionsPerLevel(raw).take(3) shouldBe listOf(7, 3, null)
    }

    "las medianas: con las que no llegan contando como infinito" {
        val walks = listOf(
            listOf(3, 4, 5, null, null, null, null, null),
            listOf(5, 4, 6, 7, null, null, null, null),
            listOf(4, 8, 5, 6, 9, null, null, null),
        )

        val medians = LevelWalk.medians(walks)
        medians[0] shouldBe LevelMedian(level = 1, medianSessions = 4, reached = 3, total = 3)
        medians[3] shouldBe LevelMedian(level = 4, medianSessions = 7, reached = 2, total = 3)
        medians[4] shouldBe LevelMedian(level = 5, medianSessions = null, reached = 1, total = 3)
    }
})
