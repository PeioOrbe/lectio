package app.lectio.data.ingest.text

import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.EditableText
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.list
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

    /**
     * Párrafos de prosa española realista, uno por elemento, sin espacios en los extremos. Cada
     * intervención de un diálogo va en su propio párrafo, como en cualquier libro: SpanishText escribe
     * «—Frase —dijo García—.» como una frase más de un párrafo, y un TXT real no la deja a media línea
     * (docs/05 §2.3). El inciso «¿Vienes? —preguntó García.» no se parte: es una sola frase.
     */
    fun paragraphs(
        minWords: Int = 150,
        maxWords: Int = 400,
    ): Arb<List<String>> = SpanishText.text(minWords, maxWords).map { text ->
        text.lines().flatMap { it.split(TURN_START) }.map { it.trim() }.filter { it.isNotEmpty() }
    }

    /**
     * Párrafos cortos, de 20 a 110 caracteres: frases sueltas y réplicas, como los de una escena de
     * diálogo o de un cuento. [paragraphs] escribe párrafos de cientos de caracteres, que solo recorren
     * la rama del texto demasiado ancho para estar cortado a mano.
     */
    fun shortParagraphs(count: IntRange = 8..24): Arb<List<String>> = Arb.list(shortParagraph, count)

    /** El espacio que precede a una intervención de diálogo: tras punto y sin minúscula tras la raya. */
    private val TURN_START = Regex("(?<=[.?!…]) (?=[—―–•][^\\p{Ll}])")

    /** Una réplica o una frase suelta, ya con su puntuación final. */
    private val shortParagraph: Arb<String> = arbitrary { rs ->
        val random = rs.random
        val target = random.nextInt(MIN_SHORT_CHARS, MAX_SHORT_CHARS)
        val words = StringBuilder()
        while (words.length < target) {
            if (words.isNotEmpty()) words.append(' ')
            words.append(SpanishText.words.random(random))
        }
        val core = words.toString().replaceFirstChar { it.uppercaseChar() }
        when (random.nextInt(SHORT_FORMS)) {
            0 -> "—$core."
            1 -> "—$core —dijo García."
            2 -> "¿$core?"
            3 -> "¡$core!"
            4 -> "«$core»."
            else -> "$core."
        }
    }

    private const val MIN_SHORT_CHARS = 20
    private const val MAX_SHORT_CHARS = 70
    private const val SHORT_FORMS = 8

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
