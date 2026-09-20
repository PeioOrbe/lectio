package app.lectio.tools.corpus.report

import app.lectio.tools.corpus.Finding
import app.lectio.tools.corpus.Fmt
import app.lectio.tools.corpus.ItemMeasures
import app.lectio.tools.corpus.Report
import app.lectio.tools.corpus.Severity

/**
 * El informe que se lee. Determinista —los mismos bytes con la misma entrada—, ordenado por ítem y,
 * dentro de cada uno, errores antes que avisos antes que medidas.
 *
 * Dos cosas no son negociables y las vigila un test:
 *
 * 1. **Imprime siempre las medidas**, disparen o no las reglas. Un umbral con los números delante se
 *    puede recalibrar; uno que solo habla cuando falla es un umbral que nadie revisa nunca.
 * 2. **Termina siempre con [FOOTER]** y no dice jamás que un ítem esté bien. El validador mide la
 *    forma; la calidad A la da una persona (docs/06 §2.4).
 */
object ItemReport {

    const val FOOTER =
        "esto no dice que ningún ítem esté bien: los tres filtros de docs/06 §2.3 los hace una persona"

    private const val CLEAN = "sin hallazgos automáticos."

    fun render(report: Report): String = buildString {
        appendLine("${report.validatorVersion} · ${report.textId} · ${report.file}")
        appendLine()

        val ordered = report.findings.sortedWith(
            compareBy({ it.scope.label() }, { it.severity.ordinal }, { it.rule }),
        )
        if (ordered.none { it.severity != Severity.INFO }) appendLine(CLEAN)
        ordered.forEach { appendLine(line(it)) }

        appendLine()
        appendLine("medidas por ítem")
        report.items.forEach { appendLine(measures(it)) }

        appendLine()
        val errors = report.findings.count { it.severity == Severity.ERROR }
        val warnings = report.findings.count { it.severity == Severity.WARNING }
        appendLine("$errors ${plural(errors, "error", "errores")}, $warnings ${plural(warnings, "aviso", "avisos")}")
        append(FOOTER)
    }

    private fun line(f: Finding): String {
        val mark = when (f.severity) {
            Severity.ERROR -> "ERROR "
            Severity.WARNING -> "AVISO "
            Severity.INFO -> "  ·   "
        }
        val measure = f.measure?.let { "  [$it]" }.orEmpty()
        return "$mark${f.scope.label().padEnd(WIDTH_SCOPE)} ${f.rule.padEnd(WIDTH_RULE)} ${f.message}$measure"
    }

    private fun measures(m: ItemMeasures): String = buildString {
        append("  ")
        append(m.questionId.padEnd(WIDTH_SCOPE))
        append(' ')
        append((if (m.trap) "TRAMPA" else m.type.name).padEnd(WIDTH_TYPE))
        append(" peso ")
        append(Fmt.n(m.weight, 1))
        append(" · longitudes ")
        append(m.optionLengths.joinToString("/").padEnd(WIDTH_LENGTHS))
        append(" · correcta ")
        append(m.correctIndex)
        append(" · cobertura ")
        append(m.coverage?.let { Fmt.n(it) } ?: "—")
        append(" · cita ")
        append(m.longestQuote)
        append(" · párrafo ")
        append(m.paragraph ?: "—")
        append(" · fin ")
        append(m.spanEndPct?.let { Fmt.pct(it) } ?: "—")
    }

    private fun plural(
        n: Int,
        one: String,
        many: String,
    ) = if (n == 1) one else many

    private const val WIDTH_SCOPE = 14
    private const val WIDTH_RULE = 17
    private const val WIDTH_TYPE = 10
    private const val WIDTH_LENGTHS = 15
}
