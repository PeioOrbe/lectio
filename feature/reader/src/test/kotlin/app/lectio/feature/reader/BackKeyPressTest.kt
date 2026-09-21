package app.lectio.feature.reader

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/** La flecha izquierda de docs/10 §39d: corta, una frase; larga, un párrafo, y nunca las dos. */
class BackKeyPressTest : StringSpec({
    val longPress = 400L

    "una pulsación corta retrocede una frase al soltar, no al pulsar" {
        val key = BackKeyPress(longPress)
        key.onDown(repeatCount = 0, heldMillis = 0, systemLongPress = false).shouldBeNull()
        key.onUp() shouldBe ReaderIntent.BackSentence
    }

    "una pulsación larga retrocede un párrafo en cuanto lo es, una sola vez, y al soltar nada más" {
        val key = BackKeyPress(longPress)
        key.onDown(0, 0, false).shouldBeNull()
        key.onDown(1, 400, false) shouldBe ReaderIntent.BackParagraph
        key.onDown(2, 450, false).shouldBeNull()
        key.onDown(3, 500, false).shouldBeNull()
        key.onUp().shouldBeNull()
    }

    "la marca de pulsación larga del sistema basta, aunque su umbral sea otro" {
        val key = BackKeyPress(longPress)
        key.onDown(0, 0, false)
        key.onDown(1, 300, systemLongPress = true) shouldBe ReaderIntent.BackParagraph
        key.onUp().shouldBeNull()
    }

    "una repetición antes del umbral y sin marca todavía no es larga" {
        val key = BackKeyPress(longPress)
        key.onDown(0, 0, false)
        key.onDown(1, 350, false).shouldBeNull()
        key.onUp() shouldBe ReaderIntent.BackSentence
    }

    "una subida sin bajada no hace nada, y cada pulsación empieza de cero" {
        val key = BackKeyPress(longPress)
        key.onUp().shouldBeNull()
        key.onDown(0, 0, false)
        key.onDown(1, 500, false) shouldBe ReaderIntent.BackParagraph
        key.onUp().shouldBeNull()
        key.onDown(0, 0, false)
        key.onUp() shouldBe ReaderIntent.BackSentence
    }
})
