package app.lectio.core.model

import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll

/**
 * Los estilos de un texto y su fichero `texts/{id}.styles` (fase 11, G591). Lo que se fija es el formato
 * —que es lo que queda en el móvil y en las copias, y lo que una versión futura tendrá que seguir
 * leyendo—, la ida y vuelta, y que leer un fichero roto **nunca lanza**: un `.styles` que no se entiende
 * deja el texto sin estilos, no la biblioteca sin abrir.
 */
class TextStylesTest : StringSpec({
    "el formato es el escrito: cabecera, un tramo por línea y los títulos al final" {
        TextStylesCodec.encode(SAMPLE) shouldBe SAMPLE_FILE
    }

    "el fichero de ejemplo se lee como lo que es" {
        TextStylesCodec.decode(SAMPLE_FILE) shouldBe SAMPLE
    }

    "sin estilos es solo la cabecera, con o sin el salto final" {
        TextStylesCodec.encode(TextStyles.EMPTY) shouldBe "styles1\n"
        TextStylesCodec.decode("styles1\n") shouldBe TextStyles.EMPTY
        TextStylesCodec.decode("styles1") shouldBe TextStyles.EMPTY
        withClue("y el último salto es opcional también con contenido") {
            TextStylesCodec.decode(SAMPLE_FILE.removeSuffix("\n")) shouldBe SAMPLE
        }
        withClue("un fichero con los saltos de Windows se lee igual") {
            TextStylesCodec.decode(SAMPLE_FILE.replace("\n", "\r\n")) shouldBe SAMPLE
        }
    }

    "una cabecera que no es la de este formato da null, no un texto sin estilos" {
        listOf("", "\n", "styles2\nI\t1\t2\n", "STYLES1\n", "styles1 \n", " styles1\n", "pm1:0,0", "I\t1\t2\n")
            .forEach { raw -> withClue(raw) { TextStylesCodec.decode(raw).shouldBeNull() } }
    }

    // Cada fila es una forma de estar mal; ninguna lanza y todas dan null, porque medio fichero leído
    // pintaría la mitad de las cursivas y nadie sabría que falta la otra mitad.
    "una línea mal formada deja todo el fichero en null" {
        listOf(
            "I\t-1\t3", // negativo: el signo no es un dígito
            "I\t5\t3", // al revés
            "S\t5\t6", // un cambio de escena con texto
            "X\t1\t2", // código desconocido
            "ITALIC\t1\t2", // el nombre no es el código
            "I\t1\t2\t3", // un campo de más
            "I\t1", // uno de menos
            "I\t99999999999\t99999999999", // no cabe en un Int
            "I\t+1\t2", // signo explícito
            "I\t 1\t2", // espacio
            "I\t1.0\t2", // decimal
            "I 1 2", // separado por espacios
            "H\t0\t5\tTítulo", // nivel 0
            "H\t1\t-5\tTítulo", // offset negativo
            "H\t1\t5", // título sin campo de texto
            "H", // nada
            "", // línea vacía en medio
        ).forEach { line ->
            withClue(line) {
                TextStylesCodec.decode("styles1\nB\t0\t4\n$line\nI\t7\t9\n").shouldBeNull()
            }
        }
        withClue("dos saltos al final son una línea vacía, no un final de fichero") {
            TextStylesCodec.decode("styles1\nI\t1\t2\n\n").shouldBeNull()
        }
    }

    "el texto de un título llega hasta el final de la línea: tabuladores y espacios incluidos" {
        val heading = StyledHeading(text = "\t  ¿Quién?\t«dijo» — 3,14 ", level = 3, bodyOffset = 17)
        val styles = TextStyles(spans = emptyList(), headings = listOf(heading))
        TextStylesCodec.decode(TextStylesCodec.encode(styles)) shouldBe styles
    }

    "un salto de línea en un título se escribe como un espacio, y es lo único que no vuelve igual" {
        val heading = StyledHeading(text = "Libro I\r\nLa partida\nde Ñandú\rfin", level = 1, bodyOffset = 0)
        val encoded = TextStylesCodec.encode(TextStyles(spans = emptyList(), headings = listOf(heading)))
        encoded shouldBe "styles1\nH\t1\t0\tLibro I La partida de Ñandú fin\n"
        val back = TextStylesCodec.decode(encoded)
        back?.headings shouldBe listOf(heading.copy(text = "Libro I La partida de Ñandú fin"))
    }

    "un tramo al revés, un cambio de escena con texto o un título de nivel 0 no se pueden construir" {
        shouldThrow<IllegalArgumentException> { StyleSpan(StyleKind.ITALIC, start = 5, end = 3) }
        shouldThrow<IllegalArgumentException> { StyleSpan(StyleKind.BOLD, start = -1, end = 3) }
        shouldThrow<IllegalArgumentException> { StyleSpan(StyleKind.SCENE_BREAK, start = 5, end = 6) }
        shouldThrow<IllegalArgumentException> { StyledHeading(text = "T", level = 0, bodyOffset = 0) }
        shouldThrow<IllegalArgumentException> { StyledHeading(text = "T", level = 1, bodyOffset = -1) }
        withClue("vacíos sí: un cambio de escena lo es siempre, y una cursiva vacía no es imposible") {
            StyleSpan(StyleKind.SCENE_BREAK, start = 5, end = 5).end shouldBe 5
            StyleSpan(StyleKind.ITALIC, start = 5, end = 5).end shouldBe 5
        }
        withClue("quien no puede lanzar —el fichero, la revisión que recoloca— recibe null en vez de una excepción") {
            StyleSpan.orNull(StyleKind.ITALIC, start = 5, end = 3).shouldBeNull()
            StyleSpan.orNull(StyleKind.SCENE_BREAK, start = 5, end = 6).shouldBeNull()
            StyledHeading.orNull(text = "T", level = 0, bodyOffset = 0).shouldBeNull()
            StyleSpan.orNull(StyleKind.QUOTE, start = 0, end = 40) shouldBe StyleSpan(StyleKind.QUOTE, 0, 40)
            StyledHeading.orNull(text = "T", level = 2, bodyOffset = 9) shouldBe StyledHeading("T", 2, 9)
        }
    }

    "los códigos de una letra son los del formato, uno por tipo" {
        StyleKind.entries.forEach { kind ->
            val styles = TextStyles(spans = listOf(StyleSpan(kind, 3, 3)), headings = emptyList())
            withClue(kind) {
                TextStylesCodec.encode(styles) shouldBe "styles1\n${CODES.getValue(kind)}\t3\t3\n"
                TextStylesCodec.decode(TextStylesCodec.encode(styles)) shouldBe styles
            }
        }
    }

    // La propiedad entera: cualquier conjunto de estilos va y vuelve, y lo único que cambia son los saltos
    // de línea de los títulos, que vuelven como espacios.
    "cualquier conjunto de estilos va y vuelve igual, salvo los saltos de línea de los títulos" {
        checkAll(seeded, STYLES) { styles ->
            val expected = styles.copy(
                headings = styles.headings.map { it.copy(text = it.text.replace(Regex("\r\n|\r|\n"), " ")) },
            )
            TextStylesCodec.decode(TextStylesCodec.encode(styles)) shouldBe expected
        }
    }

    // Lo que puede encontrarse en el disco: basura, un fichero de otra cosa o uno de los nuestros con un
    // carácter de más o de menos. Nada lanza, y lo que se lee vuelve a escribirse y a leerse igual.
    "leer basura nunca lanza, y lo que se entiende es estable" {
        checkAll(seeded, GARBAGE) { raw ->
            val decoded = shouldNotThrowAny { TextStylesCodec.decode(raw) }
            if (decoded != null) {
                TextStylesCodec.decode(TextStylesCodec.encode(decoded)) shouldBe decoded
            }
        }
    }

    "un fichero bueno con un carácter cambiado se lee o da null, pero nunca lanza" {
        checkAll(seeded, STYLES, Arb.mutation()) { styles, mutation ->
            val encoded = TextStylesCodec.encode(styles)
            val raw = mutation(encoded)
            val decoded = shouldNotThrowAny { TextStylesCodec.decode(raw) }
            // un cambio que deja el carácter que había no cambia nada, y entonces se lee
            if (raw == encoded) decoded.shouldNotBeNull()
        }
    }
})

/** Explícita, como en el resto de los tests de propiedad de este módulo que la llevan. */
private val seeded = PropTestConfig(seed = 20_261_016)

private val CODES = mapOf(
    StyleKind.ITALIC to "I",
    StyleKind.BOLD to "B",
    StyleKind.SCENE_BREAK to "S",
    StyleKind.QUOTE to "Q",
)

private val SAMPLE = TextStyles(
    spans = listOf(
        StyleSpan(StyleKind.ITALIC, 120, 134),
        StyleSpan(StyleKind.BOLD, 200, 210),
        StyleSpan(StyleKind.SCENE_BREAK, 900, 900),
        StyleSpan(StyleKind.QUOTE, 1_200, 1_480),
    ),
    headings = listOf(
        StyledHeading(text = "Primera parte", level = 1, bodyOffset = 0),
        StyledHeading(text = "Capítulo 1. El puerto", level = 2, bodyOffset = 14),
    ),
)

private const val SAMPLE_FILE =
    "styles1\n" +
        "I\t120\t134\n" +
        "B\t200\t210\n" +
        "S\t900\t900\n" +
        "Q\t1200\t1480\n" +
        "H\t1\t0\tPrimera parte\n" +
        "H\t2\t14\tCapítulo 1. El puerto\n"

/** Trozos de títulos en español realista, con lo que el formato tiene que aguantar: tabuladores y saltos. */
private val TITLE_PIECES = listOf(
    "Capítulo",
    "I",
    "¿Quién",
    "mató a",
    "«la cigüeña»?",
    "—dijo—",
    "¡Ánimo!",
    "3,14",
    "año",
    "pingüino",
    "\t",
    "\n",
    "\r\n",
    "\r",
    " ",
    "",
)

private val STYLES: Arb<TextStyles> = arbitrary { rs ->
    val random = rs.random
    val spans = List(random.nextInt(0, 30)) {
        val kind = StyleKind.entries.random(random)
        val start = random.nextInt(0, 500_000)
        val end = if (kind == StyleKind.SCENE_BREAK) start else start + random.nextInt(0, 5_000)
        StyleSpan(kind, start, end)
    }
    val headings = List(random.nextInt(0, 12)) {
        StyledHeading(
            text = List(random.nextInt(0, 7)) { TITLE_PIECES.random(random) }.joinToString(""),
            level = random.nextInt(1, 7),
            bodyOffset = random.nextInt(0, 500_000),
        )
    }
    TextStyles(spans = spans, headings = headings)
}

/** Piezas con las que se arma basura que se parece al formato lo bastante como para llegar lejos al leerlo. */
private val GARBAGE_PIECES = listOf(
    "styles1",
    "styles2",
    "\t",
    "\n",
    "\r",
    " ",
    "I",
    "B",
    "S",
    "Q",
    "H",
    "X",
    "0",
    "7",
    "-3",
    "+1",
    "2147483647",
    "2147483648",
    "99999999999",
    "1.5",
    "ñ",
    "¿",
    "«»",
    "",
)

private val GARBAGE: Arb<String> = arbitrary { rs ->
    val random = rs.random
    val header = listOf("styles1\n", "styles1", "styles2\n", "", "\n", "STYLES1\n").random(random)
    header + List(random.nextInt(0, 40)) { GARBAGE_PIECES.random(random) }.joinToString("")
}

/** Un cambio de un carácter: quitar uno, meter uno o cambiar uno, en un sitio cualquiera. */
private fun Arb.Companion.mutation(): Arb<(String) -> String> = arbitrary { rs ->
    val random = rs.random
    val op = random.nextInt(0, 3)
    val at = random.nextInt(0, 1_000)
    val char = listOf('\t', '\n', '\r', '-', '0', '9', 'H', 'S', 'x', 'ñ', ' ').random(random)
    val mutate: (String) -> String = { s ->
        val i = if (s.isEmpty()) 0 else at % s.length
        when (op) {
            0 -> if (s.isEmpty()) s else s.removeRange(i, i + 1)
            1 -> s.substring(0, i) + char + s.substring(i)
            else -> if (s.isEmpty()) s else s.substring(0, i) + char + s.substring(i + 1)
        }
    }
    mutate
}
