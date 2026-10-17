package app.lectio.feature.reader

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.core.model.finishedChunk
import app.lectio.domain.BlockOutcome
import app.lectio.domain.BlockSpec
import app.lectio.domain.BookContext
import app.lectio.domain.BookPlace
import app.lectio.domain.BookQuizOffer
import app.lectio.domain.DeviceContext
import app.lectio.domain.ReadingMaterial
import app.lectio.domain.SessionLifecycle.Companion.canResume
import app.lectio.domain.SessionProgress
import app.lectio.domain.continuationStartOf
import app.lectio.domain.lastChapterFinishedAmong
import app.lectio.domain.nextToReadAfter
import app.lectio.domain.readerMode
import app.lectio.domain.restore
import app.lectio.feature.reader.block.Presented
import kotlinx.coroutines.flow.first

/**
 * La lectura que abre su propia sesión y la cierra al terminar el texto: la de las fases 1 a 5.
 *
 * - **Qué se lee** ([prepare]). Un trozo (docs/05 §5, docs/10 §68d): el que pide la navegación, el
 *   que guardó la sesión que se retoma, o el primero del texto, troceándolo si viene de la fase 1 sin
 *   trozos. Una sesión retomada se lee con el snapshot que congeló.
 * - **Abrir** ([open]). Retoma la sesión pedida si sigue abierta, tuvo actividad en los últimos 30
 *   minutos ([prepare], docs/10 §103) y el refresco es el mismo (docs/10 §103d), en la palabra siguiente
 *   a la última vista —de corrido, si no guardó ninguna, la que apuntó la entrada al abrirla o la del
 *   marcador ([unsavedStartOf])— y a la velocidad del último tramo; si no, abre
 *   otra con la velocidad y el papel que sugiere el adaptativo del bucket ([SuggestedStart],
 *   docs/07 §2.4), o con los que trae una pasada interrumpida por un ajuste (G12).
 * - **Un ajuste congelado** (hueco G12). El lector la cierra incompleta ([abandon]), guarda el ajuste y
 *   vuelve a preparar el texto: otra sesión en la misma palabra y a la misma velocidad, con el mismo
 *   trozo, el mismo nivel y el mismo papel.
 * - **Cerrar** ([finish]). Completa solo si se vio todo **en esta sesión**: un salto hacia delante deja
 *   palabras sin ver y la sesión fuera del análisis, también si el sistema mató el proceso entre medias y
 *   la sesión se retomó (`SessionProgress.sawEverything`, G18). Después, el resumen, el trozo siguiente
 *   ([offerNextChunk]) o, en el programa, el cuestionario.
 * - **Repetir** ([again]). El mismo trozo en una sesión nueva, que vuelve a pedir su papel.
 *
 * **Una continuación** (fase 9) es una sesión que empieza en la palabra N > 0 de su trozo: la de G12, la
 * de un cambio de refresco (G18), la de «Seguir leyendo» otro día y la de un trozo leído a medias al que
 * se llega encadenando ([advance], que lo empieza en su marcador). Hereda como vistas las palabras
 * 0..N−1 sin contarlas, así que puede terminar el trozo, pero **nunca es completa** —`completed` sigue
 * siendo «vio el trozo entero en esta sesión» (docs/03 §2.3)—: si llega al final se cierra con
 * `continuedToEnd`, que deja el trozo leído para el libro y fuera de toda medida.
 *
 * **De corrido** (fase 9, [continuous]) se lee un texto propio de principio a fin: el trozo y la palabra
 * salen del marcador del libro (`ObserveBookProgress`), al acabar un trozo se sigue con el siguiente sin
 * leer ([advance]) en una sesión nueva y sin navegar, y parar ([stop]) cierra la **tanda**, la suma de
 * sesiones que enseña el resumen. Cada tanda escribe en sus sesiones un `sittingId` propio, que es lo que
 * la cuenta como una sola sesión de entrenamiento (`trainingSessionsIn`). «Entrenar desde aquí» en el
 * lector en páginas (fase 11) es una tanda que empieza en un trozo y una palabra pedidos en vez de en el
 * marcador ([requestedStartWord]), y al parar dice dónde se quedó ([stoppedAt], [endAt]). Y el resumen de la
 * tanda ofrece el cuestionario del último capítulo que dejó leído entero ([lastFinishedChapterOffer], G609).
 *
 * Con nivel es una **sesión del programa** (docs/07 §6): modo 5 con la presentación del nivel
 * congelada, `origin = LEVEL_PROGRAM`, la guía y las palabras por fijación bloqueadas ([locks]), y al
 * terminar completa va derecha al cuestionario. Una retomada, o reabierta por un ajuste, sigue siéndolo.
 * Esas decisiones son funciones puras de [ReaderProgram], las del trozo, de [ReaderChunks], y las de
 * corrido, de [ContinuousReading].
 */
// una función por lo que el lector pregunta a su sesión, cuyas decisiones están en ReaderProgram; y un
// parámetro por argumento de la ruta del lector
@Suppress("TooManyFunctions", "LongParameterList")
internal class FreeSession(
    private val use: ReaderUseCases,
    /** El texto que se lee; el resumen de la tanda lo lleva al cuestionario del libro. */
    val textId: String,
    /** El trozo que pidió la navegación; sin él, el primero del texto. De corrido no cuenta. */
    private val requestedSegmentId: String?,
    /** La sesión que se pidió retomar; se mira una vez, al preparar por primera vez. */
    private var resumeSessionId: String?,
    private var requestedGuided: Boolean,
    levelId: Int?,
    /**
     * Se pidió leer de corrido (fase 9): «Seguir leyendo» o «Retomar» de un texto propio. Es una petición:
     * lo que vale es [continuous], que lo decide [ContinuousReading.applies] al preparar.
     */
    private val requestedContinuous: Boolean = false,
    /**
     * La palabra del trozo pedido ([requestedSegmentId]) por la que empieza la tanda: la de «Entrenar desde
     * aquí» en el lector cómodo (fase 11, G627), contada desde 0 dentro del trozo. Manda sobre el marcador
     * del libro, solo de corrido y solo si no se pidió ninguna sesión que retomar, y se mira una vez, al
     * preparar por primera vez ([takeStartWord]): ni G12 ni «Seguir leyendo» la vuelven a usar.
     */
    private var requestedStartWord: Int? = null,
    /**
     * En una entrada que el sistema restauró tras matar el proceso, la palabra por la que empezó la sesión que esa
     * entrada había abierto o retomado ([resumeSessionId]), tal como se apuntó con ella ([onOpened]; fase 11, D16).
     * Vale solo para retomar esa sesión, de corrido, y si no guardó ningún fragmento con palabra: murió en los
     * avisos o en la cuenta atrás, y no hay otro sitio donde esté por dónde empezaba ([restoreResumed]). Se mira una
     * vez, al preparar por primera vez ([takeRestoredStartWord]).
     */
    private var restoredStartWord: Int? = null,
    /**
     * Cada vez que [open] abre o retoma una sesión, con su id y la palabra del trozo por la que empieza: el lector
     * las apunta para encontrarla si el sistema mata el proceso (docs/10 §103d) y, si muere sin guardar ninguna
     * palabra, saber por dónde empezaba (D16). Lo llaman la primera, la de cada trozo de corrido, la de «Leer otra
     * vez» y la de G12.
     */
    private val onOpened: (sessionId: String, word: Int) -> Unit = { _, _ -> },
) : SessionBinding {
    /** El nivel del programa que planificó esta lectura (docs/07 §6); null en una sesión libre. */
    private var level = ReaderProgram.levelFromRoute(levelId, use.levelTable)

    override var guided = false
        private set

    override val programLevel: Int? get() = level?.id

    /** Una lectura de un texto avisa al empezar; repetirla o reabrirla por un ajuste, no (lo lleva el lector). */
    override val warnsAtStart: Boolean get() = true

    /**
     * Se lee de corrido: se pidió, el texto es propio, la lectura no es del programa y es un trozo. Vale
     * después de [prepare], que lo decide con cada material; un texto entero de la fase 1 que no se pudo
     * trocear no tiene trozo siguiente, y se lee como siempre.
     */
    var continuous = false
        private set

    /**
     * El texto tiene fila y no cuerpo (restaurado desde la nube sin reimportar, docs/03 §5.1): lo dice la
     * pantalla en vez de «ese texto ya no existe», que sería falso. Vale después de [prepare].
     */
    override var bodyMissing = false
        private set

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
     * La palabra en que empezó la sesión abierta. Mayor que 0 es una continuación, que al llegar al final
     * se cierra con `continuedToEnd` y nunca completa. De una sesión retomada, la del primer fragmento que
     * vio alguna (`continuationStartOf`).
     */
    private var startWord = 0

    /** La palabra del marcador por la que empieza el primer trozo de una tanda de corrido; se usa una vez. */
    private var bookmarkWord: Int? = null

    /**
     * Por dónde empezó la sesión que se retoma, si la apuntó esta entrada antes de morir ([takeRestoredStartWord]);
     * la gasta [restoreResumed].
     */
    private var openedWord: Int? = null

    /** La palabra del marcador del trozo que eligió [advance], por la que empieza al encadenar ([carriedToNext]). */
    private var nextWord = 0

    /** Dónde cae el trozo en el libro, del material preparado; null en el texto entero. */
    private var book: BookContext? = null

    /** Las sesiones que esta lectura cerró, sin repetir: de corrido, la tanda que suma el resumen. No se guarda. */
    private val sitting = ArrayList<SessionRecord>()

    /** La tanda de corrido (`session.sittingId`): el id de su primera sesión abierta; null hasta abrirla. */
    private var sittingId: String? = null

    /**
     * La sesión que se retoma manda: se lee como se empezó a leer, con su nivel y su papel. Y lo que
     * decide se queda para las cargas siguientes —reconfigurar, repetir el trozo—, que ya no tienen
     * sesión retomada: sin esto, una sesión del modo 5 retomada desde Inicio volvía al RSVP al primer
     * ajuste, y una del programa se cerraba como libre y sin cuestionario.
     *
     * De corrido, la primera vez de cada tanda y sin sesión pedida, el trozo y la palabra salen del
     * marcador del libro ([bookmark]) y el trozo de la ruta no cuenta. Si el trozo del marcador tiene su
     * sesión abierta dentro de la ventana de 30 minutos (docs/10 §103), se retoma esa en vez de empezar
     * otra: todavía puede completarse.
     *
     * La sesión pedida se retoma solo dentro de esa misma ventana (docs/10 §103 b+d): antes de leerla se
     * cierran las que llevan más de 30 minutos sin actividad (`SessionLifecycle.closeExpired`), porque una
     * pantalla restaurada encima del inicio no pasa por `resumable`. Si eso cierra la pedida, su mismo trozo
     * se lee en una sesión nueva desde la primera palabra, con su modo y su nivel ([expired]); de corrido lo
     * resuelve el marcador, con una continuación en la palabra exacta.
     *
     * **Desde una palabra** (fase 11, [requestedStartWord]): de corrido y sin sesión pedida, la tanda empieza
     * en el trozo pedido y en esa palabra, y ni se mira el marcador ni se pasa por `resumable`. Si no es la
     * 0, es una continuación como cualquier otra —hereda lo de antes sin contarlo y nunca es completa—, y una
     * sesión abierta de ese trozo no se retoma: «Entrenar desde aquí» dice dónde empezar. Restaurada la entrada
     * tras matar el proceso, no cuenta: manda la sesión que abrió, que, si murió sin guardar ninguna palabra,
     * vuelve a la palabra por la que empezó ([restoredStartWord]).
     */
    override suspend fun prepare(): ReadingMaterial? {
        val firstChoice = chosenSegment == null
        bodyMissing = false
        // antes de mirarla: una sesión pedida manda sobre la palabra pedida también si caduca al mirarla
        val askedAny = resumeSessionId != null
        val asked = takeAsked()
        var resumed = asked.resumed
        val startAt = takeStartWord(firstChoice, askedAny)
        val restoredWord = takeRestoredStartWord(asked.resumed)
        // de corrido, al empezar la tanda sin sesión que retomar, manda el marcador; con palabra pedida, no
        val byMarker = firstChoice && requestedContinuous && resumed == null
        val mark = if (byMarker && startAt == null) bookmark() else null
        if (mark?.open != null) resumed = mark.open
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
            // de corrido manda el marcador; sin trozo que seguir (el libro está terminado), el primero; la
            // sesión pedida que acaba de caducar, el suyo; y desde una palabra (fase 11), el pedido
            requested = if (mark != null) mark.segmentId else requestedSegmentId ?: asked.lapsedSegmentId,
            // troceándolo si hace falta (los de la fase 1 se guardaron sin trozos); si no se puede —un
            // texto con trozos ya leídos, un fallo al guardar— se lee entero: no poder partirlo no es
            // motivo para no dejar leer
            firstChunk = { tolerantly { use.ensureSegments(textId) }?.let(ReaderChunks::firstChunk) },
        )
        chosenSegment = chosen
        if (mark != null) bookmarkWord = mark.word.takeIf { resumed == null }
        val m = tolerantly(onBodyMissing = { bodyMissing = true }) {
            use.prepareReading(textId, chosen.segmentId, frozen = resumed?.config, adjust = programAdjust)
        }
        segmentId = m?.segment?.id
        book = m?.book
        continuous = m?.segment != null && ContinuousReading.applies(requestedContinuous, level, m.text)
        // la palabra pedida, solo si de verdad se lee de corrido: un texto curado o con nivel, desde la 0
        if (startAt != null) bookmarkWord = startAt.takeIf { continuous }
        openedWord = restoredWord.takeIf { continuous }
        if (m == null || !guided) return m
        return m.withSnapshot(ReaderPresentation.presented(m.snapshot, guided = true, level))
    }

    /**
     * La sesión pedida, que se mira una vez, al preparar por primera vez: la que se retoma, si sigue
     * abierta, es de un modo que este lector sabe retomar —una del modo 1 abierta no se retoma aquí
     * (`SessionLifecycle.resumable`)— y tuvo actividad en los últimos 30 minutos; y, si es justo ahora
     * cuando caducó, el trozo que se lee en su lugar ([expired]). Si la consulta falla, se lee como si no
     * hubiera sesión que retomar.
     */
    private suspend fun takeAsked(): Asked {
        val id = resumeSessionId
        resumeSessionId = null
        if (id == null) return Asked(resumed = null, lapsedSegmentId = null)
        val before = tolerantly { use.sessions.get(id) }
        // docs/10 §103: pasados los 30 minutos no se retoma por ningún camino, tampoco desde una pantalla
        // restaurada; antes de leerla, como hace `resumable` para el inicio
        tolerantly { use.lifecycle.closeExpired() }
        val after = before?.let { tolerantly { use.sessions.get(id) } }
        val lapsed = after?.takeIf { before?.isOpen == true && !it.isOpen }
        return Asked(
            resumed = after?.takeIf { it.isOpen && it.mode.canResume },
            lapsedSegmentId = lapsed?.let(::expired),
        )
    }

    /**
     * La palabra pedida ([requestedStartWord]), que se consume aquí la primera vez, valga o no: cuenta solo al
     * preparar por primera vez ([firstChoice]), de corrido y si no se pidió ninguna sesión ([askedAny], que se
     * mira antes de [takeAsked]). Con una sesión pedida que acaba de caducar tampoco cuenta, y entonces manda
     * el marcador ([bookmark]): esa palabra era la de antes de la sesión, y el marcador ya sabe por dónde iba.
     */
    private fun takeStartWord(
        firstChoice: Boolean,
        askedAny: Boolean,
    ): Int? {
        val word = requestedStartWord
        requestedStartWord = null
        return word?.takeIf { firstChoice && !askedAny && requestedContinuous }
    }

    /**
     * Por dónde empezó la sesión de una entrada restaurada ([restoredStartWord]), que se consume aquí la primera vez,
     * valga o no: solo si esa sesión, la pedida, se retoma ([resumed]) y de corrido. Si caducó al mirarla, no hay
     * [resumed] y manda el marcador, como con la palabra pedida ([takeStartWord]). Que se use lo decide
     * [restoreResumed]: solo si la sesión no guardó ninguna palabra.
     */
    private fun takeRestoredStartWord(resumed: SessionRecord?): Int? {
        val word = restoredStartWord
        restoredStartWord = null
        return word?.takeIf { resumed != null && requestedContinuous }
    }

    /** Lo que [takeAsked] sabe de la sesión pedida: la que se retoma y el trozo de la que acaba de caducar. */
    private data class Asked(
        val resumed: SessionRecord?,
        val lapsedSegmentId: String?,
    )

    /**
     * La sesión pedida acaba de caducar (docs/10 §103): se cerró incompleta, y lo que se lee es su mismo
     * trozo en otra sesión, desde la primera palabra. Se lee como ella se leía —en el modo 5 si era del modo
     * 5, con su nivel si era del programa—, sin su papel, que se vuelve a pedir como en «Leer otra vez». El
     * trozo, solo si era de este texto; null si no hay ninguno que seguir.
     */
    private fun expired(lapsed: SessionRecord): String? {
        if (lapsed.textId != textId) return null
        level = level ?: ReaderProgram.levelOf(lapsed, use.levelTable)
        requestedGuided = requestedGuided || lapsed.mode == ReadingMode.GUIDED_FIXATIONS
        return lapsed.segmentId
    }

    /**
     * Dónde sigue el libro al empezar una tanda de corrido: el trozo de «Seguir leyendo», la palabra
     * siguiente a la última leída de él y, si ese trozo tiene su sesión abierta dentro de la ventana de
     * retomar, esa sesión. null si la tanda no puede ir de corrido —un texto curado, una lectura con
     * nivel— o si la ficha no se pudo leer: entonces se lee como siempre, trozo a trozo.
     *
     * Mirar la sesión abierta pasa por `SessionLifecycle.resumable`, que de paso cierra las que llevan más
     * de 30 minutos sin actividad: la de ayer se cierra, y la tanda empieza otra en la palabra exacta.
     */
    private suspend fun bookmark(): Bookmark? {
        // un texto de la fase 1 se trocea antes de preguntar por su marcador: sin trozos no hay marcador
        tolerantly { use.ensureSegments(textId) }
        val progress = tolerantly { use.bookProgress(textId).first() }
            ?.takeIf { ContinuousReading.applies(requestedContinuous, level, it.overview.text) }
            ?: return null
        val position = progress.position
        val chunkId = position?.chunk?.segment?.id
        val open = chunkId?.let { id -> tolerantly { use.lifecycle.resumable() }?.takeIf { it.readsFreely(id) } }
        return Bookmark(chunkId, position?.word ?: 0, open)
    }

    /**
     * Si esta sesión abierta es una lectura libre de ESTE texto y de ESE trozo, sin nivel y en un modo que
     * este lector sabe retomar: la única que una tanda de corrido retoma en vez de empezar otra.
     */
    private fun SessionRecord.readsFreely(chunkId: String): Boolean = isOpen &&
        planKind == SessionPlanKind.READING &&
        plannedBy == SessionOrigin.FREE &&
        levelId == null &&
        textId == this@FreeSession.textId &&
        segmentId == chunkId &&
        mode.canResume

    /** El marcador de una tanda: el trozo (null con el libro terminado), la palabra y su sesión abierta. */
    private data class Bookmark(
        val segmentId: String?,
        val word: Int,
        val open: SessionRecord?,
    )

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
        // la palabra de partida: la que trae la pasada (G12, o el trozo siguiente de corrido, que empieza en
        // su marcador o en 0), la del marcador —o la pedida desde una página (fase 11)— al empezar una tanda,
        // o la primera. Las dos de la tanda se acotan a las palabras del trozo: la pedida la contó otra
        // pantalla, y una palabra que no está no puede ser el principio de nada
        var word = carried?.word ?: bookmarkWord?.coerceIn(0, (p.wordCount - 1).coerceAtLeast(0)) ?: 0
        bookmarkWord = null
        var carriedWpm = carried?.wpm
        if (resumed != null) {
            val blocks = use.sessions.blocksOf(resumed.id)
            word = restoreResumed(p, resumed, blocks, m)
            val lastSegment = blocks.lastOrNull()?.let { use.sessions.segmentsOf(it.id).lastOrNull() }
            val wpm = (lastSegment?.nominalWpm ?: resumed.nominalWpm).coerceIn(prefs.minWpm, prefs.maxWpm)
            val kept = use.lifecycle.resume(resumed, device)
            if (kept != null) {
                session = kept
                onOpened(kept.id, word)
                progress = p
                // una continuación retomada sigue siéndolo: `restore` ya heredó sus palabras de antes, así
                // que puede terminar el trozo, pero no completarlo; la que no guardó ningún fragmento con
                // palabra empieza donde se retoma, la 0 o la del marcador
                startWord = continuationStartOf(blocks) ?: word.takeIf { !blocks.sawAWord } ?: 0
                return Opening(wpm, word)
            }
            // la tasa de refresco cambió: aquella sesión se cerró; otra empieza aquí, con agregados a cero
            carriedWpm = wpm
            p = SessionProgress(m.tokens, compiled.items, m.content)
        }
        // empezar a mitad del trozo es continuar otra lectura: se heredan como vistas las palabras de antes,
        // sin contarlas, para que la sesión pueda terminar el trozo (y entonces no es completa)
        startWord = word
        if (word > 0) p.markSeen(0, word - 1)
        val mode = modeFor(m.snapshot, guided)
        // docs/07 §2.4, «hasta que el adaptativo fije uno»: el bucket del modo y el género cuando lo
        // tiene; si la consulta falla, se lee igual, con los ajustes. De corrido sin sondeo: un sondeo
        // se mide con preguntas y de corrido no las hay; el anunciado queda para la próxima que las tenga
        val suggestion = if (ReaderProgram.needsSuggestion(carriedWpm)) {
            tolerantly { use.suggestedStart(m.text.genre, mode, allowProbe = !continuous) }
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
        val opened = use.lifecycle.start(
            material = m,
            mode = mode,
            device = device,
            initialWpm = start.wpm,
            origin = ReaderProgram.sessionOrigin(level),
            role = start.role,
            levelId = level?.id,
        )
        session = if (continuous) inSitting(opened) else opened
        onOpened(opened.id, word)
        progress = p
        return Opening(start.wpm, word)
    }

    /**
     * Repone en [p] lo que guardó la sesión que se retoma (`restore`) y dice por qué palabra sigue: la
     * siguiente a la última vista o, si no guardó ningún fragmento con palabra, la de [unsavedStartOf], con las
     * de antes heredadas como vistas y sin contarlas, como en toda continuación.
     */
    private suspend fun restoreResumed(
        p: SessionProgress,
        resumed: SessionRecord,
        blocks: List<BlockRecord>,
        m: ReadingMaterial,
    ): Int {
        val restored = p.restore(resumed, blocks)
        val opened = openedWord
        openedWord = null
        val unsaved = unsavedStartOf(m, blocks, opened, p.wordCount) ?: return restored
        if (unsaved > 0) p.markSeen(0, unsaved - 1)
        return unsaved
    }

    /**
     * Dónde empieza una sesión retomada que no guardó ningún fragmento con palabra (R7, hallazgo 20): en la
     * palabra en que empezó, si esta entrada la apuntó antes de que el sistema matara el proceso ([opened], D16),
     * acotada a las del trozo; si no, en la del marcador del libro si cae en este trozo y no es la primera; null
     * en otro caso, y entonces vale la de `restore`.
     *
     * La sesión se abre antes de la cuenta atrás y un fragmento solo se guarda si llegó a enseñar algo, así
     * que una continuación que muere en la cuenta atrás —el sistema mata el proceso, se quita de recientes—
     * se queda abierta sin fragmentos, y la palabra N en que empezó no está en la base. Retomada en la
     * 0, quien lee repetía N palabras que el inicio y la ficha daban por leídas, y su primer fragmento hacía
     * retroceder el marcador (D8, D11). La palabra sale del mismo sitio que la de esas dos pantallas
     * (`ObserveBookProgress`) y no de `lastWordReadIn` a secas: releer un trozo ya terminado no mueve el
     * marcador (D12), así que una relectura que se quedó abierta sin fragmentos sigue en la 0, donde empezó.
     *
     * El marcador no basta cuando la sesión empezó donde él no está (D16): la de «Entrenar desde aquí» empieza en
     * la página, que puede estar en otro trozo o antes o después del marcador en el mismo; y la de G12 abierta en la
     * cuenta atrás, en una palabra que ningún fragmento guardó. Por eso, en la entrada restaurada, manda lo apuntado.
     *
     * Solo de corrido, que es donde hay marcador: un texto propio, sin nivel y por trozos. Una sesión del
     * programa o de un texto curado retomada así empieza en la 0 y puede completarse, y es verdad: vería el
     * trozo entero en esa sesión.
     */
    private suspend fun unsavedStartOf(
        m: ReadingMaterial,
        blocks: List<BlockRecord>,
        opened: Int?,
        wordCount: Int,
    ): Int? {
        val chunkId = m.segment?.id?.takeIf { continuous && !blocks.sawAWord } ?: return null
        return opened?.coerceIn(0, (wordCount - 1).coerceAtLeast(0)) ?: markerWordIn(chunkId)
    }

    /** La palabra del marcador del libro si cae en el trozo [chunkId] y no es la primera; null si no. */
    private suspend fun markerWordIn(chunkId: String): Int? {
        val position = tolerantly { use.bookProgress(textId).first() }?.position
        return position?.takeIf { it.chunk.segment.id == chunkId }?.word?.takeIf { it > 0 }
    }

    /**
     * La sesión recién abierta con su tanda de corrido (`sittingId`): la de la primera sesión que abrió la
     * tanda, así que cada tanda tiene una propia y nunca la de otra —ni la de otro día, ni la de la sesión
     * que se retomó al empezarla, que sigue en la suya—. Se guarda en el acto y no al cerrar: una sesión
     * que muere abierta también es de su tanda.
     */
    private suspend fun inSitting(opened: SessionRecord): SessionRecord {
        val id = sittingId ?: opened.id.also { sittingId = it }
        val marked = opened.copy(sittingId = id)
        use.sessions.update(marked)
        return marked
    }

    override fun specOf(snapshot: SessionConfigSnapshot): BlockSpec =
        BlockSpec(modeFor(snapshot, guided), kindFor(snapshot, guided))

    override suspend fun save(outcome: BlockOutcome) {
        val current = session ?: return
        val p = progress ?: return
        session = use.recordBlock(current, p, outcome)
    }

    /** Cierra incompleta la sesión abierta, si la hay; queda en la tanda. */
    override suspend fun abandon() {
        val open = session?.takeIf { it.isOpen } ?: return
        session = use.lifecycle.finish(open, completed = false).also(::remember)
    }

    /**
     * Parar de corrido: la sesión del trozo se cierra incompleta, como al salir, y la palabra por la que se
     * iba queda en su último fragmento, que es de donde «Seguir leyendo» la saca. Devuelve la fila cerrada;
     * null si no había sesión abierta.
     */
    suspend fun stop(): SessionRecord? {
        abandon()
        return session?.takeUnless { it.isOpen }
    }

    /**
     * Si esta lectura cambia de sesión cuando lo cambiado en Ajustes entre la preparación ([before]) y
     * ahora ([now]) obliga a reabrir la sesión en la misma palabra (G12). Se compara como se presenta esta
     * lectura ([ReaderPresentation.reopensAfterSettings]): sobre la página no cuentan la letra ni la guía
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

    /** Lo que esta sesión no deja cambiar: en una del programa, las palancas del nivel. */
    override fun locks(intent: ReaderIntent): Boolean = level != null && ReaderProgram.lockedByLevel(intent)

    /**
     * El texto terminó: cierra la sesión y dice qué sigue al resumen. null si no había sesión que cerrar.
     *
     * Si se vio todo, es **completa** si empezó en la primera palabra y, si empezó a mitad —una
     * continuación—, `continuedToEnd`: las dos dejan el trozo leído, y solo la primera se puede medir.
     * «Se vio todo» es `SessionProgress.sawEverything` y no solo que no quede ninguna palabra sin marcar: al
     * retomar, los extremos de un fragmento marcan también lo que un salto hacia delante dejó sin ver (G18).
     */
    suspend fun finish(): Closed? {
        val allSeen = progress?.sawEverything == true
        val completed = allSeen && startWord == 0
        val continuedToEnd = allSeen && startWord > 0
        val closed = session?.let { use.lifecycle.finish(it, completed, continuedToEnd) } ?: return null
        session = closed
        remember(closed)
        val next = ReaderProgram.afterClose(
            program = level != null,
            completed = completed,
            readChunk = segmentId != null,
            continuous = continuous,
        )
        return Closed(closed, next)
    }

    /** La sesión cerrada y lo que sigue al resumen. */
    data class Closed(
        val session: SessionRecord,
        val next: ReaderProgram.AfterClose,
    )

    /**
     * De corrido, con el trozo ya cerrado: el siguiente sin leer detrás de él, que queda elegido para la
     * sesión nueva a la velocidad que se llevaba, con papel corriente y en la palabra de su marcador
     * ([ContinuousStep.Next], [carriedToNext]); el final del libro si no queda ninguno detrás, con los que
     * queden sin leer antes ([ContinuousStep.BookEnd]); o [ContinuousStep.Unavailable] si la ficha no se
     * puede leer. Se pregunta con la sesión ya guardada: el trozo recién leído cuenta como leído y no hay
     * que saltarlo a mano.
     */
    suspend fun advance(): ContinuousStep {
        val current = segmentId
        // nextToReadAfter da null también con un trozo que ya no es del texto (se volvió a trocear): eso no
        // es el final del libro, es no saber qué sigue
        val overview = current?.let { id ->
            tolerantly { use.observeTextOverview(textId).first() }
                ?.takeIf { o -> o.chapters.any { chapter -> chapter.chunks.any { it.segment.id == id } } }
        }
        val next = current?.let { overview?.nextToReadAfter(it) }
        return when {
            overview == null -> ContinuousStep.Unavailable
            next == null -> ContinuousStep.BookEnd((overview.chunkCount - overview.chunksRead).coerceAtLeast(0))
            else -> {
                goTo(next.segment.id, markerWordOf(next.segment))
                ContinuousStep.Next(next.segment.id)
            }
        }
    }

    /**
     * La palabra por la que sigue un trozo al encadenar (R7, hallazgo 22): la siguiente a la última leída de
     * él, acotada a su última palabra, que es la regla del marcador del libro (D11, `BookProgress`); 0 si no
     * tiene ninguna leída o si la consulta falla. El trozo siguiente sin leer puede estar leído a medias
     * —se abrió desde la lista de la ficha, o una tanda anterior se paró en él—, y empezarlo en la 0 hacía
     * releer lo leído y retroceder su marcador.
     */
    private suspend fun markerWordOf(chunk: TextSegmentRecord): Int {
        val last = tolerantly { use.sessions.lastWordReadIn(chunk.id) } ?: return 0
        return (last + 1).coerceIn(0, (chunk.wordCount - 1).coerceAtLeast(0))
    }

    /**
     * El trozo siguiente de la tanda, elegido para la sesión nueva: a la velocidad que se llevaba, corriente
     * y desde [word], la de su marcador.
     */
    private fun goTo(
        chunkId: String,
        word: Int,
    ) {
        chosenSegment = ReaderChunks.Chosen(chunkId)
        session = null
        progress = null
        resumedSession = null
        role = SessionRole.STANDARD
        startWord = 0
        bookmarkWord = null
        nextWord = word
    }

    /**
     * Lo que la pasada del trozo que eligió [advance] lleva a su sesión: la palabra de su marcador (0 si no
     * tiene) y la velocidad [wpm] que se llevaba (D5). Si la palabra no es la 0, la sesión es una
     * continuación, que hereda lo de antes sin contarlo y no es nunca completa.
     */
    fun carriedToNext(wpm: Int): Carried = Carried(word = nextWord, wpm = wpm)

    /**
     * «Seguir leyendo» desde el resumen de la tanda: otra tanda, que vuelve a preguntar al marcador por el
     * trozo y la palabra, a pedir la velocidad y a empezar su propio `sittingId`.
     */
    fun restartFromBookmark() {
        chosenSegment = null
        session = null
        progress = null
        resumedSession = null
        role = null
        startWord = 0
        bookmarkWord = null
        nextWord = 0
        sitting.clear()
        sittingId = null
    }

    /** Las sesiones que cerró la tanda, en el orden en que se cerraron. */
    fun sittingSessions(): List<SessionRecord> = sitting.toList()

    /**
     * Dónde se quedó la lectura: la palabra siguiente a la última vista del trozo, que es la que el marcador
     * da a «Seguir leyendo». null sin lugar en el libro.
     */
    fun stoppedPlace(): BookPlace? = book?.placeAt((progress?.lastSeenWord ?: -1) + 1)

    /** El final del trozo que se acaba de leer, que al llegar al final del libro es el final del libro. */
    fun endPlace(): BookPlace? = book?.let { it.placeAt(it.chunkWords) }

    /**
     * Dónde se paró, para el lector en páginas que mandó entrenar desde una de ellas (fase 11, G628): el trozo
     * y la palabra siguiente a la última vista, contada desde 0 dentro del trozo. Es la misma palabra que
     * [stoppedPlace] y que el marcador del libro, así que la página, el resumen de la tanda y la ficha dicen
     * lo mismo. null sin trozo.
     */
    fun stoppedAt(): Pair<String, Int>? = segmentId?.let { it to ((progress?.lastSeenWord ?: -1) + 1) }

    /**
     * El final del trozo que se acaba de leer como lugar al que volver (fase 11): el trozo y su número de
     * palabras, una más allá de la última, como [endPlace]. Al llegar al final del libro, el lector en páginas
     * aterriza con ella en «Fin». null sin trozo.
     */
    fun endAt(): Pair<String, Int>? = book?.let { b -> segmentId?.let { it to b.chunkWords } }

    /** La oferta del cuestionario del libro de este texto, ahora; null si no se puede leer. */
    suspend fun bookQuizOffer(): BookQuizOffer? = tolerantly { use.bookQuizOffer(textId).first() }

    /**
     * El último capítulo que esta tanda dejó leído entero, con la oferta de su cuestionario ahora (fase 11, G609
     * y G633). Se recorren los trozos que las sesiones de la tanda dejaron leídos (`finishedChunk`), en el orden
     * en que se cerraron, del último al primero, y se toma el primer capítulo que tenga todos sus trozos leídos en
     * la ficha —también los leídos antes de la tanda— (`lastChapterFinishedAmong`): no vale «el capítulo del
     * último trozo», que puede estar a medias.
     *
     * null si la tanda no dejó ningún trozo leído, si ninguno completa un capítulo de verdad —un texto sin
     * títulos no tiene cuestionario de capítulo— o si la ficha no se puede leer. La oferta, null si no se pudo
     * leer; si se ofrece lo decide [ContinuousReading.withChapterQuiz]. Solo lee: no despierta la cola del modelo.
     */
    suspend fun lastFinishedChapterOffer(): FinishedChapter? {
        val finished = sitting.filter { it.finishedChunk }.mapNotNull { it.segmentId }
        // sin ningún trozo leído en la tanda no hay capítulo que buscar, y la ficha ni se lee
        val chapter = finished.takeIf { it.isNotEmpty() }
            ?.let { ids -> tolerantly { use.observeTextOverview(textId).first() }?.lastChapterFinishedAmong(ids) }
            ?.chapter
            ?: return null
        val offer = tolerantly { use.bookQuizOffer(textId, chapter.id).first() }
        return FinishedChapter(segmentId = chapter.id, label = chapter.label, offer = offer)
    }

    /** Una sesión cerrada, en la tanda: una misma sesión cerrada dos veces cuenta una. */
    private fun remember(closed: SessionRecord) {
        sitting.removeAll { it.id == closed.id }
        sitting += closed
    }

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
         * El modo de la sesión según lo congelado ([readerMode], en :domain para que el plan de una
         * sesión con plan diga el mismo). Con grupos es el modo 4 lleve ORP o no; con una palabra por
         * fijación, palabra a palabra.
         */
        fun modeFor(
            snapshot: SessionConfigSnapshot,
            guided: Boolean,
        ): ReadingMode = snapshot.readerMode(paged = guided)

        /** El tipo de cada modo; el modo 5 es texto real, el `BlockKind` que docs/03 §2.4 reserva para eso. */
        fun kindFor(
            snapshot: SessionConfigSnapshot,
            guided: Boolean,
        ): BlockKind = SessionStepRecord.kindFor(modeFor(snapshot, guided))

        /**
         * Si alguno de estos fragmentos llegó a ver una palabra: uno sin ninguna (`RecordBlock.NO_WORD`) no
         * dice dónde empezó la sesión, y una sesión sin ninguno así no guardó por dónde iba.
         */
        val List<BlockRecord>.sawAWord: Boolean
            get() = any { it.startWordIndex >= 0 }
    }
}
