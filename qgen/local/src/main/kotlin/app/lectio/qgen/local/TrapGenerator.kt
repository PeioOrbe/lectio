package app.lectio.qgen.local

import app.lectio.core.model.QuestionType
import app.lectio.engine.tokenizer.Token
import app.lectio.qgen.api.GeneratedQuestion

/**
 * **6. Pregunta trampa** (control, docs/06 §3.1 punto 6).
 *
 * Tres afirmaciones plausibles **inventadas con el vocabulario del texto** y una cuarta opción que
 * dice que ninguna aparecía. La correcta es la cuarta. No mide comprensión: mide si el lector está
 * adivinando. Si acierta las de contenido y falla la trampa de forma sistemática, está
 * reconociendo vocabulario, no entendiendo.
 *
 * Queda fuera del porcentaje, ni en el numerador ni en el denominador, y sale como aviso en el
 * resumen.
 *
 * **Limitación conocida, la misma que en el corpus escrito a mano.** La cuarta opción se reconoce
 * *por su forma*: quien aprenda que en cada bloque hay un ítem cuya respuesta es «nada de esto»
 * lo acertará siempre sin leer, y a partir de ahí la trampa deja de medir. Se mitiga sorteando su
 * posición —no está siempre la última— pero no se resuelve. Mientras no se resuelva, el aviso
 * dice que la trampa **se falló**, que sigue siendo informativo, y no que se acertó, que no lo es.
 */
internal object TrapGenerator {

    const val STEM = "¿Cuál de estas afirmaciones aparecía en el fragmento que acabas de leer?"

    /** La respuesta correcta. Se escribe sin «de las anteriores»: su posición se sortea. */
    const val NONE_OF_THEM = "Nada de esto aparecía en el texto"

    /** Con menos vocabulario propio, las afirmaciones inventadas se repiten entre sí. */
    private const val MIN_VOCABULARY = 12

    /**
     * Moldes de afirmación. Son deliberadamente vagos: una afirmación inventada tiene que sonar a
     * algo que el texto podría haber dicho, no a algo que contradiga lo que dijo, porque entonces
     * se descarta razonando y la trampa mediría comprensión en vez de adivinación.
     */
    private val TEMPLATES: List<(String, String) -> String> = listOf(
        { a, b -> "Que $a tenía relación con $b" },
        { a, b -> "Que $a aparecía junto a $b" },
        { a, b -> "Que $a se explicaba a partir de $b" },
        { a, b -> "Que $a precedía a $b" },
        { a, b -> "Que $a dependía de $b" },
    )

    fun generate(draft: Draft): GeneratedQuestion? {
        val perSentence = draft.sentences.map { sentence ->
            sentence.tokens
                .filter { it.kind == Token.Kind.WORD && !it.isFunctionWord && it.length >= MIN_WORD_LENGTH }
                .map { draft.coreOf(it).lowercase() }
                .toSet()
        }
        val vocabulary = perSentence.flatten().distinct()
        val invented = if (vocabulary.size < MIN_VOCABULARY) {
            emptyList()
        } else {
            inventionsOf(draft, vocabulary, perSentence)
        }
        if (invented.size < draft.distractorCount) return null

        val (options, correctIndex) = Distractors.arrange(NONE_OF_THEM, invented, draft.random)
        return GeneratedQuestion(
            type = QuestionType.LITERAL,
            stem = STEM,
            options = options,
            correctIndex = correctIndex,
            // La trampa no señala ningún sitio del texto: su respuesta es que no está en ninguno.
            sourceCharStart = null,
            sourceCharEnd = null,
            isTrap = true,
        )
    }

    /**
     * Combina pares de palabras del texto en afirmaciones que el texto no hizo. Se exige que las
     * dos palabras **no estén en la misma frase**: si lo están, la afirmación puede resultar
     * verdadera por casualidad, y entonces la trampa castigaría a quien leyó bien.
     */
    private fun inventionsOf(
        draft: Draft,
        vocabulary: List<String>,
        perSentence: List<Set<String>>,
    ): List<String> {
        val shuffled = vocabulary.shuffled(draft.random)
        val templates = TEMPLATES.shuffled(draft.random)
        val pairs = shuffled.chunked(2)
            .filter { it.size == 2 }
            .filterNot { (a, b) -> perSentence.any { a in it && b in it } }

        return pairs
            .mapIndexed { i, (a, b) -> templates[i % templates.size](a, b) }
            // Y de longitud parecida a la correcta: si no, la cuarta opción destaca también por
            // su forma y no solo por lo que dice, y la puerta de calidad tiraría el ítem entero.
            .filter { Distractors.fitsLength(NONE_OF_THEM, it) }
            .distinct()
            .take(draft.distractorCount)
    }

    private const val MIN_WORD_LENGTH = 4
}
