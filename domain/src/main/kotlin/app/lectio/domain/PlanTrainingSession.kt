package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextSource
import app.lectio.core.model.coherent
import app.lectio.engine.tokenizer.LanguageProfile
import kotlinx.coroutines.flow.first

/**
 * El plan de la próxima sesión completa o corta (docs/07 §7.1–7.2, docs/07 §7.1–7.2),
 * como datos y **sin escribir nada**: lo enseña «Entrenar» y lo escribe [StartTrainingSession].
 *
 * **Los pasos.** La completa: calentamiento (2 min, saltable), fijaciones sobre un trozo con guía 3,
 * campo visual, el par RSVP / RSVP con ORP con tres preguntas inmediatas tras cada uno, grupos con las
 * palabras por fijación del nivel, el texto del nivel en el modo 5 con `questionsPerBlock` preguntas, y
 * la retención a los 10 minutos del primero del par, con tres. La corta: calentamiento (1 min), un paso
 * que rota —campo visual, un ejercicio de procesamiento, fijaciones—, el texto del nivel y cuatro
 * preguntas. Los minutos son orientativos: cada paso de lectura lee un trozo entero.
 *
 * **Los contadores**, sacados de la base y no guardados aparte: las sesiones completas empezadas antes
 * deciden el orden del par (par, RSVP primero; impar, RSVP con ORP primero), y la retención es siempre
 * del primero, así que alterna sola entre las dos condiciones. Las cortas empezadas antes deciden el
 * paso que rota (campo visual → ejercicio → fijaciones) y, en las que tocan ejercicio, cuál de los seis
 * de procesamiento (docs/07 §5), uno detrás de otro.
 *
 * **Los textos.** El paso del nivel lee lo que pide el nivel ([PlanProgramSession]). Los demás pasos de
 * lectura leen trozos sin leer en su orden, de un texto hasta agotarlo, propios mientras los haya
 * (`source != CURATED`: el corpus del MVP no se gasta en el par) y empezando por el de «Seguir leyendo»;
 * el par, dos seguidos del mismo texto ([PlanChunks]). En los niveles 1–5 esos pasos eligen primero y
 * el del nivel lee el trozo siguiente del mismo texto; en los 6–9 el nivel elige primero su texto
 * completo y los demás leen de lo que queda. Sin texto para alguno, el plan dice qué falta
 * ([TrainingPlan.Missing]).
 *
 * **El libro elegido.** «Entrenar» deja elegir con qué texto entrenar ([books], y `bookId` en [invoke]).
 * Es una **preferencia y no una condición**: ese texto se mira antes que ningún otro, en los pasos que no son
 * del nivel y en el del nivel, y lo que no pueda dar —le quedan menos trozos sin leer de los que lee la sesión,
 * o el nivel pide un texto completo y es un libro troceado— lo leen los demás textos con la regla de siempre.
 * Así elegir un libro no deja nunca la sesión sin plan si sin elegirlo lo habría, y la pantalla dice qué pasos
 * leen otro texto. Los textos que no se pueden elegir son los que tampoco son candidatos sin elegir.
 *
 * **El corpus primero** (`UserPreferences.trainingCorpusFirst`, G934, apagado de fábrica). Detrás del libro
 * elegido, los textos del corpus antes que los propios, en los pasos que no son del nivel y en el del nivel; y
 * el paso de grupos lee el primero disponible y no el siguiente del par ([PlanChunks.full]). Un texto del corpus
 * es un solo trozo, así que lee un paso cada uno: en la completa, las fijaciones, los grupos y el del nivel, y
 * el par en un texto propio de dos trozos seguidos; en la corta, los dos que leen. Gasta el corpus, que es lo
 * que el orden de siempre evitaba: un texto leído al entrenar no sirve para una medida comparable.
 *
 * **La configuración congelada** de cada paso sale de las preferencias coherentes con el nivel aplicado
 * (`LevelPresentation.applyTo`), con lo que cambia cada paso ([StepConfigs]); la de la sesión es la del
 * paso del nivel.
 *
 * **El WPM y el papel** de cada paso de lectura, de [SuggestedStart] con el género de su texto y su
 * modo, una vez por bucket: los dos del par comparten bucket y salen al mismo WPM, que es la condición
 * del par. Si el bucket pide sondeo, solo lo llevan sus pasos con preguntas inmediatas —en el par, los
 * dos, que son una sola observación—; los demás van `STANDARD` al objetivo. [SuggestedStart] barre antes
 * las sesiones pendientes, así que esto **solo se puede llamar donde ningún cierre esté en curso**:
 * «Entrenar» lo hace al pasar a primer plano, como hacía con [PlanProgramSession] (docs/09 G124).
 */
@Suppress("LongParameterList") // los tres puertos y los dos casos de uso que consulta, más el léxico y las semillas
class PlanTrainingSession(
    private val texts: TextRepository,
    private val sessions: SessionRepository,
    private val settings: SettingsRepository,
    private val program: PlanProgramSession,
    private val suggestedStart: SuggestedStart,
    private val language: LanguageProfile,
    private val seeds: SeedSource,
) {
    private val library = ObserveLibrary(texts, sessions)
    private val overview = ObserveTextOverview(texts, sessions)

    /**
     * El plan de una sesión [kind], `FULL` o `SHORT`, en el nivel vigente del perfil, leyendo primero del
     * texto [bookId] si se eligió uno (KDoc de la clase, «El libro elegido»).
     */
    suspend operator fun invoke(
        kind: SessionPlanKind,
        bookId: String? = null,
    ): TrainingPlan {
        require(kind == SessionPlanKind.FULL || kind == SessionPlanKind.SHORT) {
            "«Entrenar» planifica la sesión completa o la corta, no $kind"
        }
        val prefs = settings.preferences.first().coherent()
        val corpusFirst = prefs.trainingCorpusFirst
        val current = program(preferTextId = bookId, corpusFirst = corpusFirst)
        val level = current.level
        val before = sessions.observeAll().first().count { it.planKind == kind }
        val short = if (kind == SessionPlanKind.SHORT) ShortRotation.of(before) else null
        val full: Split = { runs -> PlanChunks.full(runs, lastFromPairText = !corpusFirst) }
        val needs: Pair<Split, ReadingRequirement>? = when {
            short == null -> full to PlanChunks.FULL_REQUIREMENT
            short.reads -> PlanChunks::single to PlanChunks.SINGLE_REQUIREMENT
            else -> null
        }
        val material = when (val found = material(current, needs, bookId, corpusFirst)) {
            is Found.Missing ->
                return TrainingPlan.Missing(kind, level, found.levelText, found.reading, found.levelTextAfterOthers)
            is Found.Texts -> found
        }
        val configs = StepConfigs(prefs, level, language.lexicon.id) { seeds.nextSeed() }
        val steps = if (short == null) {
            PlanSteps.full(before, material.others, material.level, configs)
        } else {
            PlanSteps.short(short, material.others, material.level, configs)
        }
        return TrainingPlan.Ready(kind, level, withPace(steps))
    }

    /**
     * Los textos con que se puede entrenar, en el orden en que se miran sin elegir ninguno: los propios antes
     * que los del corpus, y cada grupo por «Seguir leyendo» ([libraryPreference]). Son los candidatos de los
     * pasos que no son del nivel: ni reservados para una medida que no se repite, ni terminados, ni sin trozos.
     */
    suspend fun books(): List<LibraryEntry> {
        val corpusFirst = settings.preferences.first().coherent().trainingCorpusFirst
        return library().first()
            .filter { it.text.trainable && !it.finished && it.chunkCount > 0 }
            .sortedWith(
                compareBy<LibraryEntry> { (it.text.source == TextSource.CURATED) != corpusFirst }
                    .then(libraryPreference()),
            )
    }

    // --- los textos ---

    /** Lo que se encontró para leer: los textos de los pasos que no son del nivel, en su orden, y el del nivel. */
    private sealed interface Found {
        class Texts(
            val others: List<PlannedText>,
            val level: PlannedText,
        ) : Found

        class Missing(
            val levelText: TextRequirement?,
            val reading: ReadingRequirement?,
            val levelTextAfterOthers: ReadingRequirement? = null,
        ) : Found
    }

    /**
     * Los textos del plan. [current] es el plan del nivel sin reservas, que ya dice el nivel vigente y,
     * en los niveles 6–9, su texto completo. [needs] es cómo se reparten los trozos de los demás pasos
     * de lectura y qué piden, o null si no hay ninguno (la corta que no toca fijaciones). [bookId], el texto
     * elegido, que se mira primero; [corpusFirst], el orden del paso del nivel detrás de él (G934).
     */
    private suspend fun material(
        current: ProgramPlan,
        needs: Pair<Split, ReadingRequirement>?,
        bookId: String?,
        corpusFirst: Boolean,
    ): Found = when {
        needs == null -> when (current) {
            is ProgramPlan.Ready -> Found.Texts(emptyList(), current.planned())
            is ProgramPlan.NoText -> Found.Missing(current.requirement, null)
        }
        program.requirementOf(current.level).chunk ->
            othersFirst(current, needs.first, needs.second, bookId, corpusFirst)
        else -> levelFirst(current, needs.first, needs.second, bookId)
    }

    /**
     * Niveles 1–5: los demás pasos eligen primero, y el del nivel lee el trozo siguiente del texto del
     * último de ellos, sin los que ya leen (docs/07 §7.1). Si entonces no queda trozo para el
     * nivel pero sin reservar sí lo había ([current] tiene texto), lo que falta es un trozo más de los que
     * se llevaron los demás, y se dice así ([TrainingPlan.Missing.levelTextAfterOthers]).
     */
    private suspend fun othersFirst(
        current: ProgramPlan,
        split: Split,
        requirement: ReadingRequirement,
        bookId: String?,
        corpusFirst: Boolean,
    ): Found {
        val picked = pick(split, reserved = emptySet(), bookId)
            ?: return Found.Missing((current as? ProgramPlan.NoText)?.requirement, requirement)
        val reserved = picked.map { it.entry.segment.id }.toSet()
        val last = picked.last().run.text.id
        return when (val own = program(current.level.id, reserved, preferTextId = last, corpusFirst = corpusFirst)) {
            is ProgramPlan.Ready -> Found.Texts(picked.map { it.planned }, own.planned())
            is ProgramPlan.NoText -> Found.Missing(
                own.requirement,
                reading = null,
                levelTextAfterOthers = requirement.takeIf { current is ProgramPlan.Ready },
            )
        }
    }

    /** Niveles 6–9: el texto completo del nivel primero, y los demás pasos leen de lo que queda. */
    private suspend fun levelFirst(
        current: ProgramPlan,
        split: Split,
        requirement: ReadingRequirement,
        bookId: String?,
    ): Found = when (current) {
        is ProgramPlan.NoText -> Found.Missing(
            current.requirement,
            requirement.takeIf { pick(split, reserved = emptySet(), bookId) == null },
        )
        is ProgramPlan.Ready -> pick(split, reserved = setOf(current.segmentId), bookId)
            ?.let { picked -> Found.Texts(picked.map { it.planned }, current.planned()) }
            ?: Found.Missing(null, requirement)
    }

    /**
     * Los trozos de los pasos que no son del nivel: se van mirando los textos candidatos en su orden
     * —el elegido ([bookId]) y después los de [books]— y
     * se reparte ([split]) en cuanto sus trozos sin leer ([unreadQueue]) alcanzan. Los reservados para una
     * medida que no se repite, los terminados y los que no tienen trozos no son candidatos, como en
     * [PlanProgramSession].
     *
     * **Y tampoco los que un experimento en curso tiene reservados** (`PlanProgramSession.reservedForExperiments`),
     * que es lo que hay que descontar **aquí** y no solo en el plan del nivel: en los niveles 1–5 estos
     * pasos eligen primero, así que descontarlo después no habría servido de nada y el par de la completa
     * podía gastar el trozo virgen que una plaza espera. Los curados son candidatos de verdad —se
     * prefieren los propios, pero con el corpus del MVP y sin un PDF importado no hay otros—, así que el
     * caso no es hipotético.
     */
    private suspend fun pick(
        split: Split,
        reserved: Set<String>,
        bookId: String?,
    ): List<PlanChunks.Picked>? {
        // estable: sin elegir ninguno, o con uno que ya no es candidato, el orden es el de siempre
        val candidates = books().sortedBy { it.text.id != bookId }
        val busy = reserved + program.reservedForExperiments()
        val runs = mutableListOf<ChunkRun>()
        for (entry in candidates) {
            val text = overview(entry.text.id).first()
            val queue = text?.unreadQueue(busy).orEmpty()
            if (text != null && queue.isNotEmpty()) {
                runs += ChunkRun(entry.text, text, queue)
                split(runs)?.let { return it }
            }
        }
        return null
    }

    private suspend fun ProgramPlan.Ready.planned(): PlannedText = PlannedText(
        text = requireNotNull(texts.get(textId)) { "no existe el texto $textId" },
        segment = requireNotNull(texts.segment(segmentId)) { "no existe el trozo $segmentId" },
        chunkPosition = chunkPosition,
    )

    // --- el WPM y el papel ---

    /**
     * El WPM y el papel de cada paso que lee: la sugerencia de su bucket —familia de su modo × familia
     * del género de su texto—, pedida una vez por bucket. El sondeo, solo en los pasos con preguntas
     * inmediatas, que son las observaciones del adaptativo (docs/04 §6.6).
     */
    private suspend fun withPace(steps: List<PlannedStep>): List<PlannedStep> {
        val observed = steps
            .filter { it.kind == BlockKind.TEST && it.delayBucket == DelayBucket.IMMEDIATE }
            .mapNotNull { it.aboutStepIndex }
            .toSet()
        val paces = mutableMapOf<Pair<ModeFamily, GenreFamily>, Pace>()
        return steps.map { step ->
            val text = step.reading?.text ?: return@map step
            val family = checkNotNull(ModeFamily.of(step.mode)) { "el paso ${step.index} lee sin ritmo: ${step.mode}" }
            val pace = paces.getOrPut(family to GenreFamily.of(text.genre)) { pace(text.genre, step.mode) }
            val chosen = pace.probe?.takeIf { step.index in observed } ?: pace.standard
            step.copy(targetWpm = chosen.wpm, role = chosen.role, wpmFromAdaptive = chosen.fromAdaptive)
        }
    }

    /** Lo que da un bucket: su objetivo y, si pide sondeo, el sondeo. */
    private class Pace(
        val standard: StartSuggestion,
        val probe: StartSuggestion?,
    )

    private suspend fun pace(
        genre: TextGenre,
        mode: ReadingMode,
    ): Pace {
        val suggested = suggestedStart(genre, mode)
        return if (suggested.role == SessionRole.PROBE) {
            Pace(standard = suggestedStart(genre, mode, allowProbe = false), probe = suggested)
        } else {
            Pace(standard = suggested, probe = null)
        }
    }
}

/** Cómo se reparten los trozos de los pasos que no son del nivel entre los textos candidatos ([PlanChunks]). */
private typealias Split = (List<ChunkRun>) -> List<PlanChunks.Picked>?
