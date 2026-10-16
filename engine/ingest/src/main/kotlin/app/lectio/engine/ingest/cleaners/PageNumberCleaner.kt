package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.CleanResult
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.RemovedSpan
import app.lectio.engine.ingest.TextCleaner

/** Los umbrales de docs/05 §3.3. */
data class PageNumberConfig(
    /** La misma banda que la de los encabezados (docs/05 §3.2): el 8 % de arriba y el de abajo. */
    val bandRatio: Float = 0.08f,
    /** Caracteres, como mucho, tras quitar los espacios y los adornos de alrededor. */
    val maxLength: Int = DEFAULT_MAX_LENGTH,
    /**
     * Páginas extraídas a cada lado donde se busca la que confirma la secuencia. Con 2, una página
     * cuyas vecinas inmediatas no llevan número (la apertura de un capítulo, una lámina) aún se
     * confirma con la siguiente.
     */
    val neighborPages: Int = 2,
) {
    init {
        require(bandRatio > 0f && bandRatio < HALF) { "banda fuera de (0, 0,5): $bandRatio" }
        require(maxLength >= 1) { "longitud máxima menor que 1: $maxLength" }
        require(neighborPages >= 1) { "páginas vecinas menos que 1: $neighborPages" }
    }

    companion object {
        /** docs/05 §3.3: «corto (≤ 6 caracteres)». */
        const val DEFAULT_MAX_LENGTH = 6

        private const val HALF = 0.5f
    }
}

/**
 * Números de página (docs/05 §3.3). Una línea es número de página si:
 *
 * 1. está en la banda superior o inferior de la página;
 * 2. es corta: [PageNumberConfig.maxLength] caracteres como mucho tras quitar los espacios y los
 *    adornos de alrededor (`— 12 —`, `- 12 -`, `[12]`);
 * 3. son solo cifras o numeración romana, sin distinguir mayúsculas (`xiv`, `XIV`);
 * 4. y **forma secuencia** con una página vecina: el candidato de valor v de la página p se confirma
 *    si en una de las [PageNumberConfig.neighborPages] páginas extraídas a cada lado, la p ± k, hay
 *    otro candidato de valor v ± k. Se mide con [Page.index], que conserva el número del original:
 *    con un rango de páginas (`12-18, 25`), la 25 se confirma con la 18 si sus números distan 7.
 *
 * La última condición es la que evita borrar una cifra legítima que quedó suelta al final de una
 * página: sin vecina que la confirme, se conserva. Por eso un documento de una sola página nunca
 * pierde nada. Los romanos se convierten a su valor, y solo cuentan los que están bien escritos
 * (`iv`, no `iiii`): así «mil», «vid» o «civil», que solo tienen letras romanas, no son números.
 *
 * Quita las líneas y devuelve un [RemovedSpan] por cada una; el cambio de escena de una línea quitada
 * pasa a la siguiente (fase 11, [withoutLines]). Sin geometría (TXT, Markdown, EPUB) devuelve el
 * documento tal cual.
 */
class PageNumberCleaner(private val config: PageNumberConfig = PageNumberConfig()) : TextCleaner {
    override val id: String = CleanerIds.PAGE_NUMBERS

    override fun clean(doc: DocumentModel): CleanResult {
        if (!doc.meta.hasGeometry) return CleanResult(doc)
        val candidates = doc.pages.map { page -> candidatesOf(page) }
        val confirmed = doc.pages.indices.map { position ->
            candidates[position]
                .filter { isConfirmed(doc.pages, candidates, position, it.value) }
                .mapTo(HashSet()) { it.lineIndex }
        }
        val removed = ArrayList<RemovedSpan>()
        // quitar una línea no se lleva su cambio de escena: pasa a la siguiente que se queda (withoutLines)
        val cleaned = withoutLines(doc) { p, i ->
            val drop = i in confirmed[p]
            if (drop) removed += RemovedSpan(id, doc.pages[p].index, doc.pages[p].lines[i].text)
            drop
        }
        return CleanResult(cleaned, removed = removed)
    }

    private fun candidatesOf(page: Page): List<Candidate> = page.lines.mapIndexedNotNull { i, line ->
        if (isInEdgeBand(page, line, config.bandRatio)) {
            pageNumberValue(line.text, config.maxLength)?.let { Candidate(i, it) }
        } else {
            null
        }
    }

    /** Si alguna vecina de la página [position] tiene un candidato que sigue la secuencia de [value]. */
    private fun isConfirmed(
        pages: List<Page>,
        candidates: List<List<Candidate>>,
        position: Int,
        value: Int,
    ): Boolean = (1..config.neighborPages).any { distance ->
        intArrayOf(position - distance, position + distance).any { other ->
            other in pages.indices &&
                candidates[other].any { it.value - value == pages[other].index - pages[position].index }
        }
    }

    /** Un número de página posible: la línea que ocupa en su página y su valor. */
    private data class Candidate(
        val lineIndex: Int,
        val value: Int,
    )

    companion object {
        /** Lo que rodea a veces al número y no es parte de él: rayas, guiones, puntos, barras, corchetes. */
        private const val ADORNMENTS = "-\u2010\u2011\u2012\u2013\u2014\u2015\u2212·•|()[]"

        private const val ROMAN_LETTERS = "ivxlcdm"

        /** El mayor que se escribe en romanos sin rayas encima: MMMCMXCIX. */
        private const val MAX_ROMAN = 3999

        private val ROMAN_VALUES = intArrayOf(1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1)
        private val ROMAN_SYMBOLS = arrayOf("m", "cm", "d", "cd", "c", "xc", "l", "xl", "x", "ix", "v", "iv", "i")

        /**
         * El valor de [text] si tiene forma de número de página (docs/05 §3.3): sin espacios ni
         * adornos alrededor, [maxLength] caracteres como mucho, y solo cifras o un número romano
         * bien escrito. null si no la tiene. No mira la secuencia: eso es de la limpieza.
         */
        fun pageNumberValue(
            text: String,
            maxLength: Int = PageNumberConfig.DEFAULT_MAX_LENGTH,
        ): Int? {
            val core = text.trim { it.isWhitespace() || it in ADORNMENTS }
            return when {
                core.isEmpty() || core.length > maxLength -> null
                core.all { it in '0'..'9' } -> core.toIntOrNull()
                else -> romanValue(core.lowercase())
            }
        }

        /** El valor de un número romano en minúsculas, o null si no lo es o no está bien escrito. */
        private fun romanValue(roman: String): Int? {
            if (roman.any { it !in ROMAN_LETTERS }) return null
            var total = 0
            roman.forEachIndexed { i, c ->
                val value = romanDigit(c)
                val next = if (i + 1 < roman.length) romanDigit(roman[i + 1]) else 0
                total += if (value < next) -value else value
            }
            return total.takeIf { it in 1..MAX_ROMAN && toRoman(it) == roman }
        }

        private fun romanDigit(c: Char): Int = ROMAN_VALUES[ROMAN_SYMBOLS.indexOf(c.toString())]

        private fun toRoman(value: Int): String {
            val sb = StringBuilder()
            var rest = value
            ROMAN_VALUES.forEachIndexed { i, v ->
                while (rest >= v) {
                    sb.append(ROMAN_SYMBOLS[i])
                    rest -= v
                }
            }
            return sb.toString()
        }
    }
}
