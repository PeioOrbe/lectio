package app.lectio.tools.simulator

import app.lectio.engine.adaptive.ChangeDetection
import app.lectio.engine.adaptive.ChangePrior
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

/**
 * Las rejillas de los encargos 2b y 2c: sus puntos, la etiqueta que los nombra, el desempate y la
 * suma de medianas de niveles.
 */
class GridTest : StringSpec({

    "la rejilla 2b: ocho puntos distintos y sin detector, ventana 40 × vida media {ninguna, 16} × explora × sondea" {
        val points = GridSearch.streakPoints()

        points shouldHaveSize 8
        points.toSet() shouldHaveSize 8
        points.map { it.window }.toSet() shouldBe setOf(40)
        points.map { it.halfLife }.toSet() shouldBe setOf(null, 16)
        points.count { it.explore } shouldBe 4
        points.count { it.probeOnStreak } shouldBe 4
        points.all { it.change == null } shouldBe true
    }

    "la rejilla 2c tiene veinticuatro detectores sobre el motor por defecto: h × m × prior × peso del prior" {
        val points = GridSearch.changePoints()
        val detectors = points.map { requireNotNull(it.change) }

        points shouldHaveSize 24
        points.toSet() shouldHaveSize 24
        points.all { it.window == 40 && it.halfLife == null && !it.explore && !it.probeOnStreak } shouldBe true
        detectors.map { it.threshold }.toSet() shouldBe setOf(3.0, 5.0, 8.0)
        detectors.map { it.minObservations }.toSet() shouldBe setOf(5, 10)
        detectors.map { it.prior }.toSet() shouldBe ChangePrior.entries.toSet()
        detectors.map { it.priorWeight }.toSet() shouldBe setOf(null, 30.0)
        detectors.all { it.reference == ChangeDetection.DEFAULT_REFERENCE } shouldBe true
    }

    "la rejilla entera son las dos, y empieza por el motor de siempre, que gana los empates" {
        val points = GridSearch.points()

        points shouldHaveSize 32
        points.toSet() shouldHaveSize 32
        points shouldBe GridSearch.streakPoints() + GridSearch.changePoints()
        points.first() shouldBe GridPoint(window = 40, halfLife = null, explore = false, probeOnStreak = false)
    }

    "a igualdad de pares y de holgura, gana el primero de la rejilla" {
        // Es lo que decide entre el motor de siempre y un detector que no hace nada: los dos cumplen
        // lo mismo con la misma holgura, y el primero es el de siempre.
        val verdict = ProfileVerdict(
            profile = ReaderProfiles.NARROW,
            criteria = CriteriaConfig(),
            convergenceSessions = List(10) { 20 },
            convergenceErrors = List(10) { 0.04 },
            maxJumps = List(10) { 0.05 },
            lags = List(10) { 30 },
            maxMeasurableLag = 140,
            steadySessions = 200,
        )
        val first = GridRow(GridPoint(window = 40, halfLife = null), listOf(verdict))
        val second = GridRow(GridPoint(window = 40, halfLife = null, change = ChangeDetection(8.0)), listOf(verdict))

        GridSearch.best(listOf(first, second)) shouldBe first
        GridSearch.best(listOf(second, first)) shouldBe second
        // La holgura que decide es la menor de las que se cumplen, la del plazo de (a): (25 − 20) / 25.
        // Con la convergencia en la 15 sube a 0,4 y el segundo gana aunque vaya detrás.
        val better = GridRow(second.point, listOf(verdict.copy(convergenceSessions = List(10) { 15 })))
        GridSearch.best(listOf(first, better)) shouldBe better
    }

    "la etiqueta dice las cinco cosas" {
        val label = GridPoint(window = 40, halfLife = 16, explore = true, probeOnStreak = false).label

        label shouldContain "ventana 40"
        label shouldContain "vida media 16"
        label shouldContain "explora sí"
        label shouldContain "sondea racha no"
        label shouldContain "cambio no"
        GridPoint(window = 20, halfLife = null).label shouldContain "vida media ninguna"
        val detector = ChangeDetection(3.0, minObservations = 10, prior = ChangePrior.BUCKET_PRIOR, priorWeight = 30.0)
        GridPoint(window = 40, halfLife = null, change = detector).label shouldContain
            "cambio h 3,0 · m 10 · κ 0,25 · prior bucket · peso 30,0"
        GridPoint(window = 40, halfLife = null, change = ChangeDetection(5.0)).label shouldContain
            "cambio h 5,0 · m 5 · κ 0,25 · prior previo"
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
