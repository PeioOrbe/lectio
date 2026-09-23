package app.lectio.engine.orp

import app.lectio.core.model.SplitMix64Random
import app.lectio.engine.tokenizer.Token

/**
 * Decide la letra ancla de cada unidad que se presenta (docs/04 §3.1):
 *
 * - Con el ORP apagado (estrategia 6, OFF), nada se ancla: la palabra se centra por su centro
 *   óptico y no hay marcador.
 * - Las cifras se centran siempre, sin letra marcada (docs/10 §46d), y los signos sueltos también.
 * - La estrategia A/B (5) alterna entre dos estrategias **por frase** (hueco G4): una frase entera
 *   se lee con la misma regla. Las frases van por pares y en cada par hay una de cada, en un
 *   orden que sortea [SplitMix64Random] con `abSeed`: así las dos quedan equilibradas en cualquier
 *   tramo y el reparto se puede reconstruir con la semilla guardada, con un generador del motor
 *   cuya secuencia no depende de la versión de Kotlin.
 */
class OrpResolver(
    private val config: OrpConfig,
    sentenceCount: Int,
) {
    private val isAb = config.strategyId == OrpStrategyId.AB
    private val single: OvpStrategy? = if (config.enabled &&
        !isAb
    ) {
        OvpStrategy.byId(config.strategyId, config)
    } else {
        null
    }
    private val armA: OvpStrategy? = abStrategy(config.abStrategyA)
    private val armB: OvpStrategy? = abStrategy(config.abStrategyB)

    /** Por frase: `true` si se lee con la estrategia B del A/B. */
    private val usesB: BooleanArray = BooleanArray(sentenceCount).also { arms ->
        if (armA == null) return@also
        val random = SplitMix64Random(config.abSeed)
        for (pair in 0 until (sentenceCount + 1) / 2) {
            val bFirst = random.nextBoolean()
            arms[2 * pair] = bFirst
            if (2 * pair + 1 < sentenceCount) arms[2 * pair + 1] = !bFirst
        }
    }

    /**
     * Índice, dentro de [word] (desnuda, sin signos iniciales), de la letra que va sobre el ancla;
     * [CENTERED] si la unidad se centra. [sentence] es el índice de la frase ([sentenceIndices]).
     */
    fun anchorIndex(
        word: String,
        kind: Token.Kind,
        sentence: Int,
    ): Int {
        val strategy = if (kind == Token.Kind.WORD) strategyFor(sentence) else null
        return strategy?.anchorIndex(word) ?: CENTERED
    }

    /**
     * El id de la estrategia con que se lee la frase [sentence] (para `presentation_sample`):
     * con A/B, la del brazo que le tocó; null con el ORP apagado.
     */
    fun strategyIdFor(sentence: Int): String? = when {
        !config.enabled -> null
        !isAb -> config.strategyId
        usesB[sentence] -> config.abStrategyB
        else -> config.abStrategyA
    }

    /** Con la estrategia A/B, el brazo de la frase [sentence]: 0 para A, 1 para B. Sin A/B, -1. */
    fun arm(sentence: Int): Int = when {
        armA == null -> -1
        usesB[sentence] -> 1
        else -> 0
    }

    private fun strategyFor(sentence: Int): OvpStrategy? = single ?: if (arm(sentence) == 1) armB else armA

    private fun abStrategy(id: String): OvpStrategy? = if (config.enabled &&
        isAb
    ) {
        OvpStrategy.byId(id, config)
    } else {
        null
    }

    companion object {
        /** La unidad no tiene letra ancla: se centra. */
        const val CENTERED = -1

        /**
         * El índice del ancla en el texto que se muestra, que lleva delante los signos de apertura
         * del token (`¿`, `«`, la raya). [anchorIndex] cuenta sobre la palabra desnuda (docs/10
         * §45b), sin signos delante ni detrás; olvidar este desplazamiento correría el ancla un
         * glifo en cada pregunta o diálogo. [CENTERED] se queda como está.
         */
        fun displayIndex(
            leadingPunct: String,
            coreIndex: Int,
        ): Int = if (coreIndex == CENTERED) CENTERED else leadingPunct.length + coreIndex

        /** Índice de frase de cada token: 0 para la primera, y sube en cada comienzo de frase. */
        fun sentenceIndices(tokens: List<Token>): IntArray {
            var sentence = -1
            return IntArray(tokens.size) { i ->
                if (tokens[i].isSentenceStart || sentence < 0) sentence++
                sentence
            }
        }
    }
}
