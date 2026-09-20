package app.lectio.tools.corpus

import app.lectio.tools.corpus.report.BlindSheet
import app.lectio.tools.corpus.report.EvidenceSheet
import app.lectio.tools.corpus.report.ItemReport
import java.nio.file.Path

/** Lo que sale de una pasada: lo que se imprime y con qué código se sale. */
data class CheckResult(
    val output: String,
    val exitCode: Int,
) {
    companion object {
        const val OK = 0
        const val WITH_ERRORS = 1
        const val BAD_USAGE = 2
    }
}

/**
 * Una pasada del validador sobre una o varias rutas.
 *
 * Recorre el directorio entero, que es como se usa de verdad: escribir un texto y volver a pasarlo.
 * Lo que solo se ve mirando todos los ficheros a la vez —dos textos con el mismo identificador— se
 * comprueba aquí, porque una regla que mira un fichero no puede verlo.
 */
class CorpusCheck(
    private val measure: Measure = Measure(),
    private val thresholds: Thresholds = Thresholds(),
) {

    fun run(options: Options): CheckResult {
        val files = options.paths.flatMap { CorpusReader.collect(it) }.distinct().sorted()
        if (files.isEmpty()) {
            return CheckResult(
                "no hay ningún .json en ${options.paths.joinToString(", ")}\n\n${Cli.USAGE}",
                CheckResult.BAD_USAGE,
            )
        }
        val outcomes = files.map { CorpusReader.read(it) }
        val parsed = outcomes.filterIsInstance<ReadOutcome.Parsed>()
        val blocks = mutableListOf<String>()
        var errors = 0

        outcomes.filterIsInstance<ReadOutcome.Unreadable>().forEach { bad ->
            errors += bad.findings.count { it.severity == Severity.ERROR }
            blocks += unreadable(bad)
        }

        parsed.forEach { outcome ->
            val ctx = context(outcome)
            val report = Rules.validate(ctx, outcome.file).let {
                it.copy(findings = outcome.fileFindings + it.findings)
            }
            errors += report.findings.count { f -> f.severity == Severity.ERROR }
            blocks += when (options.mode) {
                Mode.VALIDATE -> ItemReport.render(report)
                Mode.BLIND_SHEET -> BlindSheet.render(outcome.doc, options.seed, options.showKeys)
                Mode.EVIDENCE -> EvidenceSheet.render(ctx)
            }
        }

        if (options.mode == Mode.VALIDATE) {
            val duplicated = duplicateIds(parsed)
            if (duplicated.isNotEmpty()) {
                errors += duplicated.size
                blocks += duplicated.joinToString("\n") { "ERROR corpus  IDS  ${it.message}" }
            }
        }

        return CheckResult(
            blocks.joinToString("\n\n"),
            if (errors > 0) CheckResult.WITH_ERRORS else CheckResult.OK,
        )
    }

    /** Un identificador repetido en dos ficheros: solo se ve mirándolos todos. */
    private fun duplicateIds(parsed: List<ReadOutcome.Parsed>): List<Finding> = parsed
        .groupBy { it.doc.id }
        .filterValues { it.size > 1 }
        .map { (id, files) ->
            Finding(
                "IDS",
                Severity.ERROR,
                Scope.Corpus,
                "el identificador «$id» está en ${Fmt.count(files.size, "fichero", "ficheros")}: " +
                    files.joinToString(", ") { it.file.fileName.toString() },
            )
        }

    fun context(outcome: ReadOutcome.Parsed): RuleContext {
        val analysis = TextAnalysis(outcome.doc.text, measure.of(outcome.doc.text))
        return RuleContext(outcome.doc, analysis, thresholds, fileName(outcome.file))
    }

    private fun unreadable(bad: ReadOutcome.Unreadable): String = buildString {
        appendLine("${Thresholds.VALIDATOR_VERSION} · ${bad.file}")
        appendLine()
        bad.findings.forEach { appendLine("ERROR  ${it.rule.padEnd(RULE_WIDTH)} ${it.message}") }
        appendLine()
        append(ItemReport.FOOTER)
    }

    private fun fileName(path: Path): String = path.fileName.toString()

    private companion object {
        const val RULE_WIDTH = 17
    }
}
