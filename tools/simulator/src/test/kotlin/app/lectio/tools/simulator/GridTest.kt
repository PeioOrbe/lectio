package app.lectio.tools.simulator

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

/** La rejilla del encargo 2b: sus ocho puntos, la etiqueta que los nombra y la suma de medianas de niveles. */
class GridTest : StringSpec({

    "la rejilla tiene ocho puntos distintos: ventana 40 × vida media {ninguna, 16} × explora × sondea racha" {
        val points = GridSearch.points()

        points shouldHaveSize 8
        points.toSet() shouldHaveSize 8
        points.map { it.window }.toSet() shouldBe setOf(40)
        points.map { it.halfLife }.toSet() shouldBe setOf(null, 16)
        points.count { it.explore } shouldBe 4
        points.count { it.probeOnStreak } shouldBe 4
        points.first() shouldBe GridPoint(window = 40, halfLife = null, explore = false, probeOnStreak = false)
    }

    "la etiqueta dice las cuatro cosas" {
        val label = GridPoint(window = 40, halfLife = 16, explore = true, probeOnStreak = false).label

        label shouldContain "ventana 40"
        label shouldContain "vida media 16"
        label shouldContain "explora sí"
        label shouldContain "sondea racha no"
        GridPoint(window = 20, halfLife = null).label shouldContain "vida media ninguna"
    }

    "la suma de medianas de niveles es nula si algún nivel no llega o no se midió" {
        fun median(
            level: Int,
            sessions: Int?,
        ) = LevelMedian(level = level, medianSessions = sessions, reached = 10, total = 10)

        GridRow.sumOfMedians(listOf(median(1, 3), median(2, 4))) shouldBe 7
        GridRow.sumOfMedians(listOf(median(1, 3), median(2, null))) shouldBe null
        GridRow.sumOfMedians(emptyList()) shouldBe null
    }
})
