package app.lectio.feature.bookreader

import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.coherent
import app.lectio.domain.ComfortPace
import app.lectio.domain.ComfortPaceSample
import app.lectio.domain.SettingsRepository
import app.lectio.domain.TextMarks
import kotlin.coroutines.cancellation.CancellationException

// Lo que el lector cómodo calcula o hace sin tocar su estado: fuera de `BookReaderViewModel` para que la clase no
// pase del tope de detekt (600 líneas), y suelto para que se lea sin el ViewModel.

/**
 * «quedan aprox. N min del capítulo» (G608): las palabras del capítulo desde [word] —el ancla si cae en la página, si
 * no su primera palabra— al ritmo [pace] de este libro en páginas. Solo en una página del cuerpo, y nunca un WPM.
 */
internal fun minutesLeftOf(
    pace: List<ComfortPaceSample>,
    page: ShownPage,
    chapterEnd: Int?,
    word: Int,
): Int? = if (page is ShownPage.Text && chapterEnd != null) ComfortPace.minutesLeft(pace, chapterEnd - word) else null

/** Si [page] tiene un marcador: alguno de estos cae dentro de ella. Las páginas de fin no tienen ninguno. */
internal fun TextMarks.bookmarkedOn(page: ShownPage): Boolean {
    val laidOut = (page as? ShownPage.Text)?.page ?: return false
    return bookmarks.any { it.bodyOffset in laidOut.startOffset until laidOut.endOffset }
}

/**
 * Aplica el cambio [change] de «Aa» a los ajustes **guardados ahora** —los de lo último que se pidió, coherentes como
 * los ve el lector— y no a los que pintaba el panel al tocarlo, que pueden ir por detrás mientras se corta la página
 * nueva. Los ajustes se cambian de uno en uno, así que dos toques seguidos se suman.
 */
internal suspend fun SettingsRepository.changeComfort(change: (ComfortPreferences) -> ComfortPreferences) {
    update { it.copy(comfort = change(it.coherent().comfort)) }
}

/**
 * [block] y, si falla, [failed] con lo que falló en lugar de dejarlo escapar. La cancelación y los `Error` siguen su
 * camino: no son un fallo de abrir el libro.
 */
internal suspend fun orFailed(
    failed: (Exception) -> Unit,
    block: suspend () -> Unit,
) {
    runCatching { block() }.onFailure { error ->
        if (error is CancellationException || error !is Exception) throw error
        failed(error)
    }
}
