package app.lectio.qgen.local

import app.lectio.core.model.QuestionType
import app.lectio.engine.tokenizer.Token
import app.lectio.qgen.api.GeneratedQuestion

/**
 * **1. Cloze de palabra de contenido** (DETAIL, docs/06 §3.1).
 *
 * Se oculta un sustantivo, verbo o adjetivo relevante y se piden cuatro opciones. Lo único
 * delicado son los distractores: si no comparten longitud y clase de frecuencia, el hueco se
 * rellena por la forma de la palabra y no por lo que dice la frase.
 */
internal object ClozeGenerator {

    /** El hueco. Siete guiones bajos: con menos parece un error de maquetación. */
    const val BLANK = "_______"

    /** Por debajo de esto la frase no da contexto suficiente para deducir nada. */
    private const val MIN_SENTENCE_WORDS = 8

    /** Una palabra de tres letras o menos no discrimina: casi cualquier distractor le vale. */
    private const val MIN_WORD_LENGTH = 4

    fun generate(
        draft: Draft,
        count: Int,
    ): List<GeneratedQuestion> {
        val rarity = vocabularyOf(draft).associate { draft.coreOf(it) to it.isRare }
        val pool = rarity.keys.toList()

        return draft.sentences
            .filter { it.wordCount >= MIN_SENTENCE_WORDS }
            .shuffled(draft.random)
            .mapNotNull { one(draft, it, pool, rarity) }
            .distinctBy { it.correct.lowercase() }
            .take(count)
    }

    /** Las palabras de contenido del trozo: es de donde salen los distractores. */
    private fun vocabularyOf(draft: Draft): List<Token> = draft.sentences
        .flatMap { it.tokens }
        .filter { it.kind == Token.Kind.WORD && !it.isFunctionWord && it.length >= MIN_WORD_LENGTH }
        .distinctBy { draft.coreOf(it).lowercase() }

    private fun one(
        draft: Draft,
        sentence: Sentence,
        pool: List<String>,
        rarity: Map<String, Boolean>,
    ): GeneratedQuestion? = pickTarget(draft, sentence)?.let { target ->
        val correct = draft.coreOf(target)
        val distractors = Distractors.choose(
            correct = correct,
            pool = pool,
            count = draft.distractorCount,
            random = draft.random,
            // Misma clase de frecuencia: una palabra rara entre tres corrientes se elige sola.
            sameRarity = { rarity[it] == rarity[correct] },
        )
        if (distractors.size < draft.distractorCount) {
            null
        } else {
            val (options, correctIndex) = Distractors.arrange(correct, distractors, draft.random)
            GeneratedQuestion(
                type = QuestionType.DETAIL,
                stem = stemWithBlank(draft, sentence, target),
                options = options,
                correctIndex = correctIndex,
                sourceCharStart = target.start,
                sourceCharEnd = target.end,
            )
        }
    }

    /**
     * Una palabra de contenido que **aparezca una sola vez en la frase**: si se repite, el hueco
     * se rellena copiando la otra aparición y el ítem no mide nada.
     */
    private fun pickTarget(
        draft: Draft,
        sentence: Sentence,
    ): Token? {
        val counts = sentence.tokens.groupingBy { draft.coreOf(it).lowercase() }.eachCount()
        return sentence.tokens
            .filter { it.kind == Token.Kind.WORD && !it.isFunctionWord && it.length >= MIN_WORD_LENGTH }
            .filter { counts[draft.coreOf(it).lowercase()] == 1 }
            .shuffled(draft.random)
            .firstOrNull()
    }

    /**
     * La frase con el hueco. Se sustituye **por offset y no por texto**: un `replace` de «casa»
     * también vaciaría «casas», y el enunciado saldría con dos huecos y una sola respuesta.
     */
    private fun stemWithBlank(
        draft: Draft,
        sentence: Sentence,
        target: Token,
    ): String = sentence.tokens.joinToString(" ") { token ->
        if (token === target) token.leadingPunct + BLANK + token.trailingPunct else token.display(draft.source)
    }.trim()
}
