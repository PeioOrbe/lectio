package app.lectio.tools.corpus

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.nio.file.Paths

/**
 * Los argumentos y el código de salida. La herramienta no entra en el CI, así que el código de
 * salida lo lee una persona o un guion suyo; por eso hay tres y no siete.
 */
class CliTest : StringSpec({

    "sin argumentos, el corpus entero" {
        Cli.parse(emptyArray()).getOrThrow().paths shouldBe listOf(Paths.get(Cli.DEFAULT_ROOT))
    }

    "la hoja de tapado exige semilla" {
        val fallo = Cli.parse(arrayOf("--hoja-tapado")).exceptionOrNull()

        fallo!!.message!! shouldContain "semilla"
    }

    "una opción desconocida no se traga en silencio" {
        Cli.parse(arrayOf("--evidencias")).isFailure shouldBe true
        Cli.parse(arrayOf("--claves")).isFailure shouldBe true
        Cli.parse(arrayOf("--semilla", "hola")).isFailure shouldBe true
    }

    "el fixture limpio sale con 0 y el piloto con 1" {
        CorpusCheck().run(Options(listOf(CorpusFixtures.path(CorpusFixtures.CLEAN))))
            .exitCode shouldBe CheckResult.OK
        CorpusCheck().run(Options(listOf(CorpusFixtures.path(CorpusFixtures.PILOT_DIV))))
            .exitCode shouldBe CheckResult.WITH_ERRORS
    }

    "un fichero que no se puede leer también es código 1" {
        CorpusCheck().run(Options(listOf(CorpusFixtures.path("malformed/div-901.json"))))
            .exitCode shouldBe CheckResult.WITH_ERRORS
    }

    "una ruta sin ficheros es uso incorrecto, no un corpus limpio" {
        // Es la confusión que importa: un glob mal escrito daría «0 errores» y parecería un éxito.
        val result = CorpusCheck().run(Options(listOf(Paths.get("no", "existe"))))

        result.exitCode shouldBe CheckResult.BAD_USAGE
        result.output shouldContain "no hay ningún .json"
    }

    "solo avisos no rompen nada" {
        // El piloto entero tiene errores; un fichero con solo avisos, no. Se comprueba con el
        // limpio al que se le quita la firma de la revisión, que es un aviso y no un error.
        val doc = CorpusFixtures.doc(CorpusFixtures.CLEAN)
        val borrador = doc.copy(
            questionSets = doc.questionSets.map { it.copy(reviewedBy = null, reviewedAt = null, textSha256 = null) },
        )
        val report = CorpusFixtures.report(borrador)

        report.findings.none { it.severity == Severity.ERROR } shouldBe true
        report.findings.any { it.severity == Severity.WARNING } shouldBe true
    }
})
