package app.lectio.feature.reader

import androidx.compose.ui.input.key.Key

/**
 * Atajos de teclado de docs/07 §2.6. Los imprimibles (`+`, `-`, `?`) se resuelven por el carácter
 * que produce la tecla, no por su código: en la distribución española «?» sale de Shift+MINUS y
 * «+» de RIGHT_BRACKET, y decidir por código haría que pedir la lista de atajos cambiara el tamaño
 * de letra y, por G12, la sesión. Las demás son teclas sin carácter y van por código.
 *
 * Fase 4: `G` va por código, como `R` y `O`. Los dígitos van por carácter, porque son imprimibles y
 * en un teclado numérico o con otra distribución la tecla no es la misma. De `1` a `9`, aunque el
 * tope de palabras por fijación sea 6 (docs/10 §52b): pedir más da el tope, no deja la tecla muerta.
 *
 * Fase 5: en una sesión del programa ([program]) la guía y las palabras por fijación las fija el
 * nivel, y ni `G` ni los dígitos del modo 4 las piden (`ReaderProgram.lockedByLevel`). Los dígitos
 * del modo 5 sí: las fijaciones por renglón son de las preferencias, no del nivel.
 */
internal object ReaderShortcuts {
    const val FONT_STEP = 2f

    @Suppress("LongParameterList") // la tecla y lo que decide qué pide, cada cosa con su nombre
    fun intentFor(
        char: Char,
        key: Key,
        fontSizeSp: Float,
        volumeKeysAdjustWpm: Boolean,
        guided: Boolean = false,
        program: Boolean = false,
    ): ReaderIntent? = when (char) {
        // sobre una página el tamaño de letra no se cambia: es el de la lectura convencional
        '+' -> if (guided) null else ReaderIntent.SetFontSize(fontSizeSp + FONT_STEP)
        '-' -> if (guided) null else ReaderIntent.SetFontSize(fontSizeSp - FONT_STEP)
        '?' -> ReaderIntent.ToggleShortcuts
        // cada modo, su palanca: fijaciones por renglón en el 5, palabras por fijación en el 4
        in '1'..'9' -> when {
            guided -> ReaderIntent.SetFixationsPerLine(char - '0')
            program -> null
            else -> ReaderIntent.SetWordsPerFixation(char - '0')
        }
        else -> byKey(key, volumeKeysAdjustWpm)?.takeUnless { program && ReaderProgram.lockedByLevel(it) }
    }

    private fun byKey(
        key: Key,
        volumeKeysAdjustWpm: Boolean,
    ): ReaderIntent? = when (key) {
        // los botones de volumen solo si el ajuste lo permite (docs/10 §100b); los demás, siempre
        Key.VolumeUp -> ReaderIntent.SpeedUp.takeIf { volumeKeysAdjustWpm }
        Key.VolumeDown -> ReaderIntent.SpeedDown.takeIf { volumeKeysAdjustWpm }
        else -> BY_KEY[key]
    }

    /** Las teclas sin carácter y sin condición: una tabla, porque es lo que son. */
    private val BY_KEY: Map<Key, ReaderIntent> = mapOf(
        Key.Spacebar to ReaderIntent.TogglePause,
        // ← no está aquí: una pulsación corta es una frase y una larga un párrafo (docs/10 §39d), y eso
        // no se sabe al bajar la tecla. La lleva `BackKeyPress`, con la bajada y la subida
        Key.DirectionRight to ReaderIntent.ForwardSentence,
        Key.DirectionUp to ReaderIntent.SpeedUp,
        Key.DirectionDown to ReaderIntent.SpeedDown,
        Key.Escape to ReaderIntent.RequestExit,
        Key.R to ReaderIntent.RestartBlock,
        Key.O to ReaderIntent.ToggleOrp,
        Key.G to ReaderIntent.CycleGuideLevel,
    )
}
