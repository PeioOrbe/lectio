package app.lectio.qgen.local

import kotlin.math.abs
import kotlin.math.ln

/**
 * La centralidad de las frases de un trozo: TextRank sobre un grafo cuyas aristas son el solapamiento
 * léxico entre dos frases, ponderado por frecuencia inversa (docs/06 §3.1, punto 5). Era la cuenta privada
 * de [MainIdeaGenerator]; desde el 23-10-2026 (G912) la comparten el cloze y la frase alterada, que
 * preguntan primero por las frases más centrales —las que más vocabulario comparten con el resto del
 * trozo, que suelen ser las que llevan lo que el trozo dice— y no por una cualquiera.
 *
 * Es lo mejor que se puede hacer a máquina y sin modelo, y no es la importancia: una frase central es la
 * que más se parece a las demás, que a menudo coincide con la que importa y a veces no. Por eso el tipo
 * que la usa como respuesta sigue siendo calidad C y «B con reservas» en docs/06 §6.
 */
internal object Centrality {
    private const val DAMPING = 0.85
    private const val ITERATIONS = 30

    /** Por debajo de esto dos dobles son el mismo número con otro redondeo. */
    private const val EPSILON = 1e-9

    /**
     * La puntuación de cada frase de [sentences], en su orden. El peso de una arista es el solapamiento de
     * palabras de contenido entre dos frases, cada palabra ponderada por el logaritmo inverso de cuántas
     * frases la contienen: sin eso, la palabra del título aparece en todas y todas las aristas pesan lo
     * mismo. Con una sola frase, o sin ninguna, no hay grafo: todas valen lo mismo.
     */
    fun scores(
        draft: Draft,
        sentences: List<Sentence>,
    ): List<Double> {
        val n = sentences.size
        if (n == 0) return emptyList()
        val words = sentences.map { it.contentWords(draft.source).toSet() }
        val idf = inverseFrequency(words)

        val weights = Array(n) { i -> DoubleArray(n) { j -> if (i == j) 0.0 else overlap(words[i], words[j], idf) } }
        val outgoing = DoubleArray(n) { i -> weights[i].sum() }

        var score = DoubleArray(n) { 1.0 / n }
        repeat(ITERATIONS) {
            val next = DoubleArray(n) { i ->
                val incoming = (0 until n).sumOf { j ->
                    if (outgoing[j] == 0.0) 0.0 else weights[j][i] / outgoing[j] * score[j]
                }
                (1 - DAMPING) / n + DAMPING * incoming
            }
            score = next
        }
        return score.toList()
    }

    private fun inverseFrequency(words: List<Set<String>>): Map<String, Double> {
        val documents = words.size.toDouble()
        return words.flatten().groupingBy { it }.eachCount()
            .mapValues { (_, count) -> ln(documents / count) + 1.0 }
    }

    private fun overlap(
        a: Set<String>,
        b: Set<String>,
        idf: Map<String, Double>,
    ): Double {
        val shared = a.intersect(b).sumOf { idf[it] ?: 1.0 }
        // Normalizar por el tamaño evita que las frases largas ganen por ser largas.
        val size = ln(a.size + 1.0) + ln(b.size + 1.0)
        return if (abs(size) < EPSILON) 0.0 else shared / size
    }
}
