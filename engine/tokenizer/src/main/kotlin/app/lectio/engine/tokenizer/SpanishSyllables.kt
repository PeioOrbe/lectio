package app.lectio.engine.tokenizer

/**
 * Sílabas del español por reglas (docs/04 §1.1). El español es silábicamente regular: los
 * núcleos se cuentan resolviendo diptongos, triptongos e hiatos, y la división sigue las
 * reglas ortográficas de los grupos consonánticos.
 *
 * [count] es el algoritmo de docs/04 §1.1 con dos correcciones de la revisión de la fase 1, que
 * siguen la Ortografía de la RAE (2010) y el propio comentario de §1.1 sobre `a-hí`:
 *
 * - **La h intercalada no rompe el grupo vocálico**: `prohi-bir`, `ahu-mar`, `rehu-sar`. Lo que
 *   separa es la tilde (`pro-hí-bo`, `re-hú-so`, `a-hí`) o el choque de dos fuertes (`co-he-te`).
 *   El esbozo de §1.1 trataba la h como consonante y contaba `prohibir` con 3 sílabas.
 * - **Dos débiles seguidas son siempre diptongo**, lleven o no tilde: `cuí-da-te`, `des-truí`. La
 *   tilde solo marca hiato entre una débil y una fuerte (`dí-a`, `pa-ís`). El esbozo separaba
 *   cualquier débil con tilde y contaba `cuídate` con 4.
 *
 * Los nueve casos obligatorios de §1.1 dan lo mismo con las dos reglas. [syllabify] y
 * [hyphenationPoints] no están en la especificación: los pide la partición de palabras que no
 * caben en pantalla (docs/10 §44b, hueco G3). Comparten con [count] la detección de núcleos, así
 * que las dos cuentas no pueden discrepar.
 *
 * La palabra llega en NFC: con la tilde como carácter combinante aparte (NFD), `í` se lee como
 * `i` más un signo. La ingesta normaliza a NFC (docs/05 §3.1).
 */
object SpanishSyllables {
    private const val STRONG = "aáeéoó"
    private const val WEAK = "iíuúü"

    /** Una débil con tilde junto a una fuerte rompe el diptongo: dí-a, ba-úl, a-hí. */
    private const val ACCENTED_WEAK = "íú"

    /** Cuenta núcleos silábicos resolviendo diptongos, triptongos e hiatos. */
    fun count(word: String): Int {
        val w = lower(word)
        var count = 0
        var i = 0
        while (i < w.size) {
            if (!isVowel(w[i])) {
                i++
                continue
            }
            count++ // un núcleo nuevo
            i = nucleusEnd(w, i)
        }
        return count.coerceAtLeast(1)
    }

    /**
     * Las sílabas de [word], en orden y sin perder ningún carácter: unidas, reconstruyen la
     * palabra. Un guion de unión se queda al final de la sílaba que cierra: `co-` en
     * `teórico-práctico`. Las palabras sin vocal son una sola sílaba.
     */
    fun syllabify(word: String): List<String> {
        val cuts = boundaries(word)
        if (cuts.isEmpty()) return listOf(word)
        val parts = ArrayList<String>(cuts.size + 1)
        var from = 0
        for (cut in cuts) {
            parts += word.substring(from, cut)
            from = cut
        }
        parts += word.substring(from)
        return parts
    }

    /**
     * Posiciones en las que se puede partir [word] con un guion visible (docs/04 §3.2): cada
     * una es el índice del primer carácter de la segunda parte. Se descartan los cortes que
     * dejarían una parte de menos de [minPart] caracteres, porque una vocal sola al final o al
     * principio de un trozo se lee peor que la palabra entera.
     */
    fun hyphenationPoints(
        word: String,
        minPart: Int = 2,
    ): IntArray = boundaries(word).filter { it >= minPart && word.length - it >= minPart }.toIntArray()

    private fun boundaries(word: String): List<Int> {
        val w = lower(word)
        val nuclei = nuclei(w)
        if (nuclei.size < 2) return emptyList()
        val cuts = ArrayList<Int>(nuclei.size - 1)
        for (k in 0 until nuclei.size - 1) {
            ConsonantGap.cut(w, gapStart = nuclei[k].last + 1, gapEnd = nuclei[k + 1].first)?.let { cuts += it }
        }
        return cuts
    }

    /** Núcleos como rangos de índices, con la misma regla de absorción que [count]. */
    private fun nuclei(w: CharArray): List<IntRange> {
        val result = ArrayList<IntRange>()
        var i = 0
        while (i < w.size) {
            if (!isVowel(w[i])) {
                i++
                continue
            }
            val end = nucleusEnd(w, i)
            result += i until end
            i = end
        }
        return result
    }

    /**
     * Fin exclusivo del núcleo que empieza en [start]: absorbe las vocales en diptongo o
     * triptongo, también a través de una h intercalada (`prohi-bir`).
     */
    private fun nucleusEnd(
        w: CharArray,
        start: Int,
    ): Int {
        var j = start + 1
        while (true) {
            // una h entre dos vocales no separa: se mira la vocal que viene detrás
            val next = if (j < w.size && w[j] == 'h') j + 1 else j
            if (next >= w.size || !isVowel(w[next]) || isHiatus(w[j - 1], w[next])) return j
            j = next + 1 // diptongo: mismo núcleo
        }
    }

    /** a-é-re-o: dos fuertes. dí-a, pa-ís: una débil con tilde junto a una fuerte. */
    private fun isHiatus(
        prev: Char,
        cur: Char,
    ): Boolean = (prev in STRONG && cur in STRONG) ||
        (prev in ACCENTED_WEAK && cur in STRONG) ||
        (prev in STRONG && cur in ACCENTED_WEAK)

    private fun isVowel(c: Char): Boolean = c in STRONG || c in WEAK

    /** Minúsculas carácter a carácter: `String.lowercase` puede cambiar la longitud y descuadrar los índices. */
    private fun lower(word: String): CharArray = CharArray(word.length) { word[it].lowercaseChar() }
}

/**
 * Dónde cortar entre dos núcleos, según las consonantes que los separan: V-V (hiato), V-CV,
 * VC-CV, V-CCV con grupo inseparable, VC-CCV y VCC-CV. `ch`, `ll` y `rr` son una sola
 * consonante. Con un guion de unión en medio se corta justo detrás de él; con cualquier otro
 * signo o una cifra, no se corta.
 */
private object ConsonantGap {
    /** Consonantes que forman grupo inseparable con una `l` o una `r` siguiente: com-pra, ha-blar. */
    private const val CLUSTER_FIRST = "pbfcgktd"
    private const val CLUSTER_SECOND = "lr"

    fun cut(
        w: CharArray,
        gapStart: Int,
        gapEnd: Int,
    ): Int? {
        val gap = gapStart until gapEnd
        val hyphen = gap.firstOrNull { w[it] == '-' }
        return when {
            hyphen != null -> hyphen + 1
            gap.any { !w[it].isLetter() } -> null
            else -> cutConsonants(w, gapStart, gapEnd)
        }
    }

    private fun cutConsonants(
        w: CharArray,
        gapStart: Int,
        gapEnd: Int,
    ): Int {
        // Inicio de cada unidad consonántica del hueco, con los dígrafos como una sola unidad.
        val units = ArrayList<Int>()
        var i = gapStart
        while (i < gapEnd) {
            units += i
            i += if (i + 1 < gapEnd && isDigraph(w[i], w[i + 1])) 2 else 1
        }
        return when (units.size) {
            0 -> gapEnd // hiato: a-é
            1 -> units[0] // V-CV: ca-sa
            else -> {
                val a = units[units.size - 2]
                val b = units.last()
                if (b == a + 1 && isInseparable(w[a], w[b])) a else b // com-pra, ins-tan-te, abs-trac-to
            }
        }
    }

    private fun isDigraph(
        a: Char,
        b: Char,
    ): Boolean = (a == 'c' && b == 'h') || (a == 'l' && b == 'l') || (a == 'r' && b == 'r')

    /** `pr`, `bl`, `tr`… `tl` se separa (at-le-ta), como en la norma peninsular; `dl` también. */
    private fun isInseparable(
        a: Char,
        b: Char,
    ): Boolean = a in CLUSTER_FIRST && b in CLUSTER_SECOND && !(a == 't' && b == 'l') && !(a == 'd' && b == 'l')
}
