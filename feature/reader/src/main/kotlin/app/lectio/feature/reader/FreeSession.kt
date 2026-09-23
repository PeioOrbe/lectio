package app.lectio.feature.reader

import app.lectio.core.model.BlockKind
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.domain.BlockOutcome
import app.lectio.domain.BlockSpec
import app.lectio.domain.DeviceContext
import app.lectio.domain.ReadingMaterial
import app.lectio.domain.SessionLifecycle.Companion.canResume
import app.lectio.domain.SessionProgress
import app.lectio.domain.groupsWords
import app.lectio.domain.restore
import app.lectio.feature.reader.block.Presented
import kotlinx.coroutines.flow.first

/**
 * La lectura que abre su propia sesión y la cierra al terminar el texto: la de las fases 1 a 5.
 *
 * - **Qué se lee** ([prepare]). Un trozo (docs/05 §5, docs/10 §68d): el que pide la navegación, el
 *   que guardó la sesión que se retoma, o el primero del texto, troceándolo si viene de la fase 1 sin
 *   trozos. Una sesión retomada se lee con el snapshot que congeló.
 * - **Abrir** ([open]). Retoma la sesión pedida si sigue abierta y el refresco es el mismo (docs/10
 *   §103d), en la palabra siguiente a la última vista y a la velocidad del último tramo; si no, abre
 *   otra con la velocidad y el papel que sugiere el adaptativo del bucket ([SuggestedStart],
 *   docs/07 §2.4), o con los que trae una pasada interrumpida por un ajuste (G12).
 * - **Un ajuste congelado** (hueco G12). El lector la cierra incompleta ([abandon]), guarda el ajuste y
 *   vuelve a preparar el texto: otra sesión en la misma palabra y a la misma velocidad, con el mismo
 *   trozo, el mismo nivel y el mismo papel.
 * - **Cerrar** ([finish]). Completa solo si se vio todo: un salto hacia delante deja palabras sin ver y
 *   la sesión fuera del análisis. Después, el resumen, el trozo siguiente ([offerNextChunk]) o, en el
 *   programa, el cuestionario.
 * - **Repetir** ([again]). El mismo trozo en una sesión nueva, que vuelve a pedir su papel.
 *
 * Con nivel es una **sesión del programa** (docs/07 §6): modo 5 con la presentación del nivel
 * congelada, `origin = LEVEL_PROGRAM`, la guía y las palabras por fijación bloqueadas ([locks]), y al
 * terminar completa va derecha al cuestionario. Una retomada, o reabierta por un ajuste, sigue siéndolo.
 * Esas decisiones son funciones puras de [ReaderProgram], y las del trozo, de [ReaderChunks].
 */
@Suppress("TooManyFunctions") // una por lo que el lector pregunta a su sesión; las decisiones están en ReaderProgram
internal class FreeSession(
    private val use: ReaderUseCases,
    private val textId: String,
    /** El trozo que pidió la navegación; sin él, el primero del texto. */
    private val requestedSegmentId: String?,
    /** La sesión que se pidió retomar; se mira una vez, al preparar por primera vez. */
    private var resumeSessionId: String?,
    private var requestedGuided: Boolean,
    levelId: Int?,
) : SessionBinding {
    /** El nivel del programa que planificó esta lectura (docs/07 §6); null en una sesión libre. */
    private var level = ReaderProgram.levelFromRoute(levelId, use.levelTable)

    override var guided = false
        private set

    override val programLevel: Int? get() = level?.id

    /** El trozo ya elegido: preparar otra vez (G12, «leer otra vez») lee el mismo. */
    private var chosenSegment: ReaderChunks.Chosen? = null

    /** El trozo que se lee de verdad, una vez preparado; null en el texto entero. */
    var segmentId: String? = null
        private set

    /** El que ofrece «Siguiente trozo» en el resumen; se resuelve al cerrar la sesión. */
    private var nextSegmentId: String? = null
    private var session: SessionRecord? = null
    private var progress: SessionProgress? = null
    private var resumedSession: SessionRecord? = null

    /**
     * El papel de la sesión (docs/04 §6.5), fijado con la primera sugerencia de esta lectura y
     * conservado al reabrir la sesión en la misma palabra (G12): un sondeo interrumpido por un ajuste
     * sigue siendo el mismo sondeo. «Leer otra vez» lo vuelve a pedir.
     */
    private var role: SessionRole? = null

    /**
     * La sesión que se retoma manda: se lee como se empezó a leer, con su nivel y su papel. Y lo que
     * decide se queda para las cargas siguientes —reconfigurar, repetir el trozo—, que ya no tienen
     * sesión retomada: sin esto, una sesión del modo 5 retomada desde Inicio volvía al RSVP al primer
     * ajuste, y una del programa se cerraba como libre y sin cuestionario.
     */
    override suspend fun prepare(): ReadingMaterial? {
        // solo una sesión de este lector: una del modo 1 abierta no se retoma aquí (SessionLifecycle.resumable)
        val resumed =
            resumeSessionId?.let { use.sessions.get(it) }?.takeIf { it.isOpen && it.mode.canResume }
        resumeSessionId = null
        resumedSession = resumed
        val origin = ReaderProgram.origin(level, role, requestedGuided, resumed, calibration = false, use.levelTable)
        level = origin.level
        role = origin.role
        guided = origin.guided
        requestedGuided = origin.guided
        val chosen = ReaderChunks.choose(
            previous = chosenSegment,
            resuming = resumed != null,
            resumedSegmentId = resumed?.segmentId,
            requested = requestedSegmentId,
            // troceándolo si hace falta (los de la fase 1 se guardaron sin trozos); si no se puede —un
            // texto con trozos ya leídos, un fallo al guardar— se lee entero: no poder partirlo no es
            // motivo para no dejar leer
            firstChunk = { tolerantly { use.ensureSegments(textId) }?.let(ReaderChunks::firstChunk) },
        )
        chosenSegment = chosen
        val m = tolerantly {
            use.prepareReading(textId, chosen.segmentId, frozen = resumed?.config, adjust = programAdjust)
        }
        segmentId = m?.segment?.id
        if (m == null || !guided) return m
        return m.withSnapshot(ReaderPresentation.presented(m.snapshot, guided = true, level))
    }

    override suspend fun open(
        m: ReadingMaterial,
        compiled: Presented,
        device: DeviceContext,
        carried: Carried?,
    ): Opening {
        val prefs = m.preferences.coherent()
        val resumed = resumedSession?.takeIf { it.textId == m.text.id }
        resumedSession = null
        var p = SessionProgress(m.tokens, compiled.items, m.content)
        var word = carried?.word ?: 0
        var carriedWpm = carried?.wpm
        if (resumed != null) {
            val blocks = use.sessions.blocksOf(resumed.id)
            word = p.restore(resumed, blocks)
            val lastSegment = blocks.lastOrNull()?.let { use.sessions.segmentsOf(it.id).lastOrNull() }
            val wpm = (lastSegment?.nominalWpm ?: resumed.nominalWpm).coerceIn(prefs.minWpm, prefs.maxWpm)
            val kept = use.lifecycle.resume(resumed, device)
            if (kept != null) {
                session = kept
                progress = p
                return Opening(wpm, word)
            }
            // la tasa de refresco cambió: aquella sesión se cerró; otra empieza aquí, con agregados a cero
            carriedWpm = wpm
            p = SessionProgress(m.tokens, compiled.items, m.content)
        }
        val mode = modeFor(m.snapshot, guided)
        // docs/07 §2.4, «hasta que el adaptativo fije uno»: el bucket del modo y el género cuando lo
        // tiene; si la consulta falla, se lee igual, con los ajustes
        val suggestion = if (ReaderProgram.needsSuggestion(carriedWpm)) {
            tolerantly { use.suggestedStart(m.text.genre, mode) }
        } else {
            null
        }
        val start = ReaderProgram.start(
            carriedWpm = carriedWpm,
            carriedRole = role,
            suggestion = suggestion,
            defaultWpm = prefs.defaultWpm,
            minWpm = prefs.minWpm,
            maxWpm = prefs.maxWpm,
        )
        role = start.role
        session = use.lifecycle.start(
            material = m,
            mode = mode,
            device = device,
            initialWpm = start.wpm,
            origin = ReaderProgram.sessionOrigin(level),
            role = start.role,
            levelId = level?.id,
        )
        progress = p
        return Opening(start.wpm, word)
    }

    override fun specOf(snapshot: SessionConfigSnapshot): BlockSpec =
        BlockSpec(modeFor(snapshot, guided), kindFor(snapshot, guided))

    override suspend fun save(outcome: BlockOutcome) {
        val current = session ?: return
        val p = progress ?: return
        session = use.recordBlock(current, p, outcome)
    }

    override suspend fun abandon() {
        session?.let { session = use.lifecycle.finish(it, completed = false) }
    }

    /**
     * En una sesión del programa, la guía y las palabras por fijación son del nivel
     * ([ReaderProgram.lockedByLevel]): el panel y los atajos no las piden, y si llegan no se atienden.
     */
    override fun locks(intent: ReaderIntent): Boolean = level != null && ReaderProgram.lockedByLevel(intent)

    /**
     * Si lo cambiado en Ajustes entre la preparación ([before]) y ahora ([now]) obliga a reabrir la sesión
     * en la misma palabra (G12). Se compara como se presenta esta lectura
     * ([ReaderPresentation.reopensAfterSettings]): sobre la página no cuentan la letra ni la guía
     * central, y en una sesión del programa tampoco la guía, que la vuelve a imponer el nivel.
     */
    fun reopensAfter(
        before: UserPreferences,
        now: UserPreferences,
        snapshot: SessionConfigSnapshot,
    ): Boolean = ReaderPresentation.reopensAfterSettings(
        before = before,
        now = now,
        lexiconId = snapshot.lexiconId,
        orpAbSeed = snapshot.orpAbSeed,
        guided = guided,
        level = level,
    )

    /**
     * El texto terminó: cierra la sesión, completa solo si se vio todo, y dice qué sigue al resumen.
     * null si no había sesión que cerrar.
     */
    suspend fun finish(): Closed? {
        val allSeen = progress?.let { it.firstUnseenWord < 0 } == true
        val closed = session?.let { use.lifecycle.finish(it, completed = allSeen) } ?: return null
        session = closed
        return Closed(closed, ReaderProgram.afterClose(level != null, allSeen, readChunk = segmentId != null))
    }

    /** La sesión cerrada y lo que sigue al resumen. */
    data class Closed(
        val session: SessionRecord,
        val next: ReaderProgram.AfterClose,
    )

    /**
     * Si hay «Siguiente trozo»: el que propone la biblioteca, si no es el que se acaba de leer (docs/10
     * §70d). Se pregunta con la sesión ya guardada, porque la propuesta depende de cómo quedó; si la
     * consulta falla, el resumen se queda sin la acción y la ficha del texto la ofrece igual.
     */
    suspend fun offerNextChunk(closed: SessionRecord): Boolean {
        val id = closed.textId
        val current = segmentId
        val suggested = if (id != null && current != null) {
            tolerantly { use.observeTextOverview(id).first()?.suggestion?.continueWith?.segment?.id }
        } else {
            null
        }
        val next = ReaderChunks.next(current, suggested)
        if (next != null) nextSegmentId = next
        return next != null
    }

    /** El trozo siguiente, en el mismo modo que este, venga de donde venga la lectura. */
    fun nextChunk(): ReaderEvent.ReadChunk? = nextSegmentId?.let { ReaderEvent.ReadChunk(textId, it, guided) }

    /** «Leer otra vez»: el mismo trozo en una sesión nueva, que vuelve a pedir velocidad y papel. */
    fun again() {
        role = null
        session = null
    }

    /**
     * La presentación del nivel sobre el snapshot (docs/07 §6, `LevelPresentation.applyTo`), o nada
     * en una sesión libre. Entra al congelar (`PrepareReading.adjust`) y otra vez **después** de
     * `asPaged` ([ReaderPresentation.presented]), que deja una palabra por fijación porque sobre una
     * página no se usa (G79): la sesión del programa guarda la palanca de su nivel aunque el modo 5 no
     * la mueva, para que la fase 8 pueda separar los niveles por su fila. Una sesión retomada del
     * programa trae el nivel que la congeló ([ReaderProgram.levelOf]): `PrepareReading` no toca su
     * snapshot, y después de `asPaged` esto le devuelve las palabras por fijación que guardó, así que se
     * presenta con el suyo.
     */
    private val programAdjust: (SessionConfigSnapshot) -> SessionConfigSnapshot
        get() = ReaderPresentation.adjustFor(level)

    private companion object {
        /**
         * El modo de la sesión según lo congelado. Con grupos es el modo 4 lleve ORP o no: si una
         * sesión de grupos se guardara como RSVP, la fase 8 no podría separar las dos condiciones del
         * experimento D. Que lleve ORP ya lo dice el snapshot.
         */
        fun modeFor(
            snapshot: SessionConfigSnapshot,
            guided: Boolean,
        ): ReadingMode = when {
            guided -> ReadingMode.GUIDED_FIXATIONS
            snapshot.groupsWords -> ReadingMode.CHUNKED
            snapshot.orpEnabled -> ReadingMode.RSVP_ORP
            else -> ReadingMode.RSVP
        }

        /** El modo 5 es texto real: el `BlockKind` que docs/03 §2.4 reserva para eso. */
        fun kindFor(
            snapshot: SessionConfigSnapshot,
            guided: Boolean,
        ): BlockKind = when {
            guided -> BlockKind.REAL_TEXT
            snapshot.groupsWords -> BlockKind.CHUNKED
            snapshot.orpEnabled -> BlockKind.RSVP_ORP
            else -> BlockKind.RSVP
        }
    }
}
