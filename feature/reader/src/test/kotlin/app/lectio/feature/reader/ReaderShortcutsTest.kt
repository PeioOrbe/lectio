package app.lectio.feature.reader

import androidx.compose.ui.input.key.Key
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/** Los atajos de docs/07 §2.6 en una distribución que no es la estadounidense. */
class ReaderShortcutsTest : StringSpec({
    "los imprimibles van por carácter: en el teclado español «?» es Shift+MINUS y «+» es RIGHT_BRACKET" {
        ReaderShortcuts.intentFor('?', Key.Minus, 34f, false) shouldBe ReaderIntent.ToggleShortcuts
        ReaderShortcuts.intentFor('+', Key.RightBracket, 34f, false) shouldBe ReaderIntent.SetFontSize(36f)
        ReaderShortcuts.intentFor('-', Key.Slash, 34f, false) shouldBe ReaderIntent.SetFontSize(32f)
        ReaderShortcuts.intentFor('+', Key.NumPadAdd, 34f, false) shouldBe ReaderIntent.SetFontSize(36f)
    }

    "una tecla física que en esta distribución produce otro carácter no hace nada" {
        // Shift+MINUS en la distribución estadounidense es «_»
        ReaderShortcuts.intentFor('_', Key.Minus, 34f, false).shouldBeNull()
        ReaderShortcuts.intentFor('\'', Key.Minus, 34f, false).shouldBeNull()
    }

    "las teclas sin carácter van por código" {
        val none = '\u0000'
        ReaderShortcuts.intentFor(none, Key.Spacebar, 34f, false) shouldBe ReaderIntent.TogglePause
        ReaderShortcuts.intentFor(none, Key.DirectionUp, 34f, false) shouldBe ReaderIntent.SpeedUp
        // ← no va por la tabla: corta o larga se sabe al soltar (docs/10 §39d, BackKeyPressTest)
        ReaderShortcuts.intentFor(none, Key.DirectionLeft, 34f, false).shouldBeNull()
        ReaderShortcuts.intentFor(none, Key.Escape, 34f, false) shouldBe ReaderIntent.RequestExit
        ReaderShortcuts.intentFor('r', Key.R, 34f, false) shouldBe ReaderIntent.RestartBlock
        ReaderShortcuts.intentFor('O', Key.O, 34f, false) shouldBe ReaderIntent.ToggleOrp
        ReaderShortcuts.intentFor('a', Key.A, 34f, false).shouldBeNull()
    }

    "las teclas de volumen solo si el ajuste lo pide (docs/10 §100b)" {
        val none = '\u0000'
        ReaderShortcuts.intentFor(none, Key.VolumeUp, 34f, false).shouldBeNull()
        ReaderShortcuts.intentFor(none, Key.VolumeUp, 34f, true) shouldBe ReaderIntent.SpeedUp
        ReaderShortcuts.intentFor(none, Key.VolumeDown, 34f, true) shouldBe ReaderIntent.SpeedDown
    }

    // Fase 4. `G` por código, como R y O; los dígitos por carácter, porque son imprimibles y la
    // tecla que los produce cambia con el teclado numérico o con la distribución.
    "G cicla el nivel de guía y los dígitos piden palabras por fijación" {
        ReaderShortcuts.intentFor('g', Key.G, 34f, false) shouldBe ReaderIntent.CycleGuideLevel
        ReaderShortcuts.intentFor('3', Key.Three, 34f, false) shouldBe ReaderIntent.SetWordsPerFixation(3)
        ReaderShortcuts.intentFor('3', Key.NumPad3, 34f, false) shouldBe ReaderIntent.SetWordsPerFixation(3)
        // pedir más de las que hay no se ignora aquí: lo acota el ViewModel al tope de docs/10 §52b
        ReaderShortcuts.intentFor('9', Key.Nine, 34f, false) shouldBe ReaderIntent.SetWordsPerFixation(9)
        ReaderShortcuts.intentFor('0', Key.Zero, 34f, false).shouldBeNull()
    }

    // Fase 5: la guía y las palabras por fijación de una sesión del programa las fija el nivel
    "en una sesión del programa, G y los dígitos del modo 4 no piden nada; los del modo 5 y lo demás, sí" {
        ReaderShortcuts.intentFor('g', Key.G, 34f, false, program = true).shouldBeNull()
        ReaderShortcuts.intentFor('3', Key.Three, 34f, false, program = true).shouldBeNull()
        ReaderShortcuts.intentFor('3', Key.Three, 34f, false, guided = true, program = true) shouldBe
            ReaderIntent.SetFixationsPerLine(3)
        val none = '\u0000'
        ReaderShortcuts.intentFor(none, Key.Spacebar, 34f, false, program = true) shouldBe ReaderIntent.TogglePause
        ReaderShortcuts.intentFor('O', Key.O, 34f, false, program = true) shouldBe ReaderIntent.ToggleOrp
        ReaderShortcuts.intentFor('?', Key.Minus, 34f, false, program = true) shouldBe ReaderIntent.ToggleShortcuts
    }
})
