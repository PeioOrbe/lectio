package app.lectio.qgen.local

import app.lectio.core.model.QuestionType
import app.lectio.engine.tokenizer.Token
import app.lectio.qgen.api.GeneratedQuestion
import kotlin.random.Random

/**
 * **2. Verificación de frase alterada** (LITERAL, docs/06 §3.1).
 *
 * Se toma una frase del texto y se generan tres versiones con **una sola operación cada una**. El
 * lector elige la que aparecía tal cual. Es el generador más robusto de los seis porque la
 * alteración es controlada y mínima: las cuatro opciones tienen casi la misma longitud y la misma
 * sintaxis, así que no hay nada que responder por la forma.
 *
 * Con solo las cuatro operaciones de docs/06 §3.1 el tipo faltaba en la mayoría de los trozos —hacen falta
 * tres distintas en la misma frase, y pocas frases traen cifra, «no», nombre propio y conector a la vez—.
 * Desde el 23-10-2026 (G929) hay una quinta: cambiar una palabra de contenido por otra del texto con su
 * misma forma y su misma clase, la que el cloze daría como distractor; va detrás de las cuatro, y solo
 * entra si hacen falta.
 */
internal object AlteredSentenceGenerator {

    /** El enunciado es siempre el mismo: lo que se compara son las cuatro opciones. */
    const val STEM = "¿Cuál de estas frases aparecía en el texto exactamente así?"

    /** Ni tan corta que la alteración salte a la vista ni tan larga que no se pueda comparar. */
    private const val MIN_WORDS = 8
    private const val MAX_WORDS = 28

    /** Dos letras o menos no es un nombre propio: es una inicial o una sigla partida. */
    private const val MIN_NAME_LENGTH = 2

    fun generate(
        draft: Draft,
        count: Int,
    ): List<GeneratedQuestion> {
        val entities = properNounsOf(draft)
        val vocabulary = ClozeVocabulary.of(draft)
        // las frases más centrales primero (G922): el ítem literal pregunta por lo que el trozo dice, no por
        // una frase cualquiera; los empates y el resto del sorteo, con la semilla
        return draft.byCentrality(draft.sentences.filter { it.wordCount in MIN_WORDS..MAX_WORDS })
            .mapNotNull { one(draft, it, entities, vocabulary) }
            .take(count)
    }

    private fun one(
        draft: Draft,
        sentence: Sentence,
        entities: List<String>,
        vocabulary: ClozeVocabulary,
    ): GeneratedQuestion? {
        val original = draft.displayOf(sentence)
        val altered = Alterations.all(draft, sentence, entities, vocabulary)
            .mapNotNull { it.apply(original) }
            .filter { it != original }
            .distinct()
        if (altered.size < draft.distractorCount) return null

        val kept = altered.take(draft.distractorCount)
        val (options, correctIndex) = Distractors.arrange(original, kept, draft.random)
        return GeneratedQuestion(
            type = QuestionType.LITERAL,
            stem = STEM,
            options = options,
            correctIndex = correctIndex,
            sourceCharStart = sentence.start,
            sourceCharEnd = sentence.end,
        )
    }

    /** Palabras que empiezan por mayúscula sin estar al principio de frase: nombres propios. */
    private fun properNounsOf(draft: Draft): List<String> = draft.sentences
        .flatMap { it.tokens }
        .filter { it.kind == Token.Kind.WORD && !it.isSentenceStart && it.length > MIN_NAME_LENGTH }
        .map { draft.coreOf(it) }
        .filter { it.first().isUpperCase() }
        .distinct()
}

/**
 * Las cuatro operaciones de docs/06 §3.1: invertir una cifra, negar el verbo, cambiar la entidad e
 * invertir un conector causal; y, detrás, la quinta de G929, cambiar una palabra de contenido. Cada una
 * devuelve `null` cuando la frase no le da material, y un ítem necesita tres distintas.
 */
internal fun interface Alteration {
    fun apply(sentence: String): String?
}

internal object Alterations {

    /**
     * Parejas que se intercambian sin romper la frase. Son **antónimos de relación**, no de
     * significado: cambian lo que la frase afirma dejando la sintaxis intacta, que es justo lo que
     * pide una alteración de una sola operación.
     */
    private val OPPOSITES = listOf(
        "porque" to "aunque",
        "así que" to "a pesar de ello",
        "antes" to "después",
        "siempre" to "nunca",
        "mayor" to "menor",
        "más" to "menos",
        "aumenta" to "disminuye",
        "sube" to "baja",
        "primero" to "último",
        "todos" to "algunos",
    )

    /** Cuántas palabras de contenido se cambian, como mucho, en una misma frase. */
    private const val MAX_CONTENT_SWAPS = 2

    fun all(
        draft: Draft,
        sentence: Sentence,
        entities: List<String>,
        vocabulary: ClozeVocabulary,
    ): List<Alteration> = listOf(
        digitSwap(draft.random),
        negation(),
        entitySwap(draft, sentence, entities),
        connectorSwap(draft.random),
    ) + contentSwaps(draft, sentence, vocabulary)

    /**
     * Cambia una palabra de contenido por otra del texto con su misma forma y su misma clase, la que el
     * cloze daría como distractor (G929): «los granos se apoyan unos en otros» → «los pozos se apoyan unos
     * en otros». Una por cada una de las palabras que el cloze preferiría como hueco, hasta
     * [MAX_CONTENT_SWAPS]. Va detrás de las cuatro operaciones de docs/06 §3.1, que son mínimas y
     * controladas, y solo entra si hacen falta; con ella casi cualquier frase da las tres que pide un ítem.
     */
    private fun contentSwaps(
        draft: Draft,
        sentence: Sentence,
        vocabulary: ClozeVocabulary,
    ): List<Alteration> = ClozeGenerator.targetsOf(draft, sentence, vocabulary).take(MAX_CONTENT_SWAPS).map { target ->
        Alteration { text ->
            ClozeGenerator.substitutesFor(draft, sentence, target, vocabulary, count = 1)
                ?.firstOrNull()
                ?.let { substitute -> wordRegex(draft.coreOf(target)).replaceFirst(text, substitute) }
        }
    }

    /**
     * Invierte dos cifras contiguas de un número. Mantiene el orden de magnitud, que es lo que
     * hace que el señuelo no cante: «1.987» frente a «1.897», no frente a «45».
     */
    private fun digitSwap(random: Random) = Alteration { sentence ->
        val digits = sentence.withIndex().filter { it.value.isDigit() }.map { it.index }
        val pairs = digits.zipWithNext().filter { (a, b) -> b == a + 1 && sentence[a] != sentence[b] }
        val (i, j) = pairs.randomOrNull(random) ?: return@Alteration null
        StringBuilder(sentence).also {
            it[i] = sentence[j]
            it[j] = sentence[i]
        }.toString()
    }

    /**
     * Niega o quita la negación. Sin análisis morfológico no se sabe cuál es el verbo, así que se
     * opera sobre el «no» que ya está: **quitarlo es tan válido como ponerlo** y no se arriesga a
     * generar una frase agramatical, que delataría la opción sin haber leído el texto.
     */
    private fun negation() = Alteration { sentence ->
        val withoutNo = Regex("(?<=\\s)no\\s", RegexOption.IGNORE_CASE).replaceFirst(sentence, "")
        if (withoutNo != sentence) withoutNo else null
    }

    /** Cambia un nombre propio por otro del mismo texto: persona con persona, lugar con lugar. */
    private fun entitySwap(
        draft: Draft,
        sentence: Sentence,
        entities: List<String>,
    ) = Alteration { text ->
        val target = sentence.tokens
            .filter { it.kind == Token.Kind.WORD && !it.isSentenceStart }
            .map { draft.coreOf(it) }
            .filter { it.first().isUpperCase() }
            .randomOrNull(draft.random)
        val replacement = entities
            .filter { it != target && Distractors.fitsLength(target.orEmpty(), it) }
            .randomOrNull(draft.random)
        if (target == null || replacement == null) null else text.replaceFirst(target, replacement)
    }

    /** Invierte un conector: la frase sigue leyéndose bien pero afirma lo contrario. */
    private fun connectorSwap(random: Random) = Alteration { sentence ->
        val applicable = OPPOSITES.flatMap { (a, b) -> listOf(a to b, b to a) }
            .filter { (from, _) -> sentence.contains(wordRegex(from)) }
        val (from, to) = applicable.randomOrNull(random) ?: return@Alteration null
        wordRegex(from).replaceFirst(sentence, to)
    }

    /** Frontera de palabra que entiende las tildes y la ñ, que `\b` no separa bien en español. */
    private fun wordRegex(word: String) = Regex(
        "(?<![\\p{L}])" + Regex.escape(word) + "(?![\\p{L}])",
        RegexOption.IGNORE_CASE,
    )
}
