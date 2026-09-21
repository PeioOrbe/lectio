package app.lectio.feature.reader.block

import app.lectio.domain.AnchorTrace
import app.lectio.engine.rsvp.RsvpItems

/**
 * Un texto ya medido y listo para presentarse, sea como sea: palabra a palabra o por grupos en el
 * centro de la pantalla ([CompiledBlock]), o sobre una página que no se mueve con una zona que avanza
 * ([PagedBlock]). Lo que el ViewModel necesita es lo común a los dos —la línea temporal y lo que se
 * registra del ancla—; cómo se dibuja cada uno lo sabe su superficie.
 */
sealed interface Presented {
    /** La línea temporal: lo que planifica `BlockRunner` y lo que registra `RecordBlock`. */
    val items: RsvpItems

    val size: Int get() = items.size

    /** Lo que va a `presentation_sample` del ancla de cada ítem. */
    fun anchorTrace(): AnchorTrace
}
