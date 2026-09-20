package app.lectio.feature.reader

import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextSegmentRecord
import app.lectio.domain.ChunkPosition

/**
 * Qué trozo lee el lector y cuál ofrece después (docs/05 §5, docs/10 §68d y §70d). Son funciones
 * puras para poder probarlas sin dominio: el ViewModel solo les pasa lo que ya sabe.
 */
internal object ReaderChunks {
    /**
     * El trozo ya elegido, para no volver a elegirlo. Envuelve el identificador porque `null`
     * dentro es «el texto entero», una decisión tan firme como cualquier otra, y hay que poder
     * distinguirla de «todavía no se ha elegido» (que es [Chosen] a null).
     */
    @JvmInline
    value class Chosen(val segmentId: String?)

    /**
     * El trozo que se presenta. Si ya se eligió ([previous]), el mismo: preparar el texto otra vez
     * —un ajuste del panel (hueco G12) o «leer otra vez»— no cambia de trozo, ni siquiera cuando lo
     * elegido fue el texto entero. La primera vez:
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
        previous: Chosen?,
        resuming: Boolean,
        resumedSegmentId: String?,
        requested: String?,
        firstChunk: suspend () -> String?,
    ): Chosen = previous ?: Chosen(
        when {
            resuming -> resumedSegmentId
            requested != null -> requested
            else -> firstChunk()
        },
    )

    /**
     * El primero de los trozos, entre los segmentos que devuelve `EnsureSegments`. Se filtra por
     * [SegmentKind.CHUNK] aquí: `replaceSegments` guarda capítulos y trozos juntos, y `orderIndex`
     * cuenta desde 0 dentro de cada `kind` (`TextSegmentRecord`), así que el primer capítulo y el
     * primer trozo empatan. Abrir un capítulo como si fuera un trozo guardaría en la sesión un
     * `segmentId` que el progreso del texto contaría como trozo leído.
     */
    fun firstChunk(segments: List<TextSegmentRecord>): String? = segments
        .filter { it.kind == SegmentKind.CHUNK }
        .minByOrNull { it.orderIndex }
        ?.id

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
