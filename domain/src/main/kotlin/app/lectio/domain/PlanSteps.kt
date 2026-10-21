package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillType
import app.lectio.core.model.FixationLimits
import app.lectio.core.model.GuideLevel
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.asPaged
import app.lectio.core.model.corpus.CorpusSchema
import app.lectio.engine.adaptive.LevelDefinition
import java.time.Duration

/**
 * Los pasos de la completa y de la corta (docs/07 §7.1–7.2, docs/07 §7.1–7.2), con su
 * texto y su configuración congelada y todavía sin WPM, que pone después [PlanTrainingSession] bucket a
 * bucket. Cada paso toma su índice en el orden en que se añade, y las preguntas nombran la lectura por
 * la que preguntan por el índice que esta recibió.
 */
@Suppress("TooManyFunctions") // un constructor por tipo de paso: nombrarlos es lo que hace legibles los planes
internal object PlanSteps {
    /**
     * Los once pasos de la completa. [others] son los textos de los pasos de lectura que no son del
     * nivel, en el orden de sus pasos (fijaciones, primero del par, segundo del par, grupos), y [level]
     * el del nivel. [before] son las completas empezadas antes, que ordenan el par sin sorteo: en par,
     * RSVP primero; en impar, RSVP con ORP.
     */
    fun full(
        before: Int,
        others: List<PlannedText>,
        level: PlannedText,
        configs: StepConfigs,
    ): List<PlannedStep> {
        val reads = others.iterator()
        val orpFirst = before % 2 == 1
        val session = configs.level
        val steps = Steps()
        steps.add { PlannedStep(it, BlockKind.WARMUP, ReadingMode.PERIPHERAL_DRILL, FULL_WARMUP, session) }
        steps.add { fixation(it, FULL_FIXATION, reads.next(), configs) }
        steps.add { drill(it, BlockKind.VISUAL_FIELD, DrillType.VISUAL_FIELD, FULL_VISUAL_FIELD, session) }
        val first = steps.add { pair(it, orp = orpFirst, reads.next(), configs) }
        steps.add { questions(it, first, DelayBucket.IMMEDIATE, PAIR_QUESTIONS, PAIR_TEST, session) }
        val second = steps.add { pair(it, orp = !orpFirst, reads.next(), configs) }
        steps.add { questions(it, second, DelayBucket.IMMEDIATE, PAIR_QUESTIONS, PAIR_TEST, session) }
        steps.add { chunked(it, reads.next(), configs) }
        val levelIndex = steps.add { levelStep(it, FULL_LEVEL_READING, level, configs) }
        val levelQuestions = session.questionsPerBlock
        steps.add { questions(it, levelIndex, DelayBucket.IMMEDIATE, levelQuestions, FULL_LEVEL_TEST, session) }
        // la retención, del primero del par: el retraso mayor, y alterna sola con el orden del par
        steps.add { questions(it, first, DelayBucket.MIN_10, PAIR_QUESTIONS, FULL_RETENTION, session) }
        check(!reads.hasNext()) { "sobran textos para los pasos de la completa" }
        return steps.all
    }

    /**
     * Los cuatro pasos de la corta, con el paso que rota [rotation]. [others] es el texto de las
     * fijaciones, si le tocan, y [level] el del nivel. Sus preguntas son cuatro, o las seis que puntúan
     * de la variante si el texto del nivel es del corpus (docs/07 §7.2): con cuatro, medio
     * conjunto curado se gastaría sin preguntar.
     */
    fun short(
        rotation: ShortRotation,
        others: List<PlannedText>,
        level: PlannedText,
        configs: StepConfigs,
    ): List<PlannedStep> {
        val session = configs.level
        val steps = Steps()
        steps.add { PlannedStep(it, BlockKind.WARMUP, ReadingMode.PERIPHERAL_DRILL, SHORT_WARMUP, session) }
        steps.add {
            when (rotation) {
                ShortRotation.VisualField ->
                    drill(it, BlockKind.VISUAL_FIELD, DrillType.VISUAL_FIELD, SHORT_ROTATING, session)
                is ShortRotation.Processing -> drill(it, BlockKind.DRILL, rotation.drill, SHORT_ROTATING, session)
                ShortRotation.Fixation -> fixation(it, SHORT_ROTATING, others.single(), configs)
            }
        }
        val levelIndex = steps.add { levelStep(it, SHORT_LEVEL_READING, level, configs) }
        val count = if (level.curated) CorpusSchema.SCORING_QUESTIONS_PER_SET else SHORT_QUESTIONS
        steps.add { questions(it, levelIndex, DelayBucket.IMMEDIATE, count, SHORT_TEST, session) }
        return steps.all
    }

    /**
     * Los seis pasos de la línea base (docs/10 §84d, docs/07 §6.2): los dos [texts]
     * reservados de la ronda en el modo 1, cada uno con sus diez preguntas (§84b), y después el campo
     * visual y el elemento distinto, que son el ejercicio de campo visual y el de procesamiento que
     * §84d añade a §84b.
     *
     * Los dos textos se leen con la **misma** configuración [config], la del modo 1 de una columna y sin
     * marcapasos: es la condición de control (docs/07 §2.4), y las dos lecturas tienen que ser
     * comparables entre sí y con la segunda ronda. Ningún paso lleva `targetWpm`: el ritmo lo pone quien
     * lee, que es lo que la línea base mide. Ninguno es `forLevel`: la línea base se mide antes de
     * entrenar y no cuenta para ningún nivel (docs/10 §83b).
     */
    fun baseline(
        texts: List<PlannedText>,
        config: SessionConfigSnapshot,
    ): List<PlannedStep> {
        require(texts.size == BASELINE_TEXTS) { "la línea base lee $BASELINE_TEXTS textos, no ${texts.size}" }
        val steps = Steps()
        texts.forEach { text ->
            val reading = steps.add { conventional(it, text, config) }
            steps.add { questions(it, reading, DelayBucket.IMMEDIATE, BASELINE_QUESTIONS, BASELINE_TEST, config) }
        }
        steps.add { drill(it, BlockKind.VISUAL_FIELD, DrillType.VISUAL_FIELD, BASELINE_VISUAL_FIELD, config) }
        steps.add { drill(it, BlockKind.DRILL, DrillType.ODD_ONE_OUT, BASELINE_DRILL, config) }
        return steps.all
    }

    /**
     * Una lectura del modo 1: la condición de control, cronometrada y sin ritmo impuesto (docs/07 §2.4).
     * Su tipo es `REAL_TEXT`, el que `SessionStepRecord.kindFor` da al modo 1, y no `COLUMNS`: la línea
     * base lee una columna.
     */
    private fun conventional(
        index: Int,
        text: PlannedText,
        config: SessionConfigSnapshot,
    ) = PlannedStep(
        index = index,
        kind = SessionStepRecord.kindFor(ReadingMode.CONVENTIONAL),
        mode = ReadingMode.CONVENTIONAL,
        plannedMillis = BASELINE_READING,
        config = config,
        reading = text,
    )

    /** Los pasos en el orden en que se añaden: cada uno recibe el índice siguiente, que [add] devuelve. */
    private class Steps {
        val all = mutableListOf<PlannedStep>()

        fun add(make: (index: Int) -> PlannedStep): Int {
            val index = all.size
            all += make(index)
            return index
        }
    }

    /** Las fijaciones: un trozo en el modo 5 con guía alta (docs/07 §7.1, bloque 2). */
    private fun fixation(
        index: Int,
        plannedMillis: Long,
        text: PlannedText,
        configs: StepConfigs,
    ) = PlannedStep(
        index = index,
        kind = BlockKind.FIXATION,
        mode = ReadingMode.GUIDED_FIXATIONS,
        plannedMillis = plannedMillis,
        config = configs.fixation,
        reading = text,
    )

    /**
     * Los grupos: un trozo con las palabras por fijación del nivel (docs/07 §7.1, bloque 6; cierra G133).
     * Su modo es el que el lector presenta con esa configuración ([readerMode]), no el nombre del bloque:
     * en el nivel 1 hay una palabra por fijación, y un grupo de una palabra es palabra a palabra. Así el
     * paso se guarda con el modo que se vio y pide su WPM al bucket de lo que se lee (docs/04
     * §6.6); sigue siendo el bloque 6 por su tipo, `CHUNKED`, que no lo confunde con el par.
     */
    private fun chunked(
        index: Int,
        text: PlannedText,
        configs: StepConfigs,
    ): PlannedStep {
        val config = configs.chunked
        return PlannedStep(
            index = index,
            kind = BlockKind.CHUNKED,
            mode = config.readerMode(paged = false),
            plannedMillis = FULL_CHUNKED,
            config = config,
            reading = text,
        )
    }

    /** Un paso del par: RSVP con o sin ORP, y nada más cambia entre los dos. */
    private fun pair(
        index: Int,
        orp: Boolean,
        text: PlannedText,
        configs: StepConfigs,
    ): PlannedStep {
        val mode = if (orp) ReadingMode.RSVP_ORP else ReadingMode.RSVP
        val kind = SessionStepRecord.kindFor(mode)
        return PlannedStep(index, kind, mode, PAIR_READING, configs.rsvp(orp), reading = text)
    }

    /** El paso del texto del nivel: el modo del programa, con la guía del nivel, y el que cuenta para él. */
    private fun levelStep(
        index: Int,
        plannedMillis: Long,
        text: PlannedText,
        configs: StepConfigs,
    ) = PlannedStep(
        index = index,
        kind = BlockKind.REAL_TEXT,
        mode = PlanProgramSession.PROGRAM_MODE,
        plannedMillis = plannedMillis,
        config = configs.level,
        forLevel = true,
        reading = text,
    )

    /**
     * Un ejercicio. No lee un texto con ritmo propio, así que no tiene familia ni bucket: va con el modo
     * del campo visual, el único de los diez modos que es un ejercicio (docs/07 §3), también en los de
     * procesamiento; qué ejercicio es lo dice [DrillType].
     */
    private fun drill(
        index: Int,
        kind: BlockKind,
        type: DrillType,
        plannedMillis: Long,
        config: SessionConfigSnapshot,
    ) = PlannedStep(index, kind, ReadingMode.PERIPHERAL_DRILL, plannedMillis, config, drillType = type)

    @Suppress("LongParameterList") // qué paso, por qué lectura, cuándo, cuántas, cuánto dura y con qué configuración
    private fun questions(
        index: Int,
        about: Int,
        delay: DelayBucket,
        count: Int,
        plannedMillis: Long,
        config: SessionConfigSnapshot,
    ) = PlannedStep(
        index = index,
        kind = BlockKind.TEST,
        mode = ReadingMode.COMPREHENSION_TEST,
        plannedMillis = plannedMillis,
        config = config,
        aboutStepIndex = about,
        delayBucket = delay,
        questionCount = count,
    )

    private fun minutes(n: Long): Long = Duration.ofMinutes(n).toMillis()

    private fun seconds(n: Long): Long = Duration.ofSeconds(n).toMillis()

    /** Tres preguntas tras cada paso del par, y tres guardadas para la retención (docs/10, 23-09-2026). */
    private const val PAIR_QUESTIONS = 3

    /** Cuatro en la corta con un texto propio (docs/07 §7.2). */
    private const val SHORT_QUESTIONS = 4

    // Los minutos orientativos de docs/07 §7.1 (la completa) y §7.2 (la corta).
    private val FULL_WARMUP = minutes(2)
    private val FULL_FIXATION = minutes(3)
    private val FULL_VISUAL_FIELD = minutes(3)

    /** Cada paso del par dura 4 minutos con sus tres preguntas, que son unos 40 s: la lectura, el resto. */
    private val PAIR_TEST = seconds(40)
    private val PAIR_READING = minutes(4) - PAIR_TEST
    private val FULL_CHUNKED = minutes(3)
    private val FULL_LEVEL_READING = minutes(4)
    private val FULL_LEVEL_TEST = minutes(2)
    private val FULL_RETENTION = minutes(1)
    private val SHORT_WARMUP = minutes(1)
    private val SHORT_ROTATING = minutes(2)
    private val SHORT_LEVEL_READING = minutes(3)

    /** Minuto y medio de preguntas. */
    private val SHORT_TEST = seconds(90)

    // Los minutos orientativos de la línea base: docs/10 §84d la describe como «unos 20 minutos».
    private val BASELINE_READING = minutes(5)
    private val BASELINE_TEST = minutes(3)
    private val BASELINE_VISUAL_FIELD = minutes(3)
    private val BASELINE_DRILL = minutes(2)
}

/**
 * El paso que rota en la corta (docs/07 §7.2), por el número de cortas empezadas antes: campo visual,
 * un ejercicio de procesamiento, fijaciones, y vuelta a empezar. En las que tocan ejercicio, los seis de
 * procesamiento van uno detrás de otro: con la corta número *n* en el turno del ejercicio, antes
 * tocaron ejercicio *n* / 3 cortas, y le toca el siguiente a esas. Se deduce del recuento sin mirar qué
 * ejercicio hizo cada una: la rotación es una función del recuento, así que las que tocaron ejercicio
 * son exactamente esas.
 */
internal sealed interface ShortRotation {
    /** Si el paso lee un trozo (las fijaciones). */
    val reads: Boolean get() = this == Fixation

    data object VisualField : ShortRotation

    data class Processing(val drill: DrillType) : ShortRotation

    data object Fixation : ShortRotation

    companion object {
        /**
         * Los ejercicios de procesamiento, en el orden de docs/07 §5: los seis de la fase 6 y, detrás, la
         * concordancia y la serie dispersa (docs/04 §8.2–§8.3). Al pasar de seis a ocho cambia qué ejercicio
         * toca en las cortas siguientes, y no importa: la rotación reparte la práctica, no mide nada.
         */
        val PROCESSING: List<DrillType> = listOf(
            DrillType.ODD_ONE_OUT,
            DrillType.TARGET_DETECTION,
            DrillType.NUMBER_FLASH,
            DrillType.LETTER_FLASH,
            DrillType.COUNTING,
            DrillType.WORD_GROUP_FLASH,
            DrillType.AGREEMENT,
            DrillType.SCATTERED_SERIES,
        )

        private const val TURNS = 3

        /** La rotación de la corta que empieza con [before] cortas empezadas antes. */
        fun of(before: Int): ShortRotation = when (before % TURNS) {
            0 -> VisualField
            1 -> Processing(PROCESSING[(before / TURNS) % PROCESSING.size])
            else -> Fixation
        }
    }
}

/**
 * Las configuraciones congeladas de los pasos de un plan (docs/07 §7.1; CLAUDE.md, regla
 * 6). La base son las preferencias coherentes con la presentación del nivel aplicada (su guía y sus
 * palabras por fijación, `LevelPresentation.applyTo`); cada paso cambia lo suyo:
 * - **sobre página** (el modo 5: fijaciones y el texto del nivel): la letra de la página, sin guía
 *   central ([asPaged]), y otra vez el nivel encima, como la presenta el lector
 *   (`ReaderPresentation.presented`); las fijaciones, además, con guía 3;
 * - **el par**: una palabra por fijación —si no, el lector lo leería como grupos— y el ORP apagado en
 *   el RSVP y encendido en el RSVP con ORP; nada más cambia entre los dos;
 * - **grupos**: las palabras por fijación del nivel, que ya trae la base.
 *
 * Si el ORP que queda encendido usa la estrategia A/B, la semilla de su alternancia se sortea una vez y
 * va en todos los pasos que la usan: se guarda con cada uno (docs/04 §3.1).
 */
internal class StepConfigs(
    prefs: UserPreferences,
    level: LevelDefinition,
    lexiconId: String,
    seed: () -> Long,
) {
    private val abSeed: Long by lazy(seed)
    private val plain = SessionConfigSnapshot.of(prefs, lexiconId, orpAbSeed = null)
    private val presentation = level.presentation

    /** La del texto del nivel en el modo 5, que es también la de la sesión. */
    val level: SessionConfigSnapshot = seeded(presentation.applyTo(plain.asPaged()))

    /** La de las fijaciones: la página del nivel con toda la guía. */
    val fixation: SessionConfigSnapshot =
        seeded(presentation.applyTo(plain.asPaged()).copy(guideLevel = GuideLevel.ZONE_AND_DIM.level))

    /** La de los grupos: las palabras por fijación del nivel. */
    val chunked: SessionConfigSnapshot = seeded(presentation.applyTo(plain))

    /** La de un paso del par: palabra a palabra, con el ORP apagado o encendido. */
    fun rsvp(orp: Boolean): SessionConfigSnapshot = seeded(
        presentation.applyTo(plain).copy(orpEnabled = orp, wordsPerFixation = FixationLimits.MIN_WORDS_PER_FIXATION),
    )

    private fun seeded(config: SessionConfigSnapshot): SessionConfigSnapshot =
        if (usesAbStrategy(config.orpEnabled, config.orpStrategyId)) config.copy(orpAbSeed = abSeed) else config
}
