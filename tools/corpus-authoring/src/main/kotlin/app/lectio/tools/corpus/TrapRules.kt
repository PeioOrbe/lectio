package app.lectio.tools.corpus

/**
 * La pregunta trampa (docs/06 §3.1, punto 6). No mide comprensión: mide si el usuario está
 * adivinando, y por eso queda fuera del porcentaje y sale aparte en el resumen.
 *
 * Es también el ítem que más fácil sale mal, y el piloto lo demostró: de sus cinco ítems para
 * descartar, **dos eran trampas cuya respuesta correcta era falsa**. Las dos decían que el texto no
 * hablaba de alguien de quien el texto sí hablaba, y las dos citaban, en su `sourceChar`, justo la
 * frase que las desmentía. De ahí las dos reglas de aquí.
 */
object TrapRules {

    private val NONE_OF = Regex("""\b(ningun[ao]|tod[ao]s)\s+(de\s+)?l[ao]s\s+(anteriores|tres|opciones)""")

    /** Una trampa con evidencia es una contradicción por construcción (docs/06 §2.2). */
    fun trapEvidence(ctx: RuleContext): List<Finding> = ctx.traps.mapNotNull { (_, q) ->
        if (q.sourceCharStart == null && q.sourceCharEnd == null) {
            null
        } else {
            Finding(
                "TRAP_EVIDENCE",
                Severity.ERROR,
                Scope.Item(q.id),
                "una trampa no puede citar el texto: su respuesta correcta es que eso no aparecía. En el " +
                    "piloto, dos de estas citas apuntaban justo a la frase que desmentía su propia respuesta",
                measure = "${q.sourceCharStart}..${q.sourceCharEnd}",
            )
        }
    }

    /**
     * Lo que afirma la respuesta correcta de una trampa no puede estar en el texto. Se descuenta el
     * vocabulario con el que la trampa habla del texto ([Normalize.META_WORDS]); lo que queda son
     * las palabras que dicen de qué habla, y ninguna puede aparecer.
     */
    fun trapLexicon(ctx: RuleContext): List<Finding> {
        val bodyRoots = Normalize.roots(
            Normalize.content(ctx.analysis.body),
            ctx.thresholds.stemPrefixMatch,
        )
        // El descuento va por **raiz**, no por palabra entera: la lista trae «ninguna» y el corpus
        // escribe «ningun», que es la misma palabra y comparte raiz con el «ningun» del texto. Con
        // la comparacion literal, la regla disparaba sobre su propio vocabulario metalinguistico.
        val meta = Normalize.roots(Normalize.META_WORDS.toList(), ctx.thresholds.stemPrefixMatch)
        return ctx.traps.mapNotNull { (_, q) ->
            val claimed = Normalize.content(ctx.correctOption(q))
                .filterNot { Normalize.root(it, ctx.thresholds.stemPrefixMatch) in meta }
            val present = claimed.filter { Normalize.root(it, ctx.thresholds.stemPrefixMatch) in bodyRoots }
            if (present.isEmpty()) {
                null
            } else {
                Finding(
                    "TRAP_LEXICON",
                    Severity.ERROR,
                    Scope.Item(q.id),
                    "la trampa dice que el texto no hablaba de esto, y el texto sí lo nombra: " +
                        present.joinToString(", ") + ". La respuesta declarada es falsa, y castiga justo al " +
                        "lector que se acordaba",
                    measure = present.joinToString(", "),
                )
            }
        }
    }

    /** «Ninguna de las anteriores» solo vale en la trampa (docs/06 §2.3, filtro 2). */
    fun optionNoneOf(ctx: RuleContext): List<Finding> = ctx.all.flatMap { (_, q) ->
        q.options.filter { NONE_OF.containsMatchIn(Normalize.canonical(it)) }.map { option ->
            if (q.trap) {
                Finding(
                    "OPTION_NONE_OF",
                    Severity.INFO,
                    Scope.Item(q.id),
                    "la trampa usa la fórmula «ninguna de las tres», que es la que le corresponde",
                )
            } else {
                Finding(
                    "OPTION_NONE_OF",
                    Severity.ERROR,
                    Scope.Item(q.id),
                    "«$option» en un ítem que no es trampa: el filtro 2 del §2.3 lo excluye",
                )
            }
        }
    }
}
