package app.lectio.domain

import app.lectio.core.model.SegmentKind
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeSortedWith
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll

/**
 * Cómo se reparten los trozos entre los pasos de lectura que no son del nivel (`PlanChunks`,
 * docs/07 §7.1): el par, dos seguidos del mismo texto; dentro de un texto, siempre en su
 * orden; y hay reparto exactamente cuando lo puede haber.
 */
class PlanChunksTest : StringSpec({

    /**
     * Un texto `t0`, `t1`… por lista, en ese orden de preferencia, con sus trozos sin leer en esas
     * posiciones y en ese orden; los que faltan entre ellos están leídos.
     */
    fun queues(vararg unread: List<Int>): List<ChunkRun> = unread.mapIndexed { t, positions ->
        val text = TestRecords.text("t$t")
        val chunks = positions.map { i ->
            val segment = TestRecords.segment("t${t}k$i", text.id, SegmentKind.CHUNK, i, i, i + 1)
            ChunkEntry(segment, position = i, read = false)
        }
        val overview = TextOverview(
            text = text,
            chapters = emptyList(),
            chunkCount = (positions.maxOrNull() ?: -1) + 1,
            chunksRead = 0,
            suggestion = ReadingSuggestion(chunks.firstOrNull(), null),
            lastSession = null,
            noteCount = 0,
        )
        ChunkRun(text, overview, chunks)
    }

    /** Rachas de [lengths] trozos seguidos desde el primero, una por texto. */
    fun runs(lengths: List<Int>): List<ChunkRun> = queues(*lengths.map { (0 until it).toList() }.toTypedArray())

    fun List<PlanChunks.Picked>.ids(): List<String> = map { it.entry.segment.id }

    "cualquier biblioteca: el par es de un texto y seguido, cada texto en su orden, y hay reparto si lo puede haber" {
        checkAll(PropTestConfig(seed = 20_260_923, iterations = 500), Arb.list(Arb.int(0..5), 0..5)) { lengths ->
            val picked = PlanChunks.full(runs(lengths))
            val feasible = lengths.sum() >= 4 && lengths.any { it >= 2 }
            if (!feasible) {
                picked.shouldBeNull()
            } else {
                requireNotNull(picked) { "con $lengths hay reparto y no lo encontró" } shouldHaveSize 4
                picked.ids().toSet() shouldHaveSize 4
                val (first, second) = picked[1] to picked[2]
                first.run shouldBe second.run
                second.entry.position shouldBe first.entry.position + 1
                picked.groupBy { it.run }.values.forEach { ofText ->
                    ofText.map { it.entry.position } shouldBeSortedWith naturalOrder()
                }
            }
        }
    }

    "con trozos leídos en medio: el par, dos seguidos de verdad del mismo texto, y cada texto en su orden" {
        val libraries = Arb.list(Arb.list(Arb.boolean(), 0..8), 0..4)
        checkAll(PropTestConfig(seed = 20_260_924, iterations = 500), libraries) { texts ->
            // por texto, qué trozos quedan sin leer: los demás se leyeron, en cualquier orden
            val unread = texts.map { flags -> flags.indices.filter { flags[it] } }
            val picked = PlanChunks.full(queues(*unread.toTypedArray()))
            if (picked != null) {
                picked.ids().toSet() shouldHaveSize 4
                val (first, second) = picked[1] to picked[2]
                first.run shouldBe second.run
                second.entry.position shouldBe first.entry.position + 1
                picked.groupBy { it.run }.values.forEach { ofText ->
                    ofText.map { it.entry.position } shouldBeSortedWith naturalOrder()
                }
            }
        }
    }

    "con un texto largo, los cuatro seguidos del primero" {
        PlanChunks.full(runs(listOf(6, 6)))!!.ids() shouldContainExactly listOf("t0k0", "t0k1", "t0k2", "t0k3")
    }

    "al primero le queda uno: el paso 1 lo acaba, y el par y el paso 7 siguen en el siguiente" {
        PlanChunks.full(runs(listOf(1, 6)))!!.ids() shouldContainExactly listOf("t0k0", "t1k0", "t1k1", "t1k2")
    }

    "al primero le quedan dos y los demás son de un trozo: el par es suyo, y los pasos 1 y 7 de los otros" {
        PlanChunks.full(runs(listOf(2, 1, 1)))!!.ids() shouldContainExactly listOf("t1k0", "t0k0", "t0k1", "t2k0")
    }

    "al primero le quedan tres: el paso 1 y el par son suyos, y el paso 7 del siguiente" {
        PlanChunks.full(runs(listOf(3, 4)))!!.ids() shouldContainExactly listOf("t0k0", "t0k1", "t0k2", "t1k0")
    }

    "con un trozo leído en medio, el texto sigue tras él; el par, solo con dos seguidos de verdad" {
        withClue("t0 sin leer 0, 1, 2, 4 y 5: los cuatro de t0, y el curado t1 no se toca") {
            PlanChunks.full(queues(listOf(0, 1, 2, 4, 5), listOf(0)))!!.ids() shouldContainExactly
                listOf("t0k0", "t0k1", "t0k2", "t0k4")
        }
        withClue("t0 sin leer 0, 2 y 3: el par es 2 y 3, no 0 y 2") {
            PlanChunks.full(queues(listOf(0, 2, 3), listOf(0)))!!.ids() shouldContainExactly
                listOf("t0k0", "t0k2", "t0k3", "t1k0")
        }
        withClue("t0 sin leer 0, 1 y 3, t1 de un trozo: 1 y 3 no son par; el par es 0 y 1, y el paso 1 lee de t1") {
            PlanChunks.full(queues(listOf(0, 1, 3), listOf(0)))!!.ids() shouldContainExactly
                listOf("t1k0", "t0k0", "t0k1", "t0k3")
        }
        withClue("sin dos seguidos en ningún texto no hay par") {
            PlanChunks.full(queues(listOf(0, 2, 4, 6), listOf(0))).shouldBeNull()
        }
    }

    "con el corpus primero (G934) el paso 7 lee el primero disponible, y el par sigue donde lo haya" {
        // dos curados de un trozo delante y un texto largo detrás: con el orden del corpus primero
        PlanChunks.full(runs(listOf(1, 1, 6)), lastFromPairText = false)!!.ids() shouldContainExactly
            listOf("t0k0", "t2k0", "t2k1", "t1k0")
        withClue("sin el ajuste, el paso 7 sigue en el texto del par, como siempre") {
            PlanChunks.full(runs(listOf(1, 1, 6)))!!.ids() shouldContainExactly
                listOf("t0k0", "t2k0", "t2k1", "t2k2")
        }
        withClue("sin otro disponible, el paso 7 vuelve al texto del par") {
            PlanChunks.full(runs(listOf(1, 6)), lastFromPairText = false)!!.ids() shouldContainExactly
                listOf("t0k0", "t1k0", "t1k1", "t1k2")
        }
    }

    "con el corpus primero, el mismo reparto exactamente cuando lo puede haber, con el par seguido" {
        checkAll(PropTestConfig(seed = 20_261_025, iterations = 500), Arb.list(Arb.int(0..5), 0..5)) { lengths ->
            val picked = PlanChunks.full(runs(lengths), lastFromPairText = false)
            val feasible = lengths.sum() >= 4 && lengths.any { it >= 2 }
            if (!feasible) {
                picked.shouldBeNull()
            } else {
                requireNotNull(picked) { "con $lengths hay reparto y no lo encontró" } shouldHaveSize 4
                picked.ids().toSet() shouldHaveSize 4
                picked[1].run shouldBe picked[2].run
                picked[2].entry.position shouldBe picked[1].entry.position + 1
                picked.groupBy { it.run }.values.forEach { ofText ->
                    ofText.map { it.entry.position } shouldBeSortedWith naturalOrder()
                }
            }
        }
    }

    "la corta con fijaciones lee el primer trozo disponible" {
        PlanChunks.single(runs(listOf(0, 3)))!!.ids() shouldContainExactly listOf("t1k0")
        PlanChunks.single(runs(emptyList())).shouldBeNull()
    }
})
