package app.lectio.qgen.local

import app.lectio.core.model.QuestionType
import app.lectio.engine.tokenizer.Token
import app.lectio.qgen.api.GeneratedQuestion

/**
 * **4. Detección de detalle con señuelo semántico** (DETAIL, docs/06 §3.1).
 *
 * *«¿Cuál de estos aparecía en el texto?»* con una entidad real y tres señuelos **del mismo tipo
 * semántico**: personas con personas, cifras con cifras del mismo orden de magnitud, lugares con
 * lugares. Un señuelo de tipo distinto lo delata sin haber leído nada.
 *
 * Sin reconocimiento de entidades, «mismo tipo» se resuelve con lo que se puede saber a máquina:
 *
 *  - **Cifras**: los señuelos se fabrican perturbando dígitos, así que conservan el orden de
 *    magnitud y el formato, y se descarta el que resulte ser otro número del propio texto.
 *  - **Nombres propios**: los señuelos salen del **mismo documento fuera de este trozo**
 *    ([Draft.outsideNames]). Son del mismo registro y del mismo mundo que el real —el mismo autor
 *    los escribió— y aun así no aparecían en lo que se acaba de leer, que es lo que se pregunta.
 *
 * Cuando el trozo no tiene ni cifras ni nombres propios, el tipo se omite.
 */
internal object DecoyDetailGenerator {

    const val STEM_ENTITY = "¿Cuál de estos nombres aparecía en el fragmento que acabas de leer?"
    const val STEM_NUMBER = "¿Cuál de estas cifras aparecía en el fragmento que acabas de leer?"

    private const val MIN_NAME_LENGTH = 4

    private val DIGITS = ('0'..'9').toList()

    fun generate(
        draft: Draft,
        count: Int,
    ): List<GeneratedQuestion> = (byName(draft) + byNumber(draft))
        .shuffled(draft.random)
        .take(count)

    private fun byName(draft: Draft): List<GeneratedQuestion> = draft.sentences
        .flatMap { it.tokens }
        .filter { it.kind == Token.Kind.WORD && !it.isSentenceStart && it.length >= MIN_NAME_LENGTH }
        .filter { draft.source[it.start].isUpperCase() }
        .shuffled(draft.random)
        .mapNotNull { token ->
            val decoys = Distractors.choose(
                correct = draft.coreOf(token),
                pool = draft.outsideNames,
                count = draft.distractorCount,
                random = draft.random,
            )
            itemOf(draft, token, STEM_ENTITY, decoys)
        }

    private fun byNumber(draft: Draft): List<GeneratedQuestion> {
        val numbers = draft.sentences.flatMap { it.tokens }.filter { it.kind == Token.Kind.NUMBER }
        // Las cifras que SÍ están en el texto. Sin esto, en un listado de «elemento 37» los tres
        // señuelos de 37 son 31, 34 y 39, que también estaban, y el ítem tendría cuatro respuestas
        // correctas. Lo encontró el test del listado, no la lectura del código.
        val present = numbers.map { draft.coreOf(it) }.toSet()

        return numbers.shuffled(draft.random).mapNotNull { token ->
            itemOf(draft, token, STEM_NUMBER, perturbationsOf(draft, draft.coreOf(token), present))
        }
    }

    private fun itemOf(
        draft: Draft,
        token: Token,
        stem: String,
        decoys: List<String>,
    ): GeneratedQuestion? {
        if (decoys.size < draft.distractorCount) return null

        val (options, correctIndex) = Distractors.arrange(draft.coreOf(token), decoys, draft.random)
        return GeneratedQuestion(
            type = QuestionType.DETAIL,
            stem = stem,
            options = options,
            correctIndex = correctIndex,
            sourceCharStart = token.start,
            sourceCharEnd = token.end,
        )
    }

    /**
     * Señuelos de una cifra: se cambia **un solo dígito y nunca el primero**, para que el orden de
     * magnitud y el número de cifras se conserven. «1.987» da «1.887», no «45».
     *
     * [present] son las cifras que sí están en el texto, y se descartan: una perturbación que
     * resulta ser otro número del propio texto no es un señuelo, es una segunda respuesta buena.
     */
    private fun perturbationsOf(
        draft: Draft,
        number: String,
        present: Set<String>,
    ): List<String> = number.indices
        .filter { number[it].isDigit() }
        .drop(1)
        // Barrido determinista y acotado: cada posición con cada dígito, en orden sorteado.
        .flatMap { at -> DIGITS.map { at to it } }
        .shuffled(draft.random)
        .filterNot { (at, digit) -> digit == number[at] }
        .map { (at, digit) -> StringBuilder(number).also { it[at] = digit }.toString() }
        .filterNot { it in present }
        .distinct()
        .take(draft.distractorCount)
}
