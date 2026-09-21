package app.lectio.feature.reader

/**
 * La flecha izquierda de docs/10 §39d: una pulsación corta retrocede una frase y una larga, un
 * párrafo. Una frase atrás es lo que se pierde de ordinario; un párrafo, lo que se pierde cuando uno
 * se ha ido del texto. Hasta la fase 4 el teclado solo retrocedía frase, y el párrafo solo lo daba el
 * deslizamiento largo (docs/07 §2.5).
 *
 * Por eso la frase se decide **al soltar** y no al pulsar, como el resto de atajos: al pulsar todavía
 * no se sabe cuál de las dos es. La larga se decide en cuanto la tecla lleva pulsada el tiempo de
 * pulsación larga del sistema, sin esperar a soltarla, y una sola vez por mucho que se repita.
 *
 * Sin estado de Compose ni de Android: recibe lo que dice el `KeyEvent` y devuelve el intent, y así se
 * prueba en la JVM.
 */
internal class BackKeyPress(
    /** A partir de cuánto es larga: `ViewConfiguration.getLongPressTimeout()` en el lector. */
    private val longPressMillis: Long,
) {
    private var pressed = false
    private var long = false

    /**
     * La tecla baja, o se repite por seguir pulsada. [heldMillis] es el tiempo desde la primera
     * bajada; [systemLongPress] es la marca `FLAG_LONG_PRESS` que Android pone a la repetición que
     * cruza su umbral. Basta cualquiera de los dos.
     */
    fun onDown(
        repeatCount: Int,
        heldMillis: Long,
        systemLongPress: Boolean,
    ): ReaderIntent? {
        if (repeatCount == 0) {
            pressed = true
            long = false
        }
        val becomesLong = pressed && !long && repeatCount > 0 && (systemLongPress || heldMillis >= longPressMillis)
        if (becomesLong) long = true
        return ReaderIntent.BackParagraph.takeIf { becomesLong }
    }

    /**
     * La tecla sube: una frase si no llegó a ser larga. Una subida sin bajada —el foco llegó con la
     * tecla ya pulsada— no hace nada: no se sabe qué quería quien la pulsó.
     */
    fun onUp(): ReaderIntent? {
        val short = pressed && !long
        pressed = false
        long = false
        return ReaderIntent.BackSentence.takeIf { short }
    }
}
