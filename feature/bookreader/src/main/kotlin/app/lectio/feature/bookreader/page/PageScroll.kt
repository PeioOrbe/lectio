package app.lectio.feature.bookreader.page

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.lectio.feature.bookreader.BookReaderIntent
import app.lectio.feature.bookreader.BookReaderUiState
import app.lectio.feature.bookreader.ShownPage

// El desplazamiento continuo (petición del usuario, 21-10-2026): la página se desliza hacia arriba y hacia abajo con
// el dedo, con la de antes encima y la de después debajo. Por dentro sigue habiendo páginas —son las que sostienen la
// regla del tiempo mínimo por página y lo leído—: al pasar de media página a la siguiente, la superficie manda
// `Next`, como un toque en el lado derecho, y al llegar la página nueva rebasa el desplazamiento para que el texto no
// salte. Hacia atrás, igual con `Previous`.

/**
 * Lo desplazado: [offset] son los píxeles que la página a la vista ha subido —negativo, que ha bajado y asoma la de
 * antes—, entre −[height] y [height]. [pending] es el paso que se ha pedido al cruzar la mitad y aún no ha llegado:
 * true hacia delante, false hacia atrás. [offset] se lee al dibujar: desplazar no recompone nada.
 */
@Stable
internal class PageScroll {
    var offset by mutableFloatStateOf(0f)
        private set
    var height = 0f
    private var pending: Boolean? = null

    /**
     * Desplaza [delta] píxeles hacia delante (negativo, hacia atrás) sin pasar de la página de al lado, que solo se
     * puede alcanzar si se conoce ([canBack], [canForward]); al cruzar la mitad pide el paso con [act]. Devuelve lo
     * que de verdad se movió, que es lo que el gesto da por consumido.
     */
    fun scrollBy(
        delta: Float,
        canBack: Boolean,
        canForward: Boolean,
        act: (BookReaderIntent) -> Unit,
    ): Float {
        val old = offset
        offset = (old + delta).coerceIn(if (canBack) -height else 0f, if (canForward) height else 0f)
        if (pending == null && canForward && offset > height / 2) {
            pending = true
            act(BookReaderIntent.Next)
        } else if (pending == null && canBack && offset < -height / 2) {
            pending = false
            act(BookReaderIntent.Previous)
        }
        return offset - old
    }

    /**
     * Ha llegado otra página: si es el paso que pidió el desplazamiento ([turned] en su sentido), el texto se queda
     * donde estaba y el desplazamiento se cuenta desde la nueva; cualquier otra (un toque, un salto, el índice)
     * aparece arriba del todo.
     */
    fun arrived(turned: Boolean?) {
        val asked = pending
        pending = null
        offset = when {
            turned == true && asked == true -> offset - height
            turned == false && asked == false -> offset + height
            else -> 0f
        }
    }
}

/** El desplazamiento de la página [page], que se rebasa cada vez que cambia ([PageTurns.take]). */
@Composable
internal fun rememberPageScroll(
    page: ShownPage,
    turns: PageTurns,
): PageScroll {
    val scroll = remember { PageScroll() }
    val last = remember { LastShown() }
    // se decide al componer la página nueva, para que su primer fotograma ya salga en su sitio
    remember(page) {
        last.page?.let { before -> scroll.arrived(turns.take(before.span)) }
        last.page = page
        page
    }
    return scroll
}

/**
 * Deslizar en vertical desplaza la página, con su inercia. Solo sin selección ([enabled]): con una, el dedo es de la
 * selección, como al pasar página.
 */
@Composable
internal fun Modifier.pageScrolling(
    scroll: PageScroll,
    state: BookReaderUiState.Reading,
    enabled: Boolean,
    act: (BookReaderIntent) -> Unit,
): Modifier {
    val latest by rememberUpdatedState(state)
    val send by rememberUpdatedState(act)
    val scrollable = rememberScrollableState { delta ->
        scroll.scrollBy(delta, latest.before != null, latest.after != null) { send(it) }
    }
    // reverseDirection: subir el dedo avanza, como en una web
    return scrollable(scrollable, Orientation.Vertical, enabled = enabled, reverseDirection = true)
}
