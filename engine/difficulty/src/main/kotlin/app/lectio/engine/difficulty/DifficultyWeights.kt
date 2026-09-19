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
 *
 * Sin lista de frecuencias no hay proporción de palabras raras ([TextMetrics.rareWordRatio]
 * nulo): el término se omite y los otros cuatro pesos se renormalizan para seguir sumando 1,
 * en lugar de contar las palabras raras como cero, que abarataría todos los textos hasta que se
 * decida la lista (P7). INFLESZ solo falta en un texto sin palabras y entonces cuenta como
 * dificultad media.
 */
fun difficultyScore(
    m: TextMetrics,
    w: DifficultyWeights = DifficultyWeights(),
): Double {
    val inflesz = m.inflesz?.let { (1.0 - it / MAX_INFLESZ).coerceIn(0.0, 1.0) } ?: MIDPOINT
    val sentence = ((m.meanSentenceLength - w.sentenceLengthFloor) / w.sentenceLengthSpan).coerceIn(0.0, 1.0)
    val abstract = (m.abstractSuffixRatio / w.abstractSuffixCeiling).coerceIn(0.0, 1.0)
    val subord = (m.subordinationDensity / w.subordinationCeiling).coerceIn(0.0, 1.0)
    val known = w.inflesz * inflesz +
        w.sentenceLength * sentence +
        w.abstractSuffixes * abstract +
        w.subordination * subord
    val rare = m.rareWordRatio?.let { (it / w.rareWordsCeiling).coerceIn(0.0, 1.0) }
    return if (rare == null) known / (1.0 - w.rareWords) else known + w.rareWords * rare
}

private const val MAX_INFLESZ = 100.0
private const val MIDPOINT = 0.5
