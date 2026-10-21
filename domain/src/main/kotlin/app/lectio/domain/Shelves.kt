package app.lectio.domain

import app.lectio.core.model.TextRecord
import java.text.Collator
import java.time.Instant
import java.util.Locale

/*
 * Los estantes de la biblioteca (fase 11, capa E): «Leyendo», «Por leer» y «Leídos», los autores y las
 * series de los libros propios, y lo que la lista dice del lugar de cada libro con la misma regla que la
 * ficha. Todo sale de datos que ya existen (`ObserveLibrary`, `ObserveBookProgress`), sin columna nueva.
 */

/** Los tres estantes de «Libros» (G641). Cada libro propio está en uno y solo uno. */
enum class Shelf { READING, TO_READ, READ }

/**
 * El estante de un libro (G641): leído con todos sus trozos leídos ([LibraryEntry.finished]); leyendo si
 * no está terminado y tiene alguna lectura empezada, o si se leyó entero antes de los trozos; por leer, el
 * resto.
 *
 * **Lo leído en páginas cuenta** (G578): [LibraryEntry.lastReadAt] es el comienzo del último paso que leyó
 * el texto, también el de una lectura en el lector cómodo, así que un libro hojeado solo en páginas está
 * en «Leyendo» aunque no tenga ni un trozo leído.
 */
val LibraryEntry.shelf: Shelf
    get() = when {
        finished -> Shelf.READ
        lastReadAt != null || readWholeBeforeChunks -> Shelf.READING
        else -> Shelf.TO_READ
    }

/** Cuántos libros hay en cada estante: la cuenta de los chips del móvil (G642). */
data class ShelfCounts(
    val reading: Int,
    val toRead: Int,
    val read: Int,
) {
    fun of(shelf: Shelf): Int = when (shelf) {
        Shelf.READING -> reading
        Shelf.TO_READ -> toRead
        Shelf.READ -> read
    }

    companion object {
        val EMPTY = ShelfCounts(reading = 0, toRead = 0, read = 0)
    }
}

/**
 * Un autor de la pestaña «Autores» (G646). [key] es [Shelves.keyOf] del nombre; [name], la grafía más
 * frecuente entre sus libros y, a igualdad, la del libro leído o importado más recientemente; [books], sus
 * libros de todos los estantes, en el orden de la biblioteca (lo último leído o importado primero).
 */
data class AuthorGroup(
    val key: String,
    val name: String,
    val books: List<LibraryEntry>,
)

/**
 * Una serie de la pestaña «Series» (G646), con la misma regla de nombre que [AuthorGroup]; [books], por su
 * número en la serie (los que no lo declaran, al final) y después por título.
 */
data class SeriesGroup(
    val key: String,
    val name: String,
    val books: List<LibraryEntry>,
)

/** Los estantes, los autores y las series de los libros propios (G641, G646). */
object Shelves {
    /** Los libros propios: sin los curados, que van a «Corpus». Los quitados ya los quita `ObserveLibrary`. */
    fun own(entries: List<LibraryEntry>): List<LibraryEntry> = entries.filter { !it.text.isCurated }

    /** Cuántos de [own] hay en cada estante; suman `own.size`. */
    fun counts(own: List<LibraryEntry>): ShelfCounts {
        val by = own.groupingBy { it.shelf }.eachCount()
        return ShelfCounts(
            reading = by[Shelf.READING] ?: 0,
            toRead = by[Shelf.TO_READ] ?: 0,
            read = by[Shelf.READ] ?: 0,
        )
    }

    /**
     * Los autores de [own], por nombre con el orden alfabético de [locale]. Un autor es la cadena entera
     * normalizada ([keyOf]): «A, B y C» es uno, porque partir por comas rompería «Alas, Leopoldo». Un libro
     * sin autor no sale.
     */
    fun authors(
        own: List<LibraryEntry>,
        locale: Locale,
    ): List<AuthorGroup> = grouped(own, locale) { it.author }.map { AuthorGroup(it.key, it.name, it.books) }

    /** Las series de [own], por nombre como [authors]; sus libros, por número (sin él, al final) y título. */
    fun series(
        own: List<LibraryEntry>,
        locale: Locale,
    ): List<SeriesGroup> {
        val collator = Collator.getInstance(locale)
        val byNumber = compareBy<LibraryEntry, Double?>(nullsLast<Double>()) { it.text.seriesIndex }
            .thenBy(collator) { it.text.title }
            .thenBy { it.text.id }
        return grouped(own, locale) { it.series }.map { SeriesGroup(it.key, it.name, it.books.sortedWith(byNumber)) }
    }

    /**
     * La clave de un autor o una serie (G646): sin tildes, sin mayúsculas y con un solo espacio, la misma
     * normalización que la búsqueda (`SearchKey`, que es `internal`). La usan la lista y el enlace de la ficha
     * que abre la biblioteca en un autor.
     */
    fun keyOf(name: String): String = SearchKey.of(name)

    /** Un libro con el nombre que lo agrupa, ya sin espacios alrededor. */
    private class Named(
        val name: String,
        val book: LibraryEntry,
    )

    private class Group(
        val key: String,
        val name: String,
        val books: List<LibraryEntry>,
    )

    /** Los libros de [own] agrupados por la clave de [nameOf], por nombre; los que no tienen nombre, fuera. */
    private fun grouped(
        own: List<LibraryEntry>,
        locale: Locale,
        nameOf: (TextRecord) -> String?,
    ): List<Group> {
        val collator = Collator.getInstance(locale)
        return own.mapNotNull { book -> nameOf(book.text)?.trim()?.takeIf { it.isNotEmpty() }?.let { Named(it, book) } }
            .groupBy { keyOf(it.name) }
            .filterKeys { it.isNotEmpty() }
            .map { (key, named) -> Group(key, spellingOf(named), named.map { it.book }) }
            .sortedWith(compareBy<Group, String>(collator) { it.name }.thenBy { it.key })
    }

    /** La grafía más frecuente y, a igualdad, la del libro más reciente. [named] no está vacía. */
    private fun spellingOf(named: List<Named>): String {
        val counts = named.groupingBy { it.name }.eachCount()
        val most = counts.values.max()
        return named.filter { counts.getValue(it.name) == most }.maxBy { recency(it.book) }.name
    }

    /** El mismo instante con que `ObserveLibrary` ordena: la última lectura o, sin ella, la importación. */
    private fun recency(entry: LibraryEntry): Instant =
        maxOf(entry.lastReadAt ?: entry.text.importedAt, entry.text.importedAt)
}

/**
 * «Cap. 7 de 18» (G643): [number] es el **ordinal** del capítulo del marcador entre los que tienen título,
 * desde 1, y [of], cuántos capítulos tienen título. No es su etiqueta: la ficha enseña «Capítulo VII» y la
 * lista puede decir «Cap. 8 de 19» si el prólogo tiene título.
 */
data class ChapterNumber(
    val number: Int,
    val of: Int,
)

/**
 * El capítulo del marcador como ordinal entre los capítulos con título (G643). El capítulo del marcador es
 * el del trozo de «Seguir leyendo», el mismo que nombra [BookProgress.place]. Un tramo sin título (lo
 * anterior al primer título) no corre la cuenta.
 *
 * null si no hay marcador (terminado o sin trozos), si no hay capítulos con título o si el marcador cae en
 * uno sin título: entonces la lista dice el porcentaje.
 */
fun BookProgress.chapterNumber(): ChapterNumber? {
    val chunkId = position?.chunk?.segment?.id ?: return null
    val titled = overview.chapters.mapNotNull { it.chapter }
        .filter { it.label.isNotBlank() }
        .sortedBy { it.orderIndex }
    val here = overview.chapters.firstOrNull { entry -> entry.chunks.any { it.segment.id == chunkId } }?.chapter
    val index = titled.indexOfFirst { it.id == here?.id }
    return if (index < 0) null else ChapterNumber(number = index + 1, of = titled.size)
}

/**
 * Hay trozos leídos **detrás** del de «Seguir leyendo»: se leyó saltando y la regla de seguir volvió al
 * primero sin leer (P1, G643). Entonces el lugar del marcador es una posición y no lo leído —«4 %» con
 * nueve de diez trozos leídos—, y ni la ficha ni la lista lo enseñan como avance: dicen «9 de 10 trozos».
 * Es la regla que la ficha aplicaba por su cuenta (`TextDetailMapping`), subida aquí para que la lista
 * aplique la misma y en el mismo orden. false sin marcador.
 */
val TextOverview.readPastSuggestion: Boolean
    get() {
        val next = suggestion.continueWith ?: return false
        return chunks.any { it.read && it.position > next.position }
    }
