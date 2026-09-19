package app.lectio.data.ingest.text

import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.EditableText
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.map

/**
 * Los fixtures de docs/05 §7 que tocan a este módulo, en `src/test/resources/fixtures/`, cada uno con
 * su `NOMBRE.expected.txt` en el formato del editor de la revisión ([EditableText]): un párrafo por
 * línea y los títulos como `# Título`. Es la salida del extractor, sin la cadena de limpiadores: los
 * guiones de final de línea siguen ahí (`tam- bién`), porque unirlos es cosa de §3.4.
 */
object Fixtures {
    fun bytes(name: String): ByteArray =
        requireNotNull(Fixtures::class.java.getResourceAsStream("/fixtures/$name")) { "falta el fixture $name" }
            .use { it.readBytes() }

    /** El `.expected.txt` de [name], sin el salto de línea final del fichero. */
    fun expected(name: String): String =
        bytes(name.substringBeforeLast('.') + ".expected.txt").toString(Charsets.UTF_8).removeSuffix("\n")

    /** Lo que vería el usuario en el editor de la revisión. */
    fun editable(doc: DocumentModel): String = EditableText.from(DocumentComposer.compose(doc))

    /**
     * Semilla fija de las propiedades: el plugin de los motores la pone para todos sus tests, pero el
     * de las bibliotecas de Android no, así que cada propiedad de este módulo la recibe aquí.
     */
    val propConfig: PropTestConfig = PropTestConfig(seed = 20260919L, iterations = 200)

    /** Párrafos de prosa española realista, uno por elemento, sin espacios en los extremos. */
    fun paragraphs(
        minWords: Int = 150,
        maxWords: Int = 400,
    ): Arb<List<String>> = SpanishText.text(minWords, maxWords).map { text ->
        text.lines().map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** Corta [paragraph] a [width] columnas como un editor: mete palabras mientras caben. */
    fun wrap(
        paragraph: String,
        width: Int,
    ): List<String> {
        val lines = ArrayList<String>()
        val current = StringBuilder()
        for (word in paragraph.split(' ')) {
            if (current.isNotEmpty() && current.length + 1 + word.length > width) {
                lines += current.toString()
                current.clear()
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(word)
        }
        if (current.isNotEmpty()) lines += current.toString()
        return lines
    }

    /** Las palabras de un texto, separadas por espacios en blanco de cualquier tipo. */
    fun words(text: String): List<String> = text.split(WHITESPACE).filter { it.isNotEmpty() }

    private val WHITESPACE = Regex("\\s+")
}
