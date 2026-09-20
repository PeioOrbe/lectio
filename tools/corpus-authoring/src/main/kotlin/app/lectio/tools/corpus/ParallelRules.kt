package app.lectio.tools.corpus

import app.lectio.core.model.QuestionType
import app.lectio.core.model.corpus.CorpusQuestion

/**
 * Lo que hace que dos conjuntos del mismo texto sean **dos medidas** y no una repetida.
 *
 * Es la parte que el piloto enseñó que faltaba: sus ítems estaban escritos tipo a tipo, pero nadie
 * había comprobado la distancia entre las evidencias que usaban, y media variante acabó midiendo un
 * solo párrafo. Responder un conjunto entrenaba el otro.
 */
object ParallelRules {

    private val OWN_RULE = setOf(QuestionType.MAIN_IDEA)

    fun rangeOverlap(ctx: RuleContext): List<Finding> {
        val items = ctx.scoring
            .filterNot { (_, q) -> q.type in OWN_RULE }
            .mapNotNull { (set, q) -> ctx.rangeOf(q)?.let { Triple(set, q, it) } }
        return pairs(items).mapNotNull { (a, b) ->
            val (setA, qa, ra) = a
            val (setB, qb, rb) = b
            val where = if (setA.variant == setB.variant) "dentro de ${setA.variant}" else "entre variantes"
            when {
                ra == rb -> overlapFinding(qa, qb, Severity.ERROR, "citan el tramo idéntico", "$where · ${span(ra)}")
                ra.contains(rb) || rb.contains(ra) -> overlapFinding(
                    qa,
                    qb,
                    Severity.ERROR,
                    "un tramo está dentro del otro",
                    "$where · ${span(ra)} ⊃⊂ ${span(rb)}",
                )
                ra.overlaps(rb) ->
                    overlapFinding(qa, qb, Severity.ERROR, "los tramos se pisan", "$where · ${span(ra)} × ${span(rb)}")
                else -> adjacency(ctx, Pairing(qa, qb, ra, rb, where))
            }
        }
    }

    /** Dos ítems que citan el texto, y de qué conjuntos vienen. */
    private data class Pairing(
        val qa: CorpusQuestion,
        val qb: CorpusQuestion,
        val ra: IntRange,
        val rb: IntRange,
        val where: String,
    )

    /**
     * Dos evidencias seguidas sin una frase entera en medio miden lo mismo aunque no compartan ni un
     * carácter. El criterio es **una frase completa**, no un número de palabras: con quince palabras
     * de separación entrarían pares que el informe humano no señala, y una frase entera caza los once
     * que sí señala. Es un aviso y no un error porque lo que hay detrás es un juicio.
     */
    private fun adjacency(
        ctx: RuleContext,
        pair: Pairing,
    ): Finding? {
        // Un hueco vacío —dos tramos pegados, sin un solo carácter entre ellos— es el máximo de
        // «miden lo mismo», y es literalmente lo que pedía el informe del piloto: que ningún rango
        // de B «solape ni linde» con uno de A. Tratarlo como «no hay nada que decir» dejaba callado
        // el caso peor, y con un carácter de separación sí avisaba.
        val gap = (minOf(pair.ra.last, pair.rb.last) + 1)..(maxOf(pair.ra.first, pair.rb.first) - 1)
        return when {
            ctx.analysis.fullSentencesIn(gap) > 0 -> null
            else -> overlapFinding(
                pair.qa,
                pair.qb,
                Severity.WARNING,
                "no hay ninguna frase entera entre los dos tramos " +
                    "(${Fmt.count(ctx.analysis.wordsIn(gap), "palabra", "palabras")} de hueco): " +
                    "miden lo mismo",
                "${pair.where} · hueco de ${Fmt.count(gap.last - gap.first + 1, "carácter", "caracteres")}",
            )
        }
    }

    private fun overlapFinding(
        a: CorpusQuestion,
        b: CorpusQuestion,
        severity: Severity,
        why: String,
        measure: String,
    ) = Finding(
        "RANGE_OVERLAP",
        severity,
        Scope.Item(a.id),
        "$why, con «${b.id}»",
        measure = measure,
    )

    /**
     * Los dos `MAIN_IDEA` de un texto citando lo mismo es el caso que el piloto tenía carácter a
     * carácter, y es el tipo de más peso (1,5): responder uno entrena el otro justo donde más cuesta.
     */
    fun mainIdeaRange(ctx: RuleContext): List<Finding> {
        val items = ctx.scoring
            .filter { (_, q) -> q.type == QuestionType.MAIN_IDEA }
            .mapNotNull { (set, q) -> ctx.rangeOf(q)?.let { Triple(set, q, it) } }
        return pairs(items).mapNotNull { (a, b) ->
            val (_, qa, ra) = a
            val (_, qb, rb) = b
            when {
                ra == rb -> Finding(
                    "MAIN_IDEA_RANGE",
                    Severity.ERROR,
                    Scope.Item(qa.id),
                    "cita el mismo tramo que «${qb.id}», carácter a carácter. Es el tipo de más peso: " +
                        "responder uno entrena el otro",
                    measure = span(ra),
                )
                ra.contains(rb) || rb.contains(ra) -> Finding(
                    "MAIN_IDEA_RANGE",
                    Severity.WARNING,
                    Scope.Item(qa.id),
                    "su tramo y el de «${qb.id}» están uno dentro del otro",
                    measure = "${span(ra)} ⊃⊂ ${span(rb)}",
                )
                else -> null
            }
        }
    }

    private fun span(r: IntRange) = "${r.first}..${r.last + 1}"

    private fun IntRange.contains(other: IntRange) = first <= other.first && last >= other.last

    private fun IntRange.overlaps(other: IntRange) = first <= other.last && other.first <= last
}

/**
 * Dos reglas sobre el **parecido entre cadenas**, que es otra cosa que los rangos: aquí no importa
 * de dónde sale la evidencia, sino si dos ítems dicen lo mismo con otras palabras.
 */
object EchoRules {

    /**
     * Dos respuestas correctas que dicen lo mismo. Dos canales, porque el piloto enseñó los dos:
     * respuesta contra respuesta, y **proposición contra respuesta** —el enunciado más su correcta
     * contra otra correcta—, que es como una pregunta de un conjunto regala la de otro sin que las
     * dos respuestas se parezcan.
     */
    fun echo(ctx: RuleContext): List<Finding> {
        val t = ctx.thresholds
        val items = ctx.all
        return pairs(items).mapNotNull { (a, b) ->
            val (setA, qa) = a
            val (setB, qb) = b
            // Dos trampas comparten la respuesta canonica «ninguna de las tres», que es la que
            // recomienda docs/06 §3.1: compararlas entre si daria 1,00 en todos los ficheros del
            // corpus. La trampa clonada de verdad —la del piloto— la caza TEMPLATE, que mira los
            // enunciados, que es donde esta el calco.
            if (qa.trap && qb.trap) return@mapNotNull null
            val answerA = ctx.correctOption(qa)
            val answerB = ctx.correctOption(qb)
            val (ratio, shared) = Normalize.overlap(
                Normalize.content(answerA),
                Normalize.content(answerB),
                t.stemPrefixMatch,
            )
            // El canal del calco va sobre **todas** las palabras, funciones incluidas: una cita
            // literal lo es con sus preposiciones, y quitarlas acorta justo lo que la delata.
            //
            // Y se mira en los **dos sentidos**. Los pares se generan una sola vez, así que
            // comparar solo «el enunciado del primero contra la respuesta del segundo» dejaría
            // ciega justo la mitad de los casos; en una medida comparable las dos variantes se
            // responden a la vez, así que la fuga B → A cuesta lo mismo que la A → B.
            val leakAB = calque(qa.stem, answerA, answerB, t.stemPrefixMatch)
            val leakBA = calque(qb.stem, answerB, answerA, t.stemPrefixMatch)
            val ngram = maxOf(leakAB, leakBA)
            val leaker = if (leakAB >= leakBA) qa else qb
            val leaked = if (leakAB >= leakBA) qb else qa
            val where = if (setA.variant == setB.variant) "dentro de ${setA.variant}" else "entre variantes"
            when {
                ratio >= t.echoOverlap && shared >= t.echoRoots -> Finding(
                    "ECHO",
                    Severity.WARNING,
                    Scope.Item(qa.id),
                    "su respuesta y la de «${qb.id}» miden la misma cláusula ($where)",
                    measure = "${Fmt.n(ratio)} con $shared raíces",
                )
                ngram >= t.echoNgram -> Finding(
                    "ECHO",
                    Severity.WARNING,
                    Scope.Item(leaker.id),
                    "su enunciado y su respuesta contienen, literalmente, la respuesta de «${leaked.id}» ($where)",
                    measure = "${Fmt.count(ngram, "palabra seguida", "palabras seguidas")}",
                )
                else -> null
            }
        }
    }

    /**
     * El mismo enunciado con una palabra cambiada en las dos variantes. En el piloto, las dos trampas
     * eran la misma plantilla, y una plantilla reconocible se responde por la plantilla.
     */
    fun template(ctx: RuleContext): List<Finding> = pairs(ctx.all)
        .filter { (a, b) -> a.first.variant != b.first.variant }
        .mapNotNull { (a, b) ->
            val jaccard = Normalize.jaccard(a.second.stem, b.second.stem)
            if (jaccard < ctx.thresholds.templateJaccard) {
                null
            } else {
                Finding(
                    "TEMPLATE",
                    Severity.WARNING,
                    Scope.Item(a.second.id),
                    "su enunciado y el de «${b.second.id}» son la misma plantilla",
                    measure = Fmt.n(jaccard),
                )
            }
        }

    /**
     * Cuántas palabras seguidas de [answer] reproduce la proposición del otro ítem —su enunciado
     * más su respuesta—. Es la fuga que no se ve comparando respuestas: un enunciado puede regalar
     * la respuesta de otro sin que las dos respuestas se parezcan en nada.
     */
    private fun calque(
        stem: String,
        ownAnswer: String,
        answer: String,
        prefix: Int,
    ): Int = Normalize.longestCommonNgram(
        Normalize.words("$stem $ownAnswer"),
        Normalize.words(answer),
        prefix,
    )
}

/** Cada par de una lista, una sola vez. */
private fun <T> pairs(items: List<T>): List<Pair<T, T>> =
    items.indices.flatMap { i -> (i + 1 until items.size).map { j -> items[i] to items[j] } }
