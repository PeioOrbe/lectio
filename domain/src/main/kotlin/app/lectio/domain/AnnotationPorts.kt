package app.lectio.domain

import app.lectio.core.model.BookmarkRecord
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.HighlightRecord
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/*
 * Los puertos de las marcas del lector cómodo (fase 11, G594): los marcadores y los subrayados de un
 * libro. Los implementa `:data:sessions` sobre `bookmark` y `highlight` (v12).
 *
 * **No son una medida**, y la garantía es estructural: ninguno de los dos escribe en `session`,
 * `session_step` ni `answer`, y quien los usa no recibe con ellos ningún puerto que lo haga. Se anclan al
 * texto con offsets del **cuerpo entero** (`texts/{id}.txt`), no del trozo ni de una página: así siguen
 * valiendo aunque el libro se vuelva a paginar con otra letra o se rehagan sus trozos.
 *
 * Dos puertos y no uno porque son dos cosas que la pantalla usa por separado —la lista de marcadores y los
 * subrayados que pintan las páginas—, y porque las dos firmas chocarían: un `remove(id)` de las dos no
 * diría de qué tabla quita.
 */

/**
 * Los marcadores de un libro. Un marcador no se edita: otro sitio es otro marcador, así que solo se pone
 * y se quita.
 */
interface BookmarkRepository {
    /**
     * Los marcadores de [textId] en el orden del libro —por su offset; en el mismo sitio, por cuándo se
     * pusieron—, al día: se vuelve a emitir al poner o quitar uno.
     */
    fun observeOf(textId: String): Flow<List<BookmarkRecord>>

    /**
     * Pone un marcador. Un id que ya existe hace **fallar** la escritura, y el que había se queda; uno de
     * un texto que no existe, también: sin su texto no señala nada.
     */
    suspend fun add(bookmark: BookmarkRecord)

    /** Quita un marcador. Uno que ya no está no es un error: quitarlo dos veces deja lo mismo. */
    suspend fun remove(id: String)
}

/**
 * Los subrayados de un libro, con su nota. Después de subrayar solo cambian el color y la nota: el tramo y
 * la cita no se reescriben, porque un subrayado en otro sitio es otro subrayado.
 */
interface HighlightRepository {
    /**
     * Los subrayados de [textId] en el orden del libro —por dónde empiezan y después por dónde acaban—, al
     * día: lo que pintan las páginas, la lista del lector y la pestaña «Marcas» de la ficha.
     */
    fun observeOf(textId: String): Flow<List<HighlightRecord>>

    /**
     * Subraya. Un id que ya existe hace **fallar** la escritura, y el que había se queda; uno de un texto
     * que no existe, también.
     */
    suspend fun add(highlight: HighlightRecord)

    /**
     * Cambia el color y la nota de un subrayado y apunta [at] como su `updatedAt`, que es lo que dice que
     * ese día hubo actividad aunque no se leyera nada (la copia diaria lo mira). Los dos a la vez: quien
     * solo cambia uno pasa el otro como estaba. [note] **null es «sin nota»**, que no es lo mismo que una
     * nota vacía. Uno que ya no está no es un error: no hay nada que cambiar.
     */
    suspend fun update(
        id: String,
        color: HighlightColor,
        note: String?,
        at: Instant,
    )

    /** Quita un subrayado, con su nota. Uno que ya no está no es un error. */
    suspend fun remove(id: String)
}
