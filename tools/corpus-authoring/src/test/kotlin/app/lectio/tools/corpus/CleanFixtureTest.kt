package app.lectio.tools.corpus

import app.lectio.tools.corpus.report.ItemReport
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotContain

/**
 * El camino verde. Sin este fixture, un validador que devolviera hallazgos siempre pasaría todos
 * los demás tests: el golden del piloto comprueba que encuentra, y este comprueba que **se le puede
 * satisfacer**. Un catálogo que ningún texto pueda pasar no es un catálogo, es un muro.
 *
 * Y aquí viven también las dos invariantes del informe que son la regla de `docs/06` §2.4 escrita
 * en código: no dice nunca que algo esté bien, y siempre acaba recordando quién decide.
 */
class CleanFixtureTest : StringSpec({

    "div-900 no tiene ni un error ni un aviso" {
        val report = CorpusFixtures.report(CorpusFixtures.CLEAN)

        withClue(report.findings.filter { it.severity != Severity.INFO }.joinToString("\n")) {
            CorpusFixtures.problems(report).shouldBeEmpty()
        }
    }

    "el informe del camino verde lo dice y sale con 0" {
        val result = CorpusCheck().run(Options(listOf(CorpusFixtures.path(CorpusFixtures.CLEAN))))

        result.exitCode shouldBe CheckResult.OK
        result.output shouldContain "sin hallazgos automáticos"
    }

    "el informe nunca dice que un ítem esté bien" {
        // docs/06 §2.4: la calidad A la da una persona. Un validador que dijera «apto» estaría
        // afirmando lo que no puede saber, que es el patrón que P1 prohíbe para el WPM sin
        // comprensión. Vale también para el fichero que pasa todas las reglas.
        val limpio = ItemReport.render(CorpusFixtures.report(CorpusFixtures.CLEAN))
        val roto = ItemReport.render(CorpusFixtures.report(CorpusFixtures.PILOT_DIV))

        listOf(limpio, roto).forEach { informe ->
            informe shouldNotContain "apto"
            informe shouldNotContain "válido"
            informe shouldEndWith ItemReport.FOOTER
            // «calidad A» solo puede aparecer negada: el validador puede decir que un conjunto
            // **no** la tiene —le falta la firma—, nunca que la tenga.
            informe.lines().filter { it.contains("calidad A") }.forEach {
                it shouldContain "no es calidad A"
            }
        }
    }

    "el informe imprime las medidas aunque no dispare nada" {
        // Un umbral con los números delante se puede recalibrar; uno que solo habla cuando falla es
        // un umbral que nadie revisa. En el camino verde no salta ninguna regla y las catorce filas
        // de medidas tienen que estar igual.
        val informe = ItemReport.render(CorpusFixtures.report(CorpusFixtures.CLEAN))

        informe shouldContain "medidas por ítem"
        CorpusFixtures.doc(CorpusFixtures.CLEAN).questionSets
            .flatMap { it.questions }
            .forEach { informe shouldContain it.id }
        informe shouldContain "cobertura"
        informe shouldContain "párrafo"
    }

    "el informe es determinista" {
        val uno = ItemReport.render(CorpusFixtures.report(CorpusFixtures.PILOT_DIV))
        val otro = ItemReport.render(CorpusFixtures.report(CorpusFixtures.PILOT_DIV))

        uno shouldBe otro
    }

    "los errores van antes que los avisos, y las medidas al final" {
        val informe = ItemReport.render(CorpusFixtures.report(CorpusFixtures.PILOT_NAR))
        val lineas = informe.lines()
        val primerError = lineas.indexOfFirst { it.startsWith("ERROR") }
        val primerAviso = lineas.indexOfFirst { it.startsWith("AVISO") }

        // Dentro de un mismo ámbito, ERROR antes que AVISO; el orden general es por ítem.
        val deA3 = lineas.filter { it.contains("nar-001-A-3") && !it.startsWith("  nar") }
        deA3.first() shouldContain "ERROR"
        (primerError >= 0 && primerAviso >= 0) shouldBe true
        (lineas.indexOfFirst { it == "medidas por ítem" } > primerAviso) shouldBe true
    }
})
