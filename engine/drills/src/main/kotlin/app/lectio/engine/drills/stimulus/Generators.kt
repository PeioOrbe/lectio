package app.lectio.engine.drills.stimulus

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.SeededDraws
import app.lectio.engine.drills.field.FieldGeometry
import app.lectio.engine.drills.field.Side
import app.lectio.engine.drills.levels.ColumnLevel
import app.lectio.engine.drills.levels.CountingLevel
import app.lectio.engine.drills.levels.LevelParams
import app.lectio.engine.drills.levels.OddOneOutLevel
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
fun interface StimulusGenerator {
    /** Un ensayo con el parámetro en [parameter]; [side] solo lo usa el campo visual. */
    fun generate(
        parameter: Double,
        side: Side?,
        draws: SeededDraws,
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
        }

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
    ): GeneratedTrial {
        val target = draws.pick(candidates)
        // distractoras de longitud parecida: que la objetivo no salte por ser la más larga
        val distractors = similarWords(target, setOf(target), words, level.slots - 1, draws)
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
    words: WordPool,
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
    ): GeneratedTrial {
        val length = parameter.toInt()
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
    ): GeneratedTrial {
        val count = parameter.toInt()
        require(count >= 1 && candidates.size >= 2 * count) { "no hay ${2 * count} palabras para un grupo de $count" }
        val shown = draws.sample(candidates, count)
        val used = shown.toMutableSet()
        val foils = shown.map { word -> similarWords(word, used, words, 1, draws).single().also { used += it } }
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
    ): GeneratedTrial {
        val where = side ?: Side.RIGHT
        require(where != Side.CENTER) { "la sonda del campo visual va a un lado" }
        val stimulus = layout.place(where, parameter, candidates, draws)
        val probe = stimulus.probe.text
        val onScreen = stimulus.words.map { it.text }.toSet()
        val foils = similarWords(probe, onScreen, words, StimulusGenerator.OPTION_COUNT - 1, draws)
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
    ): GeneratedTrial {
        val slots = 2 * level.rows
        val shown = draws.sample(candidates, slots)
        val probe = shown[draws.nextInt(slots)]
        val foils = similarWords(probe, shown.toSet(), words, StimulusGenerator.OPTION_COUNT - 1, draws)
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
 * [count] palabras distintas de [words], ninguna de [exclude] ni igual a [like], de su misma
 * longitud si hay bastantes; si no, se abre la horquilla de uno en uno.
 */
internal fun similarWords(
    like: String,
    exclude: Set<String>,
    words: WordPool,
    count: Int,
    draws: SeededDraws,
): List<String> {
    for (spread in 0..MAX_LENGTH_SPREAD) {
        val range = maxOf(1, like.length - spread)..(like.length + spread)
        val candidates = words.ofLength(range).filter { it != like && it !in exclude }
        if (candidates.size >= count) return draws.sample(candidates, count)
    }
    throw IllegalArgumentException("no hay $count palabras parecidas a «$like» en el conjunto ${words.id}")
}

private const val MAX_LENGTH_SPREAD = 8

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
