package app.lectio.engine.drills.stimulus

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.SeededDraws
import app.lectio.engine.drills.field.FieldGeometry
import app.lectio.engine.drills.field.Side
import app.lectio.engine.drills.levels.AgreementLevel
import app.lectio.engine.drills.levels.AgreementStructure
import app.lectio.engine.drills.levels.ColumnLevel
import app.lectio.engine.drills.levels.CountingLevel
import app.lectio.engine.drills.levels.LevelParams
import app.lectio.engine.drills.levels.OddOneOutLevel
import app.lectio.engine.drills.levels.ScatteredItem
import app.lectio.engine.drills.levels.ScatteredSeriesLevel
import app.lectio.engine.drills.levels.SymbolFlashLevel
import app.lectio.engine.drills.levels.TargetDetectionLevel
import app.lectio.engine.drills.levels.VisualFieldLevel
import app.lectio.engine.drills.levels.WordGroupLevel
import app.lectio.engine.drills.trial.TrialTimeline

/**
 * Un ensayo recién sorteado: lo que se enseña, la pregunta, los fotogramas de cada estímulo y, en el
 * campo visual, el lado y la excentricidad.
 */
data class GeneratedTrial(
    val stimulus: DrillStimulus,
    val answer: AnswerSpec,
    val stimulusFrames: List<Int>,
    val side: Side? = null,
    val eccentricityDeg: Double? = null,
)

/**
 * El generador de estímulos de un ejercicio en un nivel. Recibe el valor de la escalera en las
 * unidades del parámetro —fotogramas, cifras, grados…— y los sorteos del ensayo, y no guarda estado:
 * el mismo valor con la misma semilla da el mismo ensayo.
 */
interface StimulusGenerator {
    /**
     * Un ensayo con el parámetro en [parameter]; [side] solo lo usa el campo visual, y [agrees] solo la
     * concordancia: si el ensayo tiene que concordar, que lo decide la pasada para equilibrar cada
     * tanda (docs/04 §8.2). Con [agrees] null, la concordancia lo sortea.
     */
    fun generate(
        parameter: Double,
        side: Side?,
        draws: SeededDraws,
        agrees: Boolean? = null,
    ): GeneratedTrial

    companion object {
        /**
         * El generador de [type] en el nivel [level], con las palabras de [words] y un display de
         * periodo [frameNanos]. El campo visual necesita [geometry]; las columnas la usan si la hay.
         */
        fun of(
            type: DrillType,
            level: LevelParams,
            words: WordPool,
            frameNanos: Long,
            geometry: FieldGeometry? = null,
        ): StimulusGenerator = when (type) {
            DrillType.ODD_ONE_OUT -> OddOneOutGenerator(level as OddOneOutLevel, words)
            DrillType.TARGET_DETECTION -> TargetDetectionGenerator(level as TargetDetectionLevel, words)
            DrillType.NUMBER_FLASH -> SymbolFlashGenerator(
                DIGITS,
                repeatsAllowed = true,
                level as SymbolFlashLevel,
                frameNanos,
            )
            DrillType.LETTER_FLASH -> SymbolFlashGenerator(
                LETTERS,
                repeatsAllowed = false,
                level as SymbolFlashLevel,
                frameNanos,
            )
            DrillType.COUNTING -> CountingGenerator(level as CountingLevel, words, frameNanos)
            DrillType.WORD_GROUP_FLASH -> WordGroupGenerator(level as WordGroupLevel, words, frameNanos)
            DrillType.VISUAL_FIELD -> VisualFieldGenerator(
                level as VisualFieldLevel,
                words,
                frameNanos,
                requireNotNull(geometry) { "el campo visual necesita la geometría de la pantalla" },
            )
            DrillType.COLUMN_SWITCH -> ColumnGenerator(level as ColumnLevel, words, geometry)
            DrillType.AGREEMENT -> AgreementGenerator(level as AgreementLevel)
            DrillType.SCATTERED_SERIES -> ScatteredSeriesGenerator(level as ScatteredSeriesLevel, words)
        }

        /**
         * De qué lista salen las palabras de [type] (`drill_result.wordPoolId`): la de [words], salvo la
         * concordancia, que tiene su propio léxico ([AgreementLexicon]).
         */
        fun poolIdOf(
            type: DrillType,
            words: WordPool,
        ): String = if (type == DrillType.AGREEMENT) AgreementLexicon.ID else words.id

        /**
         * Las versiones de los generadores (`DrillConfig.generatorVersion`) en que **cambiaron los
         * estímulos** de [type] en un nivel con [level], de la 2 en adelante: una pasada de antes de uno de
         * esos cambios midió otra tarea y su umbral no se compara con los de después (docs/04 §8.1). Cuando
         * un cambio solo toca unos niveles, [level] lo dice: la 2 cambió las opciones de «¿cuál no salió?»
         * y no las del recuento de las tres veces.
         *
         * - **2** (23-10-2026, G919): las falsas parecidas de [SimilarWords], en el campo visual, las
         *   columnas, el flash de grupo, la fila de la palabra objetivo y «¿cuál no salió?».
         */
        fun stimuliChangedAt(
            type: DrillType,
            level: LevelParams,
        ): List<Int> = buildList {
            val asksAbsent = type == DrillType.COUNTING && (level as? CountingLevel)?.asksAbsent == true
            if (type in SIMILAR_FOILS || asksAbsent) add(SIMILAR_FOILS_VERSION)
        }

        /** Los ejercicios cuyas opciones o distractoras salen de [SimilarWords] en todos sus niveles. */
        private val SIMILAR_FOILS = setOf(
            DrillType.VISUAL_FIELD,
            DrillType.COLUMN_SWITCH,
            DrillType.WORD_GROUP_FLASH,
            DrillType.TARGET_DETECTION,
        )

        private const val SIMILAR_FOILS_VERSION = 2

        /** Las cifras del flash de números. */
        const val DIGITS = "0123456789"

        /**
         * 🟦 Las letras del flash de letras: consonantes mayúsculas sin las que se confunden con otra
         * cosa en una exposición breve —I y L con el 1, O y Q con el 0, Ñ con la N, W con la M, Y con
         * la V— ni vocales, que dejarían formar sílabas y recordar un trozo pronunciable en vez de
         * letras sueltas.
         */
        const val LETTERS = "BCDFGHJKMNPRSTVXZ"

        /**
         * 🟦 Las letras que el elemento distinto cambia: minúsculas corrientes sin tilde. Una vocal
         * se cambia por otra vocal y una consonante por otra consonante (`casa` → `caso`, `copa` →
         * `coma`), para que la distinta siga pareciendo una palabra y no salte por rara.
         */
        const val VOWELS = "aeiou"
        const val CONSONANTS = "bcdfglmnprstv"
        const val SWAPPABLE = VOWELS + CONSONANTS

        /** Cuántas opciones tienen las preguntas de elegir una (docs/07 §4 y §5). */
        const val OPTION_COUNT = 4
    }
}

/**
 * El elemento distinto: `casa casa caso casa`, una palabra repetida y otra que difiere en una letra;
 * se responde la posición de la distinta (1…n).
 */
internal class OddOneOutGenerator(
    private val level: OddOneOutLevel,
    words: WordPool,
) : StimulusGenerator {
    private val candidates = words.ofLength(level.minWordLength..level.maxWordLength)
        .filter { word -> word.any { it in StimulusGenerator.SWAPPABLE } }

    init {
        require(candidates.isNotEmpty()) { "no hay palabras de ${level.minWordLength}–${level.maxWordLength} letras" }
        require(level.elements >= 2) { "hacen falta al menos dos elementos" }
    }

    override fun generate(
        parameter: Double,
        side: Side?,
        draws: SeededDraws,
        agrees: Boolean?,
    ): GeneratedTrial {
        val base = draws.pick(candidates)
        val at = draws.pick(base.indices.filter { base[it] in StimulusGenerator.SWAPPABLE })
        val sameClass = if (base[at] in
            StimulusGenerator.VOWELS
        ) {
            StimulusGenerator.VOWELS
        } else {
            StimulusGenerator.CONSONANTS
        }
        val replacement = draws.pick(sameClass.filter { it != base[at] }.toList())
        val odd = base.substring(0, at) + replacement + base.substring(at + 1)
        val position = draws.nextInt(level.elements)
        val row = List(level.elements) { if (it == position) odd else base }
        return GeneratedTrial(
            stimulus = WordRowStimulus(row),
            answer = positionAnswer(position, level.elements),
            stimulusFrames = listOf(parameter.toInt()),
        )
    }
}

/** La palabra objetivo: se enseña antes y luego se busca en una fila; se responde su posición. */
internal class TargetDetectionGenerator(
    private val level: TargetDetectionLevel,
    private val words: WordPool,
) : StimulusGenerator {
    private val candidates = words.ofLength(level.minWordLength..level.maxWordLength)

    init {
        require(candidates.size >= level.slots) { "no hay ${level.slots} palabras para la palabra objetivo" }
    }

    override fun generate(
        parameter: Double,
        side: Side?,
        draws: SeededDraws,
        agrees: Boolean?,
    ): GeneratedTrial {
        val target = draws.pick(candidates)
        // distractoras de longitud parecida: que la objetivo no salte por ser la más larga
        val distractors = SimilarWords.choose(target, setOf(target), words, level.slots - 1, draws)
        val position = draws.nextInt(level.slots)
        val row = distractors.toMutableList().apply { add(position, target) }
        return GeneratedTrial(
            stimulus = WordRowStimulus(row, target),
            answer = positionAnswer(position, level.slots),
            stimulusFrames = listOf(parameter.toInt()),
        )
    }
}

/** El flash de números o de letras: se teclean en orden. La escalera mueve la cantidad. */
internal class SymbolFlashGenerator(
    private val alphabet: String,
    private val repeatsAllowed: Boolean,
    level: SymbolFlashLevel,
    frameNanos: Long,
) : StimulusGenerator {
    private val frames = TrialTimeline.framesFor(level.exposureMillis.toDouble(), frameNanos)

    override fun generate(
        parameter: Double,
        side: Side?,
        draws: SeededDraws,
        agrees: Boolean?,
    ): GeneratedTrial {
        val count = parameter.toInt()
        require(count >= 1) { "un flash sin símbolos" }
        val symbols = if (repeatsAllowed) {
            // se repiten, pero nunca dos iguales seguidos: «7 7» se leería como uno
            buildString {
                repeat(count) {
                    val previous = lastOrNull()
                    append(draws.pick(alphabet.filter { it != previous }.toList()))
                }
            }
        } else {
            require(count <= alphabet.length) { "no hay $count letras distintas en $alphabet" }
            draws.sample(alphabet.toList(), count).joinToString("")
        }
        return GeneratedTrial(
            stimulus = SymbolStimulus(symbols),
            answer = AnswerSpec(AnswerFormat.TYPED, symbols, emptyList()),
            stimulusFrames = listOf(frames),
        )
    }
}

/**
 * El recuento: una serie de palabras, una tras otra, en la que una sale [CountingLevel.targetRepeats]
 * veces y las demás menos; «¿cuál salió tres veces?» con 4 opciones. Las otras tres opciones salen en
 * la serie hasta [CountingLevel.otherMaxRepeats] veces cada una (las que más se parecen a la
 * correcta), y el resto de la serie son palabras de relleno que salen una vez. Nunca sale dos veces
 * seguidas la misma: se vería como una sola.
 */
internal class CountingGenerator(
    private val level: CountingLevel,
    private val words: WordPool,
    frameNanos: Long,
) : StimulusGenerator {
    private val candidates = words.ofLength(level.minWordLength..level.maxWordLength)
    private val frames = TrialTimeline.framesFor(level.itemMillis.toDouble(), frameNanos)

    init {
        require(level.otherMaxRepeats < level.targetRepeats) { "otra palabra no puede salir tanto como la correcta" }
    }

    /** La serie más corta que cabe: la correcta separada por otras. */
    val minLength: Int get() = 2 * level.targetRepeats - 1

    override fun generate(
        parameter: Double,
        side: Side?,
        draws: SeededDraws,
        agrees: Boolean?,
    ): GeneratedTrial {
        val length = parameter.toInt()
        if (level.asksAbsent) return absent(length, draws)
        require(length >= minLength) { "una serie de $length no cabe: hacen falta $minLength" }
        val others = OPTION_OTHERS
        val counts = IntArray(others)
        var remaining = length - level.targetRepeats
        // reparto por turnos: primero una vez cada una, luego la segunda…
        for (round in 1..level.otherMaxRepeats) {
            for (i in 0 until others) {
                if (remaining > 0 && counts[i] < round) {
                    counts[i]++
                    remaining--
                }
            }
        }
        val fillers = remaining
        require(candidates.size >= 1 + others + fillers) { "no hay palabras para una serie de $length" }
        val chosen = draws.sample(candidates, 1 + others + fillers)
        val target = chosen[0]
        val multiplicity = LinkedHashMap<String, Int>().apply {
            put(target, level.targetRepeats)
            for (i in 0 until others) put(chosen[1 + i], counts[i])
            for (i in 0 until fillers) put(chosen[1 + others + i], 1)
        }
        val series = arrangeWithoutRepeats(multiplicity, draws)
        return GeneratedTrial(
            stimulus = WordSeriesStimulus(series),
            answer = choiceAnswer(target, chosen.subList(1, 1 + others), draws),
            stimulusFrames = List(series.size) { frames },
        )
    }

    /**
     * «¿Cuál no salió?» (docs/04 §8.3): [length] palabras distintas, una vez cada una —sin repetir no
     * hay dos iguales seguidas—, y entre las opciones tres de ellas y una que no salió, de la longitud
     * de una de las vistas.
     */
    private fun absent(
        length: Int,
        draws: SeededDraws,
    ): GeneratedTrial {
        require(length >= OPTION_OTHERS) { "una serie de $length no da $OPTION_OTHERS opciones que salieron" }
        require(candidates.size > length) { "no hay palabras para una serie de $length" }
        val series = draws.sample(candidates, length)
        val shownOptions = draws.sample(series, OPTION_OTHERS)
        val missing = SimilarWords.choose(draws.pick(shownOptions), series.toSet(), words, 1, draws).single()
        return GeneratedTrial(
            stimulus = WordSeriesStimulus(series, asksAbsent = true),
            answer = choiceAnswer(missing, shownOptions, draws),
            stimulusFrames = List(series.size) { frames },
        )
    }

    private companion object {
        const val OPTION_OTHERS = StimulusGenerator.OPTION_COUNT - 1
    }
}

/**
 * El flash de grupo: n palabras a la vez; se eligen las vistas entre 2n, y se acierta solo con el
 * conjunto exacto. Cada palabra vista tiene una falsa de su misma longitud entre las opciones.
 */
internal class WordGroupGenerator(
    private val level: WordGroupLevel,
    private val words: WordPool,
    frameNanos: Long,
) : StimulusGenerator {
    private val candidates = words.ofLength(level.minWordLength..level.maxWordLength)
    private val frames = TrialTimeline.framesFor(level.exposureMillis.toDouble(), frameNanos)

    override fun generate(
        parameter: Double,
        side: Side?,
        draws: SeededDraws,
        agrees: Boolean?,
    ): GeneratedTrial {
        val count = parameter.toInt()
        require(count >= 1 && candidates.size >= 2 * count) { "no hay ${2 * count} palabras para un grupo de $count" }
        val shown = draws.sample(candidates, count)
        val used = shown.toMutableSet()
        val foils = shown.map { word -> SimilarWords.choose(word, used, words, 1, draws).single().also { used += it } }
        val options = draws.shuffled(shown + foils)
        val answer = AnswerSpec(
            format = AnswerFormat.MULTI_CHOICE,
            expected = options.filter { it in shown }.joinToString(AnswerSpec.SEPARATOR),
            options = options,
        )
        return GeneratedTrial(WordGroupStimulus(shown), answer, listOf(frames))
    }
}

/** El campo visual: una palabra a una excentricidad y la carga de su nivel; 4 opciones. */
internal class VisualFieldGenerator(
    private val level: VisualFieldLevel,
    private val words: WordPool,
    frameNanos: Long,
    private val geometry: FieldGeometry,
) : StimulusGenerator {
    private val candidates = words.ofLength(level.minWordLength..level.maxWordLength)
    private val frames = TrialTimeline.framesFor(level.exposureMillis.toDouble(), frameNanos)
    private val layout = FieldLayout(level, geometry)

    override fun generate(
        parameter: Double,
        side: Side?,
        draws: SeededDraws,
        agrees: Boolean?,
    ): GeneratedTrial {
        val where = side ?: Side.RIGHT
        require(where != Side.CENTER) { "la sonda del campo visual va a un lado" }
        val stimulus = layout.place(where, parameter, candidates, draws)
        val probe = stimulus.probe.text
        val onScreen = stimulus.words.map { it.text }.toSet()
        val foils = SimilarWords.choose(probe, onScreen, words, StimulusGenerator.OPTION_COUNT - 1, draws)
        return GeneratedTrial(
            stimulus = stimulus,
            answer = choiceAnswer(probe, foils, draws),
            stimulusFrames = listOf(frames),
            side = where,
            eccentricityDeg = parameter,
        )
    }
}

/**
 * Las columnas de palabras sueltas: la guía recorre las dos columnas al ritmo de la escalera
 * (fotogramas por salto) y al final se pregunta por una palabra de las vistas, con 4 opciones.
 */
internal class ColumnGenerator(
    private val level: ColumnLevel,
    private val words: WordPool,
    private val geometry: FieldGeometry?,
) : StimulusGenerator {
    private val candidates = words.ofLength(level.minWordLength..level.maxWordLength)

    init {
        require(candidates.size >= 2 * level.rows) { "no hay ${2 * level.rows} palabras para las columnas" }
    }

    override fun generate(
        parameter: Double,
        side: Side?,
        draws: SeededDraws,
        agrees: Boolean?,
    ): GeneratedTrial {
        val slots = 2 * level.rows
        val shown = draws.sample(candidates, slots)
        val probe = shown[draws.nextInt(slots)]
        val foils = SimilarWords.choose(probe, shown.toSet(), words, StimulusGenerator.OPTION_COUNT - 1, draws)
        val separationDeg = geometry?.let {
            it.subtendedDegrees(level.separationFraction * (it.widthPx - 2 * it.marginPx))
        }
        return GeneratedTrial(
            stimulus = ColumnStimulus(level.rows, shown, level.separationFraction, level.guideAlpha, separationDeg),
            answer = choiceAnswer(probe, foils, draws),
            stimulusFrames = List(slots) { parameter.toInt() },
        )
    }
}

/**
 * La concordancia (docs/04 §8.2): una frase con la estructura del nivel, que concuerda o no según
 * diga la pasada (`agrees`), que equilibra cada tanda. La discordante se hace cambiando **una**
 * palabra de una frase que concuerda por su forma con **un** rasgo distinto, y la etiqueta la
 * comprueba [AgreementLexicon.agree]: si la frase no es la pedida, el generador falla.
 *
 * Se responde «sí» o «no» ([AgreementAnswer]), siempre en ese orden: con dos opciones fijas, sortear su
 * sitio solo añadiría errores de mano.
 */
internal class AgreementGenerator(private val level: AgreementLevel) : StimulusGenerator {
    private val lengths = level.minWordLength..level.maxWordLength
    private val articles = AgreementLexicon.of(WordClass.ARTICLE)
    private val nouns = AgreementLexicon.of(WordClass.NOUN).filter { it.text.length in lengths }
    private val adjectives = AgreementLexicon.of(WordClass.ADJECTIVE).filter { it.text.length in lengths }

    init {
        require(nouns.isNotEmpty() && adjectives.isNotEmpty()) { "no hay palabras de $lengths letras" }
    }

    override fun generate(
        parameter: Double,
        side: Side?,
        draws: SeededDraws,
        agrees: Boolean?,
    ): GeneratedTrial {
        val concordant = agrees ?: (draws.nextInt(2) == 0)
        val phrase = agreeingPhrase(draws)
        val change = if (concordant) null else discordant(phrase, draws)
        val shown = change?.phrase ?: phrase
        check(AgreementLexicon.agree(shown) == concordant) { "la frase ${shown.map { it.text }} no es la pedida" }
        return GeneratedTrial(
            stimulus = AgreementStimulus(shown.map { it.text }, concordant, change?.index, change?.feature),
            answer = AnswerSpec(
                AnswerFormat.CHOICE,
                if (concordant) AgreementAnswer.YES else AgreementAnswer.NO,
                listOf(AgreementAnswer.YES, AgreementAnswer.NO),
            ),
            stimulusFrames = listOf(parameter.toInt()),
        )
    }

    /** Una frase que concuerda: el sustantivo manda, y el artículo y el adjetivo se buscan de sus rasgos. */
    private fun agreeingPhrase(draws: SeededDraws): List<AgreementForm> {
        val noun = draws.pick(nouns)
        val article = draws.pick(articles.filter { it.gender == noun.gender && it.number == noun.number })
        val adjective = draws.pick(
            adjectives.filter {
                it.number == noun.number && (it.gender == Gender.COMMON || it.gender == noun.gender)
            },
        )
        return when (level.structure) {
            AgreementStructure.ARTICLE_NOUN -> listOf(article, noun)
            AgreementStructure.NOUN_ADJECTIVE -> listOf(noun, adjective)
            AgreementStructure.ARTICLE_NOUN_ADJECTIVE -> listOf(article, noun, adjective)
        }
    }

    /** Una frase discordante: cuál palabra se cambió y en qué rasgo. */
    private class Change(
        val phrase: List<AgreementForm>,
        val index: Int,
        val feature: AgreementFeature,
    )

    /**
     * [phrase] con una palabra cambiada en un rasgo: se sortea entre los cambios que existen y que
     * dejan el sustantivo y el adjetivo dentro de las longitudes del nivel (`señoras` → `señora` se
     * sale del nivel 4).
     */
    private fun discordant(
        phrase: List<AgreementForm>,
        draws: SeededDraws,
    ): Change {
        val changes = phrase.indices.flatMap { index ->
            AgreementFeature.entries.mapNotNull { feature ->
                AgreementLexicon.flipped(phrase[index], feature)?.takeIf(::fits)?.let { form ->
                    Change(phrase.toMutableList().apply { set(index, form) }, index, feature)
                }
            }
        }
        return draws.pick(changes)
    }

    private fun fits(form: AgreementForm): Boolean = form.wordClass == WordClass.ARTICLE || form.text.length in lengths
}

/**
 * La serie dispersa (docs/04 §8.3): [ScatteredSeriesLevel.items] elementos en casillas sorteadas de
 * su rejilla, cada una distinta de la del anterior, para que cada elemento pida llevar la vista a otro
 * sitio. Un valor sale dos veces, nunca seguidas, y los demás una; «¿cuál salió dos veces?» con 4
 * opciones: el repetido y tres de los que salieron una vez. En los pares, el repetido es una palabra
 * que sale en dos pares distintos, y las opciones son palabras sueltas.
 */
internal class ScatteredSeriesGenerator(
    private val level: ScatteredSeriesLevel,
    words: WordPool,
) : StimulusGenerator {
    private val perItem = if (level.item == ScatteredItem.WORD_PAIR) 2 else 1
    private val values: List<String> = if (level.item == ScatteredItem.DIGIT) {
        StimulusGenerator.DIGITS.map(Char::toString)
    } else {
        words.ofLength(level.minWordLength..level.maxWordLength)
    }

    init {
        // un repetido y los demás distintos: items·perItem − 1 valores distintos
        require(values.size >= level.items * perItem - 1) { "no hay valores para ${level.items} elementos" }
        require(level.items * perItem - 1 >= StimulusGenerator.OPTION_COUNT) { "no salen cuatro opciones" }
        require(level.columns * level.rows >= 2) { "una rejilla de una casilla no pide mover la vista" }
    }

    override fun generate(
        parameter: Double,
        side: Side?,
        draws: SeededDraws,
        agrees: Boolean?,
    ): GeneratedTrial {
        val slots = level.items * perItem
        val distinct = draws.sample(values, slots - 1)
        val repeated = distinct[0]
        val multiplicity = LinkedHashMap<String, Int>().apply {
            put(repeated, 2)
            for (i in 1 until distinct.size) put(distinct[i], 1)
        }
        val sequence = apart(arrangeWithoutRepeats(multiplicity, draws), repeated)
        val items = sequence.chunked(perItem).map { it.joinToString(PAIR_GAP) }
        val cells = ArrayList<Int>(items.size)
        repeat(items.size) {
            val previous = cells.lastOrNull()
            cells += draws.pick((0 until level.columns * level.rows).filter { it != previous })
        }
        val foils = draws.sample(distinct.drop(1), StimulusGenerator.OPTION_COUNT - 1)
        return GeneratedTrial(
            stimulus = ScatteredSeriesStimulus(items, cells, level.columns, level.rows),
            answer = choiceAnswer(repeated, foils, draws),
            stimulusFrames = List(items.size) { parameter.toInt() },
        )
    }

    /**
     * En los pares, que las dos veces del repetido no caigan en el mismo par: si caen, la segunda se
     * cambia con la primera palabra de otro par. Sin pares la deja como está.
     */
    private fun apart(
        sequence: List<String>,
        repeated: String,
    ): List<String> {
        val out = sequence.toMutableList()
        val first = out.indexOf(repeated)
        val second = out.lastIndexOf(repeated)
        if (perItem > 1 && first / perItem == second / perItem) {
            val swap = out.indices.first { it / perItem != first / perItem }
            out[second] = out[swap].also { out[swap] = out[second] }
        }
        return out
    }

    private companion object {
        /** Lo que separa las dos palabras de un par: dos espacios, como en el original. */
        const val PAIR_GAP = "  "
    }
}

/** La respuesta de posición: «1»…«n». */
private fun positionAnswer(
    position: Int,
    count: Int,
): AnswerSpec = AnswerSpec(
    format = AnswerFormat.POSITION,
    expected = (position + 1).toString(),
    options = (1..count).map(Int::toString),
)

/** Una pregunta de elegir una: la correcta y las falsas, en un orden sorteado. */
private fun choiceAnswer(
    correct: String,
    foils: List<String>,
    draws: SeededDraws,
): AnswerSpec = AnswerSpec(AnswerFormat.CHOICE, correct, draws.shuffled(listOf(correct) + foils))

/**
 * Una serie con la multiplicidad [multiplicity] (palabra → veces) sin dos iguales seguidas, sorteada.
 * Voraz con comprobación: en cada posición se sortea entre las palabras que dejan el resto colocable
 * —ninguna con más de la mitad de los huecos que quedan, redondeada hacia arriba, y la que se acaba
 * de poner con no más de la mitad hacia abajo—, con probabilidad proporcional a las veces que quedan.
 */
internal fun arrangeWithoutRepeats(
    multiplicity: Map<String, Int>,
    draws: SeededDraws,
): List<String> {
    val keys = multiplicity.keys.toList()
    val left = IntArray(keys.size) { multiplicity.getValue(keys[it]) }
    val total = left.sum()
    require(feasible(left, -1, total)) { "no se puede ordenar $multiplicity sin repetir" }
    val result = ArrayList<String>(total)
    var previous = -1
    for (placed in 0 until total) {
        val remaining = total - placed
        val options = keys.indices.filter { i ->
            i != previous && left[i] > 0 && feasible(left.copyOf().also { it[i]-- }, i, remaining - 1)
        }
        var ticket = draws.nextInt(options.sumOf { left[it] })
        var chosen = options.first()
        for (i in options) {
            if (ticket < left[i]) {
                chosen = i
                break
            }
            ticket -= left[i]
        }
        left[chosen]--
        result += keys[chosen]
        previous = chosen
    }
    return result
}

/** Si [left] se puede colocar en [slots] huecos sin repetir, empezando por algo distinto de [previous]. */
private fun feasible(
    left: IntArray,
    previous: Int,
    slots: Int,
): Boolean = left.indices.all { i ->
    if (i == previous) left[i] <= slots / 2 else left[i] <= (slots + 1) / 2
}
