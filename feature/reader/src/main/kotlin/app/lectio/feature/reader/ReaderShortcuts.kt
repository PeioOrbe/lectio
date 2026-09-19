package app.lectio.feature.reader

import androidx.compose.ui.input.key.Key

/**
 * Atajos de teclado de docs/07 §2.6. Los imprimibles (`+`, `-`, `?`) se resuelven por el carácter
 * que produce la tecla, no por su código: en la distribución española «?» sale de Shift+MINUS y
 * «+» de RIGHT_BRACKET, y decidir por código haría que pedir la lista de atajos cambiara el tamaño
 * de letra y, por G12, la sesión. Las demás son teclas sin carácter y van por código. G y 1–9 son
 * de la fase 4.
 */
internal object ReaderShortcuts {
    const val FONT_STEP = 2f

    fun intentFor(
        char: Char,
        key: Key,
        fontSizeSp: Float,
        volumeKeysAdjustWpm: Boolean,
    ): ReaderIntent? = when (char) {
        '+' -> ReaderIntent.SetFontSize(fontSizeSp + FONT_STEP)
        '-' -> ReaderIntent.SetFontSize(fontSizeSp - FONT_STEP)
        '?' -> ReaderIntent.ToggleShortcuts
        else -> byKey(key, volumeKeysAdjustWpm)
    }

    private fun byKey(
        key: Key,
        volumeKeysAdjustWpm: Boolean,
    ): ReaderIntent? = when (key) {
        Key.Spacebar -> ReaderIntent.TogglePause
        Key.DirectionLeft -> ReaderIntent.BackSentence
        Key.DirectionRight -> ReaderIntent.ForwardSentence
        Key.DirectionUp -> ReaderIntent.SpeedUp
        Key.DirectionDown -> ReaderIntent.SpeedDown
        Key.Escape -> ReaderIntent.RequestExit
        Key.R -> ReaderIntent.RestartBlock
        Key.O -> ReaderIntent.ToggleOrp
        Key.VolumeUp -> if (volumeKeysAdjustWpm) ReaderIntent.SpeedUp else null
        Key.VolumeDown -> if (volumeKeysAdjustWpm) ReaderIntent.SpeedDown else null
        else -> null
    }
}
