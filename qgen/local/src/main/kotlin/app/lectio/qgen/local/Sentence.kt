package app.lectio.qgen.local

import app.lectio.engine.tokenizer.Token
import kotlin.random.Random

/**
 * Una frase del trozo, con sus offsets **al cuerpo del trozo** —la cadena `source` que recibe cada
 * generador, que es `texto.substring(segment.charStart, segment.charEnd)` sin `trim`— y **no** al
 * documento entero. Los offsets no son un adorno: son lo que se guarda en
 * `sourceCharStart`/`sourceCharEnd` y lo que permite a la pantalla de corrección enseñar dónde
 * estaba la respuesta (docs/06 §2.2), así que quien los lea tiene que recortar sobre ese mismo
 * cuerpo (`GeneratedQuestion.sourceCharStart`).
 */
data class Sentence(
    val index: Int,
    val start: Int,
    val end: Int,
    val paragraph: Int,
    val tokens: List<Token>,
) {
    /**
     * De la primera letra a la última, sin el punto final ni los signos que el escáner separó. Es
     * lo que va a `sourceCharStart`/`sourceCharEnd`, y es siempre un intervalo válido de [source],
     * el cuerpo del trozo.
     */
    fun text(source: String): String = source.substring(start, end).trim()

    /** Con sus signos, para leerla dentro de una opción: aquí sí hace falta el punto y la raya. */
    fun display(source: String): String = tokens.joinToString(" ") { it.display(source) }.trim()

    /** Las palabras de contenido en minúsculas: sustantivos, verbos y adjetivos, sin las de función. */
    fun contentWords(source: String): List<String> = tokens
        .filter { it.kind == Token.Kind.WORD && !it.isFunctionWord }
        .map { source.substring(it.start, it.end).lowercase() }

    val wordCount: Int get() = tokens.count { it.isWord }
}

/**
 * Corta el texto en frases a partir de los tokens. Se apoya en `Token.isSentenceEnd`, que ya sabe
 * de abreviaturas y de números con punto (docs/04 §1): rehacerlo aquí con una expresión regular
 * daría «Sr.» y «3.1» como final de frase, y la mitad de los ítems saldrían partidos.
 *
 * Los saltos de párrafo cierran frase aunque no lleven punto: un título no lo lleva y no por eso
 * se une al párrafo siguiente.
 */
fun sentencesOf(tokens: List<Token>): List<Sentence> {
    val sentences = mutableListOf<Sentence>()
    var current = mutableListOf<Token>()
    var paragraph = 0

    fun close() {
        val words = current.filter { it.kind != Token.Kind.PARAGRAPH_BREAK }
        if (words.isNotEmpty()) {
            sentences += Sentence(
                index = sentences.size,
                start = words.first().start,
                end = words.last().end,
                paragraph = paragraph,
                tokens = words,
            )
        }
        current = mutableListOf()
    }

    for (token in tokens) {
        if (token.kind == Token.Kind.PARAGRAPH_BREAK) {
            close()
            paragraph++
            continue
        }
        current += token
        if (token.isSentenceEnd) close()
    }
    close()
    return sentences
}

/**
 * Lo que comparten los seis generadores de docs/06 §3.1: el trozo, sus frases ya cortadas, cuántas
 * opciones lleva cada ítem y el sorteo.
 *
 * Es un tipo y no seis parámetros sueltos porque el sorteo viaja con el resto: cada generador
 * recibe **su** [random], derivado de la semilla de la sesión, y así añadir un generador no
 * cambia los ítems que sacaron los demás.
 */
internal data class Draft(
    val source: String,
    val sentences: List<Sentence>,
    val optionCount: Int,
    val random: Random,
    /**
     * Nombres propios del documento que **no** están en este trozo, para los señuelos de §3.1
     * punto 4. Solo los usa `DecoyDetailGenerator`; los demás lo ignoran.
     */
    val outsideNames: List<String> = emptyList(),
) {
    /** Distractores por ítem: uno menos que opciones, porque una de ellas es la correcta. */
    val distractorCount: Int get() = optionCount - 1

    /**
     * La centralidad de cada frase ([Centrality]), por su índice en [sentences]: con ella el cloze y la
     * frase alterada preguntan primero por las frases que llevan el grueso de lo que el trozo dice (G922).
     * Se calcula una vez por borrador, la primera vez que alguien la pide.
     */
    val centrality: List<Double> by lazy { Centrality.scores(this, sentences) }

    /**
     * [candidates] de la más central a la menos; los empates, en el orden que decida [random], para que
     * dos frases igual de centrales no salgan siempre en el orden del texto.
     */
    fun byCentrality(candidates: List<Sentence>): List<Sentence> =
        candidates.shuffled(random).sortedByDescending { centrality[it.index] }

    fun textOf(sentence: Sentence): String = sentence.text(source)

    fun displayOf(sentence: Sentence): String = sentence.display(source)

    fun coreOf(token: Token): String = source.substring(token.start, token.end)
}
