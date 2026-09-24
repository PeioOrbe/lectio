package app.lectio.core.ui.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import app.lectio.engine.scheduling.PresentationClock

/** El ítem que está en pantalla y si la presentación ya dio su primer fotograma. */
class ShownItem(
    val index: MutableIntState,
    val started: MutableState<Boolean>,
)

/**
 * Lo que el bucle de fotograma pregunta en cada fotograma, con la marca de `withFrameNanos`: el ítem que
 * tiene que verse, o -1 cuando la línea temporal terminó. Lo es un [PresentationClock] (un bloque, un
 * fragmento) y lo es el ensayo de un ejercicio (`TrialRun`, de `:engine:drills`), que envuelve el suyo y
 * además mide las fijaciones. Una interfaz funcional y no un `(Long) -> Int`: así la marca de cada
 * fotograma no se encapsula en un objeto para pasarla.
 */
fun interface FrameAdvancer {
    fun onFrame(frameTimeNanos: Long): Int
}

/**
 * El bucle de fotograma de la presentación (docs/02 §2.3): el del lector —palabra a palabra, grupos,
 * zonas de una página y el marcapasos del modo 1— y el de los ejercicios. Un `withFrameNanos` por
 * fotograma pregunta a [clock] qué ítem toca, y el índice va en un `mutableIntStateOf` que solo lee la
 * fase de dibujo, así que cambiar de ítem redibuja el lienzo y no recompone nada. Está en un solo sitio
 * a propósito: es el código que protege la regla 4, y dos copias acabarían siendo dos relojes. Por eso
 * vive en `:core:ui` y no en un `:feature:*`, que no puede depender de otro.
 *
 * El índice se escribe **dentro** de la lambda de `withFrameNanos`, como hace `Animatable`: así el
 * cambio se dibuja en el mismo fotograma en que el reloj lo registra. Escrito después, en la
 * continuación, salía un fotograma más tarde. Y al empezar a presentar no se dibuja nada hasta el
 * primer fotograma del bucle: si no, el primer ítem salía en el fotograma de la recomposición, antes
 * del origen del reloj, y la verificación con cámara lo veía adelantado.
 *
 * [clock] es la clave: un reloj nuevo (un bloque, un fragmento, un ensayo) empieza con [firstItem] a la
 * vista. Solo corre mientras [presenting]; [onFrame] recibe la marca de cada fotograma, y quien lo
 * implemente no debe escribir estado en cada llamada. [onEnded] llega cuando el reloj devuelve -1.
 */
@Composable
fun rememberShownItem(
    clock: PresentationClock,
    firstItem: Int,
    presenting: Boolean,
    onFrame: (frameTimeNanos: Long) -> Unit,
    onEnded: () -> Unit,
): ShownItem = rememberShownItem(
    key = clock,
    advancer = remember(clock) { FrameAdvancer(clock::onFrame) },
    firstItem = firstItem,
    presenting = presenting,
    onFrame = onFrame,
    onEnded = onEnded,
)

/**
 * El mismo bucle sobre cualquier [FrameAdvancer]: el ensayo de un ejercicio, que es una línea temporal
 * más (docs/04 §8.1). [key] hace lo que el reloj en la otra forma —uno nuevo por bloque o por ensayo—, y
 * [advancer] tiene que ser el suyo: el efecto se relanza con [key], no con [advancer].
 */
@Composable
fun rememberShownItem(
    key: Any,
    advancer: FrameAdvancer,
    firstItem: Int,
    presenting: Boolean,
    onFrame: (frameTimeNanos: Long) -> Unit,
    onEnded: () -> Unit,
): ShownItem {
    val index = remember(key) { mutableIntStateOf(firstItem) }
    // sin presentar (pausa, panel) se ve lo que haya; al empezar a presentar, nada hasta que el reloj arranca
    val started = remember(key, presenting) { mutableStateOf(!presenting) }

    LaunchedEffect(key, presenting) {
        if (!presenting) return@LaunchedEffect
        while (true) {
            val i = withFrameNanos { frameTime ->
                val shown = advancer.onFrame(frameTime)
                onFrame(frameTime)
                if (shown >= 0 && shown != index.intValue) index.intValue = shown
                if (!started.value) started.value = true
                shown
            }
            if (i < 0) {
                onEnded()
                break
            }
        }
    }
    return ShownItem(index, started)
}
