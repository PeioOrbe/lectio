package app.lectio.domain

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.longs.shouldBeGreaterThanOrEqual
import io.kotest.matchers.longs.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

/**
 * Las invariantes de la máquina de la sesión cómoda (`capas-cd` §3 y §7) sobre recorridos al azar, con semilla: libros
 * de hasta ocho trozos —alguno vacío— repartidos en capítulos, dos paginaciones con páginas de una a doce palabras,
 * alguna sin palabras y con o sin «Fin del capítulo», y hasta 120 eventos de todas las clases, con tiempos que dan
 * saltos, pasos que cuentan y visitas por encima del tope. Algunas veces se pasa a una página que no es la contigua,
 * para que la máquina no dependa de que el lector lo haga bien. Con el suelo: nunca pasa al ancla, y entre dos
 * aterrizajes ninguna palabra se acredita dos veces; y hojear deprisa y volver no deja hueco. El tiempo que estuvo a
 * la vista una página lo calculan los oráculos desde el último cambio de lo que se ve —aterrizar, pasar página,
 * repaginar o cerrar «Aa» con algo cambiado— y no desde lo que la máquina dice.
 */
class ComfortTrackerPropertyTest : StringSpec({
    val config = PropTestConfig(seed = 20_261_017L, iterations = 400)

    "§3: el ancla nunca está antes de la página, con un run es su frontera, y hay como mucho un run abierto" {
        checkAll(config, Arb.long()) { seed ->
            val walk = ComfortWalk(seed)
            walk.turns.forEachIndexed { i, turn ->
                withClue(walk.clue(i)) {
                    val s = turn.step.state
                    s.anchor shouldBeGreaterThanOrEqual s.page.first
                    // el suelo nunca pasa al ancla, y el ancla es él o, si se llegó a la página saltando, su principio
                    s.floor shouldBeLessThanOrEqual s.anchor
                    s.anchor shouldBe maxOf(s.page.first, s.floor)
                    s.run?.let { run ->
                        run.frontier shouldBe s.anchor
                        run.frontier shouldBe s.floor
                        walk.bounds.chunkOf(run.startWord) shouldBe run.chunk
                        run.startWord shouldBeLessThanOrEqual run.savedEnd
                        run.savedEnd shouldBeLessThanOrEqual run.frontier
                        // un run que llega al final de su trozo ya está cerrado
                        run.frontier shouldBeLessThan walk.bounds.endOf(run.chunk)
                    }
                    turn.openAfter shouldBe setOfNotNull(s.run?.id)
                }
            }
        }
    }

    "§3: los fragmentos de un run son contiguos y las palabras de su sesión son la suma de sus fragmentos" {
        checkAll(config, Arb.long()) { seed ->
            val walk = ComfortWalk(seed)
            walk.sessions.values.forEach { session ->
                withClue("semilla $seed, run ${session.run}") {
                    var next = session.start
                    session.fragments.forEach { save ->
                        save.fromWord shouldBe next
                        save.toWord shouldBeLessThan walk.sizeOf(session.chunk)
                        next = save.toWord + 1
                    }
                    session.fragments.sumOf { it.toWord - it.fromWord + 1 } shouldBe next - session.start
                }
            }
            // y lo que la máquina cree guardado es lo que dicen sus fragmentos
            walk.turns.forEach { turn ->
                turn.step.state.run?.let { run ->
                    val session = walk.sessions.getValue(run.id)
                    val savedTo = session.fragments.filter { it in turn.savedSoFar }.maxOf { it.toWord }
                    run.savedEnd shouldBe walk.bounds.startOf(run.chunk) + savedTo + 1
                }
            }
        }
    }

    "cada Open va seguido de su Save, que empieza en su palabra; ningún Save es de 0 palabras" {
        checkAll(config, Arb.long()) { seed ->
            val walk = ComfortWalk(seed)
            walk.turns.forEachIndexed { i, turn ->
                withClue(walk.clue(i)) {
                    turn.step.effects.forEachIndexed { at, effect ->
                        if (effect is ComfortEffect.Open) {
                            val save = turn.step.effects.getOrNull(at + 1)
                            (save is ComfortEffect.Save).shouldBeTrue()
                            save as ComfortEffect.Save
                            save.run shouldBe effect.run
                            save.chunk shouldBe effect.chunk
                            save.fromWord shouldBe effect.startWord
                        }
                        if (effect is ComfortEffect.Save) effect.toWord shouldBeGreaterThanOrEqual effect.fromWord
                    }
                }
            }
        }
    }

    "completed solo empezando en la palabra 0 y llegando al final del trozo, y nunca junto a continuedToEnd" {
        checkAll(config, Arb.long()) { seed ->
            val walk = ComfortWalk(seed)
            walk.sessions.values.forEach { session ->
                val finish = session.finish ?: return@forEach
                withClue("semilla $seed, run ${session.run}") {
                    val last = session.fragments.last().toWord
                    val reachedEnd = last == walk.sizeOf(session.chunk) - 1
                    (finish.completed && finish.continuedToEnd).shouldBeFalse()
                    finish.completed shouldBe (reachedEnd && session.start == 0)
                    finish.continuedToEnd shouldBe (reachedEnd && session.start > 0)
                }
            }
        }
    }

    "ningún Open sin un paso adelante que cuente (G580)" {
        checkAll(config, Arb.long()) { seed ->
            val walk = ComfortWalk(seed)
            walk.turns.forEachIndexed { i, turn ->
                if (turn.step.effects.any { it is ComfortEffect.Open }) {
                    withClue(walk.clue(i)) { turn.counted.shouldNotBeNull() }
                }
            }
        }
    }

    "solo se guardan palabras pasadas con tiempo, y nunca más tiempo del que estuvieron a la vista (G581, G621)" {
        checkAll(config, Arb.long()) { seed ->
            val walk = ComfortWalk(seed)
            val passed = BooleanArray(walk.bounds.totalWords)
            var credited = 0L
            var saved = 0L
            walk.turns.forEachIndexed { i, turn ->
                turn.counted?.let { visit ->
                    visit.words.forEach { passed[it] = true }
                    credited += visit.creditedNanos
                }
                withClue(walk.clue(i)) {
                    turn.step.effects.filterIsInstance<ComfortEffect.Save>().forEach { save ->
                        val start = walk.bounds.startOf(save.chunk)
                        (save.fromWord..save.toWord).all { passed[start + it] }.shouldBeTrue()
                        saved += save.activeNanos
                    }
                    saved shouldBeLessThanOrEqual credited
                }
            }
        }
    }

    "entre dos aterrizajes ninguna palabra se acredita dos veces, ni se acreditan más que las vistas con tiempo" {
        checkAll(config, Arb.long()) { seed ->
            val walk = ComfortWalk(seed)
            val credited = mutableSetOf<Int>()
            val seen = mutableSetOf<Int>()
            var creditedWords = 0
            walk.turns.forEachIndexed { i, turn ->
                turn.seenWithTime?.let { seen += it }
                withClue(walk.clue(i)) {
                    // los fragmentos de un aterrizaje son de lo leído antes de él: se cuentan antes de empezar de cero
                    turn.step.effects.filterIsInstance<ComfortEffect.Save>().forEach { save ->
                        val start = walk.bounds.startOf(save.chunk)
                        (save.fromWord..save.toWord).forEach { local ->
                            withClue("palabra ${start + local}") {
                                (start + local in credited).shouldBeFalse()
                                (start + local in seen).shouldBeTrue()
                            }
                            credited += start + local
                        }
                        creditedWords += save.toWord - save.fromWord + 1
                    }
                    creditedWords shouldBeLessThanOrEqual seen.size
                }
                if (turn.landing) {
                    credited.clear()
                    seen.clear()
                    creditedWords = 0
                }
            }
        }
    }

    "hojear deprisa y volver página a página no deja hueco: el ancla vuelve a donde estaba, o más atrás con G623" {
        checkAll(config, Arb.long()) { seed ->
            val trip = LeafThrough(seed)
            withClue("semilla $seed: ${trip.before} → ${trip.after}") {
                trip.after.page shouldBe trip.before.page
                trip.after.anchor shouldBeLessThanOrEqual trip.before.anchor
                if (!trip.relanded) trip.after.anchor shouldBe trip.before.anchor
            }
        }
    }

    "tras un paso que guarda, el marcador es la primera palabra de la página que se ve (G581)" {
        checkAll(config, Arb.long()) { seed ->
            val walk = ComfortWalk(seed)
            walk.turns.forEachIndexed { i, turn ->
                val last = turn.step.effects.filterIsInstance<ComfortEffect.Save>().lastOrNull()
                if (turn.counted != null && last != null) {
                    withClue(walk.clue(i)) {
                        walk.bounds.startOf(last.chunk) + last.toWord + 1 shouldBe turn.before.page.end
                    }
                }
            }
        }
    }

    "un run cerrado o perdido no vuelve a escribir, y cada Open estrena un id mayor" {
        checkAll(config, Arb.long()) { seed ->
            val walk = ComfortWalk(seed)
            walk.orphans.shouldBeEmpty()
            walk.turns.forEachIndexed { i, turn ->
                withClue(walk.clue(i)) {
                    turn.step.state.nextRun shouldBeGreaterThanOrEqual turn.before.nextRun
                    var floor = turn.before.nextRun
                    turn.step.effects.filterIsInstance<ComfortEffect.Open>().forEach { open ->
                        open.run shouldBeGreaterThanOrEqual floor
                        floor = open.run + 1
                    }
                }
            }
        }
    }

    "la visita empieza en el último cambio de lo que se ve: también al repaginar y al cerrar «Aa» (G581, G586)" {
        checkAll(config, Arb.long()) { seed ->
            val walk = ComfortWalk(seed)
            walk.turns.forEachIndexed { i, turn ->
                withClue(walk.clue(i)) { turn.step.state.shownAt shouldBe turn.shownSince }
            }
        }
    }

    "sin run, atrás desde una página de fin es relectura: ni escribe, ni baja el suelo, ni vuelve a aterrizar (G623)" {
        checkAll(config, Arb.long()) { seed ->
            val walk = ComfortWalk(seed)
            walk.turns.forEachIndexed { i, turn ->
                val fromEnd = turn.before.run == null && turn.before.page.kind != PageKind.TEXT
                if (turn.event is ComfortEvent.TurnedBackward && fromEnd) {
                    withClue(walk.clue(i)) {
                        turn.step.effects.shouldBeEmpty()
                        turn.step.state.floor shouldBe turn.before.floor
                        turn.landing.shouldBeFalse()
                    }
                }
            }
        }
    }

    "entrenar desde aquí empieza en la primera palabra de la página, y ni eso ni salir dejan un run abierto" {
        checkAll(config, Arb.long()) { seed ->
            val walk = ComfortWalk(seed)
            walk.turns.forEachIndexed { i, turn ->
                withClue(walk.clue(i)) {
                    when (turn.event) {
                        is ComfortEvent.TrainFromHere -> {
                            turn.step.trainFrom shouldBe turn.before.page.first
                            turn.step.state.run.shouldBeNull()
                        }
                        is ComfortEvent.Exited -> {
                            turn.step.trainFrom.shouldBeNull()
                            turn.step.state.run.shouldBeNull()
                        }
                        else -> turn.step.trainFrom.shouldBeNull()
                    }
                }
            }
        }
    }
})

private const val WALK_MS = 1_000_000L
private const val WALK_SECOND = 1_000 * WALK_MS
private const val WALK_MINUTE = 60 * WALK_SECOND

/** Un paso con tiempo de un recorrido: las palabras de `R` que pasó y el tiempo que acreditó (G581, G621). */
private class CountedVisit(
    val words: IntRange,
    val creditedNanos: Long,
)

/**
 * Lo que dicen las reglas de un paso, calculado aquí y no desde la máquina: si contaba según G581, si vuelve a
 * aterrizar ([lands]), al pasar adelante, las palabras que la página dejaba leer en el tiempo que estuvo a la vista,
 * y desde cuándo se ve lo que se ve tras él ([shownSince], con [changesView]).
 */
private class ByRule(
    val counted: CountedVisit?,
    val landing: Boolean,
    val seenWithTime: IntRange?,
    val shownSince: Long,
)

/**
 * Un paso del recorrido: el estado de antes, el evento, lo que devolvió la máquina, lo que dicen las reglas, los runs
 * abiertos según los efectos y los fragmentos guardados hasta él.
 */
private class ComfortWalkTurn(
    val before: ComfortState,
    val event: ComfortEvent,
    val step: ComfortStep,
    val byRule: ByRule,
    val openAfter: Set<Long>,
    val savedSoFar: Set<ComfortEffect.Save>,
) {
    val counted: CountedVisit? get() = byRule.counted
    val landing: Boolean get() = byRule.landing
    val seenWithTime: IntRange? get() = byRule.seenWithTime
    val shownSince: Long get() = byRule.shownSince
}

/** Una sesión tal como la dejan los efectos: su trozo, su primera palabra local, sus fragmentos y su cierre. */
private class ComfortWalkSession(
    val run: Long,
    val chunk: Int,
    val start: Int,
) {
    val fragments = mutableListOf<ComfortEffect.Save>()
    var finish: ComfortEffect.Finish? = null
    var lapsed = false
    val ended: Boolean get() = finish != null || lapsed
}

/**
 * Si [event] vuelve a aterrizar según las reglas de §3, calculado aquí y no desde la máquina: [ComfortEvent.Landed],
 * una paginación que no conserva la primera palabra de la página y atrás a otro trozo (G623), que sin run y desde una
 * página de fin no lo es nunca.
 */
private fun lands(
    bounds: ChunkBounds,
    before: ComfortState,
    event: ComfortEvent,
): Boolean = when (event) {
    is ComfortEvent.Landed -> true
    is ComfortEvent.Repaginated -> {
        val first = before.page.first
        !(event.page.first == first || first in event.page.first until event.page.end)
    }
    is ComfortEvent.TurnedBackward -> {
        val fromEnd = before.run == null && before.page.kind != PageKind.TEXT
        !fromEnd && bounds.chunkOf(event.to.first) < (before.run?.chunk ?: bounds.chunkOf(before.anchor - 1))
    }
    else -> false
}

/**
 * Si [event] cambia lo que se ve, y con ello empieza otra visita (G581): aterrizar, pasar página adelante o atrás,
 * repaginar —con la misma página o con otra— y cerrar «Aa» con algo cambiado. Ir a segundo plano, perder el run,
 * entrenar desde aquí y salir no lo cambian.
 */
private fun changesView(event: ComfortEvent): Boolean = when (event) {
    is ComfortEvent.Landed,
    is ComfortEvent.TurnedForward,
    is ComfortEvent.TurnedBackward,
    is ComfortEvent.Repaginated,
    is ComfortEvent.PresentationChanged,
    -> true
    is ComfortEvent.Backgrounded,
    is ComfortEvent.Lapsed,
    is ComfortEvent.TrainFromHere,
    is ComfortEvent.Exited,
    -> false
}

/**
 * Un libro al azar de [random]: hasta ocho trozos —alguno vacío— repartidos en capítulos, y dos paginaciones suyas con
 * páginas de una a doce palabras, alguna sin palabras y con o sin «Fin del capítulo».
 */
private class RandomBook(
    private val random: Random,
) {
    val sizes: List<Int> = randomSizes()
    val bounds = ChunkBounds(sizes.runningFold(0) { at, n -> at + n }.dropLast(1).toIntArray(), sizes.sum())
    private val chapters: List<IntRange> = randomChapters()
    val layouts = listOf(layout(), layout())

    /** Unos trozos de 1 a 30 palabras, alguno vacío; al menos una palabra en el libro. */
    private fun randomSizes(): List<Int> {
        val drawn = List(random.nextInt(1, MAX_CHUNKS + 1)) {
            if (random.nextInt(EMPTY_CHUNK_ODDS) == 0) 0 else random.nextInt(1, MAX_CHUNK_WORDS + 1)
        }
        return if (drawn.sum() == 0) drawn.dropLast(1) + 1 else drawn
    }

    /** Los capítulos, en palabras: un trozo empieza capítulo una de cada tres veces. */
    private fun randomChapters(): List<IntRange> {
        val firsts = listOf(0) + (1 until sizes.size).filter { random.nextInt(CHAPTER_ODDS) == 0 }
        return firsts.mapIndexed { i, chunk ->
            val end = firsts.getOrNull(i + 1)?.let { bounds.startOf(it) } ?: bounds.totalWords
            bounds.startOf(chunk) until end
        }
    }

    /** Páginas de 1 a 12 palabras que no cruzan capítulos, alguna vacía, y las de fin. */
    private fun layout(): List<PageSpan> {
        val pages = mutableListOf<PageSpan>()
        chapters.forEachIndexed { c, words ->
            if (words.isEmpty()) pages += PageSpan(words.first, words.first)
            var w = words.first
            while (w <= words.last) {
                if (random.nextInt(EMPTY_PAGE_ODDS) == 0) pages += PageSpan(w, w)
                val end = minOf(words.last + 1, w + random.nextInt(1, MAX_PAGE_WORDS + 1))
                pages += PageSpan(w, end)
                w = end
            }
            if (c < chapters.lastIndex && random.nextBoolean()) {
                pages += PageSpan(words.last + 1, words.last + 1, PageKind.CHAPTER_END)
            }
        }
        pages += PageSpan(bounds.totalWords, bounds.totalWords, PageKind.BOOK_END)
        return pages
    }

    private companion object {
        const val MAX_CHUNKS = 8
        const val MAX_CHUNK_WORDS = 30
        const val EMPTY_CHUNK_ODDS = 15
        const val CHAPTER_ODDS = 3
        const val MAX_PAGE_WORDS = 12
        const val EMPTY_PAGE_ODDS = 25
    }
}

/** Un libro al azar, dos paginaciones suyas y un recorrido al azar por ellas, todo de la semilla [seed]. */
private class ComfortWalk(
    private val seed: Long,
) {
    private val random = Random(seed)
    private val rules = ComfortRules()
    private val book = RandomBook(random)
    private val sizes: List<Int> = book.sizes
    val bounds = book.bounds
    private val layouts = book.layouts
    val turns = mutableListOf<ComfortWalkTurn>()
    val sessions = LinkedHashMap<Long, ComfortWalkSession>()

    /** Efectos de un run que no se abrió o que ya se cerró: no tiene que haber ninguno. */
    val orphans = mutableListOf<ComfortEffect>()

    private var layout = 0
    private var index = random.nextInt(layouts[0].size)
    private var at = 0L
    private val saved = mutableSetOf<ComfortEffect.Save>()

    /** Desde cuándo se ve lo que se ve, según las reglas ([changesView]) y no según la máquina. */
    private var shownSince = at

    init {
        val first = page()
        var state = ComfortTracker.start(anchorIn(first), first, at)
        repeat(random.nextInt(1, MAX_EVENTS + 1)) {
            at += delta()
            val event = nextEvent(state)
            val step = ComfortTracker.step(state, event, bounds, rules)
            record(state, event, step)
            state = step.state
        }
        val exit = ComfortEvent.Exited(at)
        record(state, exit, ComfortTracker.step(state, exit, bounds, rules))
    }

    fun sizeOf(chunk: Int): Int = sizes[chunk]

    fun clue(turn: Int): String = "semilla $seed, paso $turn: ${turns[turn].event} desde ${turns[turn].before}"

    private fun page(): PageSpan = layouts[layout][index]

    private fun anchorIn(page: PageSpan): Int = anchorIn(random, page)

    /** Casi siempre un salto, un paso normal, uno largo o uno por encima del tope de una visita. */
    private fun delta(): Long = when (random.nextInt(20)) {
        in 0..5 -> random.nextLong(0, 200 * WALK_MS)
        in 6..15 -> random.nextLong(200 * WALK_MS, 8 * WALK_SECOND)
        in 16..18 -> random.nextLong(8 * WALK_SECOND, 3 * WALK_MINUTE)
        else -> random.nextLong(10 * WALK_MINUTE, 20 * WALK_MINUTE)
    }

    private fun nextEvent(state: ComfortState): ComfortEvent {
        val roll = random.nextInt(100)
        return if (roll < 67) turnOrLand(roll) else otherEvent(roll, state)
    }

    /** Pasar a la página contigua, adelante o atrás, o aterrizar en una cualquiera. */
    private fun turnOrLand(roll: Int): ComfortEvent {
        val pages = layouts[layout]
        return when {
            roll < 45 && index < pages.lastIndex -> ComfortEvent.TurnedForward(pages[++index], at)
            roll < 60 && index > 0 -> ComfortEvent.TurnedBackward(pages[--index], at)
            else -> {
                index = random.nextInt(pages.size)
                ComfortEvent.Landed(anchorIn(page()), page(), at)
            }
        }
    }

    /** Lo que no es pasar a la contigua: repaginar, «Aa», segundo plano, perder el run, entrenar, salir o saltar. */
    private fun otherEvent(
        roll: Int,
        state: ComfortState,
    ): ComfortEvent {
        val pages = layouts[layout]
        return when {
            roll < 72 -> repaginated() ?: ComfortEvent.PresentationChanged(at)
            roll < 76 -> ComfortEvent.PresentationChanged(at)
            roll < 81 -> ComfortEvent.Backgrounded(at)
            roll < 85 -> ComfortEvent.Lapsed(lapsedRun(state), at)
            roll < 88 -> ComfortEvent.TrainFromHere(at)
            roll < 91 -> ComfortEvent.Exited(at)
            roll < 96 && index + 2 <= pages.lastIndex -> {
                index = random.nextInt(index + 2, pages.size)
                ComfortEvent.TurnedForward(page(), at)
            }
            index >= 2 -> {
                index = random.nextInt(0, index - 1)
                ComfortEvent.TurnedBackward(page(), at)
            }
            else -> ComfortEvent.Backgrounded(at)
        }
    }

    /** La página de la otra paginación con la primera palabra de esta; una de cada cinco veces, otra cualquiera. */
    private fun repaginated(): ComfortEvent? {
        val shown = page()
        if (shown.kind != PageKind.TEXT || shown.first >= bounds.totalWords) return null
        val other = layouts[1 - layout]
        layout = 1 - layout
        index = if (random.nextInt(5) == 0) {
            random.nextInt(other.size)
        } else {
            other.indexOfFirst { it.kind == PageKind.TEXT && shown.first in it.first until it.end }
        }
        return ComfortEvent.Repaginated(page(), at)
    }

    /** El run abierto la mitad de las veces; si no, uno cualquiera de los que pudo haber. */
    private fun lapsedRun(state: ComfortState): Long =
        state.run?.id?.takeIf { random.nextBoolean() } ?: random.nextLong(0, state.nextRun + 1)

    /** Apunta el paso y lo que sus efectos hacen con las sesiones. */
    private fun record(
        before: ComfortState,
        event: ComfortEvent,
        step: ComfortStep,
    ) {
        step.effects.forEach(::replay)
        if (event is ComfortEvent.Lapsed && before.run?.id == event.run) sessions[event.run]?.lapsed = true
        step.effects.filterIsInstance<ComfortEffect.Save>().forEach { saved += it }
        val open = sessions.values.filterNot { it.ended }.map { it.run }.toSet()
        val counted = countedVisit(before, event, shownSince)
        val seen = seenWithTime(before, event, shownSince)
        if (changesView(event)) shownSince = event.at
        val byRule = ByRule(
            counted = counted,
            landing = lands(bounds, before, event),
            seenWithTime = seen,
            shownSince = shownSince,
        )
        turns += ComfortWalkTurn(
            before = before,
            event = event,
            step = step,
            byRule = byRule,
            openAfter = open,
            savedSoFar = saved.toSet(),
        )
    }

    private fun replay(effect: ComfortEffect) {
        if (effect is ComfortEffect.Open) {
            if (sessions.containsKey(effect.run)) orphans += effect
            sessions[effect.run] = ComfortWalkSession(effect.run, effect.chunk, effect.startWord)
            return
        }
        val session = sessions[effect.run]
        when {
            session == null || session.ended -> orphans += effect
            effect is ComfortEffect.Save -> session.fragments += effect
            effect is ComfortEffect.Finish -> session.finish = effect
        }
    }

    /**
     * Si el paso cuenta según G581, calculado desde la regla: las palabras de `R` y lo que acredita. La página se ve
     * desde [since], el último cambio de lo que se ve.
     */
    private fun countedVisit(
        before: ComfortState,
        event: ComfortEvent,
        since: Long,
    ): CountedVisit? {
        if (event !is ComfortEvent.TurnedForward) return null
        val from = maxOf(before.anchor, before.page.first)
        val shown = (event.at - since).coerceAtLeast(0L)
        val counts = from < before.page.end && shown >= rules.dwellNanos(before.page.end - from)
        return if (counts) CountedVisit(from until before.page.end, minOf(shown, rules.visitCapNanos)) else null
    }

    /**
     * Las palabras que pudo leer en el tiempo que estuvo a la vista la página que se deja al pasar adelante, contadas
     * desde su final —las `k` últimas, con `k` las que caben en ese tiempo a [ComfortRules.maxWpm]—, calculado aquí y
     * no desde la máquina: el tiempo corre desde [since], el último cambio de lo que se ve. Un paso que cuenta solo
     * acredita palabras de ahí, porque `R` acaba siempre en `p.end`.
     */
    private fun seenWithTime(
        before: ComfortState,
        event: ComfortEvent,
        since: Long,
    ): IntRange? {
        if (event !is ComfortEvent.TurnedForward) return null
        val page = before.page
        val shown = (event.at - since).coerceAtLeast(0L)
        val readable = (0..page.end - page.first).last { rules.dwellNanos(it) <= shown }
        return page.end - readable until page.end
    }

    private companion object {
        const val MAX_EVENTS = 120
    }
}

/**
 * Hojear y volver, de la semilla [seed]: aterrizar en una página al azar de un libro al azar, pasar hasta tres con
 * tiempo, hojear hasta seis hacia delante a un milisegundo cada una y volver a la de partida página a página. [before]
 * es la máquina antes de hojear; [after], al volver; [relanded], si algún paso de la vuelta volvió a aterrizar (G623).
 */
private class LeafThrough(
    seed: Long,
) {
    val before: ComfortState
    val after: ComfortState
    var relanded = false
        private set

    init {
        val random = Random(seed)
        val book = RandomBook(random)
        val pages = book.layouts[random.nextInt(book.layouts.size)]
        var index = random.nextInt(pages.size)
        var at = 0L
        var state = ComfortTracker.start(anchorIn(random, pages[index]), pages[index], at)

        fun turn(event: ComfortEvent) {
            if (lands(book.bounds, state, event)) relanded = true
            state = ComfortTracker.step(state, event, book.bounds).state
        }
        repeat(random.nextInt(0, MAX_READ + 1)) {
            if (index < pages.lastIndex) {
                at += 10 * WALK_SECOND
                turn(ComfortEvent.TurnedForward(pages[++index], at))
            }
        }
        before = state
        val ahead = minOf(random.nextInt(1, MAX_AHEAD + 1), pages.lastIndex - index)
        repeat(ahead) {
            at += WALK_MS
            turn(ComfortEvent.TurnedForward(pages[++index], at))
        }
        repeat(ahead) {
            at += WALK_SECOND
            turn(ComfortEvent.TurnedBackward(pages[--index], at))
        }
        after = state
    }

    private companion object {
        const val MAX_READ = 3
        const val MAX_AHEAD = 6
    }
}

/** Un ancla para aterrizar en [page]: la mitad de las veces su primera palabra y si no, una cualquiera de ella. */
private fun anchorIn(
    random: Random,
    page: PageSpan,
): Int = if (random.nextBoolean()) page.first else random.nextInt(page.first, page.end + 1)
