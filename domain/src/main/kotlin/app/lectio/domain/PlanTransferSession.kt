package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.FixationLimits
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.TransferTestRecord
import app.lectio.core.model.coherent
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.engine.drills.SeededDraws
import app.lectio.engine.tokenizer.LanguageProfile
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/*
 * La ronda de pruebas de transferencia (docs/08 §4): qué lee cada prueba, en qué modo, con qué
 * preguntas y contra qué texto se equipara. Como la línea base, es **un plan y nada más**: no escribe
 * nada, lo enseña la pantalla y lo escribiría quien empiece la sesión.
 *
 * Qué toca y cada cuánto lo dice [TransferSchedule]; aquí se decide con qué se hace.
 */

/**
 * Los ítems que pide una prueba: los mismos que la línea base ([BASELINE_QUESTIONS]), porque es la misma
 * clase de medida —las **dos variantes curadas del texto a la vez y sin reparto**, que son 10–12 ítems
 * (docs/06 §2.4 y §7)—. Es lo que se pide: las que de verdad se enseñan son las que den las variantes
 * que queden sin usar, y eso lo resuelve el paso al prepararse (`PrepareStepQuestions.measure`).
 */
const val TRANSFER_QUESTIONS = BASELINE_QUESTIONS

/** ±0,05 de dificultad entre una prueba y la anterior de su número (docs/08 §4.2). */
const val TRANSFER_DIFFICULTY_TOLERANCE = 0.05

/** ±10 % de palabras (docs/08 §4.2), medido sobre el trozo de referencia. */
const val TRANSFER_LENGTH_TOLERANCE = 0.10

/** «Dificultad > 0,7» de la prueba 4 (docs/08 §4.1), estricto como lo escribe la tabla. */
const val TRANSFER_HARD_DIFFICULTY = 0.7

/**
 * «Misma hora del día ±3 h cuando sea posible» (docs/08 §4.2). **Se sugiere y no se impone**: es una
 * condición del momento de leer, no del plan, y bloquear una ronda por la hora costaría la medida entera
 * de ese hito. El plan dice a qué hora se hizo la ronda anterior y quien lee decide.
 */
val TRANSFER_TIME_OF_DAY_TOLERANCE: Duration = Duration.ofHours(3)

/**
 * A qué texto se equipara una prueba y cuánto se parece al de la anterior de su número (docs/08 §4.2).
 * Son las cuatro columnas que `transfer_test` guarda de la equiparación, en el mismo orden, para que
 * quien escriba la fila las copie sin decidir nada más.
 *
 * @property referenceSegmentId el trozo de la prueba anterior de ese número; null si no había ninguna.
 * @property difficultyDelta la dificultad de este trozo menos la de la referencia, con signo; null sin
 *   referencia.
 * @property lengthRatio las palabras de este trozo entre las de la referencia; null sin referencia.
 * @property matched si cumplió las dos tolerancias, **con los bordes dentro** (docs/08 §4.2: ±10 % de
 *   palabras y ±0,05 de dificultad). Se decide en decimal exacto y no con [distance]: en coma flotante
 *   550 palabras frente a 500 o 0,65 frente a 0,60 quedan a 1,0000000000000009 tolerancias y saldrían
 *   fuera, mientras 450 entraba; es la misma clase de fallo que `TargetBounds` ya evita. Una referencia sin
 *   palabras no cumple nunca. **null es «no había con qué equiparar»**, que no es lo mismo que un false:
 *   un false dice que se usó el más cercano porque ninguno cumplía, y quien lo pinte tiene que decirlo
 *   (decidido al abrir la fase 8).
 */
data class TransferMatch(
    val referenceSegmentId: String?,
    val difficultyDelta: Double?,
    val lengthRatio: Double?,
    val matched: Boolean?,
) {
    /**
     * A cuántas tolerancias de la referencia queda, **la peor de las dos**: 0 sin referencia y 1
     * justo en el borde. Con la peor de las dos y no con la suma, «cumple» sería `distance <= 1` si la
     * aritmética fuera exacta (con la suma, dos desvíos de media tolerancia sumarían más que uno de una
     * sola y el que cumple perdería). No lo es: en coma flotante un candidato justo en el borde puede
     * quedar a 1,0000000000000009, así que esta cifra **solo ordena** y no decide. Lo que decide es
     * [matched], en decimal exacto, y quien elige ordena primero por [matched] y después por esta
     * distancia, para que el mínimo nunca deje fuera uno que cumple (docs/08 §4.2).
     *
     * Una referencia sin palabras deja el cociente en infinito: queda fuera de tolerancia y se elige
     * solo si no hay otra opción, que es lo que se quiere de un dato imposible.
     */
    val distance: Double
        get() {
            val difficulty = difficultyDelta?.let { abs(it) / TRANSFER_DIFFICULTY_TOLERANCE } ?: 0.0
            val length = lengthRatio?.let { abs(it - 1.0) / TRANSFER_LENGTH_TOLERANCE } ?: 0.0
            return max(difficulty, length)
        }

    companion object {
        /** La equiparación de [segment] contra [reference]; sin referencia, las tres cifras nulas. */
        fun of(
            segment: TextSegmentRecord,
            reference: TextSegmentRecord?,
        ): TransferMatch = if (reference == null) {
            TransferMatch(referenceSegmentId = null, difficultyDelta = null, lengthRatio = null, matched = null)
        } else {
            TransferMatch(
                referenceSegmentId = reference.id,
                difficultyDelta = segment.difficultyScore - reference.difficultyScore,
                lengthRatio = segment.wordCount.toDouble() / reference.wordCount,
                matched = withinLength(segment.wordCount, reference.wordCount) &&
                    withinDifficulty(segment.difficultyScore, reference.difficultyScore),
            )
        }

        /**
         * ±10 % de palabras sobre la referencia, borde incluido y en decimal exacto: `|seg − ref| ≤ ref · 0,10`.
         * Una referencia sin palabras no se cumple nunca: no hay porcentaje de nada.
         */
        private fun withinLength(
            words: Int,
            referenceWords: Int,
        ): Boolean {
            if (referenceWords <= 0) return false
            val gap = BigDecimal.valueOf(abs(words.toLong() - referenceWords.toLong()))
            val allowed = BigDecimal.valueOf(referenceWords.toLong()) * BigDecimal.valueOf(TRANSFER_LENGTH_TOLERANCE)
            return gap <= allowed
        }

        /** ±0,05 de dificultad, borde incluido y en decimal exacto, como `TargetBounds`. */
        private fun withinDifficulty(
            difficulty: Double,
            referenceDifficulty: Double,
        ): Boolean = BigDecimal.valueOf(difficulty).subtract(BigDecimal.valueOf(referenceDifficulty)).abs() <=
            BigDecimal.valueOf(TRANSFER_DIFFICULTY_TOLERANCE)
    }
}

/**
 * Una prueba de la ronda, con lo que hace falta para leerla y para anotarla después: qué prueba es, qué
 * texto y trozo lee, contra qué se equipara y **en qué pasos** del plan cae.
 *
 * [readingStepIndex] es el `stepIndex` con que la fila de `transfer_test` se ata a su medida: la fila es
 * una por prueba y por paso de lectura, que es quien la mide (docs/03 §2.9).
 */
data class PlannedTransferTest(
    val probe: TransferProbe,
    val text: PlannedText,
    val match: TransferMatch,
    val readingStepIndex: Int,
    val questionsStepIndex: Int,
)

/**
 * Lo que le falta a una prueba para poder hacerse, como [BaselineRequirement] con la línea base: se dice
 * qué falta en vez de rellenar con un texto que no vale.
 *
 * @property unread cuántos textos curados sin leer cumplen **lo demás** que pide la prueba (la reserva de
 *   la 3, la dificultad de la 4) pero no tienen ninguna variante de calidad A sin usar. Los dos casos no
 *   se arreglan igual, y esta cifra los separa: con [unread] > 0 el material existe y lo que le falta es
 *   **tu firma** (A5, docs/06 §2.4), que es el caso de hoy con los doce textos del MVP; con 0 no hay
 *   texto que cumpla, y lo que falta es ampliar el corpus. Nunca se rellena con calidad B (regla 8).
 */
data class TransferRequirement(
    val probe: TransferProbe,
    val unread: Int,
)

/**
 * El plan de la ronda que toca, o lo que le falta. La forma es la de [TrainingPlan] —`Ready` con sus
 * pasos, `Missing` diciendo qué falta— y **no es un [TrainingPlan]**: no lo puede ser hoy, porque
 * `SessionPlanKind` no tiene ningún valor para una ronda de transferencia y `TrainingPlan.Ready` exige un
 * paso del nivel en todo lo que no sea la línea base. Poner `BASELINE` para que compilara escribiría en
 * `session.planKind` que una prueba de transferencia es una línea base, que es exactamente la clase de
 * dato falso que este proyecto no se puede permitir. Queda dicho en el informe de la capa B.
 */
sealed interface TransferPlan {
    val round: TransferRound

    /**
     * Hay ronda: las pruebas que se pueden hacer, sus pasos en orden y las que se quedan fuera.
     *
     * **La ronda es parcial si hace falta**, y es una decisión: una prueba sin texto no impide las otras.
     * Si una ronda fuera todo o nada, la 3 —que pide un texto curado reservado para ella, y el corpus del
     * MVP no tiene ninguno— dejaría sin hacer para siempre las rondas de cada 20 sesiones. Lo que se
     * queda fuera sigue pendiente en su hito siguiente ([TransferSchedule]), así que no se pierde.
     *
     * @property steps dos pasos por prueba, en el orden sorteado: la lectura y sus preguntas. **Ninguno
     *   es del nivel** (docs/10 §118b: solo cuentan las sesiones del programa) y ninguno es un
     *   calentamiento: un calentamiento entrena, y esto mide.
     * @property sameTimeOfDayAs cuándo empezó la ronda anterior, para poder decir la hora del día que
     *   §4.2 sugiere (±[TRANSFER_TIME_OF_DAY_TOLERANCE]); null si es la primera. **No bloquea nada.**
     * @property orderSeed la semilla del sorteo del orden. **Ninguna columna la guarda**, y no hace falta:
     *   lo que hay que poder reconstruir es qué se leyó y en qué orden, y eso lo guardan los propios pasos
     *   (`session_step.stepIndex`). Va aquí para que el orden sea reproducible desde el test y para que la
     *   pantalla pueda decirlo si algún día importa.
     */
    data class Ready(
        override val round: TransferRound,
        val tests: List<PlannedTransferTest>,
        val steps: List<PlannedStep>,
        val missing: List<TransferRequirement>,
        val sameTimeOfDayAs: Instant?,
        val orderSeed: Long,
    ) : TransferPlan {
        init {
            require(tests.isNotEmpty()) { "una ronda sin ninguna prueba que se pueda hacer es Missing" }
            require(steps.map { it.index } == steps.indices.toList()) { "los pasos van de 0 a ${steps.size - 1}" }
            require(steps.none { it.forLevel }) { "una prueba de transferencia no cuenta para ningún nivel" }
            require(tests.map { it.text.segment.id }.distinct().size == tests.size) {
                "dos pruebas de la misma ronda no leen el mismo trozo"
            }
        }
    }

    /** No se puede hacer ninguna de las pruebas de la ronda, y se dice por qué una por una. */
    data class Missing(
        override val round: TransferRound,
        val missing: List<TransferRequirement>,
    ) : TransferPlan {
        init {
            require(missing.isNotEmpty()) { "un plan que falta dice qué le falta" }
        }
    }
}

/**
 * El plan de la ronda de pruebas de transferencia que toca (docs/08 §4), como datos y **sin escribir
 * nada**: lo mismo que [PlanBaselineSession] hace con la línea base, y por los mismos motivos.
 *
 * **Las pruebas** son las que [TransferSchedule] diga que están pendientes, todas en **una sola sesión**
 * y en **orden sorteado** con semilla: con un orden fijo, la que fuera siempre la última se leería
 * siempre con más cansancio encima, y con N=1 esa diferencia es grande comparada con lo que se busca.
 * Cada prueba son dos pasos, como en la línea base: su lectura y sus preguntas.
 *
 * **Los modos** (docs/08 §4.2): la 1 en RSVP palabra a palabra al objetivo vigente de su bucket; las
 * **2, 3 y 4 en el modo 1**, una columna, sin marcapasos y sin guía —«una página normal»—, con la misma
 * configuración congelada que la línea base (`conventionalPage`) y **sin `targetWpm`**: el ritmo lo pone
 * quien lee, que es lo que se mide. La 2 es el juez del proyecto y la app **no dice cuál es la clave**
 * (docs/10 §134c): aquí el número solo viaja en los datos, y ninguna cadena sale de este fichero.
 *
 * **Los textos** son del corpus curado, de calidad **A** y con una variante **nunca usada**, y sin leer:
 * es la regla de oro (docs/06 §1, CLAUDE.md regla 8), y es también la razón de que hoy el camino normal
 * sea `Missing`. Cada prueba pide además lo suyo: la 3, un texto **reservado para la transferencia**
 * (`reservedFor = TRANSFER`, el género no entrenado de docs/06 §2.5); la 4, dificultad por encima de
 * [TRANSFER_HARD_DIFFICULTY]; las 1 y 2, uno **sin reserva**, porque gastar en ellas el reservado de la 3
 * dejaría a la 3 sin texto y a la línea base sin los suyos.
 *
 * **La ventana de 10 minutos de docs/08 §4.1 (la prueba 5) no es un paso de este plan, y hay que decir
 * por qué**: una medida comparable enseña las dos variantes del texto **juntas** en la prueba inmediata
 * (docs/06 §2.4 y §7), así que no queda ninguna para preguntar a los diez minutos —la variante C no
 * existe—. Un paso `MIN_10` nacería sin nada que preguntar y se saltaría solo, llenando los datos de
 * ventanas «sin medir» que no dicen nada de la retención. Es la misma decisión que la línea base tomó por
 * el mismo motivo (docs/07 §6.2), y espera a que exista la variante C. La de 24 h es una sonda de
 * `retention_probe` y tampoco se planifica aquí.
 *
 * **El plan no escribe nada**: la sesión con `plannedBy = TRANSFER_TEST` y **una fila de `transfer_test`
 * por prueba** las escribe [StartTransferRound], al final de este mismo fichero. Las filas van al empezar
 * y no al terminar, para que una ronda abandonada a mitad quede como lo que es —una prueba que se intentó
 * y no se midió— y no como una que nunca existió.
 */
// LongParameterList: los cuatro puertos que consulta, el corpus, el adaptativo, el léxico y las semillas.
// TooManyFunctions: una por decisión —qué textos valen, cuál se elige, qué modo lee cada prueba—, que es
// lo que hace legible el plan, como en `PlanSteps`.
@Suppress("LongParameterList", "TooManyFunctions")
class PlanTransferSession(
    private val texts: TextRepository,
    private val sessions: SessionRepository,
    private val settings: SettingsRepository,
    private val transfers: TransferRepository,
    /** Para saber si al trozo le queda alguna variante de calidad A sin usar: sin ella no hay medida. */
    private val curated: CuratedSource,
    /** El objetivo vigente del bucket de la prueba 1; nunca un sondeo (ver [rsvpStep]). */
    private val suggest: SuggestedStart,
    private val language: LanguageProfile,
    private val seeds: SeedSource,
    /**
     * Los experimentos, solo para **no gastar el texto que una plaza espera** ([candidates]). Las dos
     * medidas comen del mismo fondo —curado, de calidad A y sin leer— y pueden coexistir: un experimento
     * no mueve el recuento de sesiones de entrenamiento que dispara una ronda, así que la ronda vence con
     * el experimento a medias. Sin este descuento la ronda se llevaría el trozo de una plaza y la plaza no
     * tendría forma de enterarse.
     *
     * **La prioridad, dicha en voz alta**: manda el experimento, porque su reparto está **preregistrado**
     * y cambiarlo a mitad rompe el contrapeso, mientras que una ronda de transferencia que no encuentra
     * texto **se puede decir y esperar** —lo dice su `Missing`— sin invalidar nada de lo anterior.
     *
     * Null es «no hay puerto que preguntar», y entonces no se descuenta nada. **Sin valor por defecto
     * desde la capa C**, por lo mismo que en [PlanProgramSession]: con `= null` un sitio podía olvidarse
     * de pasarlo y seguir compilando, y lo que se perdía en silencio era el trozo de una plaza
     * preregistrada. Un test que no mide la reserva pasa `null` y lo dice.
     */
    private val experiments: ExperimentRepository?,
) {
    private val library = ObserveLibrary(texts, sessions)

    /** El plan de la ronda que toca, o null si no toca ninguna. */
    suspend operator fun invoke(): TransferPlan? {
        val rows = sessions.observeAll().first()
        val tests = transfers.all()
        val round = TransferSchedule.roundIn(rows, tests) ?: return null
        return plan(round, lastTransferAt(tests, rows))
    }

    /**
     * Reparte los textos entre las pruebas de la ronda y arma los pasos. Las más exigentes eligen
     * primero ([ASSIGNMENT_ORDER]): si la 1 se llevara el único texto difícil que hay, la 4 se quedaría
     * sin él aunque a la 1 le sirviera cualquiera.
     */
    private suspend fun plan(
        round: TransferRound,
        sameTimeOfDayAs: Instant?,
    ): TransferPlan {
        val pool = candidates().toMutableList()
        val chosen = mutableListOf<Chosen>()
        val missing = mutableListOf<TransferRequirement>()
        for (probe in ASSIGNMENT_ORDER.filter { it in round.probes }) {
            val fitting = pool.filter { it.fits(probe) }
            val best = best(probe, fitting.filter { curated.findUnused(it.segment) != null })
            if (best == null) {
                missing += TransferRequirement(probe, unread = fitting.size)
            } else {
                chosen += best
                pool -= best.text
            }
        }
        return if (chosen.isEmpty()) {
            TransferPlan.Missing(round, missing)
        } else {
            ready(round, chosen, missing, sameTimeOfDayAs)
        }
    }

    /**
     * Los textos que una prueba puede usar: del corpus curado, de **un solo trozo** y **sin leer**.
     *
     * «Sin leer» es sin ninguna lectura empezada (`lastReadAt`), terminada o no, por lo mismo que en la
     * línea base: media lectura contamina un texto como medida nueva igual que una entera, y una prueba
     * de transferencia mide sobre texto nuevo o no mide nada (docs/08 §4.2).
     *
     * **Y sin los que un experimento en curso tiene reservados** ([experiments]): son el mismo fondo, y la
     * prioridad está decidida y escrita en el KDoc de ese parámetro. Si por eso no queda texto, el plan lo
     * dice como cualquier otra falta, que es mejor que gastar una plaza preregistrada.
     */
    private suspend fun candidates(): List<PlannedText> {
        val reserved = experiments?.reservedSegmentIds()?.toSet().orEmpty()
        return library().first()
            .filter { it.text.source == TextSource.CURATED && it.lastReadAt == null }
            .sortedBy { it.text.id }
            .mapNotNull { entry ->
                texts.segments(entry.text.id, SegmentKind.CHUNK)
                    .singleOrNull()
                    ?.takeIf { it.id !in reserved }
                    ?.let { only -> PlannedText(entry.text, only, chunkPosition = null) }
            }
    }

    /** Lo que cada prueba pide del texto además de ser curado y nuevo (docs/08 §4.1 y §4.2). */
    private fun PlannedText.fits(probe: TransferProbe): Boolean = when (probe) {
        // el género no entrenado es el que el corpus reserva para esto (docs/06 §2.5)
        TransferProbe.UNTRAINED_GENRE -> text.reservedFor == CorpusReservation.TRANSFER.name
        TransferProbe.HARD_TEXT -> unreserved && segment.difficultyScore > TRANSFER_HARD_DIFFICULTY
        TransferProbe.RSVP_NEW_TEXT, TransferProbe.CONVENTIONAL_TEXT -> unreserved
    }

    /**
     * Sin reserva: ni el de la línea base ni el que la prueba 3 necesita. Gastarlos aquí gasta lo que no
     * se puede reponer (docs/06 §2.2).
     */
    private val PlannedText.unreserved: Boolean
        get() = text.reservedFor == ImportProvenance.NO_RESERVATION

    /**
     * El texto de [probe] entre [options]: primero uno que cumpla las tolerancias ([TransferMatch.matched],
     * en decimal exacto), y entre ellos el que mejor se equipara con la prueba anterior de su número
     * ([TransferMatch.distance]), y a igualdad el de identificador menor, que hace el reparto reproducible
     * sin depender del orden en que la biblioteca devuelva los textos. Ordenar solo por la distancia en
     * coma flotante podía preferir uno apenas fuera a uno justo en el borde (docs/08 §4.2). Sin
     * referencia [TransferMatch.matched] es null en todos y no cambia el orden. Null si no hay ninguno.
     */
    private suspend fun best(
        probe: TransferProbe,
        options: List<PlannedText>,
    ): Chosen? {
        val reference = transfers.latestOf(probe.number)?.segmentId?.let { texts.segment(it) }
        return options
            .map { Chosen(probe, it, TransferMatch.of(it.segment, reference)) }
            .minWithOrNull(compareBy({ it.match.matched != true }, { it.match.distance }, { it.text.segment.id }))
    }

    /** Los pasos de la ronda: cada prueba, en orden sorteado, con su lectura y sus preguntas. */
    private suspend fun ready(
        round: TransferRound,
        chosen: List<Chosen>,
        missing: List<TransferRequirement>,
        sameTimeOfDayAs: Instant?,
    ): TransferPlan.Ready {
        val configs = configs()
        val seed = seeds.nextSeed()
        val steps = mutableListOf<PlannedStep>()
        val tests = SeededDraws(seed).shuffled(chosen).map { one ->
            val reading = steps.size
            steps += readingStep(reading, one, configs)
            val questions = steps.size
            steps += questionsStep(questions, about = reading, config = steps[reading].config)
            PlannedTransferTest(one.probe, one.text, one.match, reading, questions)
        }
        return TransferPlan.Ready(round, tests, steps, missing, sameTimeOfDayAs, seed)
    }

    /**
     * Las dos configuraciones congeladas de la ronda (CLAUDE.md, regla 6), las dos derivadas de los
     * ajustes de hoy como en cualquier lectura: la página del modo 1 y el RSVP palabra a palabra.
     *
     * La semilla de la alternancia del ORP se sortea como en la línea base si los ajustes usan la
     * estrategia A/B, y **la del RSVP se queda en null** porque ahí el ORP va apagado: guardar una
     * semilla de alternancia en una lectura sin ORP diría que hubo una alternancia que no hubo.
     */
    private suspend fun configs(): TransferConfigs {
        val prefs = settings.preferences.first().coherent()
        val seed = if (usesAbStrategy(prefs.orpEnabled, prefs.orpStrategyId)) seeds.nextSeed() else null
        val base = SessionConfigSnapshot.of(prefs, language.lexicon.id, orpAbSeed = seed)
        return TransferConfigs(
            page = base.conventionalPage(pacerWpm = null, columns = ConventionalColumns.ONE),
            rsvp = base.copy(
                wordsPerFixation = FixationLimits.MIN_WORDS_PER_FIXATION,
                orpEnabled = false,
                orpAbSeed = null,
            ),
        )
    }

    private suspend fun readingStep(
        index: Int,
        chosen: Chosen,
        configs: TransferConfigs,
    ): PlannedStep = when (chosen.probe) {
        TransferProbe.RSVP_NEW_TEXT -> rsvpStep(index, chosen.text, configs.rsvp)
        TransferProbe.CONVENTIONAL_TEXT, TransferProbe.UNTRAINED_GENRE, TransferProbe.HARD_TEXT ->
            pageStep(index, chosen.text, configs.page)
    }

    /**
     * La prueba 1: RSVP al **objetivo vigente** del bucket de su modo y del género de su texto, que es lo
     * que mide «mejora dentro del formato entrenado» (docs/08 §4.1).
     *
     * **Nunca un sondeo** (`allowProbe = false`): un sondeo lee al 115 % del techo a propósito (docs/04
     * §6.5), así que una prueba de transferencia sondeada mediría el sondeo y no la transferencia, y su
     * punto en la serie de §4.3 estaría movido sin que nada lo dijera. Por eso el paso se queda con el
     * papel `STANDARD` que trae por defecto.
     *
     * El modo sale de la configuración y no se escribe a mano ([SessionConfigSnapshot.readerMode]): si el
     * plan dijera un modo y el lector presentara otro, el paso se guardaría con un modo que no se vio.
     */
    private suspend fun rsvpStep(
        index: Int,
        text: PlannedText,
        config: SessionConfigSnapshot,
    ): PlannedStep {
        val mode = config.readerMode(paged = false)
        val suggestion = suggest(text.text.genre, mode, allowProbe = false)
        return PlannedStep(
            index = index,
            kind = SessionStepRecord.kindFor(mode),
            mode = mode,
            plannedMillis = TRANSFER_READING_MILLIS,
            config = config,
            reading = text,
            targetWpm = suggestion.wpm,
            wpmFromAdaptive = suggestion.fromAdaptive,
        )
    }

    /**
     * Las pruebas 2, 3 y 4: el modo 1, la condición de control (docs/07 §2.4), cronometrada y sin ritmo
     * impuesto. Su tipo es `REAL_TEXT` y no `COLUMNS`: una página normal es de una columna.
     */
    private fun pageStep(
        index: Int,
        text: PlannedText,
        config: SessionConfigSnapshot,
    ): PlannedStep = PlannedStep(
        index = index,
        kind = SessionStepRecord.kindFor(ReadingMode.CONVENTIONAL),
        mode = ReadingMode.CONVENTIONAL,
        plannedMillis = TRANSFER_READING_MILLIS,
        config = config,
        reading = text,
    )

    /**
     * Las preguntas de una prueba: las de su lectura, en la ventana inmediata y con los ítems que pide
     * una medida comparable ([TRANSFER_QUESTIONS]). Congela la configuración de **su** lectura y no una
     * de la sesión: una ronda lee en dos condiciones distintas, y un paso que no lee describe la de la
     * lectura de la que pregunta.
     */
    private fun questionsStep(
        index: Int,
        about: Int,
        config: SessionConfigSnapshot,
    ): PlannedStep = PlannedStep(
        index = index,
        kind = BlockKind.TEST,
        mode = ReadingMode.COMPREHENSION_TEST,
        plannedMillis = TRANSFER_QUESTIONS_MILLIS,
        config = config,
        aboutStepIndex = about,
        delayBucket = DelayBucket.IMMEDIATE,
        questionCount = TRANSFER_QUESTIONS,
    )

    /**
     * Cuándo empezó la sesión de la ronda anterior, para la hora del día que §4.2 sugiere; null si no
     * hay ninguna. Sale de la sesión porque `transfer_test` no guarda fecha a propósito (docs/03 §2.9).
     */
    private fun lastTransferAt(
        tests: List<TransferTestRecord>,
        rows: List<SessionRecord>,
    ): Instant? {
        val ids = tests.map { it.sessionId }.toSet()
        return rows.filter { it.id in ids }.maxOfOrNull { it.startedAt }
    }

    /** Una prueba con su texto ya elegido, antes de saber en qué paso cae. */
    private data class Chosen(
        val probe: TransferProbe,
        val text: PlannedText,
        val match: TransferMatch,
    )

    /** Las dos condiciones de una ronda: la página del modo 1 y el RSVP palabra a palabra. */
    private data class TransferConfigs(
        val page: SessionConfigSnapshot,
        val rsvp: SessionConfigSnapshot,
    )
}

/**
 * En qué orden eligen texto las pruebas: primero las que solo admiten un texto concreto —la 3, que pide
 * el reservado del género no entrenado, y la 4, que pide dificultad— y después las que admiten
 * cualquiera. No es el orden en que se leen, que se sortea.
 */
private val ASSIGNMENT_ORDER: List<TransferProbe> = listOf(
    TransferProbe.UNTRAINED_GENRE,
    TransferProbe.HARD_TEXT,
    TransferProbe.RSVP_NEW_TEXT,
    TransferProbe.CONVENTIONAL_TEXT,
)

/**
 * Los minutos orientativos de una prueba 🟦: docs/08 §4 no le pone duración a ninguna, así que se usan
 * los de una lectura de la línea base, que es la medida más parecida (docs/07 §6.2). Como en el resto de
 * los planes, cada lectura lee su texto entero y estos minutos solo se enseñan antes de empezar.
 */
private val TRANSFER_READING_MILLIS: Long = Duration.ofMinutes(5).toMillis()

/** Ver [TRANSFER_READING_MILLIS]: los tres minutos de preguntas de una lectura de la línea base. */
private val TRANSFER_QUESTIONS_MILLIS: Long = Duration.ofMinutes(3).toMillis()

/**
 * Empieza la ronda que toca: escribe su sesión con todos sus pasos y **una fila de `transfer_test` por
 * prueba**, con lo que cada una se equiparó.
 *
 * **Las filas se escriben al empezar y no al terminar**, y es la misma razón que en una plaza de
 * experimento: la fila dice **qué prueba fue y contra qué se equiparó**, no cómo salió —eso es de su
 * paso—, así que esperar al final solo conseguiría perderla si la ronda se abandona a mitad. Una ronda
 * abandonada con su fila escrita es una prueba que se intentó y no se midió, que es la verdad; sin fila
 * sería una prueba que nunca existió, y la siguiente de ese número se equipararía contra la anterior sin
 * saber que hubo un intento en medio.
 *
 * **La sesión es `TRANSFER_TEST` y sin nivel**: no cuenta para ningún nivel (docs/10 §118b) y no alimenta
 * la curva del adaptativo (docs/04 §6.6, G98). Lo que sí hace es dar los puntos de la serie de docs/08
 * §4.3, que el panel dibuja cruzando estas filas con las lecturas.
 *
 * **Lo que esto no hace, y conviene saberlo**: no comprueba la hora del día de §4.2. El plan la
 * **sugiere** —dice a qué hora se hizo la anterior— y no la impone, porque es una condición del momento
 * de leer y la app no puede obligar a nadie a leer a una hora.
 */
class StartTransferRound(
    private val sessions: SessionRepository,
    private val transfers: TransferRepository,
    private val clock: Clock,
    private val ids: IdSource,
) {
    private val starting = Mutex()

    /**
     * Devuelve el identificador de la sesión escrita. Las filas de las pruebas van **después** de la
     * sesión y sus pasos: cada una nombra el paso que la mide, y un `transfer_test` sin su paso no podría
     * decir cómo salió. Si una de ellas falla, la sesión ya está escrita y la ronda se puede recorrer: lo
     * que se pierde es el registro de esa prueba, y por eso la excepción sube en vez de tragarse.
     */
    suspend operator fun invoke(
        plan: TransferPlan.Ready,
        device: DeviceContext,
    ): String = starting.withLock {
        val first = plan.tests.first()
        val reading = plan.steps[first.readingStepIndex]
        val session = SessionOpening(
            mode = ReadingMode.ADAPTIVE,
            text = first.text.text,
            segmentId = null,
            config = reading.config,
            // las pruebas 2, 3 y 4 leen la página sin ritmo impuesto; la 1 lleva el objetivo de su bucket
            initialWpm = reading.targetWpm ?: NO_REQUESTED_SPEED,
            origin = SessionOrigin.TRANSFER_TEST,
            role = reading.role,
            levelId = null,
            planKind = SessionPlanKind.TRANSFER,
        ).record(ids.newId(), clock.instant(), device)
        sessions.createWithSteps(session, plan.steps.map { it.toRecord(session.id) })
        plan.tests.forEach { test -> transfers.save(test.record(session.id, ids.newId())) }
        session.id
    }

    private companion object {
        const val NO_REQUESTED_SPEED = 0
    }
}

/** La fila de `transfer_test` de una prueba planificada: qué se leyó y contra qué se equiparó. */
private fun PlannedTransferTest.record(
    sessionId: String,
    id: String,
): TransferTestRecord = TransferTestRecord(
    id = id,
    sessionId = sessionId,
    stepIndex = readingStepIndex,
    probe = probe.number,
    textId = text.text.id,
    segmentId = text.segment.id,
    referenceSegmentId = match.referenceSegmentId,
    difficultyDelta = match.difficultyDelta,
    lengthRatio = match.lengthRatio,
    matched = match.matched,
)
