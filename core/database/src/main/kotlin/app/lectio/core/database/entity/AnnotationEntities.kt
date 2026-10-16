package app.lectio.core.database.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import app.lectio.core.model.HighlightColor
import java.time.Instant

/*
 * Las marcas del lector cómodo (v12, fase 11, G594): los marcadores y los subrayados de un libro. Son lo
 * que el usuario escribe sobre un texto mientras lo lee en páginas, y el espejo en Room de `BookmarkRecord`
 * y `HighlightRecord`.
 *
 * **Cuelgan del texto y no de la sesión.** Un marcador dice «aquí» en el libro, no «aquí en la lectura del
 * martes»: se ve en cualquier lectura posterior y en la pestaña «Marcas» de la ficha, y sigue valiendo
 * aunque las páginas se vuelvan a componer con otra letra. Por eso se anclan con **offsets del cuerpo
 * entero** (`texts/{id}.txt`), que no cambian al repaginar, y no con una página ni con un trozo. Y por eso
 * llevan **la cita**: lo que había en el cuerpo en ese sitio al marcarlo, para enseñarla en la lista sin
 * leer el fichero y para poder ver, si algún día el cuerpo cambiara, que el offset ya no apunta a lo mismo.
 *
 * **[textId] sí es clave ajena, con `CASCADE`**, al revés que en `session` o `book_quiz`, y es
 * deliberado: aquellas guardan lo que se midió o se preguntó aunque el texto se quite, y por eso un texto
 * con sesiones no se borra (`TextDao.delete`). Una marca no es una medida y sin su texto no señala nada:
 * si el texto se borra de verdad, se van con él. Quitarlo de la biblioteca (`removedAt`) no borra la fila
 * del texto, así que tampoco las marcas.
 *
 * No miden nada y ninguna consulta de lo que mide las lee. Viajan enteras en el volcado y en el paquete
 * de investigación (P4), como todo lo demás.
 */

/**
 * Un marcador: un sitio del libro al que volver, [bodyOffset], con el texto que había ahí al marcarlo,
 * [quote]. Nace en la **v12**, vacía.
 */
@Entity(
    tableName = "bookmark",
    foreignKeys = [
        ForeignKey(
            entity = TextEntity::class,
            parentColumns = ["id"],
            childColumns = ["textId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("textId")],
)
data class BookmarkEntity(
    @PrimaryKey val id: String,
    val textId: String,
    /** Offset en el cuerpo entero del texto, en caracteres; no cambia al repaginar. */
    val bodyOffset: Int,
    /** Lo que había en el cuerpo en [bodyOffset] al marcarlo, recortado: lo que enseña la lista. */
    val quote: String,
    val createdAt: Instant,
)

/**
 * Un subrayado: un tramo del cuerpo, de [startOffset] (incluido) a [endOffset] (excluido), con su color y,
 * si se escribió, una nota. Nace en la **v12**, vacía.
 *
 * Es lo único de estas dos tablas que cambia después de escribirse —el color y la nota—, y por eso lleva
 * [updatedAt]: cuándo se tocó por última vez, que es lo que la copia diaria necesita para saber que hubo
 * actividad ese día. El tramo y la cita no se reescriben: un subrayado en otro sitio es otro subrayado.
 */
@Entity(
    tableName = "highlight",
    foreignKeys = [
        ForeignKey(
            entity = TextEntity::class,
            parentColumns = ["id"],
            childColumns = ["textId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("textId")],
)
data class HighlightEntity(
    @PrimaryKey val id: String,
    val textId: String,
    /** Offsets en el cuerpo entero del texto, en caracteres: el primero incluido, el último no. */
    val startOffset: Int,
    val endOffset: Int,
    /** El tramo subrayado tal como estaba en el cuerpo al subrayarlo. */
    val quote: String,
    /** Por su nombre, como todos los enums. */
    val color: HighlightColor,
    /** La nota escrita sobre el subrayado; null = sin nota. */
    val note: String?,
    val createdAt: Instant,
    /** Cuándo cambiaron por última vez el color o la nota; al crearlo, [createdAt]. */
    val updatedAt: Instant,
)
