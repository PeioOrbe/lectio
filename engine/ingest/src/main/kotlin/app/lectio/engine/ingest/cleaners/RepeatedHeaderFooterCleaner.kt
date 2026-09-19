package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.CleanResult
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.RemovedSpan
import app.lectio.engine.ingest.TextCleaner
import app.lectio.engine.ingest.TextLine

/** Los umbrales de docs/05 §3.2. */
data class HeaderFooterConfig(
    /** Una línea es encabezado o pie si aparece en al menos esta fracción de las páginas. */
    val minRepetitionRatio: Double = 0.6,
    /** Fracción de la altura de la página, arriba y abajo, donde se buscan: el 8 %. */
    val bandRatio: Float = 0.08f,
    /**
     * Páginas de una paridad que hacen falta para contar la repetición solo entre las pares o
     * solo entre las impares. Con 4 y el 60 %, la línea tiene que estar en 3 páginas de la misma
     * paridad: dos no bastan, porque con las cifras igualadas dos aperturas de capítulo en lo alto
     * de la página («Capítulo 1», «Capítulo 2») ya son la misma línea. En un documento de menos de
     * 8 páginas seguidas la regla no actúa y queda la general, sobre todas las páginas.
     */
    val minPagesPerParity: Int = 4,
) {
    init {
        require(minRepetitionRatio > 0.0 && minRepetitionRatio <= 1.0) {
            "fracción de repetición fuera de (0, 1]: $minRepetitionRatio"
        }
        require(bandRatio > 0f && bandRatio < HALF) { "banda fuera de (0, 0,5): $bandRatio" }
        require(minPagesPerParity >= 1) { "mínimo de páginas por paridad menor que 1: $minPagesPerParity" }
    }

    private companion object {
        const val HALF = 0.5f
    }
}

/**
 * Encabezados y pies repetidos (docs/05 §3.2), por **posición más repetición** y no por patrones
 * de texto: una línea de la banda superior o inferior de la página cuyo texto, con las cifras
 * igualadas ([normalizeForComparison]), aparece en al menos [HeaderFooterConfig.minRepetitionRatio]
 * de las páginas. Se cuentan páginas distintas, no apariciones.
 *
 * Además de la regla de docs/05 §3.2, la misma cuenta se hace solo entre las páginas pares y solo
 * entre las impares ([Page.index], que es el número en el original). En un libro el encabezado
 * alterna: el título en unas páginas y el autor o el capítulo en las otras, y cada uno aparece en
 * la mitad de las páginas o menos, por debajo del 60 %. Una línea que está en el 60 % de las
 * páginas de una paridad también es encabezado, si esa paridad tiene páginas suficientes
 * ([HeaderFooterConfig.minPagesPerParity]).
 *
 * Nada se repite en una sola página: una línea tiene que aparecer al menos en dos para ser
 * encabezado. Sin ese mínimo, la regla de docs/05 §3.2 quitaría toda la banda de un documento de
 * una página (1 ≥ 0,6 × 1).
 *
 * Las líneas sin letras no son candidatas: en la banda son números de página (`12`, `— 12 —`), que
 * trata [PageNumberCleaner] con su condición de secuencia, o adornos. Con las cifras igualadas,
 * todos los números de página de dos cifras serían la misma línea y se irían por aquí, sin la
 * secuencia que evita borrar una cifra legítima y fuera de la cuenta que la revisión enseña para
 * los números de página.
 *
 * Quita las líneas del documento y devuelve un [RemovedSpan] por cada una. Sin geometría (TXT,
 * Markdown) devuelve el documento tal cual.
 */
class RepeatedHeaderFooterCleaner(private val config: HeaderFooterConfig = HeaderFooterConfig()) : TextCleaner {
    override val id: String = CleanerIds.HEADERS_FOOTERS

    override fun clean(doc: DocumentModel): CleanResult {
        if (!doc.meta.hasGeometry || doc.pages.isEmpty()) return CleanResult(doc)
        val pagesByKey = HashMap<String, MutableSet<Int>>()
        doc.pages.forEachIndexed { position, page ->
            page.lines.forEach { line ->
                candidateKey(page, line)?.let { pagesByKey.getOrPut(it) { HashSet() } += position }
            }
        }
        val repetition = Repetition(doc.pages, config)
        val headers = pagesByKey.filterValues(repetition::isHeader).keys

        val removed = ArrayList<RemovedSpan>()
        val cleaned = if (headers.isEmpty()) {
            doc
        } else {
            doc.mapPages { page ->
                val (drop, keep) = page.lines.partition { candidateKey(page, it) in headers }
                drop.forEach { removed += RemovedSpan(id, page.index, it.text) }
                if (drop.isEmpty()) page else page.copy(lines = keep)
            }
        }
        return CleanResult(cleaned, removed = removed)
    }

    /** La clave de comparación de [line] si es candidata: en la banda y con alguna letra. */
    private fun candidateKey(
        page: Page,
        line: TextLine,
    ): String? {
        if (!isInEdgeBand(page, line, config.bandRatio)) return null
        val key = normalizeForComparison(line.text)
        return key.takeIf { k -> k.any { it.isLetter() } }
    }

    /** Las cuentas de páginas: todas, las pares y las impares, por su posición en el documento. */
    private class Repetition(
        pages: List<Page>,
        private val config: HeaderFooterConfig,
    ) {
        private val total = pages.size
        private val even = pages.indices.filter { pages[it].index % 2 == 0 }.toSet()
        private val odd = pages.indices.toSet() - even

        fun isHeader(positions: Set<Int>): Boolean {
            if (positions.size < MIN_REPEATS) return false
            return reaches(positions.size, total) || inParity(positions, even) || inParity(positions, odd)
        }

        private fun inParity(
            positions: Set<Int>,
            parity: Set<Int>,
        ): Boolean = parity.size >= config.minPagesPerParity && reaches(positions.count { it in parity }, parity.size)

        /** Dividir y no multiplicar: 0,7 × 10 da 7,000000000000001 y dejaría fuera 7 de 10. */
        private fun reaches(
            count: Int,
            of: Int,
        ): Boolean = count.toDouble() / of >= config.minRepetitionRatio
    }

    companion object {
        /** Una línea que solo está en una página no se repite. */
        private const val MIN_REPEATS = 2

        private val DIGITS = Regex("\\p{Nd}+")

        /** Todos los espacios, también los sin ruptura y los finos, que `\s` no reconoce. */
        private val SPACES = Regex("[\\s\\p{Z}]+")

        /**
         * El texto con el que se comparan dos líneas (docs/05 §3.2): cada número a un solo `#`,
         * minúsculas, espacios seguidos en uno y sin espacios en los extremos. Así «Capítulo 3 — 47»
         * y «Capítulo 3 — 48» son la misma línea.
         *
         * Un `#` por número y no por cifra, como decía docs/05 §3.2: con uno por cifra, «9 · La
         * memoria» y «10 · La memoria» serían dos líneas distintas, y un encabezado que lleva el
         * número de página se partiría en dos grupos en la página 10, en la 100 y en la 1000.
         */
        fun normalizeForComparison(text: String): String =
            DIGITS.replace(text, "#").lowercase().replace(SPACES, " ").trim()
    }
}

/**
 * Si [line] está en la banda superior o inferior de [page]: su línea base, a menos de [bandRatio]
 * de la altura del borde de arriba o del de abajo (docs/05 §3.2 y §3.3).
 */
internal fun isInEdgeBand(
    page: Page,
    line: TextLine,
    bandRatio: Float,
): Boolean = line.y < page.heightPt * bandRatio || line.y > page.heightPt * (1 - bandRatio)
