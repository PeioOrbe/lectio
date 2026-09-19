package app.lectio.engine.rsvp

import app.lectio.engine.tokenizer.SpanishSyllables
import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/**
 * Invariantes de docs/04 §2.4 sobre las duraciones nominales. La misma propiedad sobre la línea
 * temporal ya cuantizada está en `TimingProperties`, en `:engine:scheduling`.
 */
class RsvpProperties : StringSpec({
    val p = NaturalParams()
    val natural = TimingMode.Natural(p)
    val tokenizer = Tokenizer()
    val wpms = Arb.int(100..900)

    /**
     * Parte en dos cada palabra de más de 10 letras, por el punto de corte más cercano a la mitad:
     * es lo que hace el lector con una palabra que no cabe (docs/04 §3.2), que corta lo justo.
     */
    fun longWordSplits(
        text: String,
        tokens: List<Token>,
    ): (Int) -> IntArray? = { t ->
        tokens[t].takeIf { it.length > 10 }?.let { token ->
            SpanishSyllables.hyphenationPoints(text.substring(token.start, token.end))
                .minByOrNull { kotlin.math.abs(2 * it - token.length) }
                ?.let { intArrayOf(it) }
        }
    }

    /** Hay solución exacta si todos los ítems en el suelo caben en el tiempo que piden las palabras. */
    fun feasible(
        items: RsvpItems,
        wpm: Int,
    ): Boolean = items.size * p.minMs <= items.wordCount() * baseMillis(wpm)

    fun plan(
        text: String,
        wpm: Int,
        mode: TimingMode,
        splits: (Int) -> IntArray? = { null },
        from: Int = 0,
    ): RsvpPlan {
        val tokens = tokenizer.tokenize(text)
        return RsvpPlan.build(tokens, RsvpItems.layout(tokens, mode, p, splits), wpm, from)
    }

    // El WPM se calcula con las palabras que escribió el generador, no con las que cuenta el plan:
    // el plan renormaliza hacia su propio recuento y dividir por él no probaría nada.
    "modo natural: el WPM efectivo del bloque se mantiene dentro del ±2 % del nominal" {
        checkAll(SpanishText.config, SpanishText.sample(), wpms) { sample, wpm ->
            val plan = plan(sample.text, wpm, natural)
            plan.items.wordCount() shouldBe sample.words
            sample.words * 60_000.0 / plan.durationsMillis.sum() shouldBe (wpm.toDouble() plusOrMinus wpm * 0.02)
        }
    }

    "modo constante: dentro del ±0,5 %" {
        checkAll(SpanishText.config, SpanishText.sample(), wpms) { sample, wpm ->
            val plan = plan(sample.text, wpm, TimingMode.Constant)
            sample.words * 60_000.0 / plan.durationsMillis.sum() shouldBe (wpm.toDouble() plusOrMinus wpm * 0.005)
        }
    }

    "las palabras partidas por sílabas no cambian el recuento, y el WPM cuadra si hay solución" {
        checkAll(SpanishText.config, SpanishText.sample(), wpms) { sample, wpm ->
            val text = sample.text
            val tokens = tokenizer.tokenize(text)
            val items = RsvpItems.layout(tokens, natural, p, longWordSplits(text, tokens))
            items.wordCount() shouldBe sample.words
            val nominal = RsvpPlan.build(tokens, items, wpm).nominalWpm()
            if (feasible(items, wpm)) {
                nominal shouldBe (wpm.toDouble() plusOrMinus wpm * 0.02)
            } else {
                nominal shouldBe (items.wordCount() * 60_000.0 / (items.size * p.minMs) plusOrMinus 1e-6)
            }
        }
    }

    "sin solución exacta, todo el tramo queda en el suelo: el WPM es el máximo alcanzable" {
        // frases de dos palabras a 880-900 WPM: 3 ítems por cada 2 palabras × 60 ms > 2 × 68 ms
        checkAll(SpanishText.config, Arb.int(880..900), Arb.int(100..300)) { wpm, sentences ->
            val text = List(sentences) { "Muy bien." }.joinToString(" ")
            val tokens = tokenizer.tokenize(text)
            val items = RsvpItems.layout(tokens, natural, p)
            feasible(items, wpm) shouldBe false
            val plan = RsvpPlan.build(tokens, items, wpm)
            plan.durationsMillis.filter { kotlin.math.abs(it - p.minMs) > 1e-6 }.shouldBeEmpty()
            plan.nominalWpm() shouldBe (2 * 60_000.0 / (3 * p.minMs) plusOrMinus 1e-6)
        }
    }

    "un bloque que empieza a mitad de texto cuadra su propio tramo (G1)" {
        checkAll(SpanishText.config, SpanishText.text(minWords = 400, maxWords = 800), wpms, Arb.double(0.0, 0.5)) {
                text,
                wpm,
                where,
            ->
            val tokens = tokenizer.tokenize(text)
            val items = RsvpItems.layout(tokens, natural, p)
            val from = (items.size * where).toInt()
            // la referencia sale del tokenizador, no del plan: palabras que empiezan en [from, fin)
            val t0 = items.tokenIndex[from]
            val startedBefore = if (!items.startsWord(from) && tokens[t0].isWord) 1 else 0
            val ref = (t0 until tokens.size).count { tokens[it].isWord } - startedBefore
            items.wordCount(from) shouldBe ref
            val plan = RsvpPlan.build(tokens, items, wpm, from)
            var tail = 0.0
            for (i in from until items.size) tail += plan.durationsMillis[i]
            ref * 60_000.0 / tail shouldBe (wpm.toDouble() plusOrMinus wpm * 0.02)
        }
    }

    "ninguna duración sale de [suelo, tope relativo]" {
        checkAll(SpanishText.config, SpanishText.text(), wpms) { text, wpm ->
            val hi = baseMillis(wpm) * p.maxFactor
            plan(text, wpm, natural).durationsMillis
                .filter { it < p.minMs - 1e-9 || it > hi + 1e-9 }
                .shouldBeEmpty()
        }
    }

    "cada final de frase deja una pausa en modo natural; en constante, solo los de párrafo" {
        checkAll(SpanishText.config, SpanishText.text()) { text ->
            val tokens = tokenizer.tokenize(text)
            val ends = tokens.count { it.isSentenceEnd }
            val paragraphs = tokens.count { it.isParagraphEnd }
            val naturalItems = RsvpItems.layout(tokens, natural, p)
            naturalItems.kinds.count { it == ItemKind.SENTENCE_PAUSE } shouldBe ends - paragraphs
            naturalItems.kinds.count { it == ItemKind.PARAGRAPH_PAUSE } shouldBe paragraphs
            val constantItems = RsvpItems.layout(tokens, TimingMode.Constant, p)
            constantItems.kinds.count { it == ItemKind.SENTENCE_PAUSE } shouldBe 0
            constantItems.kinds.count { it == ItemKind.PARAGRAPH_PAUSE } shouldBe paragraphs
        }
    }

    "cada pausa va justo detrás del token que la provoca" {
        checkAll(SpanishText.config, SpanishText.text()) { text ->
            val tokens = tokenizer.tokenize(text)
            val items = RsvpItems.layout(tokens, natural, p)
            (1 until items.size)
                .filter { items.kinds[it] == ItemKind.SENTENCE_PAUSE || items.kinds[it] == ItemKind.PARAGRAPH_PAUSE }
                .filter { i ->
                    val token: Token = tokens[items.tokenIndex[i]]
                    items.tokenIndex[i - 1] != items.tokenIndex[i] || !token.isSentenceEnd
                }
                .shouldBeEmpty()
        }
    }
})
