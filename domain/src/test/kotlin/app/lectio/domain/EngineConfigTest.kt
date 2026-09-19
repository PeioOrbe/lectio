package app.lectio.domain

import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TimingModeId
import app.lectio.core.model.UserPreferences
import app.lectio.engine.orp.OrpConfig
import app.lectio.engine.orp.OrpStrategyId
import app.lectio.engine.rsvp.NaturalParams
import app.lectio.engine.rsvp.TimingMode
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe

class EngineConfigTest : StringSpec({
    val defaults = SessionConfigSnapshot.of(UserPreferences(), lexiconId = "NONE", orpAbSeed = null)

    "los ajustes por defecto dan exactamente los parámetros por defecto de los motores" {
        defaults.naturalParams() shouldBe NaturalParams()
        defaults.orpConfig() shouldBe OrpConfig()
        defaults.timingMode() shouldBe TimingMode.Natural(NaturalParams())
    }

    "los valores fijados en docs/10 y docs/03" {
        with(UserPreferences()) {
            minWpm shouldBe 100
            maxWpm shouldBe 900 // §34b
            wpmStep shouldBe 25 // §35b
            minWordMillis shouldBe 60 // §33b
            timingMode shouldBe TimingModeId.NATURAL // §31
            orpEnabled.shouldBeFalse() // §41b
            orpStrategyId shouldBe OrpStrategyId.PROPORTIONAL // §40c
            orpProportion shouldBe 0.35
            readerTheme shouldBe ReaderTheme.DARK // §108c
            fontSizeSp shouldBe 34f // docs/07 §1.2
            volumeKeysAdjustWpm.shouldBeFalse() // §100b
            hapticsEnabled.shouldBeTrue() // §101b
            timingSampleRate shouldBe 20
            questionTypeWeights shouldBe mapOf(
                QuestionType.LITERAL to 1.0,
                QuestionType.MAIN_IDEA to 1.5,
                QuestionType.INFERENCE to 1.5,
                QuestionType.CAUSAL to 1.3,
                QuestionType.DETAIL to 0.8,
                QuestionType.RETENTION to 1.2,
            )
        }
    }

    "el snapshot congela los controles y la sesión que el lector pudo usar (auditor-datos)" {
        val prefs = UserPreferences(
            maxWpm = 700,
            wpmStep = 10,
            hapticsEnabled = false,
            sessionMinutes = 20,
            confidenceRatingEnabled = true,
        )
        with(SessionConfigSnapshot.of(prefs, "NONE", null)) {
            maxWpm shouldBe 700
            wpmStep shouldBe 10
            hapticsEnabled.shouldBeFalse()
            sessionMinutes shouldBe 20
            confidenceRatingEnabled.shouldBeTrue()
        }
        defaults.maxWpm shouldBe 900
        defaults.wpmStep shouldBe 25
        defaults.sessionMinutes shouldBe 27
    }

    "el snapshot congela los cuatro colores del tema del lector" {
        val sepia = SessionConfigSnapshot.of(UserPreferences(readerTheme = ReaderTheme.SEPIA), "NONE", null)
        sepia.backgroundColorArgb shouldBe ReaderTheme.SEPIA.backgroundArgb
        sepia.textColorArgb shouldBe ReaderTheme.SEPIA.textArgb
        sepia.anchorColorArgb shouldBe ReaderTheme.SEPIA.anchorArgb
        sepia.guideColorArgb shouldBe ReaderTheme.SEPIA.guideArgb
    }

    "modo constante y parámetros cambiados viajan a los motores" {
        val prefs = UserPreferences(timingMode = TimingModeId.CONSTANT, periodExtraMillis = 150, minWordMillis = 70)
        val snapshot = SessionConfigSnapshot.of(prefs, "NONE", null)
        snapshot.timingMode() shouldBe TimingMode.Constant
        snapshot.naturalParams().periodExtraMs shouldBe 150
        snapshot.naturalParams().minMs shouldBe 70
    }

    "A/B: la semilla sorteada se guarda y vuelve al motor" {
        val prefs = UserPreferences(orpEnabled = true, orpStrategyId = OrpStrategyId.AB)
        usesAbStrategy(prefs.orpEnabled, prefs.orpStrategyId).shouldBeTrue()
        usesAbStrategy(false, OrpStrategyId.AB).shouldBeFalse()
        SessionConfigSnapshot.of(prefs, "NONE", orpAbSeed = 1234L).orpConfig().abSeed shouldBe 1234L
    }

    "un campo del ORP nulo (docs/03 los declara opcionales) toma el valor por defecto del motor" {
        val old = defaults.copy(orpProportion = null, orpCustomOffset = null, orpAbStrategyA = null)
        old.orpConfig() shouldBe OrpConfig()
    }
})
