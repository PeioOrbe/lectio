package app.lectio.qgen.local

import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import app.lectio.core.model.TextSegmentRecord
import app.lectio.engine.tokenizer.LanguageProfile
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.GenerationFailure
import app.lectio.qgen.api.GeneratorIds
import app.lectio.qgen.api.QuestionGenerator
import app.lectio.qgen.api.QuestionSpec
import app.lectio.qgen.api.throughQualityGate
import kotlin.random.Random

/**
 * **Generador B — heurístico local** (docs/06 §3). Calidad C: sin red, sin descargas y con
 * cualquier texto que el usuario importe. Es el que sostiene el día a día.
 *
 * Lo que **no** intenta está tan decidido como lo que hace (docs/06 §3.2): ni inferencia genuina
 * ni relación causal no explícita, porque un heurístico que lo intenta produce preguntas o
 * triviales o sin respuesta correcta. Cuando no puede cubrir la distribución pedida, rellena con
 * los tipos que domina y **lo declara** en [GeneratedQuestionSet.missingTypes], que es lo que
 * acaba en el resumen como «sin preguntas de inferencia: generación local».
 */
class LocalHeuristicGenerator(private val profile: LanguageProfile = SpanishProfile()) : QuestionGenerator {

    override val id: String = ID
    override val version: String = VERSION
    override val qualityTier: QualityTier = QualityTier.C
    override val requiresNetwork: Boolean = false
    override val requiresDownload: Boolean = false

    override fun canHandle(
        text: String,
        language: String,
    ): Boolean = language.startsWith(profile.languageTag.take(2)) && text.length >= MIN_TEXT_CHARS

    override suspend fun generate(
        text: String,
        segment: TextSegmentRecord,
        spec: QuestionSpec,
    ): Result<GeneratedQuestionSet> {
        val prepared = prepare(text, segment)
        return unsuitable(prepared, text, spec)
            ?.let { Result.failure(it) }
            ?: assemble(prepared, segment, spec)
    }

    /** El trozo recortado, sus frases y los nombres de fuera: lo que todos los generadores miran. */
    private class Prepared(
        val source: String,
        val sentences: List<Sentence>,
        val outsideNames: List<String>,
    )

    private fun prepare(
        text: String,
        segment: TextSegmentRecord,
    ): Prepared {
        val range = segment.charStart.coerceIn(0, text.length) until segment.charEnd.coerceIn(0, text.length)
        if (range.isEmpty()) return Prepared("", emptyList(), emptyList())

        val tokenizer = Tokenizer(profile)
        val source = text.substring(range.first, range.last + 1)
        return Prepared(source, sentencesOf(tokenizer.tokenize(source)), outsideNames(text, range, tokenizer))
    }

    /** Por qué este trozo no da para preguntas locales, o `null` si sí da. */
    private fun unsuitable(
        prepared: Prepared,
        text: String,
        spec: QuestionSpec,
    ): GenerationFailure? = when {
        prepared.source.isEmpty() || !canHandle(text, spec.language) ->
            GenerationFailure.Unsuitable("el segmento no da para preguntas locales")

        prepared.sentences.size < MIN_SENTENCES ->
            GenerationFailure.Unsuitable("el trozo tiene ${prepared.sentences.size} frases")

        else -> null
    }

    private fun assemble(
        prepared: Prepared,
        segment: TextSegmentRecord,
        spec: QuestionSpec,
    ): Result<GeneratedQuestionSet> {
        val (accepted, _) = draft(prepared, spec).throughQualityGate()
        val scoring = pick(accepted.filterNot { it.isTrap }, spec)
        if (scoring.size < MIN_SCORING_ITEMS) {
            return Result.failure(GenerationFailure.NotEnoughItems(scoring.size, spec.count))
        }

        val trap = if (spec.includeTrapQuestion) accepted.firstOrNull { it.isTrap } else null
        return Result.success(
            GeneratedQuestionSet(
                segmentHash = segment.contentHash,
                generatorId = ID,
                generatorVersion = VERSION,
                qualityTier = QualityTier.C,
                language = spec.language,
                questions = scoring + listOfNotNull(trap),
                missingTypes = missingOf(spec, scoring),
            ),
        )
    }

    /**
     * Pide ítems a los cinco generadores que puntúan, más la trampa. Se piden **de más**: la
     * puerta de calidad tira una parte, y quedarse corto por no haber pedido de sobra sería
     * declarar «sin medir» un trozo que sí daba.
     */
    private fun draft(
        prepared: Prepared,
        spec: QuestionSpec,
    ): List<GeneratedQuestion> {
        val wanted = spec.typeDistribution
        fun draftWith(salt: Long) = Draft(
            source = prepared.source,
            sentences = prepared.sentences,
            optionCount = spec.optionCount,
            random = seed(spec, salt),
            outsideNames = prepared.outsideNames,
        )

        val literal = AlteredSentenceGenerator.generate(
            draftWith(LITERAL_SALT),
            (wanted[QuestionType.LITERAL] ?: 0) + OVERDRAFT,
        )
        val mainIdea = MainIdeaGenerator.generate(draftWith(MAIN_IDEA_SALT), wanted[QuestionType.MAIN_IDEA] ?: 0)
        val causal = EventOrderGenerator.generate(
            draftWith(CAUSAL_SALT),
            (wanted[QuestionType.CAUSAL] ?: 0) + OVERDRAFT,
        )
        // Los dos tipos de DETAIL cubren además el hueco de INFERENCE y RETENTION, que este
        // generador no intenta (docs/06 §3.2). Por eso se piden hasta completar `spec.count`.
        val detailWanted = spec.count - mainIdea.size + OVERDRAFT
        // Las frases que los ítems literales y de orden enseñan enteras, antes del cloze en el cuestionario,
        // no se preguntan con hueco: la respuesta estaría dos preguntas más arriba (G912).
        val shown = sentencesTouched(prepared.sentences, literal + causal)
        val cloze = ClozeGenerator.generate(draftWith(CLOZE_SALT), detailWanted, avoid = shown)
        val decoy = DecoyDetailGenerator.generate(draftWith(DECOY_SALT), detailWanted)
        val trap = TrapGenerator.generate(draftWith(TRAP_SALT))

        // El orden importa: es el de robustez decreciente de docs/06 §3.1 y el orden en que se presentan.
        // La idea principal va detrás de todo porque es el tipo más frágil y porque sus cuatro frases
        // enteras no deben verse antes que un hueco; qué entra lo decide `pick`.
        return literal + causal + cloze + decoy + mainIdea + listOfNotNull(trap)
    }

    /**
     * Lo que se pidió y no se pudo dar. Es lo que declara docs/06 §3.2, y la razón de que exista
     * el campo: un 100 % sobre cuatro detalles no es el mismo 100 % que sobre dos inferencias y
     * dos detalles, y el resumen tiene que poder decirlo.
     */
    private fun missingOf(
        spec: QuestionSpec,
        produced: List<GeneratedQuestion>,
    ): Map<QuestionType, Int> {
        val byType = produced.groupingBy { it.type }.eachCount()
        return spec.typeDistribution
            .mapValues { (type, asked) -> asked - (byType[type] ?: 0) }
            .filterValues { it > 0 }
    }

    /**
     * Nombres propios del documento **fuera** del segmento, para los señuelos de §3.1 punto 4.
     *
     * Se miran [NAME_WINDOW_CHARS] caracteres a cada lado y no el documento entero: en un libro de
     * cuatrocientas páginas, tokenizarlo todo para sacar cuatro señuelos costaría más que generar
     * el conjunto, y los nombres de un capítulo lejano son de otro mundo narrativo.
     */
    private fun outsideNames(
        text: String,
        range: IntRange,
        tokenizer: Tokenizer,
    ): List<String> {
        val from = (range.first - NAME_WINDOW_CHARS).coerceAtLeast(0)
        val to = (range.last + 1 + NAME_WINDOW_CHARS).coerceAtMost(text.length)
        val window = text.substring(from, to)
        val inside = text.substring(range.first, range.last + 1)

        return tokenizer.tokenize(window)
            .filter { it.kind == Token.Kind.WORD && !it.isSentenceStart && it.length >= MIN_NAME_CHARS }
            .map { window.substring(it.start, it.end) }
            .filter { it.first().isUpperCase() }
            .distinct()
            .filterNot { inside.contains(it) }
    }

    /**
     * Una semilla por generador, derivada de la de la sesión. Así añadir un generador no cambia
     * los sorteos de los demás, y un conjunto viejo se reconstruye idéntico.
     */
    private fun seed(
        spec: QuestionSpec,
        salt: Long,
    ): Random = Random(spec.seed * GOLDEN + salt)

    companion object {
        const val ID = GeneratorIds.LOCAL_HEURISTIC

        /**
         * Sube cuando cambia lo que genera: un conjunto guardado se sabe entonces de antes. La **2**
         * (23-10-2026, G910–G919): el cloze elige distractores de la misma forma y clase que la palabra
         * oculta, no pregunta por palabras de gramática ni con mayúscula, el cloze y la frase alterada
         * empiezan por las frases más centrales, la frase alterada cambia también una palabra de contenido
         * y el conjunto respeta el reparto pedido.
         */
        const val VERSION = "LOCAL_2"

        /**
         * Suelo de ítems que puntúan por debajo del cual el bloque sale **«sin medir»**
         * (docs/06 §3.3). No está en los documentos y se decide aquí: con cuatro ítems y cuatro
         * opciones, la escala bruta va de 25 en 25 puntos y la corregida ya distingue mal un 50 %
         * de un 75 %; con tres, la medida es el ruido. Una sesión sin medida es honesta; una con
         * medida falsa envenena el adaptativo durante semanas.
         */
        const val MIN_SCORING_ITEMS = 4

        private const val MIN_TEXT_CHARS = 400
        private const val MIN_SENTENCES = 5
        private const val MIN_NAME_CHARS = 4
        private const val NAME_WINDOW_CHARS = 20_000

        /** Ítems de más que se piden a cada generador, porque la puerta de calidad tira parte. */
        private const val OVERDRAFT = 2

        private const val GOLDEN = -7_046_029_254_386_353_131L
        private const val LITERAL_SALT = 1L
        private const val MAIN_IDEA_SALT = 2L
        private const val CAUSAL_SALT = 3L
        private const val CLOZE_SALT = 4L
        private const val DECOY_SALT = 5L
        private const val TRAP_SALT = 6L
    }
}

/**
 * Los [QuestionSpec.count] ítems que puntúan, de [candidates] —en el orden de robustez de `draft`—: primero
 * lo que el reparto pide de cada tipo (G918), porque antes se tomaban los primeros de la lista y la idea
 * principal, que va la última por frágil, se quedaba fuera siempre que los demás llenaban el conjunto;
 * después, lo que falta —la inferencia, que este generador no intenta— se reparte **de uno en uno** entre
 * los tipos que sí hace, en [FILL_ORDER], para que el conjunto no sea cuatro veces la misma pregunta. El
 * orden del resultado es el de [candidates]: la idea principal al final, donde sus cuatro frases enteras
 * no delatan ningún hueco.
 */
private fun pick(
    candidates: List<GeneratedQuestion>,
    spec: QuestionSpec,
): List<GeneratedQuestion> {
    val chosen = LinkedHashSet<GeneratedQuestion>()
    for ((type, wanted) in spec.typeDistribution) {
        chosen += candidates.filter { it.type == type }.take(wanted)
    }
    val leftovers = FILL_ORDER.associateWith { type ->
        candidates.filter { it.type == type && it !in chosen }.toMutableList()
    }
    while (chosen.size < spec.count && leftovers.values.any { it.isNotEmpty() }) {
        for (type in FILL_ORDER) {
            if (chosen.size >= spec.count) break
            leftovers.getValue(type).removeFirstOrNull()?.let { chosen += it }
        }
    }
    return candidates.filter { it in chosen }.take(spec.count)
}

/** En qué orden se rellena lo que el reparto deja sin cubrir: el orden, el detalle y lo literal, por turnos. */
private val FILL_ORDER = listOf(QuestionType.CAUSAL, QuestionType.DETAIL, QuestionType.LITERAL)

/** Los índices de las frases de [sentences] que algún ítem de [items] cita por sus offsets. */
private fun sentencesTouched(
    sentences: List<Sentence>,
    items: List<GeneratedQuestion>,
): Set<Int> = sentences
    .filter { sentence ->
        items.any { item ->
            val start = item.sourceCharStart
            val end = item.sourceCharEnd
            start != null && end != null && sentence.start < end && start < sentence.end
        }
    }
    .map { it.index }
    .toSet()
