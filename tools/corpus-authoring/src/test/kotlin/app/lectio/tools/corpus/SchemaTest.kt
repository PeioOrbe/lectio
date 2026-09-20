package app.lectio.tools.corpus

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText

/**
 * Lo que pasa cuando el fichero está mal, que es la mitad del trabajo de esta herramienta: al
 * escribir el corpus se edita un fichero de 168 ítems y se vuelve a pasar el validador. Si cada
 * pasada dijera solo el primer problema, revisar serían decenas de vueltas.
 */
class SchemaTest : StringSpec({

    fun read(resource: String) = CorpusReader.read(CorpusFixtures.path(resource))

    fun tempCopy(
        name: String,
        transform: (String) -> String,
    ): Path {
        val dir = CorpusFixtures.tempDir("corpus-test")
        val file = dir.resolve(name)
        file.writeText(transform(CorpusFixtures.source(CorpusFixtures.CLEAN)))
        return file
    }

    "una clave desconocida no se ignora, y el informe la nombra" {
        // El caso que la decisión de A1 acepta a cambio de no tocar QuestionType: la trampa es un
        // campo, así que un «tramp» mal tecleado sería una pregunta normal que cuenta en la
        // comprensión. La única defensa es que el lector sea estricto.
        val outcome = read("malformed/div-901.json")

        outcome.shouldBeUnreadable().joinToString(" ") { it.message } shouldContain "tramp"
    }

    "las dos cifras que salieron del formato no pueden volver por la puerta de atrás" {
        read("malformed/div-902.json").shouldBeUnreadable()
            .joinToString(" ") { it.message } shouldContain "wordCount"
    }

    "una versión posterior del formato se rechaza entera" {
        read("malformed/div-903.json").shouldBeUnreadable()
            .joinToString(" ") { it.message } shouldContain "schemaVersion"
    }

    "un conjunto de seis preguntas, sin trampa" {
        val problemas = CorpusFixtures.problems(CorpusFixtures.report("malformed/div-904.json"))

        problemas shouldContain "SET@div-904 · A"
    }

    "dos trampas en el mismo conjunto" {
        CorpusFixtures.problems(CorpusFixtures.report("malformed/div-905.json")) shouldContain "SET@div-905 · A"
    }

    "dos ítems del mismo tipo entre los que puntúan" {
        val report = CorpusFixtures.report("malformed/div-906.json")

        CorpusFixtures.problems(report) shouldContain "SET@div-906 · A"
        withClue("el informe dice qué tipo falta y cuánto suman los pesos sin él") {
            CorpusFixtures.measure(report, "SET", "div-906 · A") shouldBe "Σpesos = 6,8"
        }
    }

    "el lector dice todos los problemas de esquema, no solo el primero" {
        val file = tempCopy("div-900.json") { source ->
            source.replace("\"trap\": true", "\"tramp\": true")
                .replace("  \"text\":", "  \"wordCount\": 1,\n  \"text\":")
        }

        val findings = CorpusReader.read(file).shouldBeUnreadable()

        // El mensaje del lector nombra la primera; el recorrido del árbol encuentra las dos.
        val claves = findings.joinToString(" ") { it.message }
        claves shouldContain "tramp"
        claves shouldContain "wordCount"
    }

    "una clave nulable tiene que estar escrita" {
        val file = tempCopy("div-900.json") { it.replace("  \"author\": null,\n", "") }

        CorpusReader.read(file).shouldBeUnreadable()
            .joinToString(" ") { it.message } shouldContain "author"
    }

    "BOM, CRLF, NFC y los caracteres fuera del BMP" {
        val bom = tempCopy("div-900.json") { Char(BOM_CODE_POINT) + it }
        val crlf = tempCopy("div-900.json") { it.replace("\n", "\r\n") }
        val emoji = tempCopy("div-900.json") { it.replace("La sal", "La sal 🧂") }

        CorpusReader.read(bom).shouldBeUnreadable()
            .joinToString(" ") { it.message } shouldContain "BOM"
        (CorpusReader.read(crlf) as ReadOutcome.Parsed).fileFindings
            .joinToString(" ") { it.message } shouldContain "CRLF"
        (CorpusReader.read(emoji) as ReadOutcome.Parsed).fileFindings
            .joinToString(" ") { it.message } shouldContain "BMP"
    }

    "los escapes JSON no esquivan el guardián: se mira el texto decodificado" {
        // Un emoji y una descomposición escritos con \uXXXX son ASCII puro en el fichero, así que
        // mirando la fuente pasaban de largo. Y es el caso normal: `json.dumps` escapa así por
        // omisión, y el corpus se redacta con ayuda de un script.
        val emojiEscapado = tempCopy("div-900.json") { it.replace("La sal", "La sal " + ESCAPED_EMOJI) }
        val nfdEscapado = tempCopy("div-900.json") { it.replace("La sal", "La sal caf" + ESCAPED_COMBINING) }

        (CorpusReader.read(emojiEscapado) as ReadOutcome.Parsed).fileFindings
            .joinToString(" ") { it.message } shouldContain "BMP"
        (CorpusReader.read(nfdEscapado) as ReadOutcome.Parsed).fileFindings
            .joinToString(" ") { it.message } shouldContain "NFC"
    }

    "el texto que no está en NFC se señala, pero no se normaliza" {
        // Normalizar aquí movería los offsets y estaríamos validando un texto que no es el del
        // fichero. La herramienta lo dice y lo deja como está.
        val descompuesto = tempCopy("div-900.json") { it.replace("montaña", "montaña") }

        val outcome = CorpusReader.read(descompuesto) as ReadOutcome.Parsed
        outcome.fileFindings.joinToString(" ") { it.message } shouldContain "NFC"
        outcome.source shouldContain "montaña"
    }

    "un identificador repetido en dos ficheros solo se ve mirándolos todos" {
        val dir = CorpusFixtures.tempDir("corpus-dup")
        val source = CorpusFixtures.source(CorpusFixtures.CLEAN)
        Files.writeString(dir.resolve("div-900.json"), source)
        Files.writeString(dir.resolve("div-907.json"), source)

        val result = CorpusCheck().run(Options(listOf(dir)))

        result.output shouldContain "está en 2 ficheros"
        result.exitCode shouldBe CheckResult.WITH_ERRORS
    }

    "el nombre del fichero y el identificador tienen que coincidir" {
        val file = tempCopy("div-999.json") { it }

        val result = CorpusCheck().run(Options(listOf(file)))

        result.output shouldContain "tienen que coincidir"
    }
})

/** Un emoji escrito con escapes JSON: ASCII en el fichero, par subrogado al decodificar. */
private const val ESCAPED_EMOJI = "\ud83e\uddc2"

/** Una `e` seguida de acento agudo combinante, también escapado: NFD al decodificar. */
private const val ESCAPED_COMBINING = "e\u0301"

/** U+FEFF, la marca de orden de bytes que el corpus no lleva. */
private const val BOM_CODE_POINT = 0xFEFF

private fun ReadOutcome.shouldBeUnreadable(): List<Finding> {
    check(this is ReadOutcome.Unreadable) { "se esperaba que no se pudiera leer: $this" }
    return findings
}
