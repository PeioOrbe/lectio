package app.lectio.tools.corpus

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText

/**
 * **La guarda contra una regla que no puede disparar nunca**, que es peor que no tenerla: aparece
 * en el catálogo de docs/06 §2.3, alguien cuenta con ella, y no comprueba nada.
 *
 * El caso no es teórico. En el diseño de esta herramienta había dos reglas que decían cazar los dos
 * borradores del piloto y que, con el lector estricto, no podían llegar a ejecutarse nunca: el
 * fichero fallaba antes de existir como documento.
 */
class CatalogCoverageTest : StringSpec({

    "cada regla del catálogo dispara en algún sitio de la batería" {
        val fired = mutableSetOf<String>()

        // Los dos borradores del piloto y el camino verde.
        listOf(CorpusFixtures.PILOT_DIV, CorpusFixtures.PILOT_NAR, CorpusFixtures.CLEAN).forEach {
            fired += CorpusFixtures.report(it).findings.map { f -> f.rule }
        }
        // Los ficheros con un defecto cada uno, incluidos los que no llegan a leerse.
        (901..906).forEach { n ->
            when (val outcome = CorpusReader.read(CorpusFixtures.path("malformed/div-$n.json"))) {
                is ReadOutcome.Unreadable -> fired += outcome.findings.map { it.rule }
                is ReadOutcome.Parsed -> fired += CorpusFixtures.report("malformed/div-$n.json")
                    .findings.map { it.rule }
            }
        }
        // Y las mutaciones de las reglas que ningún fichero de la carpeta ejercita.
        fired += CorpusFixtures.report(
            CorpusFixtures.mutate("A", 0) { it.copy(sourceCharStart = it.sourceCharStart!! + 2) },
        ).findings.map { it.rule }
        fired += CorpusFixtures.report(
            CorpusFixtures.mutate("A", 5) { it.copy(sourceCharStart = 2400, sourceCharEnd = 2450) },
        ).findings.map { it.rule }
        fired += CorpusFixtures.report(
            CorpusFixtures.mutate("A", 0) { it.copy(options = it.options.dropLast(1) + "Ninguna de las tres") },
        ).findings.map { it.rule }
        fired += encodingRules()

        withClue("reglas del catálogo que no dispara nadie") {
            (Rules.CATALOG - fired).shouldBeEmpty()
        }
        withClue("reglas que disparan y no están en el catálogo de docs/06 §2.3") {
            (fired - Rules.CATALOG).shouldBeEmpty()
        }
    }

    "el catálogo y las reglas registradas no se pueden desincronizar" {
        // Las dos que faltan son las del lector, que corren antes de que exista un documento.
        (Rules.CATALOG - Rules.ALL.keys) shouldBe setOf("SCHEMA", "TEXT_UNITS")
        (Rules.ALL.keys - Rules.CATALOG).shouldBeEmpty()
    }
})

/** Las de codificación piden un fichero de verdad: el classpath no guarda un BOM. */
private fun encodingRules(): Set<String> {
    val file = createTempDirectory("corpus-cobertura").resolve("div-900.json")
    file.writeText(CorpusFixtures.source(CorpusFixtures.CLEAN).replace("\n", "\r\n"))
    val outcome = CorpusReader.read(file)
    return when (outcome) {
        is ReadOutcome.Parsed -> outcome.fileFindings.map { it.rule }.toSet()
        is ReadOutcome.Unreadable -> outcome.findings.map { it.rule }.toSet()
    }
}
