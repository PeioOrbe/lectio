package app.lectio.engine.chunking

import app.lectio.engine.rsvp.NaturalParams
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.rsvp.RsvpPlan
import app.lectio.engine.rsvp.TimingMode
import app.lectio.engine.rsvp.baseMillis
import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/**
 * La duración de un grupo (docs/04 §4.3) y, sobre todo, **la condición que hace posible el
 * experimento D**: que el modo agrupado y el modo palabra a palabra duren lo mismo al mismo WPM
 * nominal. Si eso no se cumple, comparar los dos modos no mide la agrupación, mide la velocidad.
 *
 * **Esa igualdad no es incondicional, y aquí no se finge que lo sea.** Las dos disposiciones tienen
 * regiones de factibilidad distintas: el modo 2 llega al objetivo mientras quepan todos sus ítems
 * en el suelo de 60 ms, y el modo 4 mientras quepan los costes fijos de aparición, `80 ms × grupos`.
 * A 900 WPM con grupos de dos palabras, `80 × G` puede pasarse del presupuesto del bloque aunque el
 * modo 2 siga cómodo. Cuando eso ocurre el plan lo dice —`fit.exact` a `false`— y el bloque sale más
 * lento, nunca más rápido; es la misma honestidad de docs/10 §32c, «420 WPM, real 400».
 */
class ChunkPlanProperties : StringSpec({
    val tokenizer = Tokenizer()
    val p = NaturalParams()
    val natural = TimingMode.Natural(p)
    val wpms = Arb.int(100..900)
    val perFixation = Arb.int(2..ChunkConfig.MAX_WORDS_PER_FIXATION)

    /** Cada carácter, 10 px; un espacio entre palabras. El salto de párrafo no ocupa nada. */
    fun measurerOf(tokens: List<Token>): (Int, Int) -> Float = { start, end ->
        var chars = 0
        var shown = 0
        for (i in start until end) {
            val t = tokens[i]
            if (t.kind == Token.Kind.PARAGRAPH_BREAK) continue
            chars += t.leadingPunct.length + t.length + t.trailingPunct.length
            shown++
        }
        (chars + (shown - 1).coerceAtLeast(0)) * CHAR_PX
    }

    /** Los grupos que salen de apuntar a [words] palabras por fijación. */
    fun chunksOf(
        tokens: List<Token>,
        words: Int,
    ): List<IntRange> {
        val target = words * AVERAGE_WORD_PX
        return Chunker(
            ChunkConfig(targetPx = target, maxPx = target * 1.5f, maxSpan = words),
            measurerOf(tokens),
        ).chunk(tokens)
    }

    fun timerOf(timing: ChunkTiming) = ChunkTimer(timing, natural, p)

    fun planOf(
        text: String,
        words: Int,
        wpm: Int,
        timing: ChunkTiming = ChunkTiming.FixedPlusLinear(),
    ): ChunkPlan {
        val tokens = tokenizer.tokenize(text)
        return timerOf(timing).plan(ChunkedText(text, tokens, chunksOf(tokens, words)), wpm)
    }

    // El invariante que SÍ vale siempre, sin precondición: el bloque nunca va más rápido de lo que
    // se pidió. O cuadra con el presupuesto, o se pasa de largo y lo dice.
    "el bloque agrupado nunca dura menos de lo que pide el WPM" {
        checkAll(SpanishText.config, SpanishText.text(), wpms, perFixation) { text, wpm, words ->
            val plan = planOf(text, words, wpm)
            val budget = plan.words * baseMillis(wpm)

            plan.totalMillis() shouldBeGreaterThanOrEqual budget - MILLIS_TOLERANCE
            plan.nominalWpm() shouldBeLessThanOrEqual wpm + WPM_TOLERANCE
            plan.fit.exact shouldBe (plan.totalMillis() <= budget + MILLIS_TOLERANCE)
        }
    }

    // El corazón de la fase: docs/04 §4.3 y el experimento D de docs/08 §3. Los dos bloques apuntan
    // al mismo objetivo —`palabras × 60 000 / WPM`— y por eso coinciden cuando los dos lo alcanzan;
    // agrupar cambia cómo se reparte el tiempo, no cuánto hay. La precondición es real y está
    // medida abajo, en el test que cuenta cuántas veces se cumple.
    "cuando los dos modos alcanzan su objetivo, el bloque dura lo mismo agrupado y palabra a palabra" {
        checkAll(SpanishText.config, SpanishText.text(), wpms, perFixation) { text, wpm, words ->
            val tokens = tokenizer.tokenize(text)
            val serial = RsvpPlan.build(tokens, RsvpItems.layout(tokens, natural, p), wpm)
            val grouped = planOf(text, words, wpm)
            val budget = grouped.words * baseMillis(wpm)
            val serialExact = serial.durationsMillis.sum() <= budget + MILLIS_TOLERANCE

            if (grouped.fit.exact && serialExact) {
                grouped.totalMillis() shouldBe (serial.durationsMillis.sum() plusOrMinus MILLIS_TOLERANCE * 2)
            }
        }
    }

    // Sin esto, el test de arriba podría estar pasando en vacío. A velocidades donde el coste fijo
    // cabe de sobra —hasta 600 WPM con grupos de tres o más— la igualdad se da siempre.
    "a velocidades donde el coste fijo cabe, el objetivo se alcanza siempre" {
        checkAll(
            SpanishText.config,
            SpanishText.text(),
            Arb.int(100..600),
            Arb.int(3..ChunkConfig.MAX_WORDS_PER_FIXATION),
        ) { text, wpm, words ->
            val plan = planOf(text, words, wpm)

            plan.fit.exact shouldBe true
            plan.totalMillis() shouldBe (plan.words * baseMillis(wpm) plusOrMinus MILLIS_TOLERANCE)
            plan.nominalWpm() shouldBe (wpm.toDouble() plusOrMinus WPM_TOLERANCE)
        }
    }

    // Lo que distingue este plan de escalar el grupo entero: si la `a` se escalara, el coste fijo
    // de aparición dejaría de ser 80 ms y dejaría de significar nada (docs/10 §49b).
    "el coste fijo de aparición se queda donde estaba, pase lo que pase con la velocidad" {
        checkAll(SpanishText.config, SpanishText.text(), wpms, perFixation) { text, wpm, words ->
            val plan = planOf(text, words, wpm)

            plan.fit.fixedCostMillis shouldBe ChunkTiming.DEFAULT_FIXED_COST_MILLIS.toDouble()
            plan.fit.scale shouldBe 1.0
            plan.fit.linearMillisPerChar shouldBeGreaterThanOrEqual 0.0
        }
    }

    "ningún grupo baja del suelo ni pasa de su techo" {
        checkAll(SpanishText.config, SpanishText.text(), wpms, perFixation) { text, wpm, words ->
            val tokens = tokenizer.tokenize(text)
            val chunks = chunksOf(tokens, words)
            val plan = timerOf(ChunkTiming.FixedPlusLinear()).plan(ChunkedText(text, tokens, chunks), wpm)
            val base = baseMillis(wpm)

            plan.groupMillis.forEachIndexed { i, ms ->
                ms shouldBeGreaterThanOrEqual p.minMs.toDouble()
                ms shouldBeLessThanOrEqual base * p.maxFactor * maxOf(tokens.wordsIn(chunks[i]), 1) + MILLIS_TOLERANCE
            }
        }
    }

    "la variante proporcional también cuadra con el WPM pedido" {
        checkAll(
            SpanishText.config,
            SpanishText.text(),
            Arb.int(100..600),
            Arb.int(3..ChunkConfig.MAX_WORDS_PER_FIXATION),
        ) { text, wpm, words ->
            val plan = planOf(text, words, wpm, ChunkTiming.Proportional)

            plan.fit.exact shouldBe true
            plan.fit.fixedCostMillis shouldBe 0.0
            plan.totalMillis() shouldBe (plan.words * baseMillis(wpm) plusOrMinus MILLIS_TOLERANCE)
        }
    }

    "el mismo bloque da el mismo plan" {
        checkAll(SpanishText.config, SpanishText.text(), wpms, perFixation) { text, wpm, words ->
            planOf(text, words, wpm).groupMillis.toList() shouldBe
                planOf(text, words, wpm).groupMillis.toList()
        }
    }

    // La `c` del modelo tiene que ser la misma cuenta de caracteres que llevan las estadísticas
    // (docs/04 §7.3): si no, la `b` se resolvería sobre unos caracteres y se contarían otros.
    "los caracteres de un grupo son letras y cifras de palabras, como TextMetrics" {
        val text = "La «lectura» rápida, 3,14 veces —dijo— prometía mucho."
        val tokens = tokenizer.tokenize(text)
        val all = tokens.charsIn(text, tokens.indices)

        all shouldBe text.count { it.isLetterOrDigit() }
    }

    // docs/10 §32c: cuando la renormalización no tiene solución no se miente, se enseña el WPM que
    // resulta. Aquí se fuerza con pausas absurdas que ya se comen el bloque entero.
    "si las pausas se comen el bloque, el plan lo dice y enseña el WPM real" {
        val text = "La lectura rápida promete mucho. Casi todo está por medir."
        val tokens = tokenizer.tokenize(text)
        val chunks = chunksOf(tokens, 3)
        val huge = DoubleArray(chunks.size) { 10_000.0 }
        val material = ChunkedText(text, tokens, chunks)
        val plan = timerOf(ChunkTiming.FixedPlusLinear()).plan(material, wpm = 300, pauseAfterMillis = huge)

        plan.fit.exact shouldBe false
        // La `b` nunca se vuelve negativa para recortar: se queda en cero y cada grupo cuesta su
        // aparición y nada más. Restar tiempo al contenido para cuadrar sería inventarse velocidad.
        plan.fit.linearMillisPerChar shouldBe 0.0
        plan.groupMillis.forEach { it shouldBe ChunkTiming.DEFAULT_FIXED_COST_MILLIS.toDouble() }
        plan.nominalWpm() shouldBeLessThan 300.0
    }

    "sin grupos no hay nada que temporizar" {
        val empty = ChunkedText("", emptyList(), emptyList())
        val plan = timerOf(ChunkTiming.FixedPlusLinear()).plan(empty, wpm = 300)
        plan.totalMillis() shouldBe 0.0
        plan.nominalWpm() shouldBe 300.0
    }
})

private const val CHAR_PX = 10f

/** Una palabra media del español ronda las cinco letras, más el espacio (docs/04 §2.2). */
private const val AVERAGE_WORD_PX = 6 * CHAR_PX

/** Medio milisegundo sobre un bloque entero no es una velocidad distinta. */
private const val MILLIS_TOLERANCE = 0.5

/** Medio WPM tampoco. */
private const val WPM_TOLERANCE = 0.5
