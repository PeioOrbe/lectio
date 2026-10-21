package app.lectio.data.sessions

import app.lectio.core.database.dao.BookmarkDao
import app.lectio.core.database.dao.HighlightDao
import app.lectio.core.database.entity.BookmarkEntity
import app.lectio.core.database.entity.HighlightEntity
import app.lectio.core.model.BookmarkRecord
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.HighlightRecord
import app.lectio.domain.BookmarkRepository
import app.lectio.domain.HighlightRepository
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/*
 * Las marcas del lector cómodo sobre Room (`bookmark` y `highlight`, v12, fase 11, G594): dos
 * traducciones, sin criterio propio. Lo que decide —que una marca cuelga del texto y se va con él, que un
 * id repetido no pisa al que había, que solo el color y la nota de un subrayado cambian— lo deciden la
 * entidad y el DAO, y aquí no se repite.
 *
 * **Dos clases y no una**: los dos puertos tienen un `remove(id)` con la misma firma y un `observeOf` que
 * solo se distingue por lo que devuelve, así que una sola clase no podría implementar los dos sin decir de
 * qué tabla quita.
 *
 * Los traductores de abajo son **la única copia**: los usan también el volcado y la restauración de
 * docs/03 §5 (`RoomDataExporter` y `RoomDataImporter`), como los de `RoomBookQuizRepository`, porque una
 * segunda copia en otro fichero es la forma más segura de que las dos se separen sin que nadie lo note.
 * Van públicos para que quien siembre una base en sus pruebas use estos mismos y no otros.
 *
 * No llevan `@Inject`: los provee `AnnotationDataModule`, como el resto de repositorios de este módulo.
 */

/** [BookmarkRepository] sobre `bookmark`. */
class RoomBookmarkRepository(private val bookmarks: BookmarkDao) : BookmarkRepository {
    override fun observeOf(textId: String): Flow<List<BookmarkRecord>> =
        bookmarks.observeOf(textId).map { rows -> rows.map { it.toRecord() } }

    /** Sin `try`: un id repetido o un texto que no existe tienen que llegar a quien pone el marcador. */
    override suspend fun add(bookmark: BookmarkRecord) {
        bookmarks.insert(bookmark.toEntity())
    }

    /** Las filas borradas no se miran: quitar uno que ya no está deja lo mismo que quitarlo. */
    override suspend fun remove(id: String) {
        bookmarks.delete(id)
    }
}

/** [HighlightRepository] sobre `highlight`. */
class RoomHighlightRepository(private val highlights: HighlightDao) : HighlightRepository {
    override fun observeOf(textId: String): Flow<List<HighlightRecord>> =
        highlights.observeOf(textId).map { rows -> rows.map { it.toRecord() } }

    /** Sin `try`, por lo mismo que [RoomBookmarkRepository.add]. */
    override suspend fun add(highlight: HighlightRecord) {
        highlights.insert(highlight.toEntity())
    }

    /**
     * El DAO asigna el color, la nota y `updatedAt`, y nada más: el tramo y la cita no tienen camino de
     * reescritura. La nota va **tal cual**, también vacía: convertir `""` en null aquí borraría la
     * diferencia entre «sin nota» y «una nota que se dejó vacía», que el registro distingue.
     */
    override suspend fun update(
        id: String,
        color: HighlightColor,
        note: String?,
        at: Instant,
    ) {
        highlights.updateColorAndNote(id = id, color = color, note = note, updatedAt = at)
    }

    override suspend fun remove(id: String) {
        highlights.delete(id)
    }
}

/*
 * Las columnas van tal cual. Lo único delicado es la nota del subrayado: null es «sin nota» y no se rellena
 * con `""` por el camino, que tras pasar por el volcado ya no se podría distinguir de una nota vacía.
 */

fun BookmarkRecord.toEntity() = BookmarkEntity(
    id = id,
    textId = textId,
    bodyOffset = bodyOffset,
    quote = quote,
    createdAt = createdAt,
)

fun BookmarkEntity.toRecord() = BookmarkRecord(
    id = id,
    textId = textId,
    bodyOffset = bodyOffset,
    quote = quote,
    createdAt = createdAt,
)

fun HighlightRecord.toEntity() = HighlightEntity(
    id = id,
    textId = textId,
    startOffset = startOffset,
    endOffset = endOffset,
    quote = quote,
    color = color,
    note = note,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun HighlightEntity.toRecord() = HighlightRecord(
    id = id,
    textId = textId,
    startOffset = startOffset,
    endOffset = endOffset,
    quote = quote,
    color = color,
    note = note,
    createdAt = createdAt,
    updatedAt = updatedAt,
)
