package app.lectio.tools.corpus.report

import app.lectio.tools.corpus.Fmt
import app.lectio.tools.corpus.RuleContext

/**
 * La hoja de evidencia: cada ítem junto al tramo del texto que cita, verbatim.
 *
 * Los filtros 2 y 3 de docs/06 §2.3 se hacen «con el texto delante», y hacerlo sobre el JSON son
 * catorce saltos entre los offsets y el cuerpo. Aquí es una lectura seguida.
 */
object EvidenceSheet {

    fun render(ctx: RuleContext): String = buildString {
        appendLine("hoja de evidencia · ${ctx.doc.id} · ${ctx.doc.title}")
        appendLine()
        ctx.doc.questionSets.forEach { set ->
            appendLine("── variante ${set.variant} ──")
            set.questions.forEach { q ->
                appendLine("${q.id}  ${q.type}${if (q.trap) " · trampa" else ""}")
                appendLine("  ${q.stem}")
                q.options.forEachIndexed { i, option ->
                    appendLine("   ${if (i == q.correctIndex) "→" else " "} $option")
                }
                val range = ctx.rangeOf(q)
                if (range == null) {
                    appendLine("   (sin tramo citado)")
                } else {
                    val fragment = ctx.analysis.fragment(range.first, range.last + 1)
                    appendLine(
                        "   párrafo ${ctx.analysis.paragraphOf(range.first)} · " +
                            "${range.first}..${range.last + 1} · " +
                            "acaba al ${Fmt.pct(ctx.analysis.positionOf(range.last + 1))}",
                    )
                    appendLine("   «$fragment»")
                }
                appendLine()
            }
        }
        append(ItemReport.FOOTER)
    }
}
