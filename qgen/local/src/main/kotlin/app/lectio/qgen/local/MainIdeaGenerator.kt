package app.lectio.qgen.local

import app.lectio.core.model.QuestionType
import app.lectio.qgen.api.GeneratedQuestion
import kotlin.math.abs

/**
 * **5. Idea principal por centralidad** (MAIN_IDEA, docs/06 §3.1).
 *
 * TextRank sobre las frases del segmento ([Centrality]): un grafo cuyas aristas son el solapamiento
 * léxico ponderado por frecuencia inversa. La frase más central es la respuesta; los distractores son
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

    fun generate(
        draft: Draft,
        count: Int,
    ): List<GeneratedQuestion> {
        val usable = draft.sentences.filter { it.wordCount >= MIN_WORDS }
        if (usable.size < MIN_SENTENCES || count <= 0) return emptyList()

        val ranked = usable.zip(Centrality.scores(draft, usable)).sortedByDescending { it.second }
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
}
