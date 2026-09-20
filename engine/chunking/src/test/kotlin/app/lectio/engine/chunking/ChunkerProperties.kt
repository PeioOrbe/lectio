package app.lectio.engine.chunking

import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll

/**
 * Invariantes de la agrupación (docs/04 §4.1 y §4.2) y las dos decisiones que la fase 4 le añade:
 * el final de párrafo como frontera dura (docs/10 §50d) y el de frase como penalización (§50b).
 *
 * El medidor es sintético —cada carácter mide lo mismo— a propósito: lo que se prueba aquí es la
 * programación dinámica, no la tipografía. Que el ancho real salga del `TextMeasurer` es cosa de
 * quien llama, y eso se prueba con una captura en `:feature:reader`.
 */
class ChunkerProperties : StringSpec({
    val tokenizer = Tokenizer()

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

    fun configOf(
        targetPx: Float,
        maxPx: Float = targetPx * 1.4f,
        maxSpan: Int = ChunkConfig.MAX_WORDS_PER_FIXATION,
    ) = ChunkConfig(targetPx = targetPx, maxPx = maxPx, maxSpan = maxSpan)

    val targets = Arb.int(60..420).map { it.toFloat() }

    "cada token cae en exactamente un grupo, y los grupos van en orden" {
        checkAll(SpanishText.config, SpanishText.text(), targets) { text, target ->
            val tokens = tokenizer.tokenize(text)
            val groups = Chunker(configOf(target), measurerOf(tokens)).chunk(tokens)

            var next = 0
            for (g in groups) {
                g.first shouldBe next
                next = g.last + 1
            }
            next shouldBe tokens.size
        }
    }

    "ningún grupo pasa del máximo de palabras por fijación" {
        checkAll(SpanishText.config, SpanishText.text(), targets, Arb.int(1..8)) { text, target, span ->
            val tokens = tokenizer.tokenize(text)
            val groups = Chunker(configOf(target, maxSpan = span), measurerOf(tokens)).chunk(tokens)
            groups.forEach { (it.last - it.first + 1) shouldBeLessThanOrEqual span }
        }
    }

    "ningún grupo de varias palabras se pasa del ancho máximo" {
        checkAll(SpanishText.config, SpanishText.text(), targets) { text, target ->
            val tokens = tokenizer.tokenize(text)
            val width = measurerOf(tokens)
            val config = configOf(target)
            val tooWide = Chunker(config, width).chunk(tokens).filter {
                it.last > it.first && width(it.first, it.last + 1) > config.maxPx
            }
            tooWide.shouldBeEmpty()
        }
    }

    // docs/10 §50d. El salto de párrafo va solo, y el final de párrafo solo puede ser el último
    // token de su grupo: si no, el grupo se habría llevado el corte de párrafo por delante.
    "ningún grupo cruza un final de párrafo" {
        checkAll(SpanishText.config, SpanishText.text(), targets) { text, target ->
            val tokens = tokenizer.tokenize(text)
            val groups = Chunker(configOf(target), measurerOf(tokens)).chunk(tokens)
            val crossing = groups.filter { g ->
                (g.first until g.last).any { tokens[it].isParagraphEnd } ||
                    (g.last > g.first && g.any { tokens[it].kind == Token.Kind.PARAGRAPH_BREAK })
            }
            crossing.shouldBeEmpty()
        }
    }

    // La fuerza bruta enumera TODAS las particiones legales, sin memoria: con partes de hasta 6
    // tokens son unas 1.900 para 12 tokens, y 10^8 para 30. De ahí el recorte, que además no
    // debilita nada: lo que se comprueba es la recurrencia, y esa no sabe cuánto texto queda.
    "la partición es la óptima: no cuesta más que la mejor de la fuerza bruta" {
        checkAll(SpanishText.config, SpanishText.text(), targets) { text, target ->
            val tokens = tokenizer.tokenize(text).take(BRUTE_FORCE_TOKENS)
            val width = measurerOf(tokens)
            val config = configOf(target)
            val mine = Chunker(config, width).chunk(tokens)
            totalCost(tokens, mine, config, width) shouldBeLessThanOrEqual
                bruteForce(tokens, config, width) + TOLERANCE
        }
    }

    "la misma entrada da la misma partición" {
        checkAll(SpanishText.config, SpanishText.text(), targets) { text, target ->
            val tokens = tokenizer.tokenize(text)
            val chunker = Chunker(configOf(target), measurerOf(tokens))
            chunker.chunk(tokens) shouldBe chunker.chunk(tokens)
        }
    }

    "un texto vacío no da ningún grupo" {
        Chunker(configOf(100f)) { _, _ -> 0f }.chunk(emptyList()).shouldBeEmpty()
    }

    "una palabra más ancha que la pantalla se admite sola, penalizada" {
        val tokens = tokenizer.tokenize("electroencefalografista")
        val groups = Chunker(configOf(40f, maxPx = 50f), measurerOf(tokens)).chunk(tokens)
        groups shouldBe listOf(0 until 1)
    }
})

private const val CHAR_PX = 10f
private const val TOLERANCE = 1e-9

/** Tokens que aguanta la enumeración exhaustiva en menos de un segundo (.claude/rules/tests.md). */
private const val BRUTE_FORCE_TOKENS = 12

/** El coste de una partición entera, grupo a grupo. */
private fun totalCost(
    tokens: List<Token>,
    groups: List<IntRange>,
    config: ChunkConfig,
    widthOf: (Int, Int) -> Float,
): Double = groups.sumOf { groupCost(tokens, it, config, widthOf) }

/**
 * Si el grupo [range] es legal: cabe en el máximo de palabras, no se lleva por delante un final de
 * párrafo ni un salto, y —si tiene más de una palabra— entra en el ancho máximo.
 */
private fun isLegal(
    tokens: List<Token>,
    range: IntRange,
    config: ChunkConfig,
    widthOf: (Int, Int) -> Float,
): Boolean {
    val start = range.first
    val end = range.last + 1
    val span = end - start
    return span <= config.maxSpan &&
        (span == 1 || (start until end).none { tokens[it].kind == Token.Kind.PARAGRAPH_BREAK }) &&
        (start until end - 1).none { tokens[it].isParagraphEnd } &&
        (span == 1 || widthOf(start, end) <= config.maxPx)
}

/**
 * El coste de un grupo, calculado sin la maquinaria del [Chunker]: recorre el grupo entero para
 * contar los finales de frase que quedan dentro, en vez de llevar la cuenta al vuelo como hace la
 * programación dinámica. Así el test comprueba también ese atajo, y no solo la fórmula.
 *
 * `POSITIVE_INFINITY` si el grupo es ilegal; 0 si es un salto de párrafo solo, que no se presenta.
 */
private fun groupCost(
    tokens: List<Token>,
    range: IntRange,
    config: ChunkConfig,
    widthOf: (Int, Int) -> Float,
): Double = when {
    !isLegal(tokens, range, config, widthOf) -> Double.POSITIVE_INFINITY
    range.first == range.last && tokens[range.first].kind == Token.Kind.PARAGRAPH_BREAK -> 0.0
    else -> shownCost(tokens, range, config, widthOf)
}

/** El coste de un grupo que sí se presenta, término a término (docs/04 §4.2). */
private fun shownCost(
    tokens: List<Token>,
    range: IntRange,
    config: ChunkConfig,
    widthOf: (Int, Int) -> Float,
): Double {
    val start = range.first
    val end = range.last + 1
    val span = end - start
    val cost = config.cost

    val width = widthOf(start, end)
    val deviation = ((width - config.targetPx) / config.targetPx).toDouble()
    var c = cost.widthWeight * deviation * deviation
    if (width > config.maxPx) c += cost.overflowPenalty

    val last = tokens[end - 1]
    if (last.isFunctionWord) c += cost.functionWordPenalty
    if (span == 1 && last.length <= ORPHAN_CHARS) c += cost.orphanPenalty
    if (last.trailingPunct.isNotEmpty()) c += cost.punctuationBonus
    if (last.isParagraphEnd) c += cost.paragraphBonus
    return c + (start until end - 1).count { tokens[it].isSentenceEnd } * cost.sentenceCrossPenalty
}

/** El coste mínimo entre TODAS las particiones legales, enumeradas una por una. */
private fun bruteForce(
    tokens: List<Token>,
    config: ChunkConfig,
    widthOf: (Int, Int) -> Float,
): Double {
    val n = tokens.size
    if (n == 0) return 0.0

    fun from(start: Int): Double {
        if (start == n) return 0.0
        var best = Double.POSITIVE_INFINITY
        for (end in start + 1..minOf(n, start + config.maxSpan)) {
            val here = groupCost(tokens, start until end, config, widthOf)
            val rest = if (here.isInfinite()) Double.POSITIVE_INFINITY else from(end)
            best = minOf(best, here + rest)
        }
        return best
    }

    return from(0)
}

private const val ORPHAN_CHARS = 3
