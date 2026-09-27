package app.lectio.domain

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextSegmentRecord
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import kotlin.math.abs

/**
 * El reparto de un experimento (docs/08 §3.1): el contrapeso ABBA por bloques de cuatro, el emparejamiento
 * de los textos por dificultad y que la semilla guardada reconstruya exactamente las mismas plazas.
 *
 * **Los vectores fijos no salen de este código**, que es lo único que los hace servir de algo. Los sorteos
 * son bits de `SplitMix64Random`, y `nextBits(1)` es el bit alto de la misma salida de 64 bits cuya mitad
 * alta fija `SplitMix64RandomTest`: con la semilla 42 sus tres primeras salidas de 32 bits son
 * 3.184.996.902, 686.809.907 y 1.196.582.743 —o sea los bits 1, 0 y 0—, y con 1.234.567 son 0x599ED017,
 * 0x2C73F084 y 0x883EBCE5 —los bits 0, 0 y 1—.
 */
class ExperimentRunnerTest : StringSpec({

    /** Los brazos del experimento D: el modo 4 contra el modo 2 (docs/08 §3). */
    val arms = listOf(ReadingMode.CHUNKED.name, ReadingMode.RSVP.name)
    val chunked = arms[0]
    val wordByWord = arms[1]

    /** Un trozo curado por texto, `t0k0`, `t1k0`…, con la dificultad que le toque. */
    fun segments(difficulties: List<Double>): List<TextSegmentRecord> = difficulties.mapIndexed { i, difficulty ->
        TestRecords.segment("t${i}k0", "t$i", SegmentKind.CHUNK, orderIndex = 0, charStart = 0, charEnd = 100)
            .copy(difficultyScore = difficulty)
    }

    /** La dificultad de cada trozo por su identificador, para leer las medias de cada brazo. */
    fun difficultyById(pool: List<TextSegmentRecord>): Map<String, Double> =
        pool.associate { it.id to it.difficultyScore }

    fun runner() = ExperimentRunner(CountingIds("p"))

    "la semilla 42 da este reparto, y no puede dar otro nunca" {
        // llegan desordenados a propósito: el reparto los ordena por dificultad antes de emparejarlos
        val pool = segments(listOf(0.40, 0.10, 0.30, 0.20))

        val slots = runner().plan("r1", arms, sessionsPerArm = 2, segments = pool, seed = 42L)

        slots.map { "${it.sessionIndex} ${it.arm} ${it.segmentId} ${it.id}" } shouldContainExactly listOf(
            // el primer bit es 1: abre el primer brazo, y el bloque sale a, b, b, a
            "0 $chunked t1k0 p1",
            "1 $wordByWord t3k0 p2",
            // los otros dos son 0: de cada pareja, el más fácil va al primer brazo
            "2 $wordByWord t0k0 p3",
            "3 $chunked t2k0 p4",
        )
        withClue("la plaza nace sin sesión, y mientras lo esté su trozo queda reservado") {
            slots.all { it.runId == "r1" && it.sessionId == null } shouldBe true
        }
    }

    "la semilla 1.234.567 abre con el segundo brazo y le da la vuelta a la segunda pareja" {
        val pool = segments(listOf(0.40, 0.10, 0.30, 0.20))

        val slots = runner().plan("r1", arms, sessionsPerArm = 2, segments = pool, seed = 1_234_567L)

        slots.map { "${it.sessionIndex} ${it.arm} ${it.segmentId}" } shouldContainExactly listOf(
            // primer bit 0: abre el segundo brazo, b, a, a, b
            "0 $wordByWord t3k0",
            "1 $chunked t1k0",
            // tercer bit 1: la segunda pareja cambia de lado, y el más difícil (0,40) va al primer brazo
            "2 $chunked t0k0",
            "3 $wordByWord t2k0",
        )
    }

    "la misma semilla reparte lo mismo, con otro reparto por medio" {
        val pool = segments(List(24) { 0.20 + it * 0.01 })
        fun reparto(seed: Long) = runner().plan("r", arms, sessionsPerArm = 12, segments = pool, seed = seed)
            .map { "${it.arm} ${it.segmentId}" }

        val first = reparto(seed = 9L)
        reparto(seed = 10L)
        withClue("la semilla es lo único que entra: ni el orden de las llamadas ni el reloj") {
            reparto(seed = 9L) shouldContainExactly first
        }
    }

    "el contrapeso es ABBA: cada bloque de cuatro lee dos veces cada brazo, una en cada mitad" {
        val pool = segments(List(24) { 0.20 + it * 0.01 })

        val slots = runner().plan("r", arms, sessionsPerArm = 12, segments = pool, seed = 3L)

        slots.size shouldBe 24
        slots.map { it.sessionIndex } shouldContainExactly List(24) { it }
        slots.chunked(4).forEach { block ->
            val opens = block[0].arm
            val answers = block[1].arm
            opens shouldNotBe answers
            block.map { it.arm } shouldContainExactly listOf(opens, answers, answers, opens)
        }
        withClue("12 sesiones por condición (docs/10 §130b)") {
            slots.count { it.arm == chunked } shouldBe 12
            slots.count { it.arm == wordByWord } shouldBe 12
        }
    }

    "de cada pareja de dificultad, uno a cada brazo" {
        val pool = segments(listOf(0.31, 0.10, 0.52, 0.11, 0.30, 0.50, 0.71, 0.70))

        val slots = runner().plan("r", arms, sessionsPerArm = 4, segments = pool, seed = 5L)

        val armBySegment = slots.associate { it.segmentId to it.arm }
        pool.sortedBy { it.difficultyScore }.chunked(2).forEach { (easier, harder) ->
            withClue("la pareja ${easier.id} + ${harder.id} se parte entre los dos brazos") {
                armBySegment.getValue(easier.id) shouldNotBe armBySegment.getValue(harder.id)
            }
        }
    }

    "con las parejas empatadas en dificultad, los dos brazos ven exactamente la misma media" {
        val pool = segments(listOf(0.10, 0.10, 0.20, 0.20, 0.30, 0.30, 0.40, 0.40))
        val difficulty = difficultyById(pool)

        val slots = runner().plan("r", arms, sessionsPerArm = 4, segments = pool, seed = 11L)

        val first = slots.filter { it.arm == chunked }.map { difficulty.getValue(it.segmentId) }
        val second = slots.filter { it.arm == wordByWord }.map { difficulty.getValue(it.segmentId) }
        first.average() shouldBe (second.average() plusOrMinus 1e-12)
    }

    // Lo que el emparejamiento garantiza de verdad: la diferencia de medias es la media de las diferencias
    // dentro de cada pareja con su signo, así que no pasa de la media de esas diferencias. Decir «la misma
    // dificultad media» a secas sería decir de más (ver el KDoc de ExperimentRunner).
    "la diferencia de dificultad media no pasa de lo que se parecen las parejas" {
        val difficulties = Arb.list(Arb.int(0..1_000).map { it / 1_000.0 }, 8..8)
        checkAll(Arb.long(), difficulties) { seed, values ->
            val pool = segments(values)
            val difficulty = difficultyById(pool)

            val slots = runner().plan("r", arms, sessionsPerArm = 4, segments = pool, seed = seed)

            val first = slots.filter { it.arm == chunked }.map { difficulty.getValue(it.segmentId) }
            val second = slots.filter { it.arm == wordByWord }.map { difficulty.getValue(it.segmentId) }
            val gaps = values.sorted().chunked(2).map { (easier, harder) -> harder - easier }
            abs(first.average() - second.average()) shouldBeLessThan gaps.average() + 1e-12
        }
    }

    "ningún trozo se lee dos veces, y los que sobran son los más difíciles" {
        val pool = segments(List(26) { 0.10 + it * 0.01 })

        val slots = runner().plan("r", arms, sessionsPerArm = 12, segments = pool, seed = 13L)

        slots.map { it.segmentId }.distinct().size shouldBe 24
        withClue("el reparto se queda con los 24 más fáciles: cuáles entran no se sortea") {
            val read = slots.map { it.segmentId }
            read shouldNotContain pool[24].id
            read shouldNotContain pool[25].id
        }
    }

    // Las tres las comprueba antes PreregisterExperiment, cada una con su negativa: llegar aquí sin
    // cumplirlas es un error de programación, no algo que el lector pueda provocar.
    "un reparto imposible es un error de programación y falla" {
        val pool = segments(List(24) { 0.20 + it * 0.01 })

        shouldThrow<IllegalArgumentException> {
            runner().plan("r", listOf(chunked, chunked), sessionsPerArm = 12, segments = pool, seed = 1L)
        }
        shouldThrow<IllegalArgumentException> {
            runner().plan("r", arms, sessionsPerArm = 11, segments = pool, seed = 1L)
        }
        shouldThrow<IllegalArgumentException> {
            runner().plan("r", arms, sessionsPerArm = 14, segments = pool, seed = 1L)
        }
    }
})
