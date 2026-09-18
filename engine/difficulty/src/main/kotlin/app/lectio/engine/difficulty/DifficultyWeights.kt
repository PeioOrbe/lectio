package app.lectio.engine.difficulty

/**
 * Pesos y escalas de la puntuación compuesta (docs/04 §5.3). Son **una conjetura razonada, no
 * una verdad**: van en la configuración avanzada y la pantalla de calibración los reajusta por
 * regresión. Sin esa calibración, el compuesto es una escala ordinal decente y nada más.
 */
data class DifficultyWeights(
    val inflesz: Double = 0.30,
    val sentenceLength: Double = 0.20,
    val rareWords: Double = 0.25,
    val abstractSuffixes: Double = 0.10,
    val subordination: Double = 0.15,
    /** Frases de hasta 12 palabras no añaden dificultad; de 40 o más, la máxima. */
    val sentenceLengthFloor: Double = 12.0,
    val sentenceLengthSpan: Double = 28.0,
    /** Un 25 % de palabras raras ya es el máximo. */
    val rareWordsCeiling: Double = 0.25,
    val abstractSuffixCeiling: Double = 0.08,
    val subordinationCeiling: Double = 6.0,
)

/**
 * Dificultad compuesta de 0 (fácil) a 1 (muy difícil), la de docs/04 §5.3 término a término.
 * INFLESZ solo falta en un texto sin palabras —todo texto con palabras cierra al menos una
 * frase—, y entonces su término cuenta como dificultad media para no romper la escala.
 */
fun difficultyScore(
    m: TextMetrics,
    w: DifficultyWeights = DifficultyWeights(),
): Double {
    val inflesz = m.inflesz?.let { (1.0 - it / MAX_INFLESZ).coerceIn(0.0, 1.0) } ?: MIDPOINT
    val sentence = ((m.meanSentenceLength - w.sentenceLengthFloor) / w.sentenceLengthSpan).coerceIn(0.0, 1.0)
    val rare = (m.rareWordRatio / w.rareWordsCeiling).coerceIn(0.0, 1.0)
    val abstract = (m.abstractSuffixRatio / w.abstractSuffixCeiling).coerceIn(0.0, 1.0)
    val subord = (m.subordinationDensity / w.subordinationCeiling).coerceIn(0.0, 1.0)
    return w.inflesz * inflesz +
        w.sentenceLength * sentence +
        w.rareWords * rare +
        w.abstractSuffixes * abstract +
        w.subordination * subord
}

private const val MAX_INFLESZ = 100.0
private const val MIDPOINT = 0.5
