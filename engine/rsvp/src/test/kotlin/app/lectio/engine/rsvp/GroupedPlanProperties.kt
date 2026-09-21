package app.lectio.engine.rsvp

import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/**
 * La duración de un bloque agrupado (docs/04 §4.3) y, sobre todo, **la condición que hace posible
 * el experimento D**: que el modo agrupado y el palabra a palabra duren lo mismo al mismo WPM
 * nominal. Si eso no se cumple, comparar los dos modos no mide la agrupación, mide la velocidad.
 *
 * **Esa igualdad no es incondicional, y aquí no se finge que lo sea.** Las dos disposiciones tienen
 * regiones de factibilidad distintas: el modo 2 llega al objetivo mientras sus ítems quepan en el
 * suelo de 60 ms, y el modo 4 mientras quepan los costes fijos de aparición, `80 ms × grupos`. A
 * 900 WPM con grupos de dos palabras, `80 × G` puede pasarse del presupuesto aunque el modo 2 siga
 * cómodo. Entonces el plan lo dice y el bloque sale más lento, nunca más rápido (docs/10 §32c).
 *
 * El agrupador de estos tests es trivial a propósito —N tokens seguidos, sin cruzar párrafo—:
 * los invariantes del reparto tienen que valer para **cualquier** partición, no solo para la que
 * elige el agrupador de `:engine:chunking`, que tiene sus propias propiedades.
 */
class GroupedPlanProperties : StringSpec({
    val tokenizer = Tokenizer()
    val p = NaturalParams()
    val natural = TimingMode.Natural(p)
    val wpms = Arb.int(100..900)
    val perGroup = Arb.int(2..MAX_WORDS_PER_GROUP)

    fun itemsOf(
        text: String,
        tokens: List<Token>,
        words: Int,
        timing: ChunkTiming = ChunkTiming.FixedPlusLinear(),
        mode: TimingMode = natural,
    ): RsvpItems = RsvpItems.layoutGroups(tokens, mode, p, naiveGrouping(text, tokens, words, timing))

    // El invariante que SÍ vale siempre, sin precondición: el bloque nunca va más rápido de lo que
    // se pidió. O cuadra con el presupuesto, o se pasa de largo y lo dice.
    "el bloque agrupado nunca dura menos de lo que pide el WPM" {
        checkAll(SpanishText.config, SpanishText.text(), wpms, perGroup) { text, wpm, words ->
            val tokens = tokenizer.tokenize(text)
            val items = itemsOf(text, tokens, words)
            val plan = RsvpPlan.build(tokens, items, wpm)
            val budget = items.wordCount() * baseMillis(wpm)
            val total = plan.durationsMillis.sum()

            total shouldBeGreaterThanOrEqual budget - MILLIS_TOLERANCE
            plan.nominalWpm() shouldBeLessThanOrEqual wpm + WPM_TOLERANCE
            plan.fit.shouldNotBeNull().exact shouldBe (total <= budget + MILLIS_TOLERANCE)
        }
    }

    // El corazón de la fase: docs/04 §4.3 y el experimento D de docs/08 §3. Los dos bloques apuntan
    // al mismo objetivo y por eso coinciden cuando los dos lo alcanzan. El test de después
    // comprueba que la precondición se cumple en la región normal, para que este no pase en vacío.
    "cuando los dos modos alcanzan su objetivo, el bloque dura lo mismo agrupado y palabra a palabra" {
        checkAll(SpanishText.config, SpanishText.text(), wpms, perGroup) { text, wpm, words ->
            val tokens = tokenizer.tokenize(text)
            val serial = RsvpPlan.build(tokens, RsvpItems.layout(tokens, natural, p), wpm)
            val grouped = RsvpPlan.build(tokens, itemsOf(text, tokens, words), wpm)
            val budget = serial.items.wordCount() * baseMillis(wpm)
            val serialExact = serial.durationsMillis.sum() <= budget + MILLIS_TOLERANCE

            if (grouped.fit.shouldNotBeNull().exact && serialExact) {
                grouped.durationsMillis.sum() shouldBe
                    (serial.durationsMillis.sum() plusOrMinus MILLIS_TOLERANCE * 2)
            }
        }
    }

    "a velocidades donde el coste fijo cabe, el objetivo se alcanza siempre" {
        checkAll(
            SpanishText.config,
            SpanishText.text(),
            Arb.int(100..600),
            Arb.int(3..MAX_WORDS_PER_GROUP),
        ) { text, wpm, words ->
            val tokens = tokenizer.tokenize(text)
            val plan = RsvpPlan.build(tokens, itemsOf(text, tokens, words), wpm)

            plan.fit.shouldNotBeNull().exact shouldBe true
            plan.nominalWpm() shouldBe (wpm.toDouble() plusOrMinus WPM_TOLERANCE)
        }
    }

    // Las palabras de un grupo cuentan todas: sin esto, un bloque de quinientas palabras agrupadas
    // de cinco en cinco declararía cien, y con él el WPM y todo lo que la regla 2 pone a su lado.
    "el recuento de palabras es el mismo agrupado que palabra a palabra" {
        checkAll(SpanishText.config, SpanishText.sample(), perGroup) { sample, words ->
            val tokens = tokenizer.tokenize(sample.text)
            itemsOf(sample.text, tokens, words).wordCount() shouldBe sample.words
        }
    }

    // Lo que distingue este reparto de escalar el grupo entero: si la `a` se escalara, el coste
    // fijo de aparición dejaría de ser 80 ms y dejaría de significar nada (docs/10 §49b).
    "el coste fijo de aparición se queda donde estaba, pase lo que pase con la velocidad" {
        checkAll(SpanishText.config, SpanishText.text(), wpms, perGroup) { text, wpm, words ->
            val tokens = tokenizer.tokenize(text)
            val fit = RsvpPlan.build(tokens, itemsOf(text, tokens, words), wpm).fit.shouldNotBeNull()

            fit.fixedCostMillis shouldBe ChunkTiming.DEFAULT_FIXED_COST_MILLIS.toDouble()
            fit.scale shouldBe 1.0
            fit.linearMillisPerChar shouldBeGreaterThanOrEqual 0.0
        }
    }

    "ningún ítem baja del suelo ni pasa de su techo" {
        checkAll(SpanishText.config, SpanishText.text(), wpms, perGroup) { text, wpm, words ->
            val tokens = tokenizer.tokenize(text)
            val items = itemsOf(text, tokens, words)
            val plan = RsvpPlan.build(tokens, items, wpm)
            val base = baseMillis(wpm)

            plan.durationsMillis.forEachIndexed { i, ms ->
                ms shouldBeGreaterThanOrEqual p.minMs.toDouble()
                ms shouldBeLessThanOrEqual base * p.maxFactor * maxOf(items.wordsIn[i], 1) + MILLIS_TOLERANCE
            }
        }
    }

    "la variante proporcional también cuadra con el WPM pedido" {
        checkAll(
            SpanishText.config,
            SpanishText.text(),
            Arb.int(100..600),
            Arb.int(3..MAX_WORDS_PER_GROUP),
        ) { text, wpm, words ->
            val tokens = tokenizer.tokenize(text)
            val plan = RsvpPlan.build(tokens, itemsOf(text, tokens, words, ChunkTiming.Proportional), wpm)
            val fit = plan.fit.shouldNotBeNull()

            fit.exact shouldBe true
            fit.fixedCostMillis shouldBe 0.0
            plan.nominalWpm() shouldBe (wpm.toDouble() plusOrMinus WPM_TOLERANCE)
        }
    }

    // G1 revisado: cambiar el WPM abre un tramo que se renormaliza desde el ítem en curso. Con
    // grupos tiene que valer igual, o el WPM de cada tramo mentiría.
    "un tramo que empieza a mitad de bloque cuadra con su propio WPM" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.int(100..600), Arb.int(3..MAX_WORDS_PER_GROUP)) {
                text,
                wpm,
                words,
            ->
            val tokens = tokenizer.tokenize(text)
            val items = itemsOf(text, tokens, words)
            val from = items.size / 2
            val plan = RsvpPlan.build(tokens, items, wpm, from)

            if (items.wordCount(from) > 0) plan.nominalWpm(from) shouldBe (wpm.toDouble() plusOrMinus WPM_TOLERANCE)
        }
    }

    "en modo constante también dura lo que pide el WPM" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.int(100..600), Arb.int(3..MAX_WORDS_PER_GROUP)) {
                text,
                wpm,
                words,
            ->
            val tokens = tokenizer.tokenize(text)
            val items = itemsOf(text, tokens, words, mode = TimingMode.Constant)
            RsvpPlan.build(tokens, items, wpm).nominalWpm() shouldBe (wpm.toDouble() plusOrMinus WPM_TOLERANCE)
        }
    }

    // docs/10 §32c: cuando no hay solución no se miente, se enseña el WPM que resulta. Una palabra
    // por grupo a 900 WPM: `80 ms × palabras` ya se pasa de `66,7 ms × palabras`.
    "si el coste fijo no cabe, la b se queda en cero y el plan enseña el WPM real" {
        val text = "La lectura rápida promete mucho y casi todo está por medir en serio."
        val tokens = tokenizer.tokenize(text)
        val items = itemsOf(text, tokens, words = 1)
        val plan = RsvpPlan.build(tokens, items, wpm = 900)
        val fit = plan.fit.shouldNotBeNull()

        fit.exact shouldBe false
        fit.linearMillisPerChar shouldBe 0.0
        plan.nominalWpm() shouldBeLessThan 900.0
    }

    "sin grupos, el plan no tiene reparto de grupos" {
        val tokens = tokenizer.tokenize("Uno dos tres.")
        RsvpPlan.build(tokens, RsvpItems.layout(tokens, natural, p), 300).fit shouldBe null
    }
})

/** El tope de docs/10 §52b. */
private const val MAX_WORDS_PER_GROUP = 6

/** Medio milisegundo sobre un bloque entero no es una velocidad distinta. */
private const val MILLIS_TOLERANCE = 0.5

/** Medio WPM tampoco. */
private const val WPM_TOLERANCE = 0.5
