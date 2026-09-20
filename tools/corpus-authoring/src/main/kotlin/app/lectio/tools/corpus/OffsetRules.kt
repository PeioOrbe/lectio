package app.lectio.tools.corpus

import app.lectio.core.model.QuestionType
import app.lectio.core.model.corpus.CorpusQuestion

/**
 * Los tramos que cita cada ítem. Un offset mal puesto no se ve leyendo el JSON —son dos números— y
 * se ve enseguida en cuanto se imprime el fragmento al que apunta.
 */
object OffsetRules {

    /** Los tipos que preguntan por algo explícito: si la respuesta no está en su tramo, el tramo está mal. */
    private val EXPLICIT = setOf(
        QuestionType.LITERAL,
        QuestionType.DETAIL,
        QuestionType.RETENTION,
        QuestionType.CAUSAL,
    )

    /** `MAIN_IDEA` puede no citar: la idea central no está en ninguna frase suelta. */
    private val OPTIONAL_RANGE = setOf(QuestionType.MAIN_IDEA)

    private const val FIRST_THIRD = 1.0 / 3.0

    private const val PERCENT = 100.0

    /** Cuanto se ensena del tramo en el mensaje: lo justo para reconocerlo. */
    private const val PREVIEW = 40
    private const val FRAGMENT_PREVIEW = 60

    fun offsetForm(ctx: RuleContext): List<Finding> = ctx.scoring.flatMap { (_, q) ->
        val scope = Scope.Item(q.id)
        val out = mutableListOf<Finding>()
        val start = q.sourceCharStart
        val end = q.sourceCharEnd

        when {
            (start == null) != (end == null) ->
                out += Finding(
                    "OFFSET_FORM",
                    Severity.ERROR,
                    scope,
                    "sourceCharStart y sourceCharEnd van los dos o ninguno",
                )

            start == null && q.type !in OPTIONAL_RANGE ->
                out += Finding(
                    "OFFSET_FORM",
                    Severity.ERROR,
                    scope,
                    "un ítem de tipo ${q.type} tiene que decir dónde está la respuesta",
                )

            start != null && end != null -> out += shape(ctx, q, start, end)
        }
        out
    }

    private fun shape(
        ctx: RuleContext,
        q: CorpusQuestion,
        start: Int,
        end: Int,
    ): List<Finding> {
        val scope = Scope.Item(q.id)
        val body = ctx.analysis.body
        val out = mutableListOf<Finding>()
        if (start < 0 || end > body.length || start >= end) {
            out += Finding(
                "OFFSET_FORM",
                Severity.ERROR,
                scope,
                "el tramo $start..$end se sale del texto, que tiene ${body.length} caracteres",
            )
            return out
        }
        // La regla que apetece —«start coincide con el principio de una palabra»— marcaría la mayoría
        // de los tramos buenos: Token.start delimita el núcleo, y un tramo legítimo suele incluir el
        // signo de cierre y a veces empieza en la raya de diálogo, que va antes. La comprobable es la
        // negativa: ninguna palabra queda partida.
        if (ctx.analysis.splitsWord(start) || ctx.analysis.splitsWord(end)) {
            out += Finding(
                "OFFSET_FORM",
                Severity.ERROR,
                scope,
                "el tramo parte una palabra: «${body.substring(start, end).take(PREVIEW)}…»",
                measure = "$start..$end",
            )
        }
        if (body[start].isWhitespace() || body[end - 1].isWhitespace()) {
            out += Finding("OFFSET_FORM", Severity.ERROR, scope, "el tramo empieza o acaba en un espacio")
        }
        return out
    }

    /**
     * Qué parte de la respuesta correcta está de verdad en el tramo citado. En los tipos explícitos,
     * una cobertura de cero significa que el tramo no respalda la respuesta: o la cita está mal o la
     * respuesta no sale del texto.
     *
     * `INFERENCE` y `MAIN_IDEA` quedan exentos y solo se imprimen: una inferencia buena **no** repite
     * las palabras del texto, y en el piloto el único ítem con cobertura cero de ese tipo es uno que
     * el informe humano elogia.
     */
    fun offsetCoverage(ctx: RuleContext): List<Finding> = ctx.scoring.mapNotNull { (_, q) ->
        val range = ctx.rangeOf(q) ?: return@mapNotNull null
        val coverage = coverageOf(ctx, ctx.correctOption(q), range)
        val measure = Fmt.n(coverage)
        when {
            q.type in EXPLICIT && coverage == 0.0 -> Finding(
                "OFFSET_COVERAGE",
                Severity.ERROR,
                Scope.Item(q.id),
                "ninguna palabra de la respuesta está en el tramo citado: " +
                    "«${ctx.analysis.fragment(range.first, range.last + 1).take(FRAGMENT_PREVIEW)}…»",
                measure = measure,
            )
            else -> Finding(
                "OFFSET_COVERAGE",
                Severity.INFO,
                Scope.Item(q.id),
                "cobertura de la respuesta en su tramo",
                measure = measure,
            )
        }
    }

    /** Proporción de las raíces de contenido de [answer] que aparecen en el tramo. */
    fun coverageOf(
        ctx: RuleContext,
        answer: String,
        range: IntRange,
    ): Double {
        val fragment = ctx.analysis.fragment(range.first, range.last + 1)
        val answerRoots = Normalize.roots(Normalize.content(answer), ctx.thresholds.stemPrefixMatch)
        if (answerRoots.isEmpty()) return 0.0
        val fragmentRoots = Normalize.roots(Normalize.content(fragment), ctx.thresholds.stemPrefixMatch)
        return answerRoots.count { it in fragmentRoots }.toDouble() / answerRoots.size
    }

    /**
     * Una `RETENTION` pregunta por lo que se leyó al principio: su tramo cae entero en el primer
     * tercio (docs/06 §6, «información de antes en el texto»).
     */
    fun retentionThird(ctx: RuleContext): List<Finding> = ctx.scoring
        .filter { (_, q) -> q.type == QuestionType.RETENTION }
        .mapNotNull { (_, q) ->
            val range = ctx.rangeOf(q) ?: return@mapNotNull null
            val endPct = ctx.analysis.positionOf(range.last + 1)
            if (endPct <= FIRST_THIRD) {
                null
            } else {
                Finding(
                    "RETENTION_THIRD",
                    Severity.ERROR,
                    Scope.Item(q.id),
                    "el dato que pregunta está al ${Fmt.pct(endPct)} del texto: una RETENTION pregunta por " +
                        "el primer tercio",
                    measure = Fmt.pct(endPct),
                )
            }
        }

    /**
     * Dónde caen las evidencias de cada variante. No tiene umbral: imprime los números con los que
     * se ve de un vistazo que media variante mide un solo párrafo, que es un hallazgo real del
     * piloto y para el que inventar un umbral habría sido peor que enseñar el dato.
     */
    fun rangeSpread(ctx: RuleContext): List<Finding> = ctx.doc.questionSets.map { set ->
        val ranges = set.questions.filterNot { it.trap }.mapNotNull { ctx.rangeOf(it) }
        val paragraphs = ranges.map { ctx.analysis.paragraphOf(it.first) }.distinct().sorted()
        val covered = ranges.sumOf { it.last - it.first + 1 }
        val pct = if (ctx.analysis.body.isEmpty()) 0.0 else covered * PERCENT / ctx.analysis.body.length
        Finding(
            "RANGE_SPREAD",
            Severity.INFO,
            Scope.Set(ctx.doc.id, set.variant),
            "${Fmt.count(ranges.size, "tramo", "tramos")} en " +
                "${Fmt.count(paragraphs.size, "párrafo", "párrafos")} ($paragraphs), " +
                "${Fmt.pctOf100(pct)} del texto",
            measure = "${Fmt.count(ranges.size, "tramo", "tramos")} · " +
                "${Fmt.count(paragraphs.size, "párrafo", "párrafos")} · ${Fmt.pctOf100(pct)}",
        )
    }
}
