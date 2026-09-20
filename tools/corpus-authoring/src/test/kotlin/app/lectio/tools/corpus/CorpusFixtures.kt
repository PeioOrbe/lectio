package app.lectio.tools.corpus

import app.lectio.core.model.corpus.CorpusQuestion
import app.lectio.core.model.corpus.CorpusText
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.io.path.readText

/**
 * Los ficheros con los que se prueba el validador.
 *
 * **El piloto está congelado a propósito.** `pilot/` son copias de los dos borradores del
 * 20-09-2026, migradas al esquema v1 y **con sus 28 defectos intactos**. No se arreglan nunca: son
 * el único sitio donde consta, en código, qué encuentra el validador sobre unos ítems cuyos
 * problemas revisó una persona. Cuando la tarea A3 rehaga los borradores de `docs/corpus`, estos
 * seguirán rotos, que es justo lo que hace falta; un test que leyera `docs/` se quedaría en verde
 * el día que aquellos se arreglaran y habría dejado de comprobar nada.
 */
object CorpusFixtures {

    /** Cargar la lista de 50.000 formas cuesta; una sola para toda la suite. */
    private val measure by lazy { Measure() }

    fun path(resource: String): Path = Paths.get(
        requireNotNull(CorpusFixtures::class.java.getResource("/$resource")) {
            "falta el fixture $resource"
        }.toURI(),
    )

    fun source(resource: String): String = path(resource).readText()

    fun doc(resource: String): CorpusText = when (val outcome = CorpusReader.read(path(resource))) {
        is ReadOutcome.Parsed -> outcome.doc
        is ReadOutcome.Unreadable -> error("$resource no se pudo leer: ${outcome.findings}")
    }

    fun context(
        doc: CorpusText,
        fileName: String = "${doc.id}.json",
    ): RuleContext = RuleContext(doc, TextAnalysis(doc.text, measure.of(doc.text)), Thresholds(), fileName)

    /** El validador ejecutado sobre un fichero del classpath. */
    fun report(resource: String): Report {
        val outcome = CorpusReader.read(path(resource))
        check(outcome is ReadOutcome.Parsed) { "$resource no se pudo leer: $outcome" }
        val report = Rules.validate(context(outcome.doc), outcome.file)
        return report.copy(findings = outcome.fileFindings + report.findings)
    }

    /** El validador sobre un documento construido en memoria: es lo que usan las mutaciones. */
    fun report(doc: CorpusText): Report = Rules.validate(context(doc), path(CLEAN))

    /** El fixture limpio con un ítem cambiado: la mutación mínima que hace saltar una regla. */
    fun mutate(
        variant: String,
        index: Int,
        change: (CorpusQuestion) -> CorpusQuestion,
    ): CorpusText {
        val doc = doc(CLEAN)
        return doc.copy(
            questionSets = doc.questionSets.map { set ->
                if (set.variant != variant) {
                    set
                } else {
                    set.copy(
                        questions = set.questions.mapIndexed { i, q -> if (i == index) change(q) else q },
                    )
                }
            },
        )
    }

    /** Las reglas que dispararon, como `REGLA@ámbito`, que es lo que fija el golden. */
    fun fired(
        report: Report,
        severity: Severity? = null,
    ): List<String> = report.findings
        .filter { severity == null || it.severity == severity }
        .map { "${it.rule}@${it.scope.label()}" }
        .sorted()

    /** Solo lo que no es una medida informativa: lo que de verdad señala un problema. */
    fun problems(report: Report): List<String> = report.findings
        .filter { it.severity != Severity.INFO }
        .map { "${it.rule}@${it.scope.label()}" }
        .sorted()

    /** La medida que dio una regla sobre un ítem, para comprobar el número y no solo que saltó. */
    fun measure(
        report: Report,
        rule: String,
        scope: String,
    ): String? = report.findings
        .firstOrNull { it.rule == rule && it.scope.label() == scope }
        ?.measure

    /**
     * Un directorio temporal que se borra al acabar la JVM. Los tests que necesitan un fichero de
     * verdad —el BOM, el CRLF, los identificadores repetidos— dejaban uno por ejecución en la
     * carpeta de temporales de la máquina, y estos tests se ejecutan muchas veces al día.
     */
    fun tempDir(prefix: String): Path {
        val dir = kotlin.io.path.createTempDirectory(prefix)
        Runtime.getRuntime().addShutdownHook(
            Thread {
                dir.toFile().walkBottomUp().forEach { it.delete() }
            },
        )
        return dir
    }

    const val PILOT_DIV = "pilot/div-001.json"
    const val PILOT_NAR = "pilot/nar-001.json"
    const val CLEAN = "clean/div-900.json"
}
