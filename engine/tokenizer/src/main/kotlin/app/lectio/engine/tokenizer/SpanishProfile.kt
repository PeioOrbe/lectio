package app.lectio.engine.tokenizer

/**
 * Perfil del español (docs/07 §10). Las palabras funcionales son las cuatro clases cerradas de
 * docs/04 §1 —artículos, preposiciones, conjunciones y pronombres átonos— más las
 * contracciones `al` y `del`. Las abreviaturas son las que el punto no debe tomar por final
 * de frase (docs/04 §1); la lista es deliberadamente corta y el tokenizador añade las iniciales
 * de nombre (`J. R. R. Tolkien`). Fuera de la lista quedan palabras corrientes que también son
 * abreviatura (`col.`): cerrar mal una frase suelta cuesta menos que dejar de cerrar muchas.
 */
class SpanishProfile(override val lexicon: Lexicon = NoLexicon) : LanguageProfile {
    override val languageTag: String = "es"

    override fun syllables(word: String): Int = SpanishSyllables.count(word)

    override fun isFunctionWord(lowercaseWord: String): Boolean = lowercaseWord in FUNCTION_WORDS

    override fun isAbbreviation(
        core: String,
        previous: String?,
    ): Boolean = when {
        core.length == 1 -> core in SINGLE_LETTER
        previous == "et" && core.lowercase() == "al" -> true // et al.: `al.` a secas cierra frase
        else -> core.lowercase() in ABBREVIATIONS
    }

    override fun isAbbreviationPair(
        first: String,
        second: String,
    ): Boolean = (first to second) in PAIRS

    private companion object {
        val FUNCTION_WORDS: Set<String> = setOf(
            // artículos y contracciones
            "el", "la", "los", "las", "lo", "un", "una", "unos", "unas", "al", "del",
            // preposiciones
            "a", "ante", "bajo", "con", "contra", "de", "desde", "durante", "en", "entre",
            "hacia", "hasta", "mediante", "para", "por", "según", "sin", "sobre", "tras",
            "versus", "vía",
            // conjunciones
            "y", "e", "ni", "o", "u", "pero", "mas", "sino", "que", "porque", "pues", "aunque",
            "si", "como", "cuando", "mientras", "conque",
            // pronombres átonos
            "me", "te", "se", "nos", "os", "le", "les",
        )

        val ABBREVIATIONS: Set<String> = setOf(
            "sr", "sra", "sres", "sras", "srta", "srtas", "dña", "dr", "dra", "dres",
            "lic", "ing", "arq", "prof", "profa", "ud", "uds", "vd", "vds", "excmo", "excma",
            "ilmo", "ilma", "sto", "sta", "fr", "mons",
            "etc", "pág", "págs", "pp", "art", "arts", "cap", "caps", "núm", "n.º", "n.o", "vol",
            "vols", "fig", "figs", "ed", "eds", "cf", "vs", "ej", "aprox",
            "máx", "mín", "tel", "avda", "av", "pl", "dpto", "depto", "admón", "cía",
            "ib", "ibid", "íd", "op", "cit", "ss",
        )

        /**
         * De una letra, con su caja: `p.` (página), `n.` (número), `s.` (siglo), `c.` (calle) y `D.`
         * (don). Una mayúscula suelta que no está aquí la juzga la regla de las iniciales.
         */
        val SINGLE_LETTER: Set<String> = setOf("p", "n", "s", "c", "D")

        /**
         * Símbolos de dos partes: el primer punto nunca cierra frase. El último sí, si la palabra
         * siguiente va en mayúscula (`…en EE. UU. Trabaja…`), con espacio fino o sin él; por eso
         * no están enteros en [ABBREVIATIONS]. Así `a.` a final de frase sigue cerrándola.
         */
        val PAIRS: Set<Pair<String, String>> = setOf(
            "a" to "c", "d" to "c", "a" to "m", "p" to "m", "p" to "ej", "ee" to "uu", "rr" to "hh",
            "ff" to "aa", "cc" to "oo",
        )
    }
}
