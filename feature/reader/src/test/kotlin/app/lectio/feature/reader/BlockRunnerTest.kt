package app.lectio.feature.reader

import app.lectio.engine.rsvp.ChunkTiming
import app.lectio.engine.rsvp.Grouping
import app.lectio.engine.rsvp.ItemKind
import app.lectio.engine.rsvp.NaturalParams
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.rsvp.TimingMode
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.feature.reader.block.BlockRunner
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

/**
 * La navegación por frases y párrafos de docs/07 §2.5 con grupos (fase 4). Un grupo puede llevarse
 * por delante un comienzo de frase (docs/10 §50b), y entonces «la frase siguiente» empieza dentro
 * del grupo en pantalla: buscarla desde dentro devolvía el mismo grupo, y avanzar lo repetía.
 */
class BlockRunnerTest : StringSpec({
    val tokenizer = Tokenizer()
    val p = NaturalParams()
    val mode = TimingMode.Natural(p)

    fun runnerOf(
        text: String,
        groups: List<IntRange>,
    ): BlockRunner {
        val tokens = tokenizer.tokenize(text)
        val items = RsvpItems.layoutGroups(tokens, mode, p, Grouping(groups, ChunkTiming.FixedPlusLinear(), text))
        return BlockRunner(items, tokens, initialWpm = 300, frameNanos = FRAME, firstItem = 0, Instant.EPOCH)
    }

    "avanzar frase desde un grupo que cruza una frase lleva a la frase siguiente, no al mismo grupo" {
        // Sí. | Claro que | no. | Otra frase aquí.  →  el primer grupo se lleva el comienzo de «Claro»
        val text = "Sí. Claro que no. Otra frase aquí."
        val r = runnerOf(text, listOf(0 until 2, 2 until 4, 4 until 7))
        val items = r.items

        items.kinds[0] shouldBe ItemKind.GROUP
        val next = r.nextSentenceStart(0)
        // el ítem que contiene «Otra», el comienzo de frase que viene después del grupo
        (items.tokenIndex[next] until items.tokenEnd[next]).contains(4) shouldBe true
    }

    "sin grupos, avanzar frase es lo de siempre" {
        val text = "Uno dos. Tres cuatro."
        val tokens = tokenizer.tokenize(text)
        val items = RsvpItems.layout(tokens, mode, p)
        val r = BlockRunner(items, tokens, initialWpm = 300, frameNanos = FRAME, firstItem = 0, Instant.EPOCH)

        items.tokenIndex[r.nextSentenceStart(0)] shouldBe 2
    }
})

private const val FRAME = 16_666_667L
