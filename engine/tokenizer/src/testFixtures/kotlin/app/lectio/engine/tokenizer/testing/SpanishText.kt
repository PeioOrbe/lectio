package app.lectio.engine.tokenizer.testing

import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.map
import kotlin.random.Random

/**
 * Generadores de español realista para los tests de propiedad (.claude/rules/tests.md): frases
 * de 4 a 28 palabras, la mitad de ellas funcionales y frecuentes; preguntas y exclamaciones con
 * `¿` y `¡`, diálogo con raya, comillas latinas, incisos entre paréntesis, cifras con coma
 * decimal y punto de miles, abreviaturas y palabras de 1 a 25 caracteres con tildes, ñ y diéresis.
 *
 * La aleatoriedad sale del `RandomSource` de kotest, cuya semilla fija el plugin de los
 * motores: el mismo texto en cada ejecución.
 */
object SpanishText {
    /** Vocabulario por longitudes, de `a` a `electrocardiográficamente` (25 letras). */
    val words: List<String> = listOf(
        "a", "y", "o", "e", "u",
        "de", "la", "el", "en", "un", "se", "no", "lo", "su", "es", "ya", "mi", "tú", "sí", "ni",
        "que", "los", "las", "con", "por", "una", "más", "día", "fue", "ahí", "muy", "país", "así",
        "casa", "para", "pero", "como", "todo", "vida", "agua", "cada", "años", "niño", "algo",
        "libro", "mundo", "tiempo", "ciudad", "cuidado", "buitre", "aéreo", "pingüino", "señal",
        "lectura", "cerebro", "memoria", "palabra", "atención", "historia", "sociedad", "montaña",
        "comprensión", "desarrollo", "conocimiento", "pensamiento", "experiencia", "información",
        "concentración", "internacional", "investigación", "comunicación", "características",
        "responsabilidad", "extraordinariamente", "desafortunadamente", "internacionalización",
        "electroencefalografista", "dármelo", "díselo", "teórico-práctico", "franco-alemán",
        "averiguáis", "reír", "oír", "búho", "ahínco", "prohibir", "deshielo", "obstáculo",
        "inscribir", "atleta", "examen", "guitarra", "queso", "cigüeña", "ñandú", "acción",
        "vergüenza", "construcción", "transporte", "biblioteca", "universidad", "rápidamente",
        "electroencefalografistas", "electrocardiográficamente",
    )

    /**
     * Las palabras más frecuentes, casi todas funcionales. En prosa española son cerca de la mitad
     * de las palabras; sin ellas, el vocabulario de arriba haría textos con un 40 % de palabras de
     * más de 10 letras, muy lejos de cualquier texto real.
     */
    private val frequent = listOf(
        "de", "la", "que", "el", "en", "y", "a", "los", "se", "del", "las", "un", "por", "con", "no",
        "una", "su", "para", "es", "al", "lo", "como", "más", "o", "pero", "sus", "le", "ha", "me",
        "si", "sin", "sobre", "este", "ya", "entre", "cuando", "todo", "esta", "ser", "son", "dos",
        "también", "fue", "había", "era", "muy", "hasta", "desde", "está", "mi", "porque", "qué",
        "yo", "hay", "vez", "puede", "todos", "así", "nos", "ni", "tiene", "él", "donde", "bien",
    )

    private val names = listOf("García", "Martínez", "Ibáñez", "Olaizola", "Núñez")
    private val numbers = listOf("3,14", "1.000", "1984", "25", "3.º", "12.500", "0,5", "7")

    val word: Arb<String> = Arb.element(words)

    /**
     * Iteraciones de las propiedades sobre textos enteros. Cada texto tiene cientos de palabras,
     * así que 200 textos ya son decenas de miles de tokens, y cada prueba cabe en el segundo que
     * pide .claude/rules/tests.md. La semilla la fija el plugin de los motores.
     */
    val config: PropTestConfig = PropTestConfig(iterations = 200)

    /**
     * Un texto generado junto con lo que el generador sabe de él: cuántas palabras y cuántas
     * frases escribió. Permite comparar el recuento del tokenizador con un valor conocido en
     * lugar de consigo mismo.
     */
    data class Sample(
        val text: String,
        val words: Int,
        val sentences: Int,
    )

    /** Prosa de entre [minWords] y [maxWords] palabras, repartida en párrafos. */
    fun text(
        minWords: Int = 200,
        maxWords: Int = 600,
    ): Arb<String> = sample(minWords, maxWords).map { it.text }

    /** Como [text], con el recuento de palabras y de frases. */
    fun sample(
        minWords: Int = 200,
        maxWords: Int = 600,
    ): Arb<Sample> = arbitrary { rs -> build(rs.random, rs.random.nextInt(minWords, maxWords + 1)) }

    private fun build(
        random: Random,
        target: Int,
    ): Sample {
        val sb = StringBuilder()
        var words = 0
        var sentences = 0
        while (words < target) {
            if (sb.isNotEmpty()) sb.append(if (random.nextBoolean()) "\n\n" else "\n")
            repeat(random.nextInt(1, 7)) { s ->
                if (s > 0) sb.append(' ')
                words += sentence(random, sb)
                sentences++
            }
        }
        return Sample(sb.toString(), words, sentences)
    }

    /** Escribe una frase en [sb] y devuelve cuántas palabras tiene. */
    private fun sentence(
        random: Random,
        sb: StringBuilder,
    ): Int {
        val body = StringBuilder()
        var count = body(random, body, length = random.nextInt(4, 29))
        capitalizeFirstLetter(body)
        val closedByAbbreviation = body.endsWith('.')
        when (random.nextInt(100)) {
            in 0..64 -> sb.append(body).append(
                if (closedByAbbreviation) {
                    ""
                } else if (random.nextInt(20) ==
                    0
                ) {
                    "…"
                } else {
                    "."
                },
            )
            in 65..74 -> sb.append('¿').append(body).append('?')
            in 75..79 -> sb.append('¿').append(body).append("? —preguntó ").append(names.random(random)).append('.')
                .also { count += 2 }
            in 80..85 -> sb.append('¡').append(body).append('!')
            in 86..92 -> sb.append('—').append(body).append(" —dijo ").append(names.random(random)).append("—.")
                .also { count += 2 }
            // raya pegada, sin espacio: `—Vamos—dijo García—.`
            else -> sb.append('—').append(body).append("—dijo ").append(names.random(random)).append("—.")
                .also { count += 2 }
        }
        return count
    }

    /** El cuerpo de una frase, sin el signo final. Devuelve cuántas palabras escribió. */
    private fun body(
        random: Random,
        body: StringBuilder,
        length: Int,
    ): Int {
        var count = 0
        var afterAbbreviation = false
        while (count < length) {
            if (body.isNotEmpty()) body.append(' ')
            // tras `EE. UU.` va una palabra en minúscula: seguido de una cifra, el punto cerraría frase
            val roll = if (afterAbbreviation) FREQUENT_ROLL else random.nextInt(100)
            afterAbbreviation = false
            when {
                roll < 3 -> body.append(numbers.random(random))
                roll < 5 -> body.append("el Sr. ").append(names.random(random)).also { count += 2 }
                roll < 7 -> body.append('«').append(words.random(random)).append('»')
                roll < 9 -> body.append('(').append(words.random(random)).append(' ').append(words.random(random))
                    .append(')').also { count++ }
                roll < 10 -> body.append("EE.\u2009UU.").also { afterAbbreviation = true }
                roll < 55 -> body.append(frequent.random(random))
                else -> body.append(words.random(random))
            }
            count++
            if (count < length && !afterAbbreviation) {
                val p = random.nextInt(100)
                when {
                    p < 12 -> body.append(',')
                    p < 14 -> body.append(';')
                    p < 15 -> body.append(':')
                }
            }
        }
        return count
    }

    /** Mayúscula en la primera letra, aunque vaya tras `«` o `(`; si la frase empieza por cifra, nada. */
    private fun capitalizeFirstLetter(body: StringBuilder) {
        val first = body.indexOfFirst { it.isLetterOrDigit() }
        if (first >= 0 && body[first].isLetter()) body.setCharAt(first, body[first].uppercaseChar())
    }

    private const val FREQUENT_ROLL = 20
}
