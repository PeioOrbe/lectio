package app.lectio.engine.rsvp

import app.lectio.engine.tokenizer.Token

/*
 * Duración de cada ítem (docs/04 §2). Todo en Double: se pasa a nanosegundos al construir la
 * línea temporal (docs/02 §2.3). Redondear aquí a milisegundos enteros mete hasta un 0,7 % de
 * error por palabra a 850 WPM, que en modo constante no se compensa.
 *
 * Diferencia con el esbozo de docs/04 §2.2 (hueco G2, aprobado el 18-09-2026): la pausa de
 * final de frase y de párrafo no se suma a la palabra, porque en ella se muestra un punto de
 * fijación (docs/10 §37c) y, al acabar párrafo, una raya (§36b). Es un ítem propio con la
 * duración de [pauseMillis]. La coma y el punto y coma siguen alargando la palabra.
 */

private const val MS_PER_MINUTE = 60_000.0

/** Duración base de una palabra: `60 000 / WPM`. A 500 WPM, 120 ms. */
fun baseMillis(wpm: Int): Double = MS_PER_MINUTE / wpm

/**
 * Lo que dura la palabra [token] en pantalla, sin la pausa que pueda seguirla. Acotada a
 * `[minMs, maxFactor × base]`: el tope es relativo para que por debajo de 150 WPM no se
 * recorten todas las palabras (docs/04 §2.2).
 *
 * En modo natural, las sílabas solo modulan a las palabras: una cifra o un signo suelto no las
 * tienen, y su factor queda neutro.
 */
fun wordMillis(
    token: Token,
    wpm: Int,
    mode: TimingMode,
    p: NaturalParams,
): Double {
    val base = baseMillis(wpm)
    if (mode is TimingMode.Constant) return base.coerceAtLeast(p.minMs.toDouble())

    val chars = token.end - token.start
    val lengthFactor = 1.0 + p.lengthWeight * ((chars - p.referenceChars) / p.referenceChars)
    val syllableFactor =
        if (token.kind == Token.Kind.WORD) 1.0 + p.syllableWeight * ((token.syllables - 2.0) / 2.0) else 1.0
    val positionFactor = if (token.isSentenceStart) p.sentenceInitialFactor else 1.0

    var ms = base *
        lengthFactor.coerceIn(LENGTH_FACTOR_MIN, LENGTH_FACTOR_MAX) *
        syllableFactor.coerceIn(SYLLABLE_FACTOR_MIN, SYLLABLE_FACTOR_MAX) *
        positionFactor

    val punct = token.trailingPunct
    ms += when {
        token.isSentenceEnd -> 0 // la pausa de fin de frase o de párrafo es otro ítem (G2)
        ";" in punct || ":" in punct -> p.semicolonExtraMs
        "," in punct || hasInnerStop(punct) -> p.commaExtraMs
        else -> 0
    }
    if (token.isRare) ms += p.rareWordExtraMs
    if (token.kind == Token.Kind.NUMBER) ms += p.numberExtraMs

    return ms.coerceIn(p.minMs.toDouble(), base * p.maxFactor)
}

/**
 * Un `?`, `!` o `…` que no cierra frase (`¿Vienes? —preguntó`, `Pues... no sé`) pausa como una
 * coma. docs/04 §2.2 no lo prevé porque daba por hecho que esos signos siempre cierran frase; con
 * la regla de la minúscula siguiente del tokenizador, no siempre lo hacen. El punto de una
 * abreviatura (`Sr.`) no cuenta.
 */
private fun hasInnerStop(punct: String): Boolean = '?' in punct || '!' in punct || '…' in punct || "..." in punct

/**
 * Si tras [token] va un ítem de pausa. En modo natural, tras cada final de frase y de párrafo con
 * duración mayor que 0 (docs/10 §37c y §36b). En modo constante, solo tras el párrafo: la señal de
 * párrafo (la raya) existe en los dos modos para que se distingan por la modulación y no por ella;
 * la pausa de frase no, porque el constante es la condición de control sin modulación.
 */
fun hasPause(
    token: Token,
    mode: TimingMode,
    p: NaturalParams,
): Boolean = when {
    token.isParagraphEnd -> mode is TimingMode.Constant || p.paragraphExtraMs > 0
    token.isSentenceEnd -> mode is TimingMode.Natural && p.periodExtraMs > 0
    else -> false
}

/**
 * La pausa que sigue a [token]: en natural, [NaturalParams.paragraphExtraMs] tras un párrafo y
 * [NaturalParams.periodExtraMs] tras una frase; en constante, una duración base tras el párrafo y
 * nada tras la frase. 0 donde no hay pausa ([hasPause]).
 */
fun pauseMillis(
    token: Token,
    wpm: Int,
    mode: TimingMode,
    p: NaturalParams,
): Double = when {
    !hasPause(token, mode, p) -> 0.0
    mode is TimingMode.Constant -> baseMillis(wpm)
    token.isParagraphEnd -> p.paragraphExtraMs.toDouble()
    else -> p.periodExtraMs.toDouble()
}

/**
 * Renormaliza el bloque (docs/04 §2.3): busca el factor `k` que hace que la suma de las
 * duraciones **ya acotadas** cuadre con `wordCount × base`, y devuelve las duraciones escaladas y
 * acotadas. La suma acotada es monótona en `k`, así que la bisección encuentra el factor exacto.
 */
fun normalize(
    durations: DoubleArray,
    wordCount: Int,
    targetWpm: Int,
    p: NaturalParams,
): DoubleArray {
    val k = scaleFactor(durations, durations.indices, wordCount, targetWpm, p)
    return scaled(durations, k, targetWpm, p)
}

/**
 * El factor `k` de [normalize] calculado solo sobre `durations[range]`, con [wordCount] palabras
 * en ese tramo. Es lo que usa un tramo que no empieza en el primer ítem del texto: un bloque
 * retomado (§103d) o el segmento que abre un cambio de WPM en el ítem en curso (G1 revisado:
 * cambiar el WPM no abre bloque, abre un segmento dentro de él).
 *
 * Si ni con todas las duraciones en el suelo se llega por debajo del total pedido —más ítems
 * que palabras con mucho margen a 900 WPM—, no hay solución exacta: el factor tiende a 0, todo
 * queda en el suelo y el WPM nominal resultante es menor que el pedido. Se muestra tal cual
 * (docs/10 §32c).
 */
fun scaleFactor(
    durations: DoubleArray,
    range: IntRange,
    wordCount: Int,
    targetWpm: Int,
    p: NaturalParams,
): Double {
    val base = baseMillis(targetWpm)
    val lo = p.minMs.toDouble()
    val hi = base * p.maxFactor
    // hay solución si el suelo queda por debajo de la base y hay al menos un ítem por palabra
    val items = range.last - range.first + 1
    require(lo < base && p.maxFactor >= 1.0 && items >= wordCount) {
        "sin solución: suelo $lo ms, base $base ms, $items ítems para $wordCount palabras"
    }
    val targetTotal = wordCount * base

    fun total(k: Double): Double {
        var sum = 0.0
        for (i in range) sum += (durations[i] * k).coerceIn(lo, hi)
        return sum // creciente en k
    }

    var a = 0.0
    var b = 1.0
    while (total(b) < targetTotal) b *= 2
    repeat(BISECTIONS) {
        val m = (a + b) / 2
        if (total(m) < targetTotal) a = m else b = m
    }
    return b
}

/** [durations] escaladas por [k] y acotadas a `[minMs, maxFactor × base]`. */
fun scaled(
    durations: DoubleArray,
    k: Double,
    wpm: Int,
    p: NaturalParams,
): DoubleArray {
    val hi = baseMillis(wpm) * p.maxFactor
    return DoubleArray(durations.size) { (durations[it] * k).coerceIn(p.minMs.toDouble(), hi) }
}

/** 50 bisecciones: error numérico despreciable (docs/04 §2.3). */
private const val BISECTIONS = 50

private const val LENGTH_FACTOR_MIN = 0.7
private const val LENGTH_FACTOR_MAX = 1.9
private const val SYLLABLE_FACTOR_MIN = 0.8
private const val SYLLABLE_FACTOR_MAX = 1.5
