package app.lectio.qgen.local

import app.lectio.core.model.QuestionType
import app.lectio.engine.tokenizer.Token
import app.lectio.qgen.api.GeneratedQuestion

/**
 * **1. Cloze de palabra de contenido** (DETAIL, docs/06 §3.1).
 *
 * Se oculta un sustantivo, verbo o adjetivo relevante y se piden cuatro opciones. Lo único delicado son
 * los distractores: si no comparten longitud y clase de frecuencia, el hueco se rellena por la forma de la
 * palabra y no por lo que dice la frase. Y no basta con eso (23-10-2026, G920–G922): con «la ___ pequeña»
 * y las opciones «casa», «correr», «hablaba» y «rápidamente», o con un hueco de adjetivo y tres nombres
 * que no caben ahí, se acierta sin haber leído. Desde entonces los distractores comparten con la palabra
 * oculta **la forma gramatical** —su terminación, [GrammaticalShape]— y **la clase de palabra que el texto
 * deja adivinar** por dónde aparece cada una —tras determinante, tras pronombre átono, tras «muy»;
 * [SlotContext]—, con la concordancia del determinante cuando el hueco lo lleva. Si el trozo no da tres
 * así, el hueco no se pregunta: es preferible un cloze menos que uno que se responde por la forma.
 *
 * Y se pregunta por lo que importa, no por lo que toca: primero las frases **más centrales** del trozo
 * ([Centrality]) y, dentro de cada una, antes las palabras que vuelven en otras frases —las del tema— y
 * las raras que las corrientes de paso; nunca una de las de [STOP_WORDS], que son gramática y no contenido,
 * ni una con mayúscula, que es un nombre propio o la primera de la frase y su mayúscula la delataría.
 *
 * Los primeros cuestionarios de verdad (G924–G927) dejaron tres cosas más: los numerales con letras son
 * una forma propia, para que «de ___ mil millones» no se conteste porque solo una opción es un número;
 * «no», «ya», «nunca» y «siempre» delatan un verbo igual que «se»; y en un hueco de nombre no entra una
 * palabra vista dos veces o más sin determinante ni preposición, que es casi seguro un verbo o un adjetivo.
 */
internal object ClozeGenerator {

    /** El hueco. Siete guiones bajos: con menos parece un error de maquetación. */
    const val BLANK = "_______"

    /** Por debajo de esto la frase no da contexto suficiente para deducir nada. */
    private const val MIN_SENTENCE_WORDS = 8

    /** Una palabra de tres letras o menos no discrimina: casi cualquier distractor le vale. */
    private const val MIN_WORD_LENGTH = 4

    /** Lo que suma a la prioridad de una palabra como hueco: volver en otras frases, y ser rara. */
    private const val RECURRING_WEIGHT = 2
    private const val RARE_WEIGHT = 1

    /**
     * 🟦 Palabras que el tokenizador no marca como funcionales pero que son gramática y no contenido:
     * demostrativos, cuantificadores y posesivos tónicos, pronombres, los adverbios de siempre y las formas
     * corrientes de ser, estar, haber, tener, hacer, poder y deber. Un hueco en «mismo» o en «entonces»
     * no pregunta nada del texto, y como distractor delatan un hueco de contenido.
     */
    val STOP_WORDS: Set<String> = setOf(
        "este", "esta", "estos", "estas", "esto", "ese", "esa", "esos", "esas", "eso", "aquel", "aquella",
        "aquellos", "aquellas", "aquello", "otro", "otra", "otros", "otras", "todo", "toda", "todos", "todas",
        "cada", "mismo", "misma", "mismos", "mismas", "algún", "alguno", "alguna", "algunos", "algunas",
        "ningún", "ninguno", "ninguna", "varios", "varias", "mucho", "mucha", "muchos", "muchas", "poco",
        "poca", "pocos", "pocas", "tanto", "tanta", "tantos", "tantas", "cuyo", "cuya", "cuyos", "cuyas",
        "ambos", "ambas", "demás", "cualquier", "cualquiera", "cuanto", "cuanta", "cuantos", "cuantas",
        "ello", "ellos", "ellas", "nosotros", "nosotras", "vosotros", "vosotras", "ustedes", "usted", "quien",
        "quienes", "nadie", "nada", "algo", "alguien", "cual", "cuales", "mío", "mía", "tuyo", "tuya", "suyo",
        "suya", "suyos", "suyas", "nuestro", "nuestra", "nuestros", "nuestras",
        "también", "tampoco", "siempre", "nunca", "jamás", "ahora", "antes", "después", "luego", "entonces",
        "todavía", "aún", "así", "aquí", "allí", "ahí", "allá", "acá", "donde", "dónde", "cuándo", "cómo",
        "cuánto", "muy", "más", "menos", "casi", "sólo", "solo", "solamente", "incluso", "además", "apenas",
        "quizá", "quizás", "acaso", "bien", "mal", "pronto", "mientras", "aunque", "según", "hasta", "sobre",
        "vez", "veces", "bastante", "demasiado", "recién", "tan", "medio", "pesar", "cabo", "embargo", "menudo",
        "través", "acerca", "respecto", "siquiera",
        "cerca", "lejos", "dentro", "fuera", "encima", "debajo", "delante", "detrás", "arriba", "abajo", "pues",
        "porque", "sino", "pero", "cuando", "como", "tras", "ante", "bajo", "contra", "desde", "durante",
        "entre", "hacia", "mediante", "para", "sin",
        "era", "eran", "eres", "somos", "sois", "fue", "fuera", "fueron", "fuese", "sido", "siendo", "sea",
        "sean", "será", "serán", "sería", "serían", "está", "están", "estás", "estaba", "estaban", "estado",
        "estar", "estuvo", "estuvieron", "esté", "estén", "había", "habían", "haber", "habrá", "habría",
        "haya", "hayan", "hubo", "tiene", "tienen", "tenía", "tenían", "tener", "tuvo", "tuvieron", "tenga",
        "tengan", "tendrá", "tendría", "hace", "hacen", "hacía", "hacían", "hacer", "hizo", "hicieron",
        "hecho", "haga", "hagan", "puede", "pueden", "podía", "podían", "poder", "pudo", "pudieron", "pueda",
        "puedan", "podrá", "podría", "podrían", "debe", "deben", "debía", "debían", "deber", "debió",
        "debería", "deberían", "parece", "parecía", "suele", "suelen", "solía", "solían",
    )

    /**
     * Hasta [count] huecos, de las frases más centrales del trozo primero; las de [avoid] —las que otros
     * ítems del mismo conjunto enseñan enteras— solo si las demás no dan para [count].
     */
    fun generate(
        draft: Draft,
        count: Int,
        avoid: Set<Int> = emptySet(),
    ): List<GeneratedQuestion> {
        if (count <= 0) return emptyList()
        val vocabulary = ClozeVocabulary.of(draft)
        val eligible = draft.sentences.filter { it.wordCount >= MIN_SENTENCE_WORDS }
        val (free, avoided) = eligible.partition { it.index !in avoid }
        return (draft.byCentrality(free) + draft.byCentrality(avoided)).asSequence()
            .mapNotNull { one(draft, it, vocabulary) }
            .distinctBy { it.correct.lowercase() }
            .take(count)
            .toList()
    }

    /** El hueco de [sentence]: la primera palabra, por prioridad, para la que el trozo da tres distractores. */
    private fun one(
        draft: Draft,
        sentence: Sentence,
        vocabulary: ClozeVocabulary,
    ): GeneratedQuestion? {
        for (target in targetsOf(draft, sentence, vocabulary)) {
            val distractors = substitutesFor(draft, sentence, target, vocabulary, draft.distractorCount) ?: continue
            val (options, correctIndex) = Distractors.arrange(draft.coreOf(target), distractors, draft.random)
            return GeneratedQuestion(
                type = QuestionType.DETAIL,
                stem = stemWithBlank(draft, sentence, target),
                options = options,
                correctIndex = correctIndex,
                sourceCharStart = target.start,
                sourceCharEnd = target.end,
            )
        }
        return null
    }

    /**
     * Las palabras de contenido de la frase que pueden ser el hueco, por prioridad: antes las que vuelven
     * en otras frases y las raras; los empates, por sorteo. **Cada una aparece una sola vez en la frase**:
     * si se repite, el hueco se rellena copiando la otra aparición y el ítem no mide nada.
     */
    internal fun targetsOf(
        draft: Draft,
        sentence: Sentence,
        vocabulary: ClozeVocabulary,
    ): List<Token> {
        val counts = sentence.tokens.groupingBy { draft.coreOf(it).lowercase() }.eachCount()
        return sentence.tokens
            .filter { isContent(draft, it) && counts[draft.coreOf(it).lowercase()] == 1 }
            .shuffled(draft.random)
            .sortedByDescending { token ->
                val word = draft.coreOf(token).lowercase()
                (if (vocabulary.recurs(word)) RECURRING_WEIGHT else 0) + (if (token.isRare) RARE_WEIGHT else 0)
            }
    }

    /** Una palabra de contenido que puede ser un hueco o un distractor: sin mayúscula y sin ser gramática. */
    internal fun isContent(
        draft: Draft,
        token: Token,
    ): Boolean {
        if (token.kind != Token.Kind.WORD || token.isFunctionWord || token.length < MIN_WORD_LENGTH) return false
        val core = draft.coreOf(token)
        return core.first().isLowerCase() && core.lowercase() !in STOP_WORDS
    }

    /**
     * [count] sustitutos de [target] —los distractores del cloze, o la palabra por la que la frase alterada
     * lo cambia (G929)—, o null si el trozo no da tantos. Todos con la forma de la palabra oculta y de fuera
     * de la frase, y por peldaños ([TIERS_FOR_KNOWN], [TIERS_FOR_UNKNOWN]): primero
     * los de su misma clase de palabra —la que el texto deja adivinar de ella o, si no deja nada, la que pide
     * el hueco— vistos tras un determinante que concuerde con el del hueco, y de su misma clase de frecuencia;
     * después sin la clase de frecuencia; después, también los de clase desconocida, y los que no se han visto
     * tras ningún determinante; y por último sin la clase de frecuencia. Uno visto solo tras determinantes que
     * **no** concuerdan («la casa» para «el ___») no entra nunca; ni, con la clase de la oculta conocida, uno
     * de otra clase conocida.
     */
    internal fun substitutesFor(
        draft: Draft,
        sentence: Sentence,
        target: Token,
        vocabulary: ClozeVocabulary,
        count: Int,
    ): List<String>? {
        val correct = draft.coreOf(target)
        val word = correct.lowercase()
        val left = sentence.tokens.getOrNull(sentence.tokens.indexOf(target) - 1)
        val slot = SlotContext.kindOf(left, draft.source)
        val category = vocabulary.categoryOf(word).takeUnless { it == WordCategory.UNKNOWN }
            ?: SlotContext.categoryFor(slot)
        val filter = CandidateFilter(
            vocabulary = vocabulary,
            category = category,
            agreement = SlotContext.agreementOf(left, draft.source),
            rare = vocabulary.isRare(word),
        )
        val shape = GrammaticalShape.of(word)
        val inSentence = sentence.tokens.map { draft.coreOf(it).lowercase() }.toSet()
        val sameShape = vocabulary.words.filter { candidate ->
            candidate != word && candidate !in inSentence && GrammaticalShape.of(candidate) == shape
        }
        val tiers = if (category == WordCategory.UNKNOWN) TIERS_FOR_UNKNOWN else TIERS_FOR_KNOWN
        for (tier in tiers) {
            val pool = sameShape.filter { filter.admits(it, tier) }
            val chosen = Distractors.choose(correct, pool, count, draft.random)
            if (chosen.size >= count) return chosen
        }
        return null
    }

    /** Qué clases de palabra admite un peldaño. */
    private enum class ClassRule { SAME, SAME_OR_UNKNOWN, ANY }

    /**
     * Un peldaño: qué clases admite, si el determinante del hueco tiene que haberse visto con el candidato o
     * basta con que ninguno lo contradiga, y si la rareza tiene que coincidir.
     */
    private data class Tier(
        val classes: ClassRule,
        val strictAgreement: Boolean,
        val sameRarity: Boolean,
    )

    /** Los peldaños con la clase de la palabra oculta conocida. */
    private val TIERS_FOR_KNOWN = listOf(
        Tier(ClassRule.SAME, strictAgreement = true, sameRarity = true),
        Tier(ClassRule.SAME, strictAgreement = true, sameRarity = false),
        Tier(ClassRule.SAME_OR_UNKNOWN, strictAgreement = false, sameRarity = true),
        Tier(ClassRule.SAME_OR_UNKNOWN, strictAgreement = false, sameRarity = false),
    )

    /** Los peldaños sin clase conocida: primero las igual de desconocidas, y al final cualquiera. */
    private val TIERS_FOR_UNKNOWN = listOf(
        Tier(ClassRule.SAME_OR_UNKNOWN, strictAgreement = false, sameRarity = true),
        Tier(ClassRule.SAME_OR_UNKNOWN, strictAgreement = false, sameRarity = false),
        Tier(ClassRule.ANY, strictAgreement = false, sameRarity = true),
        Tier(ClassRule.ANY, strictAgreement = false, sameRarity = false),
    )

    /** Lo que un candidato tiene que cumplir para un hueco, según el peldaño. */
    private class CandidateFilter(
        private val vocabulary: ClozeVocabulary,
        private val category: WordCategory,
        private val agreement: DeterminerAgreement?,
        private val rare: Boolean,
    ) {
        fun admits(
            candidate: String,
            tier: Tier,
        ): Boolean = admitsClass(candidate, tier.classes) &&
            admitsAgreement(candidate, tier.strictAgreement) &&
            (!tier.sameRarity || vocabulary.isRare(candidate) == rare)

        private fun admitsClass(
            candidate: String,
            rule: ClassRule,
        ): Boolean {
            val own = vocabulary.categoryOf(candidate)
            return when (rule) {
                ClassRule.SAME -> own == category
                // en un hueco de nombre, una desconocida que casi seguro no es un nombre tampoco entra (G926)
                ClassRule.SAME_OR_UNKNOWN -> own == category || (own == WordCategory.UNKNOWN && !ruledOut(candidate))
                ClassRule.ANY -> true
            }
        }

        private fun ruledOut(candidate: String): Boolean =
            category == WordCategory.NOUN && vocabulary.unlikelyNoun(candidate)

        /**
         * Sin determinante en el hueco no hay nada que concordar; con él, el candidato se ha visto tras uno
         * compatible o, si no se exige tanto, tras ninguno que lo contradiga.
         */
        private fun admitsAgreement(
            candidate: String,
            strict: Boolean,
        ): Boolean {
            val fits = agreement?.let { vocabulary.fitsDeterminer(candidate, it) } ?: return true
            return if (strict) fits == true else fits != false
        }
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

/**
 * Las palabras de contenido del trozo con lo que el trozo dice de cada una: su rareza, en qué frases está y
 * dónde ha aparecido ([SlotProfile]). Es de donde salen los distractores del cloze, y lo que decide la
 * prioridad de cada hueco.
 */
internal class ClozeVocabulary private constructor(private val entries: Map<String, Entry>) {
    private class Entry(val rare: Boolean) {
        val profile = SlotProfile()
    }

    /** Las palabras, en minúsculas, en el orden en que aparecen. */
    val words: List<String> = entries.keys.toList()

    fun isRare(word: String): Boolean = entries[word]?.rare ?: false

    fun recurs(word: String): Boolean = entries[word]?.profile?.recurs ?: false

    fun categoryOf(word: String): WordCategory = entries[word]?.profile?.category ?: WordCategory.UNKNOWN

    fun unlikelyNoun(word: String): Boolean = entries[word]?.profile?.unlikelyNoun ?: false

    fun fitsDeterminer(
        word: String,
        agreement: DeterminerAgreement,
    ): Boolean? = entries[word]?.profile?.fitsDeterminer(agreement)

    companion object {
        /** Lo que [draft] dice de cada palabra de contenido ([ClozeGenerator.isContent]) de cada frase. */
        fun of(draft: Draft): ClozeVocabulary {
            val entries = LinkedHashMap<String, Entry>()
            for (sentence in draft.sentences) {
                sentence.tokens.forEachIndexed { i, token ->
                    if (!ClozeGenerator.isContent(draft, token)) return@forEachIndexed
                    val word = draft.coreOf(token).lowercase()
                    val left = sentence.tokens.getOrNull(i - 1)
                    entries.getOrPut(word) { Entry(token.isRare) }.profile.add(
                        SlotContext.kindOf(left, draft.source),
                        SlotContext.agreementOf(left, draft.source),
                        sentence.index,
                    )
                }
            }
            return ClozeVocabulary(entries)
        }
    }
}
