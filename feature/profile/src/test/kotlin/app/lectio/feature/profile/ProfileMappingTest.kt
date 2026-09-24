package app.lectio.feature.profile

import app.lectio.domain.BASELINE_ROUND_GAP
import app.lectio.domain.BASELINE_TEXTS
import app.lectio.domain.LevelOverview
import app.lectio.domain.MeasuredBaseline
import app.lectio.engine.adaptive.DemotionRule
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

/**
 * Lo que el perfil decide enseñar de cada nivel (docs/07 §6, docs/10 §90b y §91b) y del perfil
 * (docs/03 §2.8). Ningún WPM de resultado entra en el estado: `maxWpmEverRecorded` no tiene sitio.
 */
class ProfileMappingTest : StringSpec({

    "recién instalada: el 1 vigente y no elegible, los demás bloqueados" {
        val state = ProfileMapping.state(Samples.fresh())
        state.loading.shouldBeFalse()
        state.levels.map { it.state } shouldContainExactly
            listOf(LevelState.CURRENT) + List(8) { LevelState.LOCKED }
        state.levels.forAll { it.selectable.shouldBeFalse() }
        state.current.shouldNotBeNull().definition.id shouldBe 1
    }

    "el criterio del nivel 1 en datos: para el 2, tres sesiones al 85 %, y cuántas lleva" {
        val criterion = ProfileMapping.criterion(Samples.status(1, current = true, qualifying = 1)).shouldNotBeNull()
        criterion shouldBe Criterion(
            nextLevel = 2,
            sessionsNeeded = 3,
            thresholdPercent = 85,
            qualifying = 1,
            genresNeeded = 1,
            distinctGenres = 1,
            transferMissing = false,
        )
    }

    "el nivel 6 pide dos géneros y el 7 la prueba de transferencia; el 9 no tiene criterio" {
        val sixth = ProfileMapping.criterion(Samples.status(6, qualifying = 2, distinctGenres = 1)).shouldNotBeNull()
        sixth.genresNeeded shouldBe 2
        sixth.distinctGenres shouldBe 1
        sixth.thresholdPercent shouldBe 82
        ProfileMapping.criterion(Samples.status(7)).shouldNotBeNull().transferMissing.shouldBeTrue()
        ProfileMapping.criterion(Samples.status(9, current = true)).shouldBeNull()
    }

    "en el nivel 3: los superados se pueden elegir, el vigente no, y los cerrados tampoco" {
        val state = ProfileMapping.state(Samples.atLevel3())
        state.levels.map { it.state } shouldContainExactly
            listOf(LevelState.COMPLETED, LevelState.COMPLETED, LevelState.CURRENT) + List(6) { LevelState.LOCKED }
        state.levels.map { it.selectable } shouldContainExactly listOf(true, true, false) + List(6) { false }
        state.current.shouldNotBeNull().criterion.shouldNotBeNull().qualifying shouldBe 1
    }

    "los niveles de grupos, el 2 y el 4, dicen que la comprensión que cuenta no se mide en grupos" {
        val state = ProfileMapping.state(Samples.atLevel3())
        state.levels.filter { it.groupsNote }.map { it.definition.id } shouldContainExactly listOf(2, 4)
    }

    "quien bajó a un nivel ya superado lo ve como vigente" {
        val level = Samples.status(1, current = true, unlocked = true, completed = true, qualifying = 3)
        ProfileMapping.stateOf(level) shouldBe LevelState.CURRENT
        ProfileMapping.row(level, Samples.table.demotion).selectable.shouldBeFalse()
    }

    "un desbloqueado que no es el vigente ni está superado se puede elegir" {
        val row = ProfileMapping.row(Samples.status(2, unlocked = true), Samples.table.demotion)
        row.state shouldBe LevelState.UNLOCKED
        row.selectable.shouldBeTrue()
    }

    "bajar se propone solo en el vigente, y nunca en el 1, que no tiene anterior" {
        val rule = Samples.table.demotion
        ProfileMapping.row(Samples.status(2, current = true, proposeDemotion = true), rule).demotion shouldBe
            DemotionProposal(toLevel = 1, streak = 3, thresholdPercent = 70)
        ProfileMapping.row(Samples.status(2, unlocked = true, proposeDemotion = true), rule).demotion.shouldBeNull()
        ProfileMapping.row(Samples.status(1, current = true, proposeDemotion = true), rule).demotion.shouldBeNull()
    }

    "la propuesta de bajar dice la racha y el umbral de la regla, no unos escritos en la cadena" {
        val rule = DemotionRule(thresholdRaw = 0.65, streak = 4)
        ProfileMapping.row(Samples.status(5, current = true, proposeDemotion = true), rule).demotion shouldBe
            DemotionProposal(toLevel = 4, streak = 4, thresholdPercent = 65)
        val atLevel3 = Samples.atLevel3()
        val overview = atLevel3.copy(
            levels = atLevel3.levels.map {
                if (it.current) Samples.status(3, current = true, proposeDemotion = true) else it
            },
            demotion = rule,
        )
        ProfileMapping.state(overview).current.shouldNotBeNull().demotion shouldBe
            DemotionProposal(toLevel = 2, streak = 4, thresholdPercent = 65)
    }

    "la línea base está sin hacer mientras el perfil no tenga WPM y fecha" {
        ProfileMapping.baseline(Samples.profile()).measured.shouldBeNull()
        ProfileMapping.baseline(Samples.profile(baselineWpm = 240)).measured.shouldBeNull()
    }

    "medida, la línea base lleva su comprensión al lado, o «sin medir» si no la tiene" {
        val at = Instant.parse("2026-09-21T10:00:00Z")
        ProfileMapping.baseline(
            Samples.profile(baselineWpm = 240, baselineComprehension = 0.83, baselineAt = at),
        ).measured shouldBe BaselineMeasured(wpm = 240, comprehensionPercent = 83, at = at)
        ProfileMapping.baseline(Samples.profile(baselineWpm = 240, baselineAt = at)).measured shouldBe
            BaselineMeasured(wpm = 240, comprehensionPercent = null, at = at)
    }

    "la ronda medida y lo medido salen de la misma fuente, aunque el barrido no haya escrito el perfil" {
        val at = Instant.parse("2026-09-21T10:00:00Z")
        val card = ProfileMapping.baseline(
            // el perfil todavía vacío: la sesión se cerró y `ApplySessionOutcome` aún no ha pasado
            Samples.profile(),
            Samples.baselineProgress(
                round = 2,
                availableAt = at.plus(BASELINE_ROUND_GAP),
                measured = listOf(
                    MeasuredBaseline(sessionId = "b1", measuredAt = at, wpm = 240, comprehension = 0.83),
                ),
            ),
        )
        withClue("decir «Sin hacer» y a la vez «queda la segunda ronda» es lo que no puede pasar") {
            card.measured shouldBe BaselineMeasured(wpm = 240, comprehensionPercent = 83, at = at)
        }
        card.round shouldBe 2
    }

    "sin saber nada de la línea base, la tarjeta no inventa ni ronda ni botón" {
        val card = ProfileMapping.baseline(Samples.profile(), progress = null)
        card.round.shouldBeNull()
        card.canStart shouldBe false
        card.unsigned.shouldBeNull()
        card.missing.shouldBeNull()
    }

    "la primera ronda, con el corpus sin firmar: se puede hacer y se dice que no medirá" {
        val card = ProfileMapping.baseline(Samples.profile(), Samples.baselineProgress(measurable = false))
        card.round shouldBe 1
        card.canStart shouldBe true
        withClue("y lo que la pasada gasta aunque no mida: dos de los cuatro reservados (docs/10 §84b)") {
            card.unsigned shouldBe BaselineSpend(spends = BASELINE_TEXTS, left = 4)
        }
        card.missing.shouldBeNull()
    }

    "sin textos reservados, la tarjeta dice cuántos hay de los que pide y no ofrece empezar" {
        val card = ProfileMapping.baseline(Samples.profile(), Samples.baselineMissing(available = 1))
        card.round shouldBe 1
        card.canStart shouldBe false
        card.missing shouldBe BaselineTexts(available = 1, needed = BASELINE_TEXTS)
    }

    "la segunda ronda espera siete días, y dice si se ha entrenado entre medias" {
        val at = Instant.parse("2026-09-21T10:00:00Z")
        val card = ProfileMapping.baseline(
            Samples.profile(baselineWpm = 240, baselineComprehension = 0.83, baselineAt = at),
            Samples.baselineProgress(round = 2, availableAt = at.plus(BASELINE_ROUND_GAP), contaminated = true),
        )
        card.measured.shouldNotBeNull().wpm shouldBe 240
        card.round shouldBe 2
        card.availableAt shouldBe at.plus(BASELINE_ROUND_GAP)
        card.canStart shouldBe false
        card.contaminated shouldBe true
    }

    "con las dos rondas hechas no queda ninguna, y no se ofrece empezar" {
        val at = Instant.parse("2026-09-21T10:00:00Z")
        val card = ProfileMapping.baseline(
            Samples.profile(baselineWpm = 240, baselineComprehension = 0.83, baselineAt = at),
            Samples.baselineDone(),
        )
        card.round.shouldBeNull()
        card.canStart shouldBe false
        card.unsigned.shouldBeNull()
    }

    "los totales: sesiones, minutos enteros, palabras y la mejor comprensión redondeada" {
        val state = ProfileMapping.state(Samples.atLevel3())
        state.totals shouldBe ProfileTotals(sessions = 7, minutes = 23, words = 3_900, bestComprehensionPercent = 92)
        ProfileMapping.totals(Samples.profile()).bestComprehensionPercent.shouldBeNull()
    }

    "el estado del perfil no lleva ningún WPM de resultado" {
        // regla 2 de CLAUDE.md: el mejor WPM del perfil se guarda y no se enseña
        val overview = LevelOverview(
            profile = Samples.profile(bestComprehension = 0.9).copy(maxWpmEverRecorded = 812),
            levels = Samples.fresh().levels,
            demotion = Samples.table.demotion,
        )
        val state = ProfileMapping.state(overview)
        state.toString().contains("812").shouldBeFalse()
    }
})
