package app.lectio.domain

import app.lectio.core.model.TextGenre
import app.lectio.engine.difficulty.TextMetrics
import app.lectio.engine.tokenizer.Token

/**
 * La propuesta de género al importar (docs/05 §6, docs/10 §71b: automática con confirmación del
 * usuario): "a partir de los indicadores de dificultad y del vocabulario". Es una hipótesis de la
 * app (docs/01 🟦) y solo propone; el usuario confirma o cambia, y se guarda quién lo puso.
 *
 * Reglas, en este orden, sobre el cuerpo y sus tokens: palabras del registro jurídico (artículo,
 * ley, decreto, disposición, resolución, tribunal…) → JURIDICO; densidad de años, citas entre
 * paréntesis y cifras con unidades → CIENTIFICO o ACADEMICO; diálogo con raya y frases cortas →
 * NARRATIVA_SENCILLA si el texto es fácil (INFLESZ alto) o LITERATURA si no; y por defecto
 * DIVULGACION si es fácil y ENSAYO si no. Los umbrales van en una data class de configuración.
 */
object GenreHeuristic {
    fun suggest(
        body: String,
        tokens: List<Token>,
        metrics: TextMetrics,
    ): TextGenre = TODO("oleada 2")
}
