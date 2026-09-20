package app.lectio.engine.ingest

/**
 * El selector de páginas de la importación (docs/05 §5, «Páginas concretas»): lo que el usuario
 * escribe, `12-18, 25, 40-`, convertido en los índices que recibe `DocumentExtractor.extract`.
 *
 * - Los números van **desde 1**, como los ve el usuario en su lector de PDF; los índices que salen,
 *   desde 0, como [Page.index].
 * - `40-` llega hasta la última página y `-5` empieza en la primera. Un guion solo no es nada.
 * - Separa la coma o el punto y coma; los espacios alrededor de números, guiones y separadores dan
 *   igual, y un elemento vacío («12, , 25» o la coma final mientras se escribe) se ignora.
 * - Además del guion vale la semirraya `–` que pone [format] (y que el teclado de un móvil cambia
 *   a veces por su cuenta), la raya `—` y el signo menos.
 * - Los rangos que se solapan se unen: `1-5, 3-7` son las páginas 1 a 7.
 *
 * El error se da al primer elemento que falla y lo nombra tal como se escribió, para que la
 * pantalla lo señale.
 */
object PageRanges {
    fun parse(
        input: String,
        pageCount: Int,
    ): PageRangeResult {
        require(pageCount >= 0) { "número de páginas negativo: $pageCount" }
        val items = input.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        val parsed = items.map { parseItem(it, pageCount) }
        val error = if (items.isEmpty()) {
            PageRangeError.Empty
        } else {
            parsed.firstNotNullOfOrNull { (it as? ItemResult.Error)?.error }
        }
        return if (error != null) {
            PageRangeResult.Invalid(error)
        } else {
            val selected = BooleanArray(pageCount)
            parsed.filterIsInstance<ItemResult.Pages>().forEach { p -> p.range.forEach { selected[it - 1] = true } }
            PageRangeResult.Valid(selected.indices.filter { selected[it] }.toSet())
        }
    }

    /**
     * La forma canónica de [pages] (índices desde 0): rachas seguidas como `12–18` con semirraya,
     * sueltas como `25`, separadas por coma y espacio y en números desde 1. `parse(format(s))` da
     * `s` otra vez.
     */
    fun format(pages: Collection<Int>): String {
        require(pages.all { it >= 0 }) { "índices de página negativos: $pages" }
        val sorted = pages.toSortedSet().toList()
        val runs = ArrayList<IntRange>()
        var first = 0
        for (i in sorted.indices) {
            if (i == sorted.lastIndex || sorted[i + 1] != sorted[i] + 1) {
                runs += sorted[first]..sorted[i]
                first = i + 1
            }
        }
        return runs.joinToString(", ") { r ->
            if (r.first == r.last) "${r.first + 1}" else "${r.first + 1}$EN_DASH${r.last + 1}"
        }
    }

    private sealed interface ItemResult {
        /** En números desde 1, ya comprobados contra el documento. */
        data class Pages(val range: IntRange) : ItemResult

        data class Error(val error: PageRangeError) : ItemResult
    }

    private fun parseItem(
        item: String,
        pageCount: Int,
    ): ItemResult {
        val single = SINGLE.matchEntire(item)
        val range = RANGE.matchEntire(item)
        val fromText = range?.groupValues?.get(1).orEmpty()
        val toText = range?.groupValues?.get(2).orEmpty()
        return when {
            single != null -> number(single.value).let { checked(item, it, it, pageCount) }
            range == null || (fromText.isEmpty() && toText.isEmpty()) -> ItemResult.Error(PageRangeError.Syntax(item))
            else -> bounded(item, fromText, toText, pageCount)
        }
    }

    /** Un rango con al menos un extremo escrito; el que falta es la primera o la última página. */
    private fun bounded(
        item: String,
        fromText: String,
        toText: String,
        pageCount: Int,
    ): ItemResult {
        val from = if (fromText.isEmpty()) 1 else number(fromText)
        val to = if (toText.isEmpty()) pageCount else number(toText)
        return if (fromText.isNotEmpty() && toText.isNotEmpty() && from > to) {
            ItemResult.Error(PageRangeError.Reversed(item, from, to))
        } else {
            checked(item, from, to, pageCount)
        }
    }

    /** Primero el comienzo: en `60-` sobre 52 páginas, lo que no existe es la 60. */
    private fun checked(
        item: String,
        from: Int,
        to: Int,
        pageCount: Int,
    ): ItemResult {
        val outside = listOf(from, to).firstOrNull { it !in 1..pageCount }
        return if (outside != null) {
            ItemResult.Error(PageRangeError.OutOfRange(item, outside, pageCount))
        } else {
            ItemResult.Pages(from..to)
        }
    }

    /** Un número de más de nueve cifras no cabe en ningún documento: satura en [Int.MAX_VALUE]. */
    private fun number(digits: String): Int = if (digits.length > MAX_DIGITS) Int.MAX_VALUE else digits.toInt()

    private const val MAX_DIGITS = 9
    private const val EN_DASH = '–'

    /** Espacios de cualquier clase, también el fino y el de no separación que deja un copiar y pegar. */
    private const val SPACE = "[\\s\\u00A0\\u2007\\u2009\\u202F]*"

    /** Guion, guion de Unicode, guion sin salto, semirraya, raya y signo menos. */
    private const val DASH = "[-\\u2010\\u2011\\u2013\\u2014\\u2212]"

    private val SINGLE = Regex("([0-9]+)")
    private val RANGE = Regex("([0-9]*)$SPACE$DASH$SPACE([0-9]*)")
}

sealed interface PageRangeResult {
    /** Los índices elegidos, desde 0 y en orden creciente; nunca vacío. */
    data class Valid(val pages: Set<Int>) : PageRangeResult

    data class Invalid(val error: PageRangeError) : PageRangeResult
}

/** Por qué no vale lo escrito. [item] es el elemento que falla, sin los espacios de los extremos. */
sealed interface PageRangeError {
    /** No hay ningún elemento: la entrada está vacía o solo tiene separadores y espacios. */
    data object Empty : PageRangeError

    /** Ni un número ni un rango: `a-3`, `1-2-3`, `-`, `1 2`. */
    data class Syntax(val item: String) : PageRangeError

    /** Un rango hacia atrás, `18-12`: [from] y [to] como se escribieron, desde 1. */
    data class Reversed(
        val item: String,
        val from: Int,
        val to: Int,
    ) : PageRangeError

    /** [page] (desde 1; 0 si se escribió 0) no existe en un documento de [pageCount] páginas. */
    data class OutOfRange(
        val item: String,
        val page: Int,
        val pageCount: Int,
    ) : PageRangeError
}
