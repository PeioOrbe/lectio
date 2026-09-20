package app.lectio.tools.corpus

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

/**
 * **El test que sostiene el validador.** Fija el conjunto exacto de reglas que disparan sobre los
 * dos borradores del piloto, cuyos 28 problemas revisó una persona
 * (`docs/corpus/borradores/validacion.md`, 20-09-2026).
 *
 * Hace el trabajo que en los motores hace el 85 % de Kover, y lo hace mejor: un validador con toda
 * la cobertura del mundo puede dejar de encontrar `div-001-B-4` sin que nada se ponga rojo. Si este
 * test cambia, o el cambio del validador está mal, o hay que actualizar el golden **a mano** y
 * decir en el commit por qué.
 */
class PilotGoldenTest : StringSpec({

    "div-001: exactamente estas reglas y no otras" {
        val report = CorpusFixtures.report(CorpusFixtures.PILOT_DIV)

        CorpusFixtures.fired(report, Severity.ERROR) shouldContainExactly listOf(
            "MAIN_IDEA_RANGE@div-001-A-2",
            "OFFSET_COVERAGE@div-001-B-4",
            "RANGE_OVERLAP@div-001-A-3",
            "TRAP_EVIDENCE@div-001-A-7",
            "TRAP_EVIDENCE@div-001-B-7",
        )
        CorpusFixtures.fired(report, Severity.WARNING) shouldContainExactly listOf(
            "ECHO@div-001-A-1",
            "ECHO@div-001-B-1",
            "IDS@div-001 · A",
            "IDS@div-001 · B",
            "LITERAL_QUOTE@div-001-B-1",
            "OPTION_LENGTH@div-001-A-2",
            "OPTION_LENGTH@div-001-A-3",
            "OPTION_LENGTH@div-001-A-7",
            "OPTION_LENGTH@div-001-A-7",
            "OPTION_LENGTH@div-001-B-1",
            "OPTION_LENGTH@div-001-B-5",
            "OPTION_LENGTH@div-001-B-6",
            "OPTION_LENGTH@div-001-B-7",
            "RANGE_OVERLAP@div-001-A-3",
            "RANGE_OVERLAP@div-001-A-3",
            "RANGE_OVERLAP@div-001-B-1",
            "RANGE_OVERLAP@div-001-B-1",
            "TEMPLATE@div-001-A-7",
        )
    }

    "div-001: los números, no solo que saltara la regla" {
        val r = CorpusFixtures.report(CorpusFixtures.PILOT_DIV)

        withClue("los dos MAIN_IDEA citan 1004..2061 carácter a carácter") {
            CorpusFixtures.measure(r, "MAIN_IDEA_RANGE", "div-001-A-2") shouldBe "1004..2061"
        }
        withClue("B-4 cita un tramo donde no está ni una palabra de su respuesta") {
            CorpusFixtures.measure(r, "OFFSET_COVERAGE", "div-001-B-4") shouldBe "0,00"
        }
        withClue("B-1 y B-4 miden la misma cláusula: el hallazgo de paralelismo del informe") {
            CorpusFixtures.measure(r, "ECHO", "div-001-B-1") shouldBe "0,60 con 3 raíces"
        }
        withClue("A-1 regala B-2, que es el tipo de peso 1,5") {
            CorpusFixtures.measure(r, "ECHO", "div-001-A-1") shouldBe "5 palabras seguidas"
        }
        withClue("la trampa es la misma plantilla en las dos variantes") {
            CorpusFixtures.measure(r, "TEMPLATE", "div-001-A-7") shouldBe "1,00"
        }
        withClue("B-1 copia el texto: 41 caracteres seguidos") {
            CorpusFixtures.measure(r, "LITERAL_QUOTE", "div-001-B-1") shouldBe "41 caracteres"
        }
        withClue("A-3 está dentro de B-1") {
            CorpusFixtures.measure(r, "RANGE_OVERLAP", "div-001-A-3") shouldBe
                "entre variantes · 1756..1892 ⊃⊂ 1693..1893"
        }
    }

    "div-001: las cuatro razones de longitud que midió el informe" {
        val ratios = CorpusFixtures.report(CorpusFixtures.PILOT_DIV).findings
            .filter { it.rule == "OPTION_LENGTH" && it.measure?.contains('·') == true }
            .mapNotNull { it.measure?.substringBefore(" ·") }
            .filter { it.first().isDigit() }
            .sortedDescending()

        ratios shouldContainExactly listOf("1,83", "1,57", "1,48", "1,37")
    }

    "nar-001: exactamente estas reglas y no otras" {
        val report = CorpusFixtures.report(CorpusFixtures.PILOT_NAR)

        CorpusFixtures.fired(report, Severity.ERROR) shouldContainExactly listOf(
            "RANGE_OVERLAP@nar-001-A-3",
            "RANGE_OVERLAP@nar-001-A-3",
            "TEXT_PARAGRAPHS@nar-001",
            "TRAP_EVIDENCE@nar-001-A-7",
            "TRAP_EVIDENCE@nar-001-B-7",
            "TRAP_LEXICON@nar-001-B-7",
        )
        CorpusFixtures.fired(report, Severity.WARNING) shouldContainExactly listOf(
            "IDS@nar-001 · A",
            "IDS@nar-001 · B",
            "LITERAL_QUOTE@nar-001-B-4",
            "MAIN_IDEA_RANGE@nar-001-A-2",
            "RANGE_OVERLAP@nar-001-A-1",
            "RANGE_OVERLAP@nar-001-A-4",
            "RANGE_OVERLAP@nar-001-A-5",
            "RANGE_OVERLAP@nar-001-A-6",
            "RETENTION_RECENCY@nar-001-A-6",
            "TEMPLATE@nar-001-A-7",
        )
    }

    "nar-001: el único «descartar» que decide la máquina" {
        val r = CorpusFixtures.report(CorpusFixtures.PILOT_NAR)

        // La trampa dice «el relato no hablaba de su sobrino» y el relato dice «Viene mi sobrino».
        // De los cinco ítems que el informe humano manda descartar, este es el único que una regla
        // puede ver: los otros cuatro son del filtro 1, y ese no se automatiza.
        CorpusFixtures.measure(r, "TRAP_LEXICON", "nar-001-B-7") shouldBe "sobrino"
        withClue("la otra trampa, la del marido, NO la ve ninguna regla: el texto dice «viuda»") {
            CorpusFixtures.fired(r).none { it == "TRAP_LEXICON@nar-001-A-7" } shouldBe true
        }
    }

    "nar-001: los otros números" {
        val r = CorpusFixtures.report(CorpusFixtures.PILOT_NAR)

        CorpusFixtures.measure(r, "TEXT_PARAGRAPHS", "nar-001") shouldBe "21 sueltos · 1 párrafo"
        CorpusFixtures.measure(r, "LITERAL_QUOTE", "nar-001-B-4") shouldBe "50 caracteres"
        CorpusFixtures.measure(r, "RETENTION_RECENCY", "nar-001-A-6") shouldBe "99 %"
        CorpusFixtures.measure(r, "TEMPLATE", "nar-001-A-7") shouldBe "0,82"
    }

    "nar-001 no dispara ni una vez las reglas de forma: es el caso negativo" {
        // El informe humano dice de nar-001 que «la forma está muy bien controlada». Si algún día
        // esto se pone rojo, el catálogo se ha vuelto ruidoso y hay que volver a medir los umbrales,
        // no tocar el fixture.
        val report = CorpusFixtures.report(CorpusFixtures.PILOT_NAR)

        report.findings
            .filter { it.rule in setOf("OPTION_LENGTH", "ECHO", "OFFSET_COVERAGE", "OFFSET_FORM") }
            .filter { it.severity != Severity.INFO }
            .shouldBeEmpty()
    }
})
