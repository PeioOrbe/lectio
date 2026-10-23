package app.lectio.qgen.local

import app.lectio.engine.tokenizer.Token

/**
 * Qué clase de hueco deja una palabra, por lo que tiene **a su izquierda** (docs/06 §3.1, G911). Sin
 * analizador ni diccionario, la izquierda es lo más que se puede saber de la clase de una palabra en
 * español: tras un determinante o una preposición va un nombre; tras un pronombre átono («se», «le»,
 * «me»), un verbo; tras «muy», «más», «tan», un adjetivo o un adverbio. Tras otra palabra de contenido
 * puede ir casi cualquier cosa —un adjetivo tras su nombre, un verbo tras su sujeto, un complemento tras su
 * verbo—, y tras una conjunción, una cifra, un signo o al empezar la frase no se sabe nada.
 */
internal enum class SlotKind {
    /** Tras un determinante o una preposición: un nombre. */
    NOMINAL,

    /** Tras un pronombre átono, o tras «no», «ya», «nunca», «siempre»: un verbo. */
    VERBAL,

    /** Tras un adverbio de grado: un adjetivo o un adverbio. */
    DEGREE,

    /** Tras otra palabra de contenido. */
    AFTER_CONTENT,

    /** Al empezar la frase, tras una conjunción, una cifra o un signo: no dice nada. */
    FREE,
}

/**
 * Lo que un determinante exige de su nombre: el género, si lo marca (`'m'`, `'f'` o null para «su»,
 * «cada»…), y el número.
 */
internal data class DeterminerAgreement(
    val gender: Char?,
    val plural: Boolean,
) {
    /** Si un nombre que se vio tras un determinante con [this] cabe tras uno con [other]. */
    fun compatibleWith(other: DeterminerAgreement): Boolean =
        plural == other.plural && (gender == null || other.gender == null || gender == other.gender)
}

/**
 * La clase de palabra que el texto deja adivinar de una palabra por dónde ha aparecido ([SlotProfile]):
 * un nombre se ve tras determinantes, un verbo tras pronombres átonos, un adjetivo tras «muy». Lo que
 * no se ha visto en ninguno de esos sitios, o se ha visto en dos que se contradicen, es [UNKNOWN].
 */
internal enum class WordCategory { NOUN, VERB, MODIFIER, UNKNOWN }

/** Dónde ha aparecido una palabra en el trozo: en qué clases de hueco y tras qué determinantes. */
internal class SlotProfile {
    private val kinds = HashSet<SlotKind>()
    private val determiners = HashSet<DeterminerAgreement>()
    private val sentences = HashSet<Int>()
    private var occurrences = 0

    /** Si aparece en más de una frase del trozo: una palabra del tema, no un detalle de paso. */
    val recurs: Boolean get() = sentences.size > 1

    /**
     * Si es raro que sea un nombre: vista dos veces o más y nunca tras un determinante ni una preposición
     * (G916). Un nombre, en prosa, lleva casi siempre su determinante alguna vez; un verbo o un adjetivo,
     * nunca. Con una sola aparición no se dice nada: puede ser un nombre que esa vez fue sin él.
     */
    val unlikelyNoun: Boolean get() = occurrences >= 2 && SlotKind.NOMINAL !in kinds

    fun add(
        kind: SlotKind,
        agreement: DeterminerAgreement?,
        sentence: Int,
    ) {
        kinds += kind
        agreement?.let(determiners::add)
        sentences += sentence
        occurrences++
    }

    /** La clase que la izquierda deja adivinar; con pruebas que se contradicen, ninguna. */
    val category: WordCategory
        get() {
            val nominal = SlotKind.NOMINAL in kinds
            val verbal = SlotKind.VERBAL in kinds
            val degree = SlotKind.DEGREE in kinds
            return when {
                nominal && !verbal && !degree -> WordCategory.NOUN
                verbal && !nominal && !degree -> WordCategory.VERB
                degree && !nominal && !verbal -> WordCategory.MODIFIER
                else -> WordCategory.UNKNOWN
            }
        }

    /**
     * Si se ha visto tras un determinante compatible con [agreement]: true; tras alguno y ninguno
     * compatible —«la casa» para un hueco tras «el»—: false; sin haberse visto tras ninguno: null.
     */
    fun fitsDeterminer(agreement: DeterminerAgreement): Boolean? =
        if (determiners.isEmpty()) null else determiners.any { it.compatibleWith(agreement) }
}

/** La izquierda de un hueco, leída en el texto. */
internal object SlotContext {
    private val MASCULINE_SINGULAR = setOf(
        "el", "un", "al", "del", "este", "ese", "aquel", "otro", "todo", "algún", "ningún", "mucho", "poco",
        "tanto", "cuanto", "nuestro", "vuestro", "mismo", "primer", "tercer",
    )
    private val FEMININE_SINGULAR = setOf(
        "la", "una", "esta", "esa", "aquella", "otra", "toda", "alguna", "ninguna", "mucha", "poca", "tanta",
        "cuanta", "nuestra", "vuestra", "misma",
    )
    private val MASCULINE_PLURAL = setOf(
        "los", "unos", "estos", "esos", "aquellos", "otros", "todos", "algunos", "ningunos", "muchos", "pocos",
        "tantos", "cuantos", "nuestros", "vuestros", "mismos", "varios", "ambos",
    )
    private val FEMININE_PLURAL = setOf(
        "las", "unas", "estas", "esas", "aquellas", "otras", "todas", "algunas", "ningunas", "muchas", "pocas",
        "tantas", "cuantas", "nuestras", "vuestras", "mismas", "varias", "ambas",
    )
    private val NEUTRAL_SINGULAR = setOf("mi", "tu", "su", "cada", "cualquier")
    private val NEUTRAL_PLURAL = setOf(
        "mis", "tus", "sus", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve", "diez",
    )

    private val PREPOSITIONS = setOf(
        "a", "ante", "bajo", "con", "contra", "de", "desde", "durante", "en", "entre", "hacia", "hasta",
        "mediante", "para", "por", "según", "sin", "sobre", "tras", "versus", "vía",
    )

    /** Los pronombres átonos que no son también artículo: «lo», «la», «los» y «las» van con los determinantes. */
    private val CLITICS = setOf("me", "te", "se", "nos", "os", "le", "les")

    /**
     * Los adverbios que casi siempre llevan un verbo detrás («no corre», «ya sabe», «nunca vuelve»): la
     * pista de verbo más corriente del español después de los pronombres átonos (G915).
     */
    private val VERB_ADVERBS = setOf("no", "ya", "nunca", "siempre", "jamás")

    private val DEGREE_ADVERBS = setOf("muy", "tan", "más", "menos", "bastante", "demasiado", "casi", "medio")

    /**
     * Lo que no dice nada de lo que viene detrás: las conjunciones y el «lo» neutro, que lo mismo lleva un
     * verbo que un adjetivo.
     */
    private val SILENT = setOf(
        "lo", "que", "y", "e", "ni", "o", "u", "pero", "mas", "sino", "porque", "pues", "aunque", "si", "como",
        "cuando", "mientras", "conque",
    )

    /** La clase de hueco que deja [left], el token anterior en la frase (null al empezarla). */
    fun kindOf(
        left: Token?,
        source: String,
    ): SlotKind {
        if (left == null || left.kind != Token.Kind.WORD) return SlotKind.FREE
        val word = source.substring(left.start, left.end).lowercase()
        return when {
            agreementOf(word) != null || word in PREPOSITIONS -> SlotKind.NOMINAL
            word in CLITICS || word in VERB_ADVERBS -> SlotKind.VERBAL
            word in DEGREE_ADVERBS -> SlotKind.DEGREE
            word in SILENT || left.isFunctionWord -> SlotKind.FREE
            else -> SlotKind.AFTER_CONTENT
        }
    }

    /** Lo que exige [left] si es un determinante; null si no lo es. */
    fun agreementOf(
        left: Token?,
        source: String,
    ): DeterminerAgreement? {
        if (left == null || left.kind != Token.Kind.WORD) return null
        return agreementOf(source.substring(left.start, left.end).lowercase())
    }

    private fun agreementOf(word: String): DeterminerAgreement? = when (word) {
        in MASCULINE_SINGULAR -> DeterminerAgreement('m', plural = false)
        in FEMININE_SINGULAR -> DeterminerAgreement('f', plural = false)
        in MASCULINE_PLURAL -> DeterminerAgreement('m', plural = true)
        in FEMININE_PLURAL -> DeterminerAgreement('f', plural = true)
        in NEUTRAL_SINGULAR -> DeterminerAgreement(null, plural = false)
        in NEUTRAL_PLURAL -> DeterminerAgreement(null, plural = true)
        else -> null
    }

    /** La clase de palabra que pide un hueco de [kind], si pide alguna. */
    fun categoryFor(kind: SlotKind): WordCategory = when (kind) {
        SlotKind.NOMINAL -> WordCategory.NOUN
        SlotKind.VERBAL -> WordCategory.VERB
        SlotKind.DEGREE -> WordCategory.MODIFIER
        SlotKind.AFTER_CONTENT, SlotKind.FREE -> WordCategory.UNKNOWN
    }
}
