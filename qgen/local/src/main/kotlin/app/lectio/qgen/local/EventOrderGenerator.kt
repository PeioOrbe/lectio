package app.lectio.qgen.local

import app.lectio.core.model.QuestionType
import app.lectio.qgen.api.GeneratedQuestion

/**
 * **3. Orden de acontecimientos** (CAUSAL, docs/06 §3.1).
 *
 * Se extraen cuatro frases con marcador temporal o causal y se pide elegir **cuál de cuatro
 * órdenes es el correcto**: el real y tres permutaciones que intercambian dos frases contiguas.
 *
 * No se pide ordenarlas libremente, y la razón está en el documento: ordenar cuatro frases tiene
 * un azar de 1/24, que no encaja en la corrección por azar de docs/04 §7.1. Así el ítem cabe en el
 * mismo modelo de opción múltiple que los demás y su azar sigue siendo 1/k.
 *
 * Solo se genera si hay marcadores suficientes. Si no, **se omite el tipo** en vez de inventarlo.
 */
internal object EventOrderGenerator {

    /** Los marcadores que hacen que una frase sea un acontecimiento situado y no una descripción. */
    private val MARKERS = setOf(
        "primero", "después", "luego", "entonces", "más tarde", "al final", "finalmente",
        "porque", "así que", "por eso", "por tanto", "antes", "cuando", "mientras",
        "a continuación", "tras", "desde entonces", "al principio",
    )

    /** Las etiquetas con las que se nombran los acontecimientos en el enunciado. */
    private val LABELS = listOf("A", "B", "C", "D", "E", "F")

    private const val EVENTS = 4

    /** Un resumen más largo que esto no se puede comparar de un vistazo con los otros tres. */
    private const val SUMMARY_WORDS = 9

    fun generate(
        draft: Draft,
        count: Int,
    ): List<GeneratedQuestion> = draft.sentences
        .filter { hasMarker(draft, it) }
        .windowed(size = EVENTS, step = EVENTS, partialWindows = false)
        .mapNotNull { one(draft, it) }
        .take(count)

    private fun hasMarker(
        draft: Draft,
        sentence: Sentence,
    ): Boolean {
        val text = draft.textOf(sentence).lowercase()
        return MARKERS.any { text.contains(it) }
    }

    private fun one(
        draft: Draft,
        events: List<Sentence>,
    ): GeneratedQuestion? {
        // Se presentan desordenados, con un orden fijo por la semilla, y se pregunta por el real.
        val shown = events.shuffled(draft.random)
        val trueOrder = events.map { shown.indexOf(it) }
        val wrong = adjacentSwapsOf(trueOrder).shuffled(draft.random).take(draft.distractorCount)
        if (wrong.size < draft.distractorCount) return null

        val correct = render(trueOrder)
        val (options, correctIndex) = Distractors.arrange(correct, wrong.map(::render), draft.random)
        return GeneratedQuestion(
            type = QuestionType.CAUSAL,
            stem = stemOf(draft, shown),
            options = options,
            correctIndex = correctIndex,
            sourceCharStart = events.minOf { it.start },
            sourceCharEnd = events.maxOf { it.end },
        )
    }

    /**
     * Las permutaciones que intercambian **dos frases contiguas**, y solo esas. Una permutación
     * cualquiera se descarta de un vistazo; el intercambio de dos vecinas obliga a recordar el
     * orden, que es lo que se está midiendo.
     */
    private fun adjacentSwapsOf(order: List<Int>): List<List<Int>> = order.indices.drop(1).map { i ->
        order.toMutableList().also {
            it[i] = order[i - 1]
            it[i - 1] = order[i]
        }
    }

    private fun render(order: List<Int>): String = order.joinToString(" → ") { LABELS[it] }

    private fun stemOf(
        draft: Draft,
        shown: List<Sentence>,
    ): String = buildString {
        append("¿En qué orden ocurrieron estos hechos en el texto?")
        shown.forEachIndexed { i, sentence ->
            append('\n')
            append(LABELS[i])
            append(". ")
            append(summaryOf(draft, sentence))
        }
    }

    /** Las primeras palabras de la frase: lo justo para reconocerla sin volver a leerla entera. */
    private fun summaryOf(
        draft: Draft,
        sentence: Sentence,
    ): String {
        val words = draft.textOf(sentence).split(Regex("\\s+")).filter { it.isNotBlank() }
        val head = words.take(SUMMARY_WORDS).joinToString(" ")
        return if (words.size > SUMMARY_WORDS) "$head…" else head
    }
}
