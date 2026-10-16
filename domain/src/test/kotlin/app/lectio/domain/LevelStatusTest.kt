package app.lectio.domain

import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.domain.TestRecords.session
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/**
 * Los nueve niveles para la pantalla de perfil (`ObserveLevelStatus`, docs/07 §6): el veredicto de
 * cada uno se calcula con el mismo filtro que el cierre de una sesión ([countsForLevel]), así que
 * lo que cuenta aquí es exactamente lo que `ApplySessionOutcome` cuenta.
 */
class LevelStatusTest : StringSpec({

    class Harness(seeded: Boolean = true) {
        val sessions = FakeSessionRepository()
        val levels = FakeLevelRepository(unlockedAt = Instant.ofEpochMilli(1))
        val profiles = FakeProfileRepository(seeded = seeded)
        val observe = ObserveLevelStatus(sessions, levels, profiles)
        private var n = 0

        /** Una sesión cerrada del nivel [level] (o libre, sin nivel del programa) medida en [raw]. */
        @Suppress("LongParameterList") // cada hecho con su nombre; el test pone solo los suyos
        suspend fun closed(
            level: Int?,
            raw: Double?,
            origin: SessionOrigin = SessionOrigin.LEVEL_PROGRAM,
            excluded: Boolean = false,
            role: SessionRole = SessionRole.STANDARD,
            genre: TextGenre = TextGenre.DIVULGACION,
        ) = sessions.create(
            session("s${++n}", "t", null, startedAtMillis = n * 1_000L, completed = true).copy(
                plannedBy = origin,
                levelId = level,
                comprehension = raw,
                comprehensionCorrected = raw,
                excludedFromAnalysis = excluded,
                role = role.name,
                textGenre = genre,
            ),
        )
    }

    "recién instalada: el 1 vigente y abierto, los demás cerrados, y ninguna sesión que cuente" {
        runTest {
            val overview = Harness().observe().first().shouldNotBeNull()
            overview.levels.map { it.definition.id } shouldContainExactly (1..9).toList()
            overview.current.definition.id shouldBe 1
            overview.levels.first().unlocked.shouldBeTrue()
            overview.levels.first().completed.shouldBeFalse()
            overview.levels.drop(1).forAll {
                it.unlocked.shouldBeFalse()
                it.current.shouldBeFalse()
            }
            overview.levels.first().verdict.qualifying shouldBe 0
            overview.levels.first().verdict.needed shouldBe 3
            overview.levels.last().verdict.needed shouldBe 0
        }
    }

    "cuenta lo mismo que el cierre: del programa, medidas, dentro del análisis y sin sondeos" {
        runTest {
            val h = Harness()
            h.closed(level = 1, raw = 0.9)
            h.closed(level = 1, raw = 0.9, origin = SessionOrigin.FREE)
            h.closed(level = 1, raw = 0.9, excluded = true)
            h.closed(level = 1, raw = 0.9, role = SessionRole.PROBE)
            h.closed(level = 1, raw = null)
            h.closed(level = 1, raw = 0.5)
            h.closed(level = 2, raw = 0.9, genre = TextGenre.LITERATURA)

            val levels = h.observe().first().shouldNotBeNull().levels
            withClue("de las seis del nivel 1 cuentan dos y cumple una") {
                levels[0].verdict.qualifying shouldBe 1
                levels[0].verdict.distinctGenres shouldBe 1
            }
            levels[1].verdict.qualifying shouldBe 1
            levels[2].verdict.qualifying shouldBe 0
        }
    }

    "el vigente es el del perfil, aunque no sea el primero abierto" {
        runTest {
            val h = Harness()
            h.levels.update(h.levels.get(3)!!.copy(unlockedAt = Instant.ofEpochMilli(5)))
            h.profiles.update(h.profiles.local().copy(currentLevel = 3))
            val overview = h.observe().first().shouldNotBeNull()
            overview.current.definition.id shouldBe 3
            overview.levels.count { it.current } shouldBe 1
            overview.levels.count { it.unlocked } shouldBe 2
        }
    }

    "el nivel 7 dice que falta la prueba de transferencia, como el cierre" {
        runTest {
            val h = Harness()
            repeat(5) { h.closed(level = 7, raw = 0.81) }
            val seventh = h.observe().first().shouldNotBeNull().levels[6].verdict
            seventh.qualifying shouldBe 5
            seventh.transferMissing.shouldBeTrue()
            seventh.unlockNext.shouldBeFalse()
        }
    }

    "tres seguidas por debajo del 70 % proponen bajar, en el orden en que se leyeron" {
        runTest {
            val h = Harness()
            h.closed(level = 2, raw = 0.9)
            repeat(3) { h.closed(level = 2, raw = 0.5) }
            h.observe().first().shouldNotBeNull().levels[1].verdict.proposeDemotion.shouldBeTrue()
            h.closed(level = 2, raw = 0.9)
            h.observe().first().shouldNotBeNull().levels[1].verdict.proposeDemotion.shouldBeFalse()
        }
    }

    "seguidas en el programa: las sesiones en otro nivel cortan la racha para bajar" {
        // docs/10 §91 ✅ y docs/07 §6 «Bajar»: «tres sesiones del programa seguidas». Tres malas en el 3,
        // después el programa en el 2 y la vuelta a mano al 3: las tres de antes no son seguidas de nada.
        runTest {
            val h = Harness()
            repeat(3) { h.closed(level = 3, raw = 0.5) }
            withClue("antes de leer en otro nivel, las tres seguidas proponen bajar") {
                h.observe().first().shouldNotBeNull().levels[2].verdict.proposeDemotion.shouldBeTrue()
            }
            repeat(2) { h.closed(level = 2, raw = 0.9) }
            val third = h.observe().first().shouldNotBeNull().levels[2].verdict
            withClue("las sesiones del 2 cortan la racha del 3") { third.proposeDemotion.shouldBeFalse() }
            withClue("pero siguen contando para su nivel: el acumulado no cambia") {
                third.qualifying shouldBe 0
                h.observe().first().shouldNotBeNull().levels[1].verdict.qualifying shouldBe 2
            }

            h.closed(level = 3, raw = 0.5)
            withClue("la primera mala tras la vuelta no se suma a las de antes de bajar") {
                h.observe().first().shouldNotBeNull().levels[2].verdict.proposeDemotion.shouldBeFalse()
            }
            repeat(2) { h.closed(level = 3, raw = 0.5) }
            withClue("tres seguidas tras la vuelta, sí") {
                h.observe().first().shouldNotBeNull().levels[2].verdict.proposeDemotion.shouldBeTrue()
            }
        }
    }

    "una sesión que no cuenta en otro nivel no corta la racha: no es una sesión que el nivel lea" {
        runTest {
            val h = Harness()
            repeat(2) { h.closed(level = 3, raw = 0.5) }
            h.closed(level = 2, raw = null)
            h.closed(level = 2, raw = 0.9, excluded = true)
            h.closed(level = 2, raw = 0.9, role = SessionRole.PROBE)
            h.closed(level = 3, raw = 0.5)
            h.observe().first().shouldNotBeNull().levels[2].verdict.proposeDemotion.shouldBeTrue()
        }
    }

    "sin fila del perfil no hay resumen" {
        runTest {
            Harness(seeded = false).observe().first().shouldBeNull()
        }
    }
})
