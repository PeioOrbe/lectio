package app.lectio.data.strength.camera

import android.util.Log

/** La etiqueta de logcat de la fuerza, la misma que usa `StrengthDataModule`. */
internal const val STRENGTH_TAG = "LectioStrength"

/**
 * Un aviso de la captura a logcat. **Nunca** con datos del usuario ni el token del PC: solo qué pasó, el código de un
 * error de la cámara o la clase de una excepción, como el registro de fallos de la app (docs/10 §30b).
 */
internal fun strengthWarn(message: String) {
    Log.w(STRENGTH_TAG, message)
}
