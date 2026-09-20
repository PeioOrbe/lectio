package app.lectio.qgen.local

import app.lectio.qgen.api.QuestionQualityGate
import kotlin.math.abs
import kotlin.random.Random

/**
 * La elección de distractores, que es donde se decide si un ítem mide comprensión o forma.
 *
 * docs/06 §3.1 lo dice del cloze y vale para los cuatro tipos que sortean opciones: los
 * distractores se toman **del mismo texto o de la misma clase de frecuencia, con longitud
 * parecida**. Si no, el distractor canta y el ítem se responde sin haber leído.
 *
 * Aquí «clase de frecuencia» se resuelve con lo que hay sin diccionario de sinónimos: la rareza
 * que ya marca el tokenizador (`Token.isRare`, las 50.000 formas de docs/04 §5.2) y la longitud.
 * Es menos de lo que haría un LLM, y por eso este generador es calidad C.
 */
object Distractors {

    /**
     * Margen de longitud admitido, más estrecho que el 1,60 de la puerta de calidad
     * ([QuestionQualityGate.LENGTH_RATIO]) **a propósito**: la puerta es el mínimo que se tolera
     * en un ítem ya escrito, y elegir justo en el borde dejaría pasar conjuntos que la puerta no
     * rechaza pero que un lector atento resuelve por la forma.
     */
    const val LENGTH_RATIO = 1.35

    /**
     * Elige [count] distractores para [correct] de entre [pool], sin repetir y sin incluir la
     * correcta. Devuelve menos de los pedidos si el texto no da para más: quien llama decide si
     * eso descarta el ítem, porque un ítem con tres opciones tiene otro azar.
     *
     * El orden del resultado es determinista para una [random] dada.
     */
    fun choose(
        correct: String,
        pool: Collection<String>,
        count: Int,
        random: Random,
        sameRarity: (String) -> Boolean = { true },
    ): List<String> {
        val target = correct.trim()
        val candidates = pool
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(target, ignoreCase = true) }
            .distinctBy { it.lowercase() }

        // Primero los que además comparten clase de frecuencia; si no llegan, se afloja a solo
        // longitud, y se dice aflojando y no cambiando el criterio de longitud, que es el que
        // delata el ítem a simple vista.
        val byLength = candidates.filter { fitsLength(target, it) }
        val preferred = byLength.filter(sameRarity)
        val chosen = LinkedHashSet<String>()
        chosen += preferred.shuffled(random).take(count)
        if (chosen.size < count) chosen += byLength.shuffled(random).take(count - chosen.size)
        return chosen.toList()
    }

    /**
     * Coloca la correcta entre sus distractores en una posición sorteada. **No se coloca siempre
     * la primera ni se ordena alfabéticamente**: las dos cosas se aprenden en tres sesiones, y a
     * partir de ahí el porcentaje mide memoria del generador, no comprensión.
     */
    fun arrange(
        correct: String,
        distractors: List<String>,
        random: Random,
    ): Pair<List<String>, Int> {
        val options = (distractors + correct).shuffled(random)
        return options to options.indexOf(correct)
    }

    /** La longitud de [candidate] está dentro del margen de la de [target], en los dos sentidos. */
    fun fitsLength(
        target: String,
        candidate: String,
    ): Boolean {
        val a = target.length
        val b = candidate.length
        if (a == 0 || b == 0) return false

        // Entre palabras cortas la razón no dice nada: «mar» y «sal» difieren un 0 %, «mar» y
        // «playa» un 67 %, y las dos parejas son igual de razonables.
        val closeEnough = abs(a - b) <= SHORT_WORD_SLACK
        val ratio = if (a > b) a.toDouble() / b else b.toDouble() / a
        return closeEnough || ratio <= LENGTH_RATIO
    }

    /** Diferencia de caracteres por debajo de la cual la razón de longitudes no significa nada. */
    private const val SHORT_WORD_SLACK = 2
}
