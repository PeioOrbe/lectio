package app.lectio.domain

import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.TimingModeId
import app.lectio.core.model.UserPreferences
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.wordCount
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest

/** El bloque de calibración de docs/08 §7: 200 palabras, un párrafo, sin cifras, forzado a lo que pide la medición. */
class CalibrationTextTest : StringSpec({
    val tokens = Tokenizer(SpanishProfile()).tokenize(CalibrationText.CONTENT)

    "son exactamente 200 palabras en un párrafo y sin cifras" {
        tokens.wordCount() shouldBe CalibrationText.WORDS
        tokens.count { it.kind == Token.Kind.NUMBER } shouldBe 0
        tokens.count { it.isParagraphEnd } shouldBe 1
    }

    "el material fuerza modo constante, sin ORP y tema oscuro, a 400 WPM, sobre los demás ajustes vigentes" {
        runTest {
            val prefs = UserPreferences(
                orpEnabled = true,
                timingMode = TimingModeId.NATURAL,
                readerTheme = ReaderTheme.LIGHT,
                fontSizeSp = 40f,
            )
            val m = PrepareReading(
                FakeTextRepository(),
                FakeSettingsRepository(prefs),
                SpanishProfile(),
                CountingSeeds(),
            )
                .calibration()
            m.snapshot.timingMode shouldBe TimingModeId.CONSTANT
            m.snapshot.orpEnabled.shouldBeFalse()
            m.snapshot.readerTheme shouldBe ReaderTheme.DARK
            m.snapshot.fontSizeSp shouldBe 40f
            m.preferences.defaultWpm shouldBe CalibrationText.WPM
            m.text.id shouldBe CalibrationText.ID
            m.tokens.wordCount() shouldBe CalibrationText.WORDS
        }
    }

    // Lo encontró la revisión de la fase 4: la calibración copiaba los ajustes vigentes, y con
    // grupos en ellos el bloque de docs/08 §7 se convertía en un bloque del modo 4.
    "con grupos en los ajustes, la calibración sigue siendo palabra a palabra" {
        runTest {
            val prefs = UserPreferences(wordsPerFixation = 3)
            val m = PrepareReading(
                FakeTextRepository(),
                FakeSettingsRepository(prefs),
                SpanishProfile(),
                CountingSeeds(),
            )
                .calibration()
            m.snapshot.wordsPerFixation shouldBe 1
            m.snapshot.groupsWords.shouldBeFalse()
            m.snapshot.chunkTiming() shouldBe null
        }
    }
})
