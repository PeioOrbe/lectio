package app.lectio.tools.corpus

import app.lectio.core.model.ImportProvenance
import app.lectio.engine.difficulty.TextMetrics
import app.lectio.engine.difficulty.difficultyScore
import app.lectio.engine.tokenizer.LanguageProfile
import app.lectio.engine.tokenizer.SpanishFrequencyList
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer

/**
 * Las cifras de un texto del corpus, medidas con **los mismos motores** que las medirá la app al
 * cargarlo. Es la razón de que `wordCount` y `difficultyScore` hayan salido del fichero (docs/06
 * §2.2): en vez de escribirlos a ojo, se enseñan aquí y se calculan allí, con una sola fórmula.
 */
class Measure(profile: LanguageProfile = SpanishProfile(SpanishFrequencyList.load())) {

    private val profile = profile
    private val tokenizer = Tokenizer(profile)

    init {
        // Sin lista de frecuencias, `TextMetrics.rareWordRatio` es nulo y `difficultyScore`
        // renormaliza los otros cuatro pesos: sale otra escala, no una aproximación de la misma.
        // Un número de esa escala en el informe del corpus no sería comparable con el que guarda la
        // app, y nadie lo notaría. Mejor fallar aquí.
        check(profile.lexicon.id != ImportProvenance.NONE) {
            "el validador necesita la lista de frecuencias (P7): sin ella la dificultad está en otra escala"
        }
    }

    fun of(text: String): Measured {
        val tokens = tokenizer.tokenize(text)
        val metrics = TextMetrics.of(text, tokens, profile.lexicon)
        return Measured(
            tokens = tokens,
            metrics = metrics,
            difficulty = difficultyScore(metrics),
            lexiconId = profile.lexicon.id,
            difficultyFormulaId = ImportProvenance.DIFFICULTY_FORMULA,
        )
    }
}

data class Measured(
    val tokens: List<Token>,
    val metrics: TextMetrics,
    val difficulty: Double,
    /** `FREQUENCYWORDS_ES_2018@5000`: el identificador de la lista **con su umbral de rareza**. */
    val lexiconId: String,
    val difficultyFormulaId: String,
)
