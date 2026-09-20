package app.lectio.qgen.local

import app.lectio.core.model.QuestionType
import app.lectio.qgen.api.GeneratedQuestion
import kotlin.math.abs
import kotlin.math.ln

/**
 * **5. Idea principal por centralidad** (MAIN_IDEA, docs/06 §3.1).
 *
 * TextRank sobre las frases del segmento: un grafo cuyas aristas son el solapamiento léxico
 * ponderado por frecuencia inversa. La frase más central es la respuesta; los distractores son
 * frases centrales de **otros párrafos** —plausibles pero no principales— o una periférica del
 * mismo párrafo.
 *
 * **Es el tipo más frágil de los seis y el documento lo dice.** La centralidad léxica no es la
 * idea principal: es la frase que más vocabulario comparte con las demás, que a menudo coincide y
 * a veces no. Por eso este generador es calidad C y por eso `docs/06` §6 lo marca como «B con
 * reservas» en la tabla de cobertura. Un ítem suyo no vale para una línea base ni para un
 * experimento, igual que ninguno de los generados.
 */
internal object MainIdeaGenerator {

    const val STEM = "¿Cuál de estas frases resume mejor la idea principal del fragmento?"

    /** Con menos frases no hay grafo que valga: la centralidad sería un empate. */
    private const val MIN_SENTENCES = 6

    /** Una frase de menos palabras no resume nada, por central que sea. */
    private const val MIN_WORDS = 6

    private const val DAMPING = 0.85
    private const val ITERATIONS = 30

    /** Por debajo de esto dos dobles son el mismo número con otro redondeo. */
    private const val EPSILON = 1e-9

    fun generate(
        draft: Draft,
        count: Int,
    ): List<GeneratedQuestion> {
        val usable = draft.sentences.filter { it.wordCount >= MIN_WORDS }
        if (usable.size < MIN_SENTENCES || count <= 0) return emptyList()

        val ranked = usable.zip(textRank(draft, usable)).sortedByDescending { it.second }
        val best = ranked.first().first
        val correct = draft.displayOf(best)

        val distractors = distractorsFor(draft, best, ranked.drop(1).map { it.first })
        val enough = distractors.size >= draft.distractorCount
        return if (enough) listOf(itemOf(draft, correct, distractors)) else emptyList()
    }

    private fun itemOf(
        draft: Draft,
        correct: String,
        distractors: List<String>,
    ): GeneratedQuestion {
        val (options, correctIndex) = Distractors.arrange(correct, distractors, draft.random)
        return GeneratedQuestion(
            type = QuestionType.MAIN_IDEA,
            stem = STEM,
            options = options,
            correctIndex = correctIndex,
            // docs/06 §2.2: una idea principal no está en un sitio del texto, está en todo él.
            sourceCharStart = null,
            sourceCharEnd = null,
        )
    }

    /**
     * Distractores **primero de otros párrafos** —plausibles pero no principales— y, si no hay
     * bastantes, las menos centrales del mismo, que es la segunda opción que da el documento.
     * Dentro de cada grupo van las de longitud más parecida a la correcta.
     *
     * La longitud **ordena pero no filtra**, y la diferencia importa: con un filtro estricto, un
     * trozo de frases desiguales se quedaba sin idea principal siempre. Aquí se acercan lo que se
     * puede y decide `QuestionQualityGate`, que es quien tiene el umbral de docs/06 §3.3. Si aun
     * así la correcta destaca, el ítem se cae y el conjunto declara que falta el tipo, que es
     * mejor que enseñar una pregunta que se responde eligiendo la frase más larga.
     */
    private fun distractorsFor(
        draft: Draft,
        best: Sentence,
        rest: List<Sentence>,
    ): List<String> {
        val correct = draft.displayOf(best)
        val closest = compareBy<Sentence> { abs(draft.displayOf(it).length - correct.length) }
        val (elsewhere, sameParagraph) = rest.partition { it.paragraph != best.paragraph }
        return (elsewhere.sortedWith(closest) + sameParagraph.sortedWith(closest))
            .map { draft.displayOf(it) }
            .distinct()
            .take(draft.distractorCount)
    }

    /**
     * TextRank. El peso de una arista es el solapamiento de palabras de contenido entre dos
     * frases, cada palabra ponderada por el logaritmo inverso de cuántas frases la contienen: sin
     * eso, la palabra del título aparece en todas y todas las aristas pesan lo mismo.
     */
    private fun textRank(
        draft: Draft,
        sentences: List<Sentence>,
    ): List<Double> {
        val words = sentences.map { it.contentWords(draft.source).toSet() }
        val idf = inverseFrequency(words)
        val n = sentences.size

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
