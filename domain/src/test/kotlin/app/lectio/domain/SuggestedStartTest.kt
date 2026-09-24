package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.test.runTest

/**
 * El WPM y el papel de partida (`SuggestedStart`, docs/07 §2.4 y docs/04 §6.5): que antes de sugerir
 * aplica lo pendiente, que el sondeo lo decide el último ajuste del bucket venga de donde venga, y
 * que el número sale dentro del rango de los ajustes, el mismo con el que arranca la lectura.
 */
class SuggestedStartTest : StringSpec({

    val bucket = AdaptiveBucket(SessionLifecycle.LOCAL_PROFILE, ModeFamily.WORD_BY_WORD, GenreFamily.INFORMATIVE)

    /** Todo en memoria, con un reloj que avanza dos minutos por sesión. */
    class Harness(prefs: UserPreferences = UserPreferences()) {
        val clock = MutableClock(Instant.ofEpochMilli(1_000_000_000))
        val profiles = FakeProfileRepository()
        val adaptive = FakeAdaptiveRepository(profiles)
        val sessions = FakeSessionRepository(adaptive)
        val settings = FakeSettingsRepository(prefs)
        val apply = ApplySessionOutcome(
            sessions, FakeQuestionRepository(), adaptive, FakeFatigueRepository(), FakeLevelRepository(),
            profiles, settings, clock, CountingIds("u"),
        )
        val pending = ApplyPendingOutcomes(sessions, apply)
        val suggest = SuggestedStart(adaptive, settings, pending)
        private var n = 0

        /** Una sesión del RSVP sobre divulgación, cerrada y sin medir, que el adaptativo no ha leído. */
        suspend fun closed(): SessionRecord {
            val record = TestRecords.session("s${++n}", "t1", null, clock.instant().toEpochMilli(), completed = true)
            sessions.create(record)
            clock.advance(Duration.ofMinutes(2))
            return record
        }

        /**
         * El bucket con estado —el de una sesión aplicada— puesto en [target] y con [plateau], y un
         * último ajuste, posterior, que anuncia o no un sondeo a [probeWpm].
         */
        suspend fun bucketWith(
            target: Int,
            probeWpm: Int?,
            plateau: Boolean = false,
            sessionsSinceProbe: Int = 0,
        ) {
            pending()
            val state = requireNotNull(adaptive.get(bucket))
            adaptive.upsert(
                state.copy(
                    currentTargetWpm = target,
                    plateauDetected = plateau,
                    sessionsSinceProbe = sessionsSinceProbe,
                ),
            )
            val last = adaptive.updatesOf(bucket, 1).single()
            clock.advance(Duration.ofMinutes(1))
            adaptive.recordUpdate(
                last.copy(
                    id = "anuncio",
                    sessionId = "anuncio",
                    targetAfter = target,
                    plateauDetected = plateau,
                    probeNext = probeWpm != null,
                    probeWpm = probeWpm,
                    recordedAt = clock.instant(),
                ),
            )
        }
    }

    "una sesión pendiente se aplica antes de sugerir, y el WPM de partida ya la cuenta" {
        runTest {
            val h = Harness()
            val previous = h.closed()
            withClue("sin barrido, el bucket no tendría estado y el WPM sería el de los ajustes") {
                h.adaptive.get(bucket) shouldBe null
            }

            val suggestion = h.suggest(TextGenre.DIVULGACION, ReadingMode.RSVP)

            h.adaptive.allUpdates().map { it.sessionId } shouldContainExactly listOf(previous.id)
            suggestion shouldBe StartSuggestion(
                wpm = requireNotNull(h.adaptive.get(bucket)).currentTargetWpm,
                role = SessionRole.STANDARD,
                fromAdaptive = true,
            )
            withClue("aplicada una vez: la siguiente sugerencia no la vuelve a aplicar") {
                h.suggest(TextGenre.DIVULGACION, ReadingMode.RSVP)
                h.adaptive.allUpdates().map { it.sessionId } shouldContainExactly listOf(previous.id)
            }
        }
    }

    "si el barrido falla se sugiere igual con el estado como está; las pendientes esperan al siguiente" {
        runTest {
            val h = Harness()
            h.closed()
            h.bucketWith(target = 320, probeWpm = null)
            val stuck = h.closed()
            val broken = object : SessionRepository by h.sessions {
                override suspend fun closedWithoutOutcome(): List<SessionRecord> = error("la base no responde")
            }
            val suggest = SuggestedStart(h.adaptive, h.settings, ApplyPendingOutcomes(broken, h.apply))

            suggest(TextGenre.DIVULGACION, ReadingMode.RSVP) shouldBe
                StartSuggestion(320, SessionRole.STANDARD, fromAdaptive = true)
            h.adaptive.allUpdates().filter { it.sessionId == stuck.id }.shouldBeEmpty()
        }
    }

    "el sondeo que anuncia el último ajuste se honra, venga de la racha o de la meseta" {
        runTest {
            // por la racha: el estado no tiene meseta ni el contador a punto, y probeDue diría que no
            val streak = Harness()
            streak.closed()
            streak.bucketWith(target = 300, probeWpm = 345, plateau = false, sessionsSinceProbe = 0)
            streak.suggest(TextGenre.DIVULGACION, ReadingMode.RSVP) shouldBe
                StartSuggestion(345, SessionRole.PROBE, fromAdaptive = true)

            // por la meseta, con el contador a punto
            val plateau = Harness()
            plateau.closed()
            plateau.bucketWith(target = 300, probeWpm = 360, plateau = true, sessionsSinceProbe = 4)
            plateau.suggest(TextGenre.DIVULGACION, ReadingMode.RSVP_ORP) shouldBe
                StartSuggestion(360, SessionRole.PROBE, fromAdaptive = true)
        }
    }

    "sin sondeo anunciado, el objetivo del bucket aunque el estado tenga meseta" {
        runTest {
            val h = Harness()
            h.closed()
            h.bucketWith(target = 310, probeWpm = null, plateau = true, sessionsSinceProbe = 4)
            h.suggest(TextGenre.DIVULGACION, ReadingMode.RSVP) shouldBe
                StartSuggestion(310, SessionRole.STANDARD, fromAdaptive = true)
        }
    }

    "el WPM sale dentro del rango de los ajustes: un objetivo o un sondeo por encima del tope, al tope" {
        runTest {
            val prefs = UserPreferences(maxWpm = 600)
            val target = Harness(prefs)
            target.closed()
            target.bucketWith(target = 750, probeWpm = null)
            target.suggest(TextGenre.DIVULGACION, ReadingMode.RSVP) shouldBe
                StartSuggestion(600, SessionRole.STANDARD, fromAdaptive = true)

            val probe = Harness(prefs)
            probe.closed()
            probe.bucketWith(target = 550, probeWpm = 633)
            probe.suggest(TextGenre.DIVULGACION, ReadingMode.RSVP) shouldBe
                StartSuggestion(600, SessionRole.PROBE, fromAdaptive = true)
        }
    }

    "sin estado, el WPM de los ajustes; y otro género es otro bucket" {
        runTest {
            val h = Harness(UserPreferences(defaultWpm = 280))
            h.suggest(TextGenre.LITERATURA, ReadingMode.RSVP) shouldBe
                StartSuggestion(280, SessionRole.STANDARD, fromAdaptive = false)
            h.closed()
            h.bucketWith(target = 330, probeWpm = null)
            h.suggest(TextGenre.LITERATURA, ReadingMode.RSVP).fromAdaptive.shouldBeFalse()
        }
    }
})
