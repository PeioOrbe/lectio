package app.lectio.tools.corpus

import app.lectio.core.model.QuestionType

/**
 * El filtro 2 de docs/06 §2.3: «¿se puede acertar por la forma de los distractores?». Todo lo de
 * aquí es heurístico y por eso **avisa**, no rompe: señala dónde mirar y deja la decisión a quien
 * revisa, que es lo que dice el documento.
 */
object FormRules {

    private val EXPLICIT_TYPES = setOf(QuestionType.LITERAL, QuestionType.DETAIL, QuestionType.RETENTION)

    private const val PERCENT = 100.0

    /**
     * Dos señales sobre las cuatro longitudes, con los números impresos siempre.
     *
     * La primera es la puerta de docs/06 §3.3 **en los dos sentidos**. El documento solo vigila que
     * la correcta no sea 1,6 veces la más larga; el piloto enseñó el caso inverso, una correcta
     * llamativamente corta, y se acierta igual de bien. El suelo de la opción más larga evita que la
     * razón signifique nada entre opciones de doce caracteres.
     *
     * La segunda es más fina: la correcta como extremo único de longitud. En el piloto disparó en
     * siete ítems y los siete tenían hallazgo.
     */
    fun optionLength(ctx: RuleContext): List<Finding> = ctx.all.flatMap { (_, q) ->
        val lengths = q.options.map { it.length }
        if (lengths.size < 2 || q.correctIndex !in lengths.indices) {
            emptyList()
        } else {
            listOfNotNull(
                ratioSignal(ctx.thresholds, q.id, lengths, q.correctIndex),
                extremeSignal(ctx.thresholds, q.id, lengths, q.correctIndex),
            )
        }
    }

    /** La puerta de docs/06 §3.3, en los dos sentidos y con suelo. */
    private fun ratioSignal(
        t: Thresholds,
        id: String,
        lengths: List<Int>,
        correctIndex: Int,
    ): Finding? {
        val correct = lengths[correctIndex]
        val otherMax = lengths.filterIndexed { i, _ -> i != correctIndex }.max()
        if (lengths.max() <= t.ratioMinLongest || correct == 0 || otherMax == 0) return null

        val ratio = maxOf(correct.toDouble() / otherMax, otherMax.toDouble() / correct)
        val severity = when {
            ratio >= t.ratioError -> Severity.WARNING
            ratio >= t.ratioWarn -> Severity.INFO
            else -> null
        }
        val sense = if (correct >= otherMax) "más larga" else "más corta"
        val printed = lengths.joinToString("/")
        return severity?.let {
            Finding(
                "OPTION_LENGTH",
                it,
                Scope.Item(id),
                "la correcta es $sense que las demás por un factor de ${Fmt.n(ratio)} (longitudes $printed)",
                measure = "${Fmt.n(ratio)} · $printed",
            )
        }
    }

    /** La correcta como extremo único de longitud: más fina que la razón, y la que más cazó. */
    private fun extremeSignal(
        t: Thresholds,
        id: String,
        lengths: List<Int>,
        correctIndex: Int,
    ): Finding? {
        val correct = lengths[correctIndex]
        val others = lengths.filterIndexed { i, _ -> i != correctIndex }
        val longest = correct == lengths.max()
        val margin = when {
            longest -> correct - others.max()
            correct == lengths.min() -> others.min() - correct
            else -> 0
        }
        if (lengths.count { it == correct } != 1 || margin < t.extremeChars) return null

        val printed = lengths.joinToString("/")
        return Finding(
            "OPTION_LENGTH",
            Severity.WARNING,
            Scope.Item(id),
            "la correcta es ${if (longest) "la más larga" else "la más corta"} de las cuatro por " +
                "${Fmt.count(margin, "carácter", "caracteres")} (longitudes $printed): se puede elegir " +
                "sin leer el texto",
            measure = "${if (longest) "+" else "-"}$margin · $printed",
        )
    }

    /**
     * Cuánto texto copia la respuesta correcta. Citar es legítimo en un `LITERAL` —para eso está—,
     * pero una `INFERENCE` o un `CAUSAL` que reproducen la frase del texto menos la raya de diálogo
     * no piden deducir nada: piden reconocer.
     */
    fun literalQuote(ctx: RuleContext): List<Finding> = ctx.scoring.mapNotNull { (_, q) ->
        val quote = Normalize.longestLiteralSubstring(ctx.correctOption(q), ctx.analysis.body)
        val limit = if (q.type in EXPLICIT_TYPES) ctx.thresholds.quoteExplicit else ctx.thresholds.quoteInferred
        if (quote < limit) {
            null
        } else {
            Finding(
                "LITERAL_QUOTE",
                Severity.WARNING,
                Scope.Item(q.id),
                "la respuesta copia ${Fmt.count(quote, "carácter seguido", "caracteres seguidos")} del texto, " +
                    "y el tipo ${q.type} pide deducir, no reconocer (límite $limit)",
                measure = "${Fmt.count(quote, "carácter", "caracteres")}",
            )
        }
    }

    /**
     * Una `RETENTION` mide que te acuerdes de algo de antes. Si la palabra que hay que recordar
     * vuelve a aparecer al final del texto, lo que mide es recencia: acaba de leerla.
     *
     * **Es la regla más frágil del catálogo**: su umbral sale de un hallazgo concreto del piloto, no
     * de una distribución con meseta.
     */
    fun retentionRecency(ctx: RuleContext): List<Finding> = ctx.scoring
        .filter { (_, q) -> q.type == QuestionType.RETENTION }
        .mapNotNull { (_, q) ->
            val body = ctx.analysis.body
            if (body.isEmpty()) return@mapNotNull null
            val tailStart = ((1.0 - ctx.thresholds.recencyTailPct) * body.length).toInt()
            val tail = Normalize.roots(
                Normalize.content(body.substring(tailStart)),
                ctx.thresholds.stemPrefixMatch,
            )
            val answer = Normalize.content(ctx.correctOption(q))
                .filter { it.length >= ctx.thresholds.recencyMinLetters }
            val echoed = answer.filter { Normalize.root(it, ctx.thresholds.stemPrefixMatch) in tail }
            if (echoed.isEmpty()) {
                null
            } else {
                // La búsqueda va sobre el cuerpo **normalizado**: `echoed` viene en minúsculas y
                // sin tildes, y buscarlo en el texto verbatim fallaba en cuanto la palabra llevaba
                // tilde o empezaba frase, con lo que el informe decía «al 100 %» siempre.
                val canonical = Normalize.canonical(body)
                val at = canonical.indexOf(
                    Normalize.root(echoed.first(), ctx.thresholds.stemPrefixMatch),
                    (canonical.length * (1.0 - ctx.thresholds.recencyTailPct)).toInt(),
                )
                val pct = if (at < 0 || canonical.isEmpty()) PERCENT else at * PERCENT / canonical.length
                Finding(
                    "RETENTION_RECENCY",
                    Severity.WARNING,
                    Scope.Item(q.id),
                    "«${echoed.first()}» vuelve a salir al final del texto (al ${Fmt.n(pct, 0)} %): el ítem " +
                        "mide recencia, no retención",
                    measure = "${Fmt.n(pct, 0)} %",
                )
            }
        }
}
