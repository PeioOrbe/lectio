package app.lectio.feature.reader

import app.lectio.domain.ChunkPosition

/**
 * Qué trozo lee el lector y cuál ofrece después (docs/05 §5, docs/10 §68d y §70d). Son funciones
 * puras para poder probarlas sin dominio: el ViewModel solo les pasa lo que ya sabe.
 */
internal object ReaderChunks {
    /**
     * El trozo que se presenta:
     *
     * - Si se retoma una sesión, el que la sesión guardó, aunque sea null: lo que se presenta es lo
     *   que la sesión dice que se leyó (docs/03 §2.3). Una sesión de la fase 1 no tiene trozo y se
     *   retoma sobre el texto entero.
     * - Si la navegación pidió uno ([requested]), ese.
     * - Si no, el primero de los trozos del texto ([firstChunk], que los crea si no los hay).
     *
     * [firstChunk] es perezosa a propósito: trocear un texto de la fase 1 escribe en la base de
     * datos, y no debe pasar cuando ya se sabe qué trozo toca.
     */
    suspend fun choose(
        resuming: Boolean,
        resumedSegmentId: String?,
        requested: String?,
        firstChunk: suspend () -> String?,
    ): String? = when {
        resuming -> resumedSegmentId
        requested != null -> requested
        else -> firstChunk()
    }

    /**
     * El trozo que ofrece «Siguiente trozo» al acabar: el que propone la biblioteca
     * (`ReadingSuggestion.continueWith`), salvo que sea el que se acaba de leer. Cuando el bloque
     * se dejó a medias, seguir es el mismo trozo, y repetirlo ya tiene su propia acción (§70d).
     */
    fun next(
        currentSegmentId: String?,
        continueWith: String?,
    ): String? = continueWith?.takeIf { currentSegmentId != null && it != currentSegmentId }

    /**
     * La posición del trozo en valores de presentación (docs/02 §3.1): null en el texto entero y
     * también si el trozo no aparece entre los del texto, porque «trozo 0 de 5» no dice nada.
     */
    fun label(position: ChunkPosition?): ChunkLabel? = position
        ?.takeIf { it.index >= 0 && it.total > 0 }
        ?.let { ChunkLabel(chapter = it.label, number = it.index + 1, of = it.total) }
}
