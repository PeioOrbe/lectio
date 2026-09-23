package app.lectio.domain

import app.lectio.core.model.SegmentKind
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeSortedWith
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll

/**
 * Cómo se reparten los trozos entre los pasos de lectura que no son del nivel (`PlanChunks`,
 * docs/fase-6-diseno.md §3.1): el par, dos seguidos del mismo texto; dentro de un texto, siempre en su
 * orden; y hay reparto exactamente cuando lo puede haber.
 */
class PlanChunksTest : StringSpec({

    /** Rachas de [lengths] trozos, una por texto `t0`, `t1`…, en ese orden de preferencia. */
    fun runs(lengths: List<Int>): List<ChunkRun> = lengths.mapIndexed { t, length ->
        val text = TestRecords.text("t$t")
        val chunks = List(length) { i ->
            val segment = TestRecords.segment("t${t}k$i", text.id, SegmentKind.CHUNK, i, i, i + 1)
            ChunkEntry(segment, position = i, read = false)
        }
        val overview = TextOverview(
            text = text,
            chapters = emptyList(),
            chunkCount = length,
            chunksRead = 0,
            suggestion = ReadingSuggestion(chunks.firstOrNull(), null),
            lastSession = null,
            noteCount = 0,
        )
        ChunkRun(text, overview, chunks)
    }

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

    "la corta con fijaciones lee el primer trozo disponible" {
        PlanChunks.single(runs(listOf(0, 3)))!!.ids() shouldContainExactly listOf("t1k0")
        PlanChunks.single(runs(emptyList())).shouldBeNull()
    }
})
