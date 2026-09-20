package app.lectio.tools.corpus.report

import app.lectio.core.model.corpus.CorpusText

/**
 * La hoja de tapado: el filtro 1 de docs/06 §2.3 hecho de verdad.
 *
 * El filtro pregunta si un ítem se puede responder **sin leer el texto**, y el JSON hace eso
 * imposible: enseña `correctIndex` tres líneas más abajo del enunciado. Esta hoja imprime enunciado
 * y opciones sin el texto, sin marcar la correcta y en otro orden, para que la persona que revisa
 * pueda intentar responder a ciegas y saber si acierta.
 *
 * La permutación es **determinista a partir de (semilla, identificador del ítem)**: nada de
 * aleatoriedad sin semilla (CLAUDE.md), la semilla va impresa en la cabecera, y con ella se puede
 * pedir después la corrección.
 *
 * Lo que esta hoja **no** hace es decidir. El resultado de responder a ciegas lo escribe una persona
 * en `answerableWithoutText`; ni esta clase ni ninguna otra lo calculan.
 */
object BlindSheet {

    /** El orden en que se imprimen las opciones de un ítem: posición de la hoja → índice original. */
    fun permutation(
        questionId: String,
        seed: Long,
        options: Int,
    ): List<Int> {
        var state = seed xor questionId.hashCode().toLong() * MIX
        val indices = (0 until options).toMutableList()
        // Fisher-Yates con un generador congruencial propio: no depende de la implementación de
        // Random de la JVM, así que la misma semilla da la misma hoja en cualquier máquina.
        for (i in indices.indices.reversed()) {
            state = state * MULTIPLIER + INCREMENT
            val j = ((state ushr SHIFT).toInt() and Int.MAX_VALUE) % (i + 1)
            val tmp = indices[i]
            indices[i] = indices[j]
            indices[j] = tmp
        }
        return indices
    }

    /** De una letra de la hoja (1..n) al índice original de la opción. */
    fun invert(
        questionId: String,
        seed: Long,
        options: Int,
        sheetPosition: Int,
    ): Int = permutation(questionId, seed, options)[sheetPosition - 1]

    fun render(
        doc: CorpusText,
        seed: Long,
        showKeys: Boolean,
    ): String = buildString {
        appendLine("hoja de tapado · ${doc.id} · semilla $seed")
        appendLine("responde sin abrir el texto. Si aciertas, el ítem mide conocimiento previo (docs/06 §2.3)")
        appendLine()
        doc.questionSets.forEach { set ->
            appendLine("── variante ${set.variant} ──")
            set.questions.forEach { q ->
                appendLine("${q.id}${if (q.trap) "  (trampa)" else ""}")
                appendLine("  ${q.stem}")
                permutation(q.id, seed, q.options.size).forEachIndexed { position, original ->
                    appendLine("   ${position + 1}) ${q.options[original]}")
                }
                appendLine()
            }
        }
        if (showKeys) {
            appendLine("── correcciones (semilla $seed) ──")
            doc.questionSets.forEach { set ->
                set.questions.forEach { q ->
                    val position = permutation(q.id, seed, q.options.size).indexOf(q.correctIndex) + 1
                    appendLine("${q.id}: $position")
                }
            }
        }
        append("el resultado lo escribes tú en answerableWithoutText: aquí no se decide nada")
    }

    /** La proporción áurea en 64 bits, el mezclador de SplitMix64. */
    private const val MIX = -0x61C8864680B583EBL
    private const val MULTIPLIER = 6364136223846793005L
    private const val INCREMENT = 1442695040888963407L
    private const val SHIFT = 33
}
