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
     * Páginas seguidas en las que basta que esté una línea para ser encabezado, aunque no llegue a
     * [minRepetitionRatio]: cada una a dos páginas como mucho de la anterior, por [Page.index]
     * (`p, p + 2, p + 4` o `p, p + 1, p + 2`). Con 3, dos aperturas de capítulo iguales en lo alto
     * de la página («Capítulo 1» y «Capítulo 2», con las cifras igualadas) no bastan: harían falta
     * tres capítulos seguidos de una o dos páginas.
     */
    val minRunPages: Int = 3,
    /**
     * Páginas de una misma paridad en las que tiene que estar una línea para que cuente su tramo:
     * desde su primera aparición en esa paridad hasta la última, en al menos [minRepetitionRatio]
     * de las páginas de esa paridad. Con 3, por lo mismo que [minRunPages]: dos aperturas de
     * capítulo iguales no bastan.
     */
    val minSpanPages: Int = 3,
) {
    init {
        require(minRepetitionRatio > 0.0 && minRepetitionRatio <= 1.0) {
            "fracción de repetición fuera de (0, 1]: $minRepetitionRatio"
        }
        require(bandRatio > 0f && bandRatio < HALF) { "banda fuera de (0, 0,5): $bandRatio" }
        require(minRunPages >= 2) { "una racha de menos de dos páginas no es repetición: $minRunPages" }
        require(minSpanPages >= 2) { "un tramo de menos de dos páginas no es repetición: $minSpanPages" }
    }

    private companion object {
        const val HALF = 0.5f
    }
}

/**
 * Encabezados y pies repetidos (docs/05 §3.2), por **posición más repetición** y no por patrones
 * de texto: una línea de la banda superior o inferior de la página que se repite, comparada por
 * su clave ([comparisonKey]). Se cuentan páginas distintas, no apariciones, y una línea es
 * encabezado o pie si cumple una de estas cuatro:
 *
 * 1. **docs/05 §3.2**: está en al menos [HeaderFooterConfig.minRepetitionRatio] de las páginas.
 * 2. **Paridad**: está en esa fracción de las páginas pares o de las impares ([Page.index], que es
 *    el número en el original). En un libro el encabezado alterna, el título del libro en unas
 *    páginas y el autor o el capítulo en las otras, y cada uno queda en la mitad de las páginas o
 *    menos, por debajo del 60 %. No se pide un mínimo de páginas: mientras una paridad tenga tres
 *    páginas o menos basta con que la línea esté en dos de ellas, como en la regla 1 con un
 *    documento de tres páginas, y así un artículo de cuatro a siete páginas pierde también su
 *    encabezado alterno. Con cuatro o cinco páginas de esa paridad ya hacen falta tres, y a partir
 *    de ahí el 60 %.
 * 3. **Racha**: está en [HeaderFooterConfig.minRunPages] páginas seguidas, cada una a dos como
 *    mucho de la anterior. Cubre lo que las cuentas sobre todo el documento no ven: el título del
 *    capítulo en las páginas impares, que cambia con cada capítulo y en un libro de doce capítulos
 *    está en el 8 % de ellas, y el encabezado fijo de un PDF que omite una página en blanco entre
 *    capítulos, que desplaza la paridad y lo reparte a medias entre las pares y las impares.
 * 4. **Tramo de una paridad**: está en al menos [HeaderFooterConfig.minSpanPages] páginas de la
 *    misma paridad, y en al menos [HeaderFooterConfig.minRepetitionRatio] de las páginas de esa
 *    paridad que hay entre su primera y su última aparición. Es la racha con huecos: el título del
 *    capítulo en las impares falta en una página de figura o de tabla sin encabezado, o donde el
 *    extractor no lo vio, y la racha se corta en un salto de cuatro páginas (revisión de la fase 2,
 *    19-09-2026). Una línea repetida en dos páginas no llega; tres apariciones repartidas por un
 *    documento largo, tampoco.
 *
 * Nada se repite en una sola página: una línea tiene que aparecer al menos en dos para ser
 * encabezado. Sin ese mínimo, la regla de docs/05 §3.2 quitaría toda la banda de un documento de
 * una página (1 ≥ 0,6 × 1).
 *
 * Lo que se paga: en un documento de pocas páginas, dos aperturas de capítulo iguales en lo alto de
 * la página y en la misma paridad (o tres capítulos seguidos de una o dos páginas en uno largo, o
 * una misma frase en lo alto de tres de cuatro páginas impares seguidas) se toman por encabezado.
 * La regla 1 ya lo hace en un documento de tres páginas, y la revisión enseña lo quitado (docs/05
 * §4). Dejar un encabezado mete su texto en cada página que se lee y en el WPM.
 *
 * Las líneas con forma de número de página ([PageNumberCleaner.pageNumberValue]: `12`, `— 12 —`,
 * `xiv`) se comparan por su texto, sin igualar las cifras: `12` y `13` no son la misma línea y
 * quedan para [PageNumberCleaner], con su condición de secuencia; un `2024` fijo en todas las
 * páginas sí se repite y se va por aquí. Las demás líneas sin letras compiten como las otras: el
 * pie `1/12` … `12/12` que añade el navegador al guardar una web como PDF, o la fecha y la hora de
 * su cabecera, no tienen forma de número de página y solo este limpiador puede quitarlos.
 *
 * Quita las líneas del documento y devuelve un [RemovedSpan] por cada una; el cambio de escena de una
 * línea quitada pasa a la siguiente (fase 11, [withoutLines]). Sin geometría (TXT, Markdown, EPUB)
 * devuelve el documento tal cual.
 */
class RepeatedHeaderFooterCleaner(private val config: HeaderFooterConfig = HeaderFooterConfig()) : TextCleaner {
    override val id: String = CleanerIds.HEADERS_FOOTERS

    override fun clean(doc: DocumentModel): CleanResult {
        if (!doc.meta.hasGeometry || doc.pages.isEmpty()) return CleanResult(doc)
        val pagesByKey = HashMap<String, MutableSet<Int>>()
        doc.pages.forEach { page ->
            page.lines.forEach { line ->
                candidateKey(page, line)?.let { pagesByKey.getOrPut(it) { HashSet() } += page.index }
            }
        }
        val repetition = Repetition(doc.pages.mapTo(HashSet()) { it.index }, config)
        val headers = pagesByKey.filterValues(repetition::isHeader).keys

        val removed = ArrayList<RemovedSpan>()
        // quitar una línea no se lleva su cambio de escena: pasa a la siguiente que se queda (withoutLines)
        val cleaned = withoutLines(doc) { p, i ->
            val page = doc.pages[p]
            val line = page.lines[i]
            val drop = headers.isNotEmpty() && candidateKey(page, line) in headers
            if (drop) removed += RemovedSpan(id, page.index, line.text)
            drop
        }
        return CleanResult(cleaned, removed = removed)
    }

    /** La clave de comparación de [line] si es candidata: en la banda y con algo escrito. */
    private fun candidateKey(
        page: Page,
        line: TextLine,
    ): String? {
        if (!isInEdgeBand(page, line, config.bandRatio)) return null
        return comparisonKey(line.text).takeIf { it.isNotEmpty() }
    }

    /** Las cuentas de páginas, por [Page.index]: todas, las pares y las impares, las rachas y los tramos. */
    private class Repetition(
        indices: Set<Int>,
        private val config: HeaderFooterConfig,
    ) {
        private val total = indices.size
        private val even = indices.count { it % 2 == 0 }
        private val odd = total - even

        /** Las páginas del documento de cada paridad, en orden: `[0]` las pares y `[1]` las impares. */
        private val byParity: List<List<Int>> = listOf(
            indices.filter { it % 2 == 0 }.sorted(),
            indices.filter { it % 2 != 0 }.sorted(),
        )

        fun isHeader(pages: Set<Int>): Boolean {
            if (pages.size < MIN_REPEATS) return false
            val inEven = pages.count { it % 2 == 0 }
            return reaches(pages.size, total) ||
                reaches(inEven, even) ||
                reaches(pages.size - inEven, odd) ||
                hasRun(pages) ||
                byParity.any { coversSpan(pages, it) }
        }

        /**
         * Si [pages] está en [HeaderFooterConfig.minSpanPages] de las páginas de [parity] (las de una
         * paridad, en orden) y en la fracción de siempre de las que hay entre la primera y la última.
         */
        private fun coversSpan(
            pages: Set<Int>,
            parity: List<Int>,
        ): Boolean {
            val present = parity.indices.filter { parity[it] in pages }
            if (present.size < config.minSpanPages) return false
            return reaches(present.size, present.last() - present.first() + 1)
        }

        /** Si hay [HeaderFooterConfig.minRunPages] páginas seguidas, a [MAX_RUN_GAP] como mucho de la anterior. */
        private fun hasRun(pages: Set<Int>): Boolean {
            val sorted = pages.sorted()
            var run = 1
            for (i in 1 until sorted.size) {
                run = if (sorted[i] - sorted[i - 1] <= MAX_RUN_GAP) run + 1 else 1
                if (run >= config.minRunPages) return true
            }
            return false
        }

        /** Dividir y no multiplicar: 0,7 × 10 da 7,000000000000001 y dejaría fuera 7 de 10. */
        private fun reaches(
            count: Int,
            of: Int,
        ): Boolean = of > 0 && count.toDouble() / of >= config.minRepetitionRatio
    }

    companion object {
        /** Una línea que solo está en una página no se repite. */
        private const val MIN_REPEATS = 2

        /**
         * El periodo de un encabezado alterno: en una racha, cada página está a dos como mucho de
         * la anterior. No es un umbral que ajustar, es lo que significa alternar.
         */
        private const val MAX_RUN_GAP = 2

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

        /**
         * La clave con la que el limpiador agrupa una línea: [normalizeForComparison], salvo si la
         * línea tiene forma de número de página, que se compara por su texto con las cifras tal
         * cual. Así los números de página no se agrupan entre sí (quedan para [PageNumberCleaner] y
         * su secuencia) y un número fijo repetido en todas las páginas sí.
         */
        fun comparisonKey(text: String): String = if (PageNumberCleaner.pageNumberValue(text) != null) {
            text.lowercase().replace(SPACES, " ").trim()
        } else {
            normalizeForComparison(text)
        }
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
