package app.lectio.core.ui.presentation

import android.content.Context
import android.view.accessibility.AccessibilityManager

/**
 * Si hay un lector de pantalla —TalkBack u otro— que explora la pantalla al tacto (docs/07 §10). Durante una
 * presentación las palabras o los estímulos duran unos milisegundos y TalkBack no puede leerlos: la app lo
 * dice antes de empezar, en el lector y en los ejercicios.
 *
 * La señal es la **exploración táctil** y no «hay accesibilidad activa»: `isEnabled` es cierto también con
 * servicios que no leen nada (un teclado, un gestor de contraseñas, la accesibilidad por interruptores), y
 * avisar con cualquiera de ellos sería decir algo que no pasa. La exploración táctil la encienden TalkBack y
 * los lectores de pantalla que funcionan como él, y es justo lo que choca con la presentación: el toque deja
 * de llegar como un toque y la pantalla se lee en voz alta. No se puede distinguir TalkBack de otro lector
 * que la encienda, y por eso el aviso habla de «un lector de pantalla».
 *
 * Se lee una vez, al preparar la lectura o al pintar la introducción: no es una medida.
 */
fun screenReaderActive(context: Context): Boolean =
    context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
