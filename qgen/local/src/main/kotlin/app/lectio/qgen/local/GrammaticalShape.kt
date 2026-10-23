package app.lectio.qgen.local

/**
 * La **forma gramatical** de una palabra, leída en su terminación (docs/06 §3.1, G920). Es lo que un lector
 * ve de un distractor antes de pensar en lo que significa: si es plural, si acaba en *-a* o en *-o*, si es
 * un infinitivo, un participio, un adverbio en *-mente* o un pretérito. Un cloze cuyas cuatro opciones no
 * comparten la forma se responde por la forma —«la ___ pequeña» con «casa», «correr», «hablaba» y
 * «rápidamente» se contesta sin haber leído nada—, así que los distractores se eligen con la misma forma
 * que la palabra oculta.
 *
 * No es un analizador morfológico: dos palabras con la misma etiqueta pueden ser de clases distintas
 * («lugar» y «hablar», las dos infinitivo; «vida» y «salida», las dos *-ida*), y una terminación irregular
 * cae en la casilla de su última letra («tendría» va con los imperfectos en *-ía*). Da igual: la etiqueta
 * no se enseña ni clasifica nada; solo **empareja**, y dos palabras que acaban igual se parecen a la vista
 * aunque el diccionario las separe. Qué clase de palabra cabe en el hueco lo mira [SlotContext], por lo
 * que la palabra tiene a su izquierda en el texto.
 *
 * Las terminaciones con nombre 🟦 son las que marcan clase o tiempo en español sin ambigüedad grave; las
 * que son la misma cosa a la vista llevan la misma etiqueta («hermoso» y «activo», «hablar» y «comer»,
 * «nación» y «decisión»). Los **numerales escritos con letras** son una forma propia ([NUMERAL], G924):
 * «de ___ mil millones» con «cuatro», «tipo», «físico» y «embargo» se contesta sin leer, así que un hueco
 * numeral solo recibe numerales. Un infinitivo o un gerundio con pronombre pegado («alimentarse»,
 * «siéndolo») es el verbo que es, y no una palabra en *-e* o en *-o*. Lo que no casa con nada lleva la
 * etiqueta de su plural (*-os*, *-as*, *-es*) o de su última letra.
 */
internal object GrammaticalShape {
    /** Un stem más corto que esto no es una terminación: «dado» no es *-ado*. */
    private const val MIN_STEM = 2

    /** Con menos letras, una *-s* final no es un plural: «mes», «gas». */
    private const val MIN_PLURAL_LENGTH = 4

    /** La etiqueta de los numerales escritos con letras: solo se parecen entre sí. */
    const val NUMERAL = "NUM"

    private val NUMERALS: Set<String> = setOf(
        "uno", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve", "diez", "once", "doce",
        "trece", "catorce", "quince", "dieciséis", "diecisiete", "dieciocho", "diecinueve", "veinte",
        "veintiuno", "veintiún", "veintidós", "veintitrés", "veinticuatro", "veinticinco", "veintiséis",
        "veintisiete", "veintiocho", "veintinueve", "treinta", "cuarenta", "cincuenta", "sesenta", "setenta",
        "ochenta", "noventa", "cien", "ciento", "doscientos", "doscientas", "trescientos", "trescientas",
        "cuatrocientos", "cuatrocientas", "quinientos", "quinientas", "seiscientos", "seiscientas",
        "setecientos", "setecientas", "ochocientos", "ochocientas", "novecientos", "novecientas", "mil",
        "miles", "millón", "millones", "millar", "millares", "docena", "docenas", "decena", "decenas",
        "centenar", "centenares", "veintena", "treintena", "centena", "centenas",
    )

    /**
     * Los pronombres que un infinitivo lleva pegados sin dejar de verse como infinitivo. Sin «la», «las»,
     * «me» ni «te», que harían infinitivo de «perla», «charla» o «parte».
     */
    private val INFINITIVE_CLITICS = listOf("se", "lo", "los", "le", "les", "nos")

    /** Los de un gerundio: con la tilde del gerundio delante, ninguno se confunde con otra cosa. */
    private val GERUND_CLITICS = listOf("se", "lo", "la", "los", "las", "le", "les", "me", "te", "nos")

    /** Una terminación con nombre: con qué acaba, su etiqueta y cuántas letras de stem pide delante. */
    private class Named(
        val suffix: String,
        val label: String,
        val minStem: Int = MIN_STEM,
    )

    /**
     * Las terminaciones con nombre y su etiqueta, en el orden en que se prueban: dentro de cada familia la
     * más larga primero, y los tiempos del condicional y del pretérito antes que el imperfecto, con el que
     * comparten final («comería» es condicional, no *-ía*). Un gerundio con pronombre no pide stem: con su
     * tilde no se confunde con nada, y «siéndolo» o «yéndose» no lo tienen.
     */
    private val SUFFIXES: List<Named> = buildList {
        fun add(
            suffix: String,
            label: String,
            minStem: Int = MIN_STEM,
        ) = add(Named(suffix, label, minStem))
        add("mente", "ADV")
        for (base in listOf("ándo", "iéndo", "yéndo")) for (clitic in GERUND_CLITICS) add(base + clitic, "GER", 0)
        for (suffix in listOf("iendo", "yendo", "ando")) add(suffix, "GER")
        for (suffix in listOf("ciones", "siones")) add(suffix, "N_ION_PL")
        for (suffix in listOf("ción", "sión")) add(suffix, "N_ION")
        for (suffix in listOf("dades", "tades", "tudes")) add(suffix, "N_DAD_PL")
        for (suffix in listOf("dad", "tad", "tud")) add(suffix, "N_DAD")
        add("mientos", "N_MIENTO_PL")
        add("miento", "N_MIENTO")
        for (suffix in listOf("arían", "erían", "irían")) add(suffix, "COND_PL")
        for (suffix in listOf("aría", "ería", "iría")) add(suffix, "COND")
        for (suffix in listOf("arán", "erán", "irán")) add(suffix, "FUT_PL")
        for (suffix in listOf("ará", "erá", "irá")) add(suffix, "FUT")
        for (suffix in listOf("ieron", "aron")) add(suffix, "PRET_PL")
        for (suffix in listOf("ió", "ó")) add(suffix, "PRET")
        for (suffix in listOf("aban", "ían")) add(suffix, "IMPF_PL")
        for (suffix in listOf("abas", "ías")) add(suffix, "IMPF_2")
        for (suffix in listOf("aba", "ía")) add(suffix, "IMPF")
        for (suffix in listOf("ados", "idos")) add(suffix, "PART_OS")
        for (suffix in listOf("adas", "idas")) add(suffix, "PART_AS")
        for (suffix in listOf("ado", "ido")) add(suffix, "PART_O")
        for (suffix in listOf("ada", "ida")) add(suffix, "PART_A")
        for (suffix in listOf("osos", "ivos")) add(suffix, "ADJ_OS")
        for (suffix in listOf("osas", "ivas")) add(suffix, "ADJ_AS")
        for (suffix in listOf("oso", "ivo")) add(suffix, "ADJ_O")
        for (suffix in listOf("osa", "iva")) add(suffix, "ADJ_A")
        for (suffix in listOf("ables", "ibles")) add(suffix, "ADJ_ES")
        for (suffix in listOf("able", "ible")) add(suffix, "ADJ_E")
        add("ismos", "ISMO_PL")
        add("istas", "ISTA_PL")
        add("ismo", "ISMO")
        add("ista", "ISTA")
        add("ales", "AL_PL")
        add("al", "AL")
        add("ones", "ON_PL")
        add("ón", "ON")
        for (base in listOf("ar", "er", "ir")) for (clitic in INFINITIVE_CLITICS) add(base + clitic, "INF")
        for (suffix in listOf("ar", "er", "ir")) add(suffix, "INF")
    }

    private val PLURAL_TAILS = setOf("os", "as", "es")

    /** Las últimas letras que hacen casilla propia; cualquier otra va a [OTHER]. */
    private const val FINAL_LETTERS = "oaenrldzsáéíóú"

    private const val OTHER = "-?"

    /**
     * La etiqueta de [word]: un numeral, una terminación con nombre, un plural (`-os`, `-as`, `-es`) o su
     * última letra (`-a`).
     */
    fun of(word: String): String {
        val lower = word.lowercase()
        val named = if (lower in NUMERALS) {
            NUMERAL
        } else {
            SUFFIXES.firstOrNull { lower.length >= it.suffix.length + it.minStem && lower.endsWith(it.suffix) }?.label
        }
        val plural = lower.takeLast(2).takeIf { lower.length >= MIN_PLURAL_LENGTH && it in PLURAL_TAILS }
        val last = lower.lastOrNull()?.takeIf { it in FINAL_LETTERS }
        return named ?: plural?.let { "-$it" } ?: last?.let { "-$it" } ?: OTHER
    }
}
