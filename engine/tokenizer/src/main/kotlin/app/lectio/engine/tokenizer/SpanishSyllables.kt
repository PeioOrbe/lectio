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
 * que las dos cuentas no pueden discrepar. [isPlausible] cierra el hueco H6 (docs/09 §4) sobre la
 * misma partición: juzga una a una las sílabas que da [syllabify].
 *
 * La palabra llega en NFC: con la tilde como carácter combinante aparte (NFD), `í` se lee como
 * `i` más un signo. La ingesta normaliza a NFC (docs/05 §3.1).
 */
object SpanishSyllables {
    private const val STRONG = "aáeéoó"
    private const val WEAK = "iíuúü"

    /** Las letras del español, escritas una a una: `lowercaseChar` también pasa a `k` el signo del kelvin. */
    private const val SPANISH_LETTERS = "abcdefghijklmnopqrstuvwxyzñáéíóúüABCDEFGHIJKLMNOPQRSTUVWXYZÑÁÉÍÓÚÜ"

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
        val w = lower(word)
        val cuts = boundaries(w, nuclei(w))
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
    ): IntArray {
        val w = lower(word)
        return boundaries(w, nuclei(w)).filter { it >= minPart && word.length - it >= minPart }.toIntArray()
    }

    /**
     * Si [word] es plausible como palabra española: si su forma escrita la podría tener una palabra
     * del español, esté o no en un diccionario. Cierra el hueco H6 (docs/09 §4 y §7.5) con la
     * definición que aprobó el usuario el 19-09-2026 (docs/10, decisiones de la fase 2), escrita
     * con sus razones en docs/04 §1.1, «Plausibilidad».
     *
     * La usa la cuarta regla de la reunión de palabras cortadas a final de línea (docs/05 §3.4):
     * cuando `concen-` + `tración` no está en el léxico, decide si la unión se propone o se deja el
     * guion. Ninguna de las dos respuestas se aplica sola —la unión plausible lleva confianza 0,6 y
     * la que no, 0,4, las dos por debajo del 0,7 de docs/10 §62b—, así que la función solo elige qué
     * se le propone al usuario en la revisión. Por eso es conservadora: rechaza préstamos y
     * cultismos reales (`club`, `álbum`, `déficit`, `istmo`, `récord`), que tienen que venir del
     * léxico, antes que dar por buena una unión que no lo es.
     *
     * La cadena es plausible si cumple todo esto:
     *
     * - **Solo letras del español**: a–z, ñ, á é í ó ú y ü, en mayúscula o en minúscula; k y w
     *   entran como consonantes de ataque (`kilo`, `kiwi`). Un guion, una cifra, un apóstrofo, un
     *   espacio o la cadena vacía dicen que la unión no es una palabra corriente; los compuestos con
     *   guion los juzgan las otras reglas de §3.4. La tilde combinante de una palabra en NFD
     *   tampoco es una letra.
     * - **Como mucho una tilde**: la tilde marca la única sílaba tónica de una palabra, y los
     *   adverbios en -mente conservan la del adjetivo (`rápidamente`). Dos tildes son dos palabras
     *   pegadas (`cámión`). La diéresis no cuenta: no marca acento (`pingüino`).
     * - **Nunca tres letras iguales seguidas**: el español escribe como mucho dos (`leer`,
     *   `carro`, `calle`, `cooperar`, `innato`); tres son un error de extracción (`aaalto`).
     * - **La q, siempre en `que`, `qué`, `qui` o `quí`**: es la única grafía de la q en español;
     *   `qua` es latinismo, y la RAE lo escribe con c (`cuórum`).
     * - **La ñ nunca cierra sílaba** (`a-ño`, `ni-ño`, no `niñ`): no está en las codas de abajo.
     *
     * Y, partida con [syllabify] —la misma detección de núcleos que [count], sin un silabeo
     * aparte—, cada sílaba tiene:
     *
     * - **Un ataque válido**: vacío (`a-é-re-o`), una consonante, `ch`, `ll`, `rr` (no a principio
     *   de palabra: allí se escribe `r`, `rosa`), un grupo inseparable (`pr br tr dr cr gr fr pl bl
     *   cl gl fl`; `tl` y `dl` no, porque se separan, `at-le-ta`, como en la partición) o `ps`,
     *   `gn`, `mn` y `pn` solo a principio de palabra (`psicología`, `gnomo`, `mnemotecnia`,
     *   `pneumático`): son los grupos cultos de origen griego más corrientes, y solo van en
     *   posición inicial. Dentro de la palabra la partición ya los separa (`cáp-su-la`,
     *   `ig-no-rar`). Otros más raros (`pt` de `pterodáctilo`) quedan fuera, y `ptero`, `sprint` o
     *   `hhola` no son plausibles. Tres consonantes nunca abren sílaba: `strés` no, `es-trés` sí.
     * - **Un núcleo con vocal**. La única palabra sin vocal es la conjunción `y`. La definición no
     *   limita el núcleo: [syllabify] junta en uno las vocales que no están en hiato, así que
     *   `aeiou` (`a-eiou`) y `queueue` pasan, aunque el español no tiene más que triptongos
     *   (`guau`, `a-ve-ri-guáis`). Limitarlo cambiaría la definición aprobada, y lo decide el usuario.
     * - **Una coda válida**: vacía, una consonante de `b c d f g j k l m n p r s t x z`, o dos cuya
     *   segunda es `s` y la primera `b d l n p r` (`ins-tan-te`, `abs-trac-to`, `pers-pec-ti-va`,
     *   `ads-cri-bir`, `bí-ceps`). La `y` solo cierra la última sílaba (`rey`, `muy`, `hoy`).
     *   `con-cenx-tra-ción` no: `nx` no es coda. Tampoco `có-mics` ni `ro-bots`, porque ni la `c`
     *   ni la `t` van delante de `s`, ni `tungs-te-no`, con tres.
     * - **Si es la última, una coda de final de palabra**: vacía o terminada en `d l n r s z j x y`
     *   (`verdad`, `reloj`, `tórax`, `rey`); dos consonantes, solo si la segunda es `s`
     *   (`bíceps`). Las palabras patrimoniales acaban en vocal o en `d l n r s z`; `j`, `x` e `y`
     *   son pocas y asentadas. Una `b`, una `c` o una `t` finales (`ab`, `club`, `déficit`) son de
     *   préstamo o de cultismo.
     */
    fun isPlausible(word: String): Boolean {
        if (word.isEmpty() || word.any { it !in SPANISH_LETTERS }) return false
        val w = lower(word)
        val nuclei = nuclei(w)
        // Con solo letras, ConsonantGap corta siempre: hay un corte entre cada dos núcleos.
        return PlausibleShape.hasPlausibleSpelling(w) &&
            PlausibleShape.hasPlausibleSyllables(w, nuclei, cuts = boundaries(w, nuclei))
    }

    /** Cortes entre sílabas de [w], ya en minúsculas, con sus [nuclei]. */
    private fun boundaries(
        w: CharArray,
        nuclei: List<IntRange>,
    ): List<Int> {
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

/**
 * Las reglas de [SpanishSyllables.isPlausible] (hueco H6, docs/09 §4): la ortografía de la
 * palabra entera y la forma de cada sílaba. Todas reciben la palabra ya en minúsculas y con solo
 * letras del español.
 */
private object PlausibleShape {
    private const val ACCENTED = "áéíóú"

    /** Lo que puede seguir a `qu`: `que`, `qué`, `qui`, `quí`. */
    private const val AFTER_QU = "eéií"

    /**
     * Ataques de dos letras que valen en cualquier sílaba: los dígrafos `ch` y `ll` y los grupos
     * inseparables. Son los de [ConsonantGap] salvo `kl` y `kr`, que la definición aprobada no
     * incluye.
     */
    private val ONSETS = setOf("ch", "ll", "pr", "br", "tr", "dr", "cr", "gr", "fr", "pl", "bl", "cl", "gl", "fl")

    /** Grupos cultos de origen griego, solo a principio de palabra: psicología, gnomo, mnemotecnia, pneumático. */
    private val INITIAL_ONSETS = setOf("ps", "gn", "mn", "pn")

    /** Consonantes que cierran una sílaba; la `y` solo cierra la última y la `ñ`, ninguna. */
    private const val CODA = "bcdfgjklmnprstxz"

    /** Primera de una coda de dos, cuya segunda es siempre `s`: ins-, abs-, pers-, ads-, bí-ceps. */
    private const val CODA_BEFORE_S = "bdlnpr"

    /** Con qué puede acabar una palabra, además de con vocal. */
    private const val FINAL_CODA = "dlnrszjxy"

    /** Como mucho una tilde, nunca tres letras iguales seguidas y la q siempre en `que` o `qui`. */
    fun hasPlausibleSpelling(w: CharArray): Boolean = w.count { it in ACCENTED } <= 1 &&
        (2 until w.size).none { w[it] == w[it - 1] && w[it] == w[it - 2] } &&
        w.indices.all { w[it] != 'q' || (it + 2 < w.size && w[it + 1] == 'u' && w[it + 2] in AFTER_QU) }

    /**
     * Cada sílaba, entre dos [cuts] y alrededor de su núcleo, con un ataque y una coda válidos.
     * Sin núcleo, solo la conjunción `y`.
     */
    fun hasPlausibleSyllables(
        w: CharArray,
        nuclei: List<IntRange>,
        cuts: List<Int>,
    ): Boolean {
        if (nuclei.isEmpty()) return w.size == 1 && w[0] == 'y'
        return nuclei.indices.all { k ->
            val start = if (k == 0) 0 else cuts[k - 1]
            val end = if (k == nuclei.lastIndex) w.size else cuts[k]
            isOnset(w, from = start, until = nuclei[k].first) &&
                isCoda(w, from = nuclei[k].last + 1, until = end, isWordEnd = end == w.size)
        }
    }

    private fun isOnset(
        w: CharArray,
        from: Int,
        until: Int,
    ): Boolean = when (until - from) {
        0, 1 -> true
        2 -> {
            val pair = "${w[from]}${w[from + 1]}"
            // `from == 0` no puede ser falso hoy: en el ataque de una sílaba interior ConsonantGap
            // solo deja una consonante, un dígrafo o un grupo inseparable, nunca ps, gn, mn ni pn
            // (cáp-su-la, ig-no-rar, am-ne-sia, hip-no-sis). Se queda porque es la regla escrita y
            // porque la guarda seguiría valiendo si la partición cambiara; por eso los tests solo
            // tienen filas positivas para ella.
            pair in ONSETS || (pair == "rr" && from > 0) || (pair in INITIAL_ONSETS && from == 0)
        }
        else -> false
    }

    private fun isCoda(
        w: CharArray,
        from: Int,
        until: Int,
        isWordEnd: Boolean,
    ): Boolean = when (until - from) {
        0 -> true
        1 -> w[from] in if (isWordEnd) FINAL_CODA else CODA
        2 -> w[from] in CODA_BEFORE_S && w[from + 1] == 's'
        else -> false
    }
}
