package app.lectio.engine.orp

import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.float
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll

class OrpProperties : StringSpec({
    val strategies: Arb<OvpStrategy> = Arb.element(
        Geometric,
        LeftOfCenter,
        Proportional(),
        Proportional(p = 0.25),
        Custom(p = 0.35, offset = 1, maxIndex = 5),
        Custom(p = 0.5, offset = -2, maxIndex = 8),
    )

    "el índice está siempre dentro de la palabra (docs/08 §6.2)" {
        checkAll(SpanishText.word, strategies) { w, s -> s.anchorIndex(w) shouldBeInRange 0..w.lastIndex }
    }

    "también en palabras de 1 a 25 letras cualesquiera" {
        checkAll(Arb.string(1..25), strategies) { w, s -> s.anchorIndex(w) shouldBeInRange 0..w.lastIndex }
    }

    "palabras más largas nunca dan ancla más a la izquierda (docs/08 §6.2)" {
        checkAll(Arb.int(1..24), strategies) { n, s ->
            s.anchorIndex("x".repeat(n + 1)) shouldBeGreaterThanOrEqual s.anchorIndex("x".repeat(n))
        }
    }

    "la proporcional sube a lo sumo una letra por cada letra más y nunca pasa del tope" {
        checkAll(Arb.int(1..24), Arb.double(0.0, 1.0, includeNaNs = false)) { n, p ->
            val s = Proportional(p)
            val step = s.anchorIndex("x".repeat(n + 1)) - s.anchorIndex("x".repeat(n))
            step shouldBeInRange 0..1
            s.anchorIndex("x".repeat(n)) shouldBeLessThanOrEqual Proportional.DEFAULT_MAX_INDEX
        }
    }

    "con A/B, las frases van por pares: en cualquier tramo, los brazos difieren en dos frases como mucho" {
        checkAll(Arb.long(), Arb.int(1..200), Arb.int(0..199)) { seed, count, from ->
            val resolver = OrpResolver(OrpConfig(enabled = true, strategyId = OrpStrategyId.AB, abSeed = seed), count)
            val start = from.coerceAtMost(count - 1)
            val arms = (start until count).map(resolver::arm)
            kotlin.math.abs(arms.count { it == 1 } - arms.count { it == 0 }) shouldBeLessThanOrEqual 2
        }
    }

    "con la misma semilla, el mismo reparto" {
        checkAll(Arb.long(), Arb.int(1..100)) { seed, count ->
            val config = OrpConfig(enabled = true, strategyId = OrpStrategyId.AB, abSeed = seed)
            val a = OrpResolver(config, count)
            val b = OrpResolver(config, count + 10)
            (0 until count).filter { a.arm(it) != b.arm(it) }.shouldBeEmpty()
        }
    }

    "las cifras y los signos se centran siempre; con el ORP apagado, todo" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.element(OrpStrategyId.PROPORTIONAL, OrpStrategyId.AB)) {
                text,
                id,
            ->
            val tokens = Tokenizer().tokenize(text).filter { it.kind != Token.Kind.PARAGRAPH_BREAK }
            val sentences = OrpResolver.sentenceIndices(tokens)
            val on = OrpResolver(OrpConfig(enabled = true, strategyId = id), sentences.last() + 1)
            val off = OrpResolver(OrpConfig(enabled = false, strategyId = id), sentences.last() + 1)
            tokens.indices.filter { i ->
                val t = tokens[i]
                val core = text.substring(t.start, t.end)
                val centered = on.anchorIndex(core, t.kind, sentences[i]) == OrpResolver.CENTERED
                centered != (t.kind != Token.Kind.WORD) || off.anchorIndex(core, t.kind, sentences[i]) != -1
            }.shouldBeEmpty()
        }
    }

    "una palabra que cabe queda dentro de los márgenes, y su ancla se mueve solo si se salía" {
        checkAll(
            Arb.float(0f, 800f, includeNaNs = false),
            Arb.float(0f, 1f, includeNaNs = false),
            Arb.float(0f, 400f, includeNaNs = false),
        ) { width, fraction, anchorX ->
            val left = 16f
            val right = 400f - 16f
            val placed = AnchorPlacement.place(width * fraction, width, anchorX, left, right)
            placed.fits shouldBe (width <= right - left)
            if (placed.fits) {
                (placed.offsetPx >= left - 1e-3f && placed.offsetPx + width <= right + 1e-3f) shouldBe true
                placed.relaxed shouldBe (placed.offsetPx != anchorX - width * fraction)
            }
        }
    }
})
