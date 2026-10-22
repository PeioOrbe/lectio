package app.lectio.trainer.navigation

import android.os.Bundle
import app.lectio.feature.bookreader.ReturnedPlace

/**
 * El regreso del RSVP al lector en páginas (fase 11, G628) tal como viaja por la navegación: un `Bundle` con dos
 * datos primitivos —el trozo y la palabra— en el `SavedStateHandle` de la entrada `BookReader`, bajo [KEY].
 *
 * Lo escribe [handBackToPages] al parar el RSVP de corrido y lo lee el destino del lector en el grafo
 * (`LectioNavHost.kt`), que se lo pasa a la ruta como [ReturnedPlace] y lo quita en cuanto la ruta lo ha atendido.
 * Es el `SavedStateHandle` **de la entrada**, que no es el que Hilt da al ViewModel del lector (G628).
 * `:core:model` no cambia: lo que viaja es el par, no un tipo propio.
 */
internal object PagesReturn {
    /** La clave en el `SavedStateHandle` de la entrada; no choca con los argumentos de la ruta. */
    const val KEY = "pagesReturn"

    /** Lo que se apunta en la entrada: el trozo [segmentId] y la palabra [word], contada desde 0 en el trozo. */
    fun bundleOf(
        segmentId: String,
        word: Int,
    ): Bundle = Bundle().apply {
        putString(SEGMENT_ID, segmentId)
        putInt(WORD, word)
    }

    /** El sitio que dice [bundle], o null si no lleva los dos datos: un regreso a medias no se completa a ojo. */
    fun placeOf(bundle: Bundle): ReturnedPlace? = bundle
        .getString(SEGMENT_ID)
        ?.takeIf { bundle.containsKey(WORD) }
        ?.let { segmentId -> ReturnedPlace(segmentId, bundle.getInt(WORD)) }

    private const val SEGMENT_ID = "segmentId"
    private const val WORD = "word"
}
