package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.rsvp.RsvpPlan
import app.lectio.engine.scheduling.PresentationClock
import app.lectio.engine.scheduling.PresentationScheduler
import app.lectio.engine.scheduling.TimingRecorder
import app.lectio.engine.tokenizer.SpanishProfile
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.first

/*
 * El lector cómodo de punta a punta sobre los dobles de `:domain` (fase 11, D3-b; capas-cd §7): la máquina de
 * verdad (`ComfortTracker`), las sesiones de verdad (`ComfortSessions`, con `PrepareReading`, `SessionLifecycle` y
 * `RecordComfortFragment`) y el marcador de verdad (`ObserveBookProgress`). Lo único de mentira es lo que no puede
 * vivir en `:domain`: el paginador, que aquí corta el cuerpo cada tantos caracteres, y el RSVP, del que se usa su
 * cierre de bloque (`RecordBlock`) con lo que presenta el reloj de presentación de verdad.
 *
 * Lo que hace el lector con cada cosa se copia de él: aterriza en el marcador con el ancla exacta, y en «Fin» si el
 * libro está terminado (`BookPages.marker`); busca la página de una palabra por su último carácter
 * (`landingOffsetOf`); un salto del índice aterriza en la primera palabra de la página; y los runs perdidos vuelven a
 * la máquina como `Lapsed`, como hace `ComfortRunner`.
 */

/**
 * Una novela corta de cinco párrafos, uno por trozo, con lo que tiene la prosa de verdad: tildes, ñ, `¿` y `¡`,
 * comillas latinas, raya de diálogo, una cifra con coma decimal y un compuesto con guion. Sin salto al final: la
 * última página tiene palabras.
 */
object ScenarioProse {
    const val TEXT_ID = "novela"

    val PARAGRAPHS: List<String> = listOf(
        "Aquella mañana de enero, la señora Núñez abrió la ventana del despacho y miró la plaza vacía. " +
            "Había nevado durante toda la noche, y los tejados del pueblo brillaban bajo un sol pálido.",
        "¿Quién habría subido hasta allí con este frío? —preguntó en voz baja, sin esperar respuesta—. " +
            "El cartero no venía los domingos, y el médico había salido a las seis con su maletín.",
        "En la mesa la esperaba el informe teórico-práctico que le había encargado el ayuntamiento: " +
            "3,5 kilómetros de caminos, doce puentes de piedra y una presa que nadie revisaba desde hacía años.",
        "«Nada de esto es urgente», pensó, y sin embargo no pudo dejar de leer. ¡Cada página contaba una " +
            "historia distinta de descuido, de promesas olvidadas y de inviernos demasiado largos!",
        "Cuando por fin levantó la vista, la plaza ya no estaba vacía: un niño arrastraba un trineo rojo, " +
            "y detrás de él caminaba despacio el viejo Ramón, con su bastón de castaño y su perro.",
    )

    val BODY: String = PARAGRAPHS.joinToString("\n")

    /** Dónde empieza cada párrafo en [BODY]: un trozo por párrafo. */
    val STARTS: List<Int> = PARAGRAPHS.runningFold(0) { at, paragraph -> at + paragraph.length + 1 }.dropLast(1)
}

/**
 * Una paginación de mentira sobre el cuerpo: una página cada [chars] caracteres, **cortando donde caiga**, también a
 * mitad de una palabra, como un renglón que acaba en un guion de corte. Cada página es `[wordAt(inicio),
 * wordAt(inicio de la siguiente))`, que es lo que hace el lector con las de verdad (`PageSpan`): una palabra partida
 * entre dos páginas es de la segunda. Una página en la que no empezaría ninguna palabra se queda con la anterior, para
 * que ninguna salga vacía. Las páginas cruzan trozos, como las de verdad, que solo empiezan página en un capítulo.
 */
class ScenarioPages(
    body: String,
    private val words: BodyWordMap,
    chars: Int,
) {
    /** Dónde empieza cada página en el cuerpo, en orden. */
    val starts: IntArray = (body.indices step chars).fold(mutableListOf<Int>()) { kept, at ->
        val first = words.wordAt(at)
        if (kept.isEmpty() || (first < words.totalWords && first > words.wordAt(kept.last()))) kept += at
        kept
    }.toIntArray()

    /** Las páginas de texto, en palabras globales; «Fin» va aparte ([span] de [size]). */
    val spans: List<PageSpan> = starts.indices.map { i ->
        PageSpan(words.wordAt(starts[i]), starts.getOrNull(i + 1)?.let(words::wordAt) ?: words.totalWords)
    }

    /** Cuántas páginas de texto hay; la de índice [size] es «Fin». */
    val size: Int get() = spans.size

    /** La página [index]; con [size], «Fin» (G583), que no tiene palabras. */
    fun span(index: Int): PageSpan =
        spans.getOrNull(index) ?: PageSpan(words.totalWords, words.totalWords, PageKind.BOOK_END)

    /** La página que contiene el offset [bodyOffset] del cuerpo. */
    fun indexAt(bodyOffset: Int): Int = (firstAbove(starts, bodyOffset) - 1).coerceIn(0, size - 1)

    /**
     * La página de la palabra global [global], como la busca el lector (`BookPages.pageOfWord`): la del **último**
     * carácter de su núcleo (`landingOffsetOf`), porque una palabra partida empieza en la página anterior. El total
     * del libro es «Fin».
     */
    fun indexOfWord(global: Int): Int = if (global >= words.totalWords) size else indexAt(words.landingOffsetOf(global))
}

/**
 * Una apertura del lector cómodo sobre [pages] con su tanda [sitting], como la conduce el ViewModel: cada gesto es un
 * evento de la máquina en el tiempo activo de esta apertura, que empieza en 0, y sus efectos se escriben en orden. El
 * reloj de pared del escenario avanza con el tiempo activo, así que cada fragmento se cierra después del anterior.
 */
class ScenarioReading internal constructor(
    private val scenario: ComfortScenario,
    val pages: ScenarioPages,
    val sitting: ComfortSitting,
    anchor: Int,
    firstPage: Int,
) {
    /** La página a la vista, por su índice en [pages]; `pages.size` es «Fin». */
    var index: Int = firstPage
        private set

    private var now = 0L

    /** El estado de la máquina tras el último gesto. */
    var state: ComfortState = ComfortTracker.start(anchor, pages.span(firstPage), now)
        private set

    /** La página a la vista. */
    val visible: PageSpan get() = pages.span(index)

    /** Pasa [count] páginas adelante habiéndolas tenido a la vista de sobra: cada una cuenta (G581). */
    suspend fun read(count: Int = 1) = repeat(count) { turn(READ_NANOS) }

    /** Pasa [count] páginas adelante sin tiempo para leerlas: cada una es un salto (G581). */
    suspend fun skim(count: Int = 1) = repeat(count) { turn(SKIM_NANOS) }

    /** Vuelve [count] páginas atrás. */
    suspend fun back(count: Int = 1) = repeat(count) {
        check(index > 0) { "no hay página antes de la primera" }
        pass(SKIM_NANOS)
        index--
        send(ComfortEvent.TurnedBackward(visible, now))
    }

    /** Un salto del índice, del deslizador o de la búsqueda a la página [page]: el ancla, su primera palabra. */
    suspend fun jumpTo(page: Int) {
        pass(SKIM_NANOS)
        index = page
        send(ComfortEvent.Landed(visible.first, visible, now))
    }

    /** `ON_PAUSE`: se guarda lo leído y la sesión sigue abierta. */
    suspend fun background() {
        send(ComfortEvent.Backgrounded(now))
    }

    /** «Entrenar desde aquí» (G605): la palabra global donde empieza el RSVP. */
    suspend fun train(): Int = checkNotNull(send(ComfortEvent.TrainFromHere(now)).trainFrom) {
        "«Entrenar desde aquí» siempre dice dónde empieza el RSVP"
    }

    /** Se sale del lector. */
    suspend fun exit() {
        send(ComfortEvent.Exited(now))
    }

    private suspend fun turn(nanos: Long) {
        check(index < pages.size) { "desde «Fin» no hay paso adelante" }
        pass(nanos)
        index++
        send(ComfortEvent.TurnedForward(visible, now))
    }

    private fun pass(nanos: Long) {
        now += nanos
        scenario.clock.advance(Duration.ofNanos(nanos))
    }

    /** Un paso de la máquina y sus efectos escritos; lo perdido vuelve como `Lapsed`, como en `ComfortRunner`. */
    private suspend fun send(event: ComfortEvent): ComfortStep {
        val bounds = scenario.words.bounds
        val step = ComfortTracker.step(state, event, bounds)
        state = step.state
        val lost = sitting.apply(step.effects, scenario.presentation, scenario.device)
        scenario.lost += lost
        lost.forEach { run -> state = ComfortTracker.step(state, ComfortEvent.Lapsed(run, now), bounds).state }
        return step
    }

    private companion object {
        /** Lo que una página está a la vista al leerla: de sobra para sus palabras a 1.000 por minuto. */
        const val READ_NANOS = 20_000_000_000L

        /** Lo que está a la vista al hojearla: menos de lo que pide una sola palabra (60 ms). */
        const val SKIM_NANOS = 10_000_000L
    }
}

/**
 * El libro de [ScenarioProse] guardado en los dobles, con el lector cómodo y el RSVP sobre él. [pages] es la
 * paginación de cada apertura salvo que se pida otra ([pagesOf]), como tras cambiar la letra en «Aa». [lost] reúne
 * los runs que se han perdido en cualquier apertura: con los dobles sin fallos tiene que quedarse vacío.
 */
class ComfortScenario(
    chars: Int = PAGE_CHARS,
) {
    val clock = SteppingClock(START)
    val sessions = FakeSessionRepository()
    private val texts = FakeTextRepository(sessions)
    private val settings = FakeSettingsRepository()
    private val profile = SpanishProfile()
    private val lifecycle = SessionLifecycle(sessions, clock, CountingIds("s"), installedVersionCode = 1)
    private val prepare = PrepareReading(texts, settings, profile, CountingSeeds())
    private val comfort = ComfortSessions(
        prepare = prepare,
        lifecycle = lifecycle,
        record = RecordComfortFragment(sessions, CountingIds("b"), clock),
        sessions = sessions,
        enqueuer = RecordingEnqueuer(),
        settings = settings,
        profile = profile,
    )
    private val recordBlock = RecordBlock(sessions, CountingIds("r"), clock)
    private val observe = ObserveBookProgress(ObserveTextOverview(texts, sessions), sessions)

    val chunks: List<TextSegmentRecord> =
        ComfortBooks.chunks(ScenarioProse.BODY, ScenarioProse.STARTS, ScenarioProse.TEXT_ID)
    val words = BodyWordMap(ScenarioProse.BODY, chunks, profile)
    val pages = ScenarioPages(ScenarioProse.BODY, words, chars)
    val presentation = ComfortPresentation(ComfortPreferences(), marginDp = MARGIN_DP)
    val device = DeviceContext("test", 1, 60f, powerSaveActive = false)
    val lost = mutableListOf<Long>()

    init {
        texts.put(TestRecords.text(ScenarioProse.TEXT_ID), ScenarioProse.BODY, chunks)
    }

    /** Otra paginación del mismo libro, de [chars] caracteres por página. */
    fun pagesOf(chars: Int): ScenarioPages = ScenarioPages(ScenarioProse.BODY, words, chars)

    /** Lo que enseñan la ficha y el inicio: el marcador y su lugar en el libro. */
    suspend fun progress(): BookProgress =
        checkNotNull(observe(ScenarioProse.TEXT_ID).first()) { "el libro del escenario existe" }

    /** El marcador del libro en palabras globales, como lo sitúa el lector; null si el libro está terminado. */
    suspend fun marker(): Int? = progress().position?.let { words.globalOf(it.chunk.segment.id, it.word) }

    /** La palabra local, dentro de su trozo, de la palabra global [global]. */
    fun local(global: Int): Int = words.locate(global).word

    /**
     * Abre el libro como el lector (G582, G630): en el marcador con el ancla exacta, en «Fin» si está terminado y, sin
     * nada leído, en la palabra 0. Cada apertura es una tanda nueva.
     */
    suspend fun open(on: ScenarioPages = pages): ScenarioReading {
        val marker = marker()
        val finished = progress().place?.finished == true
        val anchor = marker ?: if (finished) words.totalWords else 0
        val sitting = comfort.sittingFor(ScenarioProse.TEXT_ID, words, sittingId = null)
        return ScenarioReading(this, on, sitting, anchor, on.indexOfWord(anchor))
    }

    /** Las sesiones del lector cómodo, de cualquier tanda. */
    suspend fun comfortSessions(): List<SessionRecord> =
        sessions.observeAll().first().filter { it.mode == ReadingMode.COMFORT }

    /** Las palabras locales del trozo [chunk] que cubren los fragmentos en páginas guardados, de cualquier sesión. */
    suspend fun coverage(chunk: Int): Set<Int> {
        val ids = comfortSessions().filter { it.segmentId == chunks[chunk].id }.map { it.id }.toSet()
        return sessions.blocks.filter { it.sessionId in ids }.flatMap { it.startWordIndex..it.endWordIndex }.toSet()
    }

    /**
     * El RSVP de corrido que abre «Entrenar desde aquí» (G605) sobre el trozo [chunk]: una sesión libre que presenta
     * desde su palabra local [from] y se para tras ver la [until] − 1, guardada por `RecordBlock` con lo que dejó el
     * reloj de presentación. Se queda abierta, que es el punto de guardado de siempre (G17), salvo con [close], que la
     * cierra sin completar; si llega al final del trozo se cierra terminada, como la cierra el lector.
     */
    suspend fun rsvp(
        chunk: Int,
        from: Int,
        until: Int,
        close: Boolean,
    ): SessionRecord {
        require(from in 0 until until && until <= chunks[chunk].wordCount) { "el RSVP lee $from..${until - 1}" }
        clock.advance(RSVP_GAP)
        val material = prepare(ScenarioProse.TEXT_ID, chunks[chunk].id)
        val snapshot = material.snapshot
        val items = RsvpItems.layout(material.tokens, snapshot.timingMode(), snapshot.naturalParams())
        val opened = lifecycle.start(material, ReadingMode.RSVP, device, initialWpm = RSVP_WPM)
        val outcome = presented(material, items, items.firstItemOfWord(from), items.firstItemOfWord(until - 1))
        clock.advance(Duration.ofNanos(outcome.activeNanos))
        val saved = recordBlock(opened, SessionProgress(material.tokens, items, material.content), outcome)
        val toEnd = until == chunks[chunk].wordCount
        return if (close || toEnd) {
            lifecycle.finish(saved, completed = toEnd && from == 0, continuedToEnd = toEnd && from > 0)
        } else {
            saved
        }
    }

    /** Presenta desde el ítem [firstItem] con fotogramas perfectos hasta ver el [lastItem], que queda visto. */
    private fun presented(
        material: ReadingMaterial,
        items: RsvpItems,
        firstItem: Int,
        lastItem: Int,
    ): BlockOutcome {
        val startedAt = clock.instant()
        val recorder = TimingRecorder(items.size, FRAME_NANOS)
        val player = PresentationClock(recorder)
        val plan = RsvpPlan.build(material.tokens, items, RSVP_WPM, firstItem)
        player.startTramo(PresentationScheduler(plan.durationsNanos(), FRAME_NANOS, firstItem))
        var t = 0L
        while (true) {
            val item = player.onFrame(t)
            if (item < 0 || item >= lastItem) break
            t += FRAME_NANOS
        }
        return BlockOutcome(
            spec = BlockSpec(ReadingMode.RSVP, BlockKind.RSVP),
            items = items,
            recorder = recorder,
            startedAt = startedAt,
            activeNanos = player.elapsedNanos,
            segments = listOf(SegmentDraft(0, RSVP_WPM, firstItem, 0L)),
            interactions = emptyList(),
            anchors = AnchorTrace(IntArray(items.size) { -1 }, arrayOfNulls(items.size), BooleanArray(items.size)),
        )
    }

    companion object {
        /** Caracteres por página de la paginación de fábrica: unas siete palabras, y muchas partidas. */
        const val PAGE_CHARS = 41

        /** Los de otra paginación, la de otra letra: sus páginas no empiezan donde las de [PAGE_CHARS]. */
        const val OTHER_PAGE_CHARS = 29

        private val START: Instant = Instant.parse("2026-10-17T09:00:00Z")
        private const val MARGIN_DP = 26
        private const val RSVP_WPM = 300
        private const val FRAME_NANOS = 10_000_000L
        private val RSVP_GAP: Duration = Duration.ofMinutes(1)
    }
}
