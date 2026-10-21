package app.lectio.engine.strength

import app.lectio.engine.strength.StrengthFixtures.SECOND
import app.lectio.engine.strength.StrengthFixtures.rep
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.choice
import io.kotest.property.checkAll

/**
 * Las series del directo, rep a rep (G815). Con la promesa del PC cumplida —reps en orden de inicio no decreciente, y
 * ningún `progress` por encima del inicio de una rep posterior—, salen **exactamente** las de [SetSegmentation] con
 * todas las reps, y cada una en cuanto se puede saber cerrada. Con cualquier secuencia, las aceptadas y las rechazadas
 * son todas, se rechazan justo las que rompen la promesa, cada aceptada sale en una sola serie y una serie que salió no
 * cambia.
 *
 * Las sesiones se generan con reps a la vez, solapadas y con pausas por debajo del umbral, un micro por debajo, justo
 * en él y muy por encima, y con `progress` en la frontera exacta de la pausa, un micro antes y en cualquier sitio.
 */
class LiveSegmenterProperties : StringSpec({
    // Una sesión que cumple la promesa. Tras cada rep, hasta dos `progress` que no pasan del inicio de la siguiente:
    // unos dejan la pausa atrás y otros no, y alguno baja, que no rompe nada.
    val kept = arbitrary { rs ->
        val pause = rs.random.nextLong(SECOND / 2, 30 * SECOND)
        var start = rs.random.nextLong(0, 10 * SECOND)
        val reps = List(rs.random.nextInt(0, 25)) {
            val duration = rs.random.nextLong(0, 4 * SECOND)
            val observed = rep(startMicros = start, endMicros = start + duration)
            val end = start + duration
            start = when (rs.random.nextInt(6)) {
                0 -> start
                1 -> start + rs.random.nextLong(0, duration + 1)
                2 -> end + rs.random.nextLong(0, pause)
                3 -> end + pause - 1
                4 -> end + pause
                else -> end + pause + rs.random.nextLong(1, 3 * pause)
            }
            observed
        }
        val inputs = ArrayList<Input>()
        if (reps.isNotEmpty() && rs.random.nextBoolean()) {
            inputs.add(Input.Progress(rs.random.nextLong(0, reps.first().startMicros + 1)))
        }
        reps.forEachIndexed { index, observed ->
            inputs.add(Input.Rep(observed))
            val ceiling = reps.getOrNull(index + 1)?.startMicros ?: (observed.endMicros + 3 * pause)
            repeat(rs.random.nextInt(0, 3)) {
                val upTo = when (rs.random.nextInt(4)) {
                    0 -> ceiling
                    1 -> minOf(ceiling, observed.endMicros + pause - 1)
                    2 -> minOf(ceiling, observed.endMicros + pause)
                    else -> rs.random.nextLong(0, ceiling + 1)
                }
                inputs.add(Input.Progress(upTo))
            }
        }
        Script(pause = pause, inputs = inputs)
    }

    // La misma sesión con algunas entradas cambiadas de sitio: una rep que llega antes que otra que empezó antes, o
    // un `progress` que se adelanta a una rep que empieza antes que él. Rompen la promesa unas sí y otras no.
    val shuffled = arbitrary { rs ->
        val script = kept.bind()
        val inputs = script.inputs.toMutableList()
        repeat(rs.random.nextInt(1, 4)) {
            if (inputs.size >= 2) {
                val at = rs.random.nextInt(0, inputs.size - 1)
                inputs[at] = inputs[at + 1].also { inputs[at + 1] = inputs[at] }
            }
        }
        script.copy(inputs = inputs)
    }

    // Cualquier secuencia: reps y `progress` en cualquier orden por minuto y medio de vídeo, sin promesa ninguna.
    val chaotic = arbitrary { rs ->
        val pause = rs.random.nextLong(SECOND / 2, 30 * SECOND)
        val inputs = List(rs.random.nextInt(0, 40)) {
            if (rs.random.nextInt(4) == 0) {
                Input.Progress(rs.random.nextLong(0, 90 * SECOND))
            } else {
                val start = rs.random.nextLong(0, 90 * SECOND)
                Input.Rep(rep(startMicros = start, endMicros = start + rs.random.nextLong(0, 4 * SECOND)))
            }
        }
        Script(pause = pause, inputs = inputs)
    }

    "con la promesa cumplida salen exactamente las series de SetSegmentation, y no se rechaza ninguna rep" {
        // y salen de las tres formas: con la rep siguiente, con un progress y al parar (lo cuentan las tres últimas)
        val bySource = IntArray(Source.entries.size)
        checkAll(kept) { script ->
            val run = play(script)
            run.sets shouldBe SetSegmentation.segment(script.reps, script.pause)
            run.rejected.shouldBeEmpty()
            run.violations shouldBe 0
            run.sources.forEach { bySource[it.ordinal]++ }
        }
        Source.entries.forEach { source -> withClue(source) { bySource[source.ordinal] shouldBeGreaterThan 0 } }
    }

    "cada serie sale en cuanto se puede saber: con una abierta, lo analizado no ha dejado atrás su pausa" {
        checkAll(kept) { script ->
            play(script) { segmenter ->
                val last = segmenter.openSet.lastOrNull()
                val upTo = segmenter.analyzedUpToMicros
                if (last != null && upTo != null) {
                    withClue("analizado hasta $upTo µs, con la serie abierta hasta ${last.endMicros} µs") {
                        upTo shouldBeLessThan last.endMicros + script.pause
                    }
                }
            }
        }
    }

    "con cualquier secuencia: aceptadas y rechazadas son todas, y se rechazan justo las que rompen la promesa" {
        var accepted = 0
        var rejected = 0
        checkAll(Arb.choice(shuffled, chaotic)) { script ->
            val run = play(script)
            run.accepted.size + run.rejected.size shouldBe script.reps.size
            run.violations shouldBe run.rejected.size
            run.rejected shouldBe breachesOf(script.inputs)
            accepted += run.accepted.size
            rejected += run.rejected.size
        }
        // hay de las dos
        accepted shouldBeGreaterThan 0
        rejected shouldBeGreaterThan 0
    }

    "con cualquier secuencia: cada aceptada sale en una sola serie, y una serie que salió no cambia nunca" {
        checkAll(Arb.choice(shuffled, chaotic)) { script ->
            val run = play(script)
            val flattened = run.sets.flatten()
            flattened.size shouldBe run.accepted.size
            flattened.zip(run.accepted).forEach { (out, accepted) -> out shouldBeSameInstanceAs accepted }
            run.sets shouldBe run.snapshots
            // y las que salen son las de SetSegmentation sobre las aceptadas, que sí cumplen la promesa
            run.sets shouldBe SetSegmentation.segment(run.accepted, script.pause)
        }
    }

    "una rep a la pausa justa de la última cierra la serie y abre otra; un micro antes, entra" {
        val pause = 15 * SECOND
        val first = rep(startMicros = 0, endMicros = 2 * SECOND)
        val justBefore = rep(startMicros = 2 * SECOND + pause - 1, endMicros = 2 * SECOND + pause + SECOND)
        val atPause = rep(startMicros = 3 * SECOND + 2 * pause)
        val segmenter = LiveSegmenter(pause)
        segmenter.onRep(first) shouldBe RepArrival.Accepted(closed = null)
        segmenter.onRep(justBefore) shouldBe RepArrival.Accepted(closed = null)
        segmenter.onRep(atPause) shouldBe RepArrival.Accepted(closed = listOf(first, justBefore))
        segmenter.openSet shouldBe listOf(atPause)
    }

    "un progress justo a la pausa del final de la última cierra la serie; un micro antes, no" {
        val pause = 15 * SECOND
        val first = rep(startMicros = 0, endMicros = 2 * SECOND)
        val segmenter = LiveSegmenter(pause)
        segmenter.onRep(first)
        segmenter.onProgress(2 * SECOND + pause - 1).shouldBeNull()
        segmenter.openSet shouldBe listOf(first)
        segmenter.onProgress(2 * SECOND + pause) shouldBe listOf(first)
        segmenter.openSet.shouldBeEmpty()
        segmenter.analyzedUpToMicros shouldBe 2 * SECOND + pause
        // ya cerrada, ni un progress más ni el final la vuelven a sacar
        segmenter.onProgress(60 * SECOND).shouldBeNull()
        segmenter.finish().shouldBeNull()
    }

    "una rep con el mismo inicio que la anterior entra en su serie, y la pausa se mide desde la que entró última" {
        val pause = 15 * SECOND
        val first = rep(startMicros = 10 * SECOND, endMicros = 20 * SECOND)
        val twin = rep(startMicros = 10 * SECOND, endMicros = 12 * SECOND)
        val segmenter = LiveSegmenter(pause)
        segmenter.onRep(first) shouldBe RepArrival.Accepted(closed = null)
        segmenter.onRep(twin) shouldBe RepArrival.Accepted(closed = null)
        segmenter.openSet shouldBe listOf(first, twin)
        // como en SetSegmentation, desde el `end` de la última que entró (12 s), no del más tardío (20 s)
        val next = rep(startMicros = 12 * SECOND + pause)
        segmenter.onRep(next) shouldBe RepArrival.Accepted(closed = listOf(first, twin))
    }

    "una rep que empieza antes del último progress, o antes que la última aceptada, se rechaza y no entra en nada" {
        val pause = 15 * SECOND
        val first = rep(startMicros = 0, endMicros = 2 * SECOND)
        val segmenter = LiveSegmenter(pause)
        segmenter.onRep(first)
        segmenter.onProgress(10 * SECOND).shouldBeNull()
        segmenter.onRep(rep(startMicros = 9 * SECOND)) shouldBe RepArrival.Rejected
        segmenter.violations shouldBe 1
        segmenter.openSet shouldBe listOf(first)
        // justo en el progress sí vale: la promesa es «ninguna antes de X»
        val onTime = rep(startMicros = 10 * SECOND, endMicros = 12 * SECOND)
        segmenter.onRep(onTime) shouldBe RepArrival.Accepted(closed = null)
        segmenter.onRep(rep(startMicros = 10 * SECOND - 1)) shouldBe RepArrival.Rejected
        segmenter.violations shouldBe 2
        segmenter.finish() shouldBe listOf(first, onTime)
    }

    "un progress que no sube no cambia nada ni es una violación, y la promesa la sigue cumpliendo el mayor" {
        val segmenter = LiveSegmenter(15 * SECOND)
        segmenter.onRep(rep(startMicros = 0))
        segmenter.onProgress(10 * SECOND).shouldBeNull()
        segmenter.onProgress(5 * SECOND).shouldBeNull()
        segmenter.onProgress(10 * SECOND).shouldBeNull()
        segmenter.analyzedUpToMicros shouldBe 10 * SECOND
        segmenter.violations shouldBe 0
        segmenter.onRep(rep(startMicros = 7 * SECOND)) shouldBe RepArrival.Rejected
    }

    "sin ninguna serie abierta, finish no saca nada; con una, la saca" {
        val pause = 15 * SECOND
        LiveSegmenter(pause).finish().shouldBeNull()
        val segmenter = LiveSegmenter(pause)
        segmenter.analyzedUpToMicros.shouldBeNull()
        val only = rep(startMicros = 0)
        segmenter.onRep(only)
        segmenter.finish() shouldBe listOf(only)
        segmenter.openSet.shouldBeEmpty()
    }

    "después de finish no entra nada: ni reps, ni progress, ni otro final" {
        val segmenter = LiveSegmenter(15 * SECOND)
        segmenter.finish()
        shouldThrow<IllegalStateException> { segmenter.onRep(rep(startMicros = 0)) }
        shouldThrow<IllegalStateException> { segmenter.onProgress(0) }
        shouldThrow<IllegalStateException> { segmenter.finish() }
    }

    "la serie abierta que se enseña es una copia: no cambia con las reps que llegan después" {
        val segmenter = LiveSegmenter(15 * SECOND)
        val first = rep(startMicros = 0)
        segmenter.onRep(first)
        val shown = segmenter.openSet
        segmenter.onRep(rep(startMicros = 3 * SECOND))
        shown shouldBe listOf(first)
    }

    "las dos series del guion del PC de pega: la primera sale con el progress de los 33 s, y la segunda al parar" {
        // Las reps de `guion-dos-series.jsonl`: cinco sentadillas desde los 4 s y otras cinco desde los 45 s, de 2,4 s
        // cada una y una cada 2,8 s. El PC manda cada rep al ver su final, y un `progress` por segundo con lo que lleva
        // visto, sin pasar del inicio de la primera rep sin mandar. La primera serie acaba a los 17,6 s: su pausa de
        // 15 s pasa a los 32,6 s, y el primer `progress` que lo sabe es el de los 33.
        val pause = 15 * SECOND
        val firstSet = List(5) { k -> rep(4_000_000L + 2_800_000L * k, 6_400_000L + 2_800_000L * k) }
        val secondSet = List(5) { k -> rep(45_000_000L + 2_800_000L * k, 47_400_000L + 2_800_000L * k) }
        val segmenter = LiveSegmenter(pause)
        val closedAt = mutableMapOf<Long, List<RepObservation>>()
        val pending = (firstSet + secondSet).toMutableList()
        for (now in (1L..62L).map { it * SECOND }) {
            while (pending.isNotEmpty() && pending.first().endMicros <= now) {
                val arrival = segmenter.onRep(pending.removeAt(0))
                (arrival as RepArrival.Accepted).closed?.let { closedAt[now] = it }
            }
            val upTo = minOf(now, pending.firstOrNull()?.startMicros ?: now)
            segmenter.onProgress(upTo)?.let { closedAt[now] = it }
        }
        closedAt shouldBe mapOf(33 * SECOND to firstSet)
        // a los 62 s, la pausa de la segunda —que acabó a los 58,6— todavía no ha pasado: la cierra el final
        segmenter.finish() shouldBe secondSet
    }

    "una pausa que no dura nada no cierra nada" {
        shouldThrow<IllegalArgumentException> { LiveSegmenter(0) }
        shouldThrow<IllegalArgumentException> { LiveSegmenter(-SECOND) }
    }
})

/** Lo que le llega al segmentador del directo, en el orden en que llega. */
private sealed interface Input {
    data class Rep(
        val rep: RepObservation,
    ) : Input

    data class Progress(
        val analyzedUpToMicros: Long,
    ) : Input
}

private data class Script(
    val pause: Long,
    val inputs: List<Input>,
) {
    val reps: List<RepObservation> get() = inputs.filterIsInstance<Input.Rep>().map { it.rep }
}

/** Qué sacó una serie del segmentador: la llegada de una rep, un `progress` o el final. */
private enum class Source {
    REP,
    PROGRESS,
    FINISH,
}

/**
 * Una sesión entera por el segmentador, parada al final: las series en el orden en que salieron, qué sacó cada una,
 * una copia de cada una tomada al salir, y las reps aceptadas y las rechazadas en su orden de llegada.
 */
private class Run(
    val sets: List<List<RepObservation>>,
    val sources: List<Source>,
    val snapshots: List<List<RepObservation>>,
    val accepted: List<RepObservation>,
    val rejected: List<RepObservation>,
    val violations: Int,
)

private fun play(
    script: Script,
    afterEach: (LiveSegmenter) -> Unit = {},
): Run {
    val segmenter = LiveSegmenter(script.pause)
    val sets = ArrayList<List<RepObservation>>()
    val sources = ArrayList<Source>()
    val snapshots = ArrayList<List<RepObservation>>()
    val accepted = ArrayList<RepObservation>()
    val rejected = ArrayList<RepObservation>()
    fun emitted(
        set: List<RepObservation>?,
        source: Source,
    ) {
        if (set == null) return
        sets.add(set)
        sources.add(source)
        snapshots.add(ArrayList(set))
    }
    for (input in script.inputs) {
        when (input) {
            is Input.Rep -> when (val arrival = segmenter.onRep(input.rep)) {
                is RepArrival.Accepted -> {
                    accepted.add(input.rep)
                    emitted(arrival.closed, Source.REP)
                }
                RepArrival.Rejected -> rejected.add(input.rep)
            }
            is Input.Progress -> emitted(segmenter.onProgress(input.analyzedUpToMicros), Source.PROGRESS)
        }
        afterEach(segmenter)
    }
    emitted(segmenter.finish(), Source.FINISH)
    return Run(sets, sources, snapshots, accepted, rejected, segmenter.violations)
}

/**
 * Las reps que rompen la promesa, contadas aparte y con sus palabras: las que empiezan antes que la última rep que
 * entró, o antes del mayor `progress` recibido hasta entonces.
 */
private fun breachesOf(inputs: List<Input>): List<RepObservation> {
    var lastAcceptedStart: Long? = null
    var highestProgress: Long? = null
    val breaches = ArrayList<RepObservation>()
    for (input in inputs) {
        when (input) {
            is Input.Progress -> {
                val upTo = input.analyzedUpToMicros
                highestProgress = highestProgress?.let { maxOf(it, upTo) } ?: upTo
            }
            is Input.Rep -> {
                val start = input.rep.startMicros
                val beforeLast = lastAcceptedStart?.let { start < it } == true
                val beforeProgress = highestProgress?.let { start < it } == true
                if (beforeLast || beforeProgress) breaches.add(input.rep) else lastAcceptedStart = start
            }
        }
    }
    return breaches
}
