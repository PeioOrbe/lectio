package app.lectio.feature.reader.block

import app.lectio.core.model.GuideLevel
import app.lectio.domain.AnchorTrace
import app.lectio.engine.rsvp.ItemKind
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.feature.reader.paged.PageGeometry
import app.lectio.feature.reader.paged.PagedLayout

/**
 * Dónde está cada ítem de una página, en coordenadas del texto maquetado entero: su página, el
 * rectángulo de su zona y el punto donde mirar. Arrays planos, como [CompiledBlock]: en el bucle de
 * fotograma no se calcula ni se asigna nada.
 */
class ZoneGeometry(n: Int) {
    /** La página de cada ítem; en una pausa, la del ítem anterior, para que la página no cambie. */
    val page = IntArray(n)
    val left = FloatArray(n) { Float.NaN }
    val top = FloatArray(n) { Float.NaN }
    val right = FloatArray(n) { Float.NaN }
    val bottom = FloatArray(n) { Float.NaN }

    /** El centro de la letra ancla de la zona (o de la zona, sin ORP). NaN en una pausa. */
    val pointX = FloatArray(n) { Float.NaN }

    /** La línea base del renglón de la zona: el punto va justo debajo. */
    val pointY = FloatArray(n) { Float.NaN }

    /**
     * Una pausa de frase o de párrafo deja marcada la zona anterior, en su página. En el RSVP la
     * pausa enseña un punto; aquí el texto no se mueve, y apagar el resalte en cada final de frase lo
     * haría parpadear. La pausa dura lo mismo que en el RSVP: solo cambia qué se ve mientras.
     */
    fun holdPrevious(i: Int) {
        if (i == 0) return
        page[i] = page[i - 1]
        left[i] = left[i - 1]
        top[i] = top[i - 1]
        right[i] = right[i - 1]
        bottom[i] = bottom[i - 1]
        pointX[i] = pointX[i - 1]
        pointY[i] = pointY[i - 1]
    }
}

/**
 * **Modo 5 — fijaciones guiadas** (docs/07 §2.3), ya medido: texto real maquetado en páginas que no
 * se mueven, y una zona por ítem que avanza al ritmo de la misma línea temporal que el RSVP. Cada
 * zona es un grupo del modo 4 (docs/04 §4.4): así su duración, su registro y los tramos por cambio de
 * velocidad son los mismos, y no hay un segundo camino que pueda discrepar.
 */
class PagedBlock(
    override val items: RsvpItems,
    val paged: PagedLayout,
    val geometry: PageGeometry,
    /** Cuánta ayuda visual se da (docs/04 §4.4); congelado en la sesión. */
    val guide: GuideLevel,
    val zones: ZoneGeometry,
    private val anchors: AnchorTrace,
) : Presented {
    fun isPause(i: Int): Boolean =
        items.kinds[i] == ItemKind.SENTENCE_PAUSE || items.kinds[i] == ItemKind.PARAGRAPH_PAUSE

    override fun anchorTrace(): AnchorTrace = anchors
}
