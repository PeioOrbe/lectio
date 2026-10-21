package app.lectio.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.lectio.core.database.entity.BookmarkEntity
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * Los marcadores del lector cómodo (`bookmark`, v12, G594): ponerlos, quitarlos, verlos por libro, y el
 * volcado y la restauración. Un marcador no se edita —otro sitio es otro marcador—, así que no hay ningún
 * `UPDATE`.
 *
 * Nada de aquí es una medida y ninguna consulta toca las tablas de lo que mide.
 */
@Dao
interface BookmarkDao {
    /**
     * Los marcadores de un texto en el orden del libro, al día: lo que pintan la lista del lector y la
     * pestaña «Marcas» de la ficha. Dos en el mismo sitio, por cuándo se pusieron, y por id para que el
     * orden sea total y la lista no baile entre dos lecturas. Va por el índice de `textId`.
     */
    @Query("SELECT * FROM bookmark WHERE textId = :textId ORDER BY bodyOffset, createdAt, id")
    fun observeOf(textId: String): Flow<List<BookmarkEntity>>

    /**
     * **ABORT**: un marcador con este id ya escrito hace fallar la inserción y el suyo se queda; uno de un
     * texto que no existe lo rechaza la clave ajena.
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(bookmark: BookmarkEntity)

    /** Quita un marcador. Devuelve las filas borradas: 0 si no existía. */
    @Query("DELETE FROM bookmark WHERE id = :id")
    suspend fun delete(id: String): Int

    /**
     * Todas las filas, para el volcado y el paquete de investigación (docs/03 §5), por texto y en el orden
     * del libro. También las de los textos quitados de la biblioteca: su fila sigue, y las marcas con ella.
     */
    @Query("SELECT * FROM bookmark ORDER BY textId, bodyOffset, createdAt, id")
    suspend fun allForExport(): List<BookmarkEntity>

    /**
     * Cuándo se puso el último marcador, de cualquier texto, o null si no hay ninguno. Es lo que lee la copia
     * diaria para saber si hubo actividad (docs/10 §24c): un día en que solo se marcó algo también se copia.
     * Un marcador no se edita, así que `createdAt` es la única fecha que tiene; quitarlo no deja ninguna, y
     * no se ve desde aquí.
     */
    @Query("SELECT MAX(createdAt) FROM bookmark")
    suspend fun lastWrittenAt(): Instant?

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que vuelve de
     * una copia no es más reciente que la que hay, es más vieja (CLAUDE.md, regla 3). Lo que ya está se
     * queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, de donde sale el recuento
     * de saltadas sin leer la tabla antes. Un marcador sin su texto no entra: la clave ajena lo rechaza, y un
     * `IGNORE` no alcanza a las claves ajenas, así que quien restaura escribe los textos antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreBookmarks(bookmarks: List<BookmarkEntity>): List<Long>
}
