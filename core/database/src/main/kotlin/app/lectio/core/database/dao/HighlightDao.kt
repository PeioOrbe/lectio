package app.lectio.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.lectio.core.database.entity.HighlightEntity
import app.lectio.core.model.HighlightColor
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * Los subrayados del lector cómodo (`highlight`, v12, G594): crearlos, cambiarles el color o la nota,
 * quitarlos, verlos por libro, y el volcado y la restauración.
 *
 * El único `UPDATE` asigna el color, la nota y `updatedAt`, y nada más: el tramo y la cita no se
 * reescriben, porque un subrayado en otro sitio es otro subrayado. No hay `@Update` de la fila entera, que
 * dejaría reescribirlos.
 *
 * Nada de aquí es una medida y ninguna consulta toca las tablas de lo que mide.
 */
@Dao
interface HighlightDao {
    /**
     * Los subrayados de un texto en el orden del libro, al día: lo que pintan las páginas, la lista del
     * lector y la pestaña «Marcas» de la ficha. Por dónde empiezan, después por dónde acaban, y por cuándo
     * se hicieron y su id para que el orden sea total. Va por el índice de `textId`.
     */
    @Query("SELECT * FROM highlight WHERE textId = :textId ORDER BY startOffset, endOffset, createdAt, id")
    fun observeOf(textId: String): Flow<List<HighlightEntity>>

    /**
     * **ABORT**: un subrayado con este id ya escrito hace fallar la inserción y el suyo se queda; uno de un
     * texto que no existe lo rechaza la clave ajena.
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(highlight: HighlightEntity)

    /**
     * Cambia el color y la nota de un subrayado y apunta cuándo, en [updatedAt]: es lo que dice que ese día
     * hubo actividad aunque no se leyera nada (G594). Devuelve las filas cambiadas: 0 si no existe. Los dos
     * a la vez porque la pantalla los edita juntos; quien solo cambia uno pasa el otro como estaba.
     */
    @Query("UPDATE highlight SET color = :color, note = :note, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateColorAndNote(
        id: String,
        color: HighlightColor,
        note: String?,
        updatedAt: Instant,
    ): Int

    /** Quita un subrayado, con su nota. Devuelve las filas borradas: 0 si no existía. */
    @Query("DELETE FROM highlight WHERE id = :id")
    suspend fun delete(id: String): Int

    /**
     * Todas las filas, para el volcado y el paquete de investigación (docs/03 §5), por texto y en el orden
     * del libro. También las de los textos quitados de la biblioteca: su fila sigue, y los subrayados con
     * ella.
     */
    @Query("SELECT * FROM highlight ORDER BY textId, startOffset, endOffset, createdAt, id")
    suspend fun allForExport(): List<HighlightEntity>

    /**
     * El instante más reciente que escribió esta tabla —un subrayado nuevo o un cambio de color o de nota—,
     * de cualquier texto, o null si no hay ninguno. Es lo que lee la copia diaria para saber si hubo
     * actividad (docs/10 §24c): un día en que solo se cambió una nota también se copia.
     *
     * Las dos columnas y no solo `updatedAt`, aunque al crearlo valgan lo mismo: que `updatedAt` no sea
     * anterior a `createdAt` no lo garantiza el esquema, y una fila restaurada de una copia trae lo que
     * trajera. `MAX` de la unión salta los nulos; sin filas, da nulo.
     */
    @Query(
        "SELECT MAX(stamp) FROM " +
            "(SELECT createdAt AS stamp FROM highlight UNION ALL SELECT updatedAt AS stamp FROM highlight)",
    )
    suspend fun lastWrittenAt(): Instant?

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que vuelve de
     * una copia no es más reciente que la que hay, es más vieja, y un color o una nota cambiados aquí no
     * vuelven a como estaban en la copia (CLAUDE.md, regla 3).
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**. Un subrayado sin su
     * texto no entra: la clave ajena lo rechaza, y un `IGNORE` no alcanza a las claves ajenas, así que quien
     * restaura escribe los textos antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreHighlights(highlights: List<HighlightEntity>): List<Long>
}
