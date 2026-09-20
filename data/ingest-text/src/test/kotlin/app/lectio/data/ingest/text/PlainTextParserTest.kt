package app.lectio.data.ingest.text

import app.lectio.data.ingest.text.Fixtures.editable
import app.lectio.data.ingest.text.Fixtures.propConfig
import app.lectio.data.ingest.text.Fixtures.wrap
import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.LineRole
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

class PlainTextParserTest : StringSpec({
    val parser = PlainTextParser()

    fun body(
        text: String,
        p: PlainTextParser = parser,
    ): String = DocumentComposer.compose(p.parse(text)).body

    "los fixtures de texto dan su .expected.txt (docs/05 §7)" {
        listOf("latin1.txt", "cp1252.txt", "utf8-bom.txt", "cortado-a-ancho-fijo.txt").forAll { name ->
            val text = TextDecoding.decode(Fixtures.bytes(name)).text
            editable(parser.parse(text)) shouldBe Fixtures.expected(name)
        }
    }

    "sin geometría: una página sin medidas, el título que se le da y ningún salto sin decidir" {
        val doc = parser.parse("Primera línea.\nSegunda línea.", title = "Mi libro")
        doc.meta.hasGeometry shouldBe false
        doc.meta.title shouldBe "Mi libro"
        doc.pages.single().let {
            it.index shouldBe 0
            it.widthPt shouldBe 0f
            it.heightPt shouldBe 0f
        }
        doc.allLines().forEach {
            it.role shouldBe LineRole.BODY
            it.breakAfter shouldNotBe LineBreak.UNDECIDED
        }
        doc.allLines().last().breakAfter shouldBe LineBreak.PARAGRAPH
    }

    "un texto vacío o en blanco no da líneas" {
        listOf("", "\n\n", "   \n\t\n").forAll { parser.parse(it).allLines().toList().shouldBeEmpty() }
    }

    "con líneas en blanco, cada bloque es un párrafo y sus líneas se unen" {
        body("Uno de los párrafos\nsigue aquí.\n\nOtro párrafo\nque también sigue.\n") shouldBe
            "Uno de los párrafos sigue aquí.\nOtro párrafo que también sigue."
    }

    "sin líneas en blanco ni corte fijo, cada línea es un párrafo" {
        body("Primera frase del texto.\nSegunda frase, algo más larga que la primera.\nTercera.") shouldBe
            "Primera frase del texto.\nSegunda frase, algo más larga que la primera.\nTercera."
    }

    "una línea sangrada con dos espacios o un tabulador empieza párrafo; uno solo no basta" {
        body("  Uno empieza\nsigue.\n  Dos empieza\nsigue.") shouldBe "Uno empieza sigue.\nDos empieza sigue."
        body("\tUno empieza\nsigue.\n\tDos empieza\nsigue.") shouldBe "Uno empieza sigue.\nDos empieza sigue."
        body("Uno empieza\nsigue.\n\nDos\n sigue.") shouldBe "Uno empieza sigue.\nDos sigue."
    }

    "la sangría se mide respecto de la base: un texto sangrado entero no es un párrafo por línea" {
        val text = listOf(
            "        Primer párrafo que empieza",
            "    con más sangría que el resto.",
            "        Segundo párrafo, igual",
            "    que el primero.",
        ).joinToString("\n")
        body(text) shouldBe
            "Primer párrafo que empieza con más sangría que el resto.\nSegundo párrafo, igual que el primero."
    }

    "una raya tras punto empieza párrafo: cada intervención de un diálogo va aparte" {
        val text = "Llegó tarde.\n\n—¿Dónde estabas?\n—En la biblioteca.\n—Mentira.\n\nElla no contestó."
        body(text) shouldBe "Llegó tarde.\n—¿Dónde estabas?\n—En la biblioteca.\n—Mentira.\nElla no contestó."
        body(text, PlainTextParser(PlainTextConfig(dialogueStartsParagraph = false))) shouldBe
            "Llegó tarde.\n—¿Dónde estabas? —En la biblioteca. —Mentira.\nElla no contestó."
    }

    "una raya que no sigue a un punto es un inciso, no un diálogo" {
        body("Tenía razón, pensó\n—sin decirlo— y siguió andando.\n\nFin.") shouldBe
            "Tenía razón, pensó —sin decirlo— y siguió andando.\nFin."
    }

    "una raya seguida de minúscula es un inciso de la misma frase: «¿Vienes? —preguntó»" {
        val text = "Llegó a las nueve.\n\n—¿Vienes con nosotros esta noche al puerto?\n" +
            "—preguntó García, sin levantar la vista del cuaderno.\n\nNadie contestó."
        body(text) shouldBe "Llegó a las nueve.\n—¿Vienes con nosotros esta noche al puerto? " +
            "—preguntó García, sin levantar la vista del cuaderno.\nNadie contestó."
    }

    "una exclamación seguida de un inciso en minúscula tampoco se parte" {
        val text = "Se hizo el silencio.\n\n—¡No me lo puedo creer, después de tantos años!\n" +
            "—exclamó ella, y se tapó la cara con las dos manos.\n\nNadie dijo nada más."
        body(text) shouldBe "Se hizo el silencio.\n—¡No me lo puedo creer, después de tantos años! " +
            "—exclamó ella, y se tapó la cara con las dos manos.\nNadie dijo nada más."
    }

    "un párrafo por línea con diálogo y sin líneas en blanco: cada línea sigue siendo un párrafo" {
        body(DIALOGUE_LINES.joinToString("\n")) shouldBe DIALOGUE_LINES.joinToString("\n")
    }

    "un título con línea en blanco detrás no convierte el diálogo en un texto de párrafos marcados" {
        val text = "Capítulo 3\n\n" + DIALOGUE_LINES.joinToString("\n")
        body(text) shouldBe "Capítulo 3\n" + DIALOGUE_LINES.joinToString("\n")
    }

    "con sangría de primera línea, las líneas del margen fijan la base aunque sean pocas" {
        val text = listOf(
            "    Llegó tarde, como siempre.",
            "    Ella no contestó. Se levantó, fue a la cocina y volvió con dos",
            "tazas de caldo que dejó sobre la mesa sin decir palabra.",
            "    Él miró el reloj de la pared y no dijo nada.",
            "    —¿Dónde estuviste?",
            "    —En la biblioteca, hasta que cerraron.",
            "    Ella no contestó.",
            "    —¿Y no pensaste en avisar?",
            "    —Sí.",
            "    Afuera seguía lloviendo sobre los tejados.",
            "    Él dejó el abrigo en el respaldo de la silla.",
            "    Nadie volvió a hablar de aquella noche.",
        ).joinToString("\n")
        body(text) shouldBe listOf(
            "Llegó tarde, como siempre.",
            "Ella no contestó. Se levantó, fue a la cocina y volvió con dos tazas de caldo que dejó sobre la " +
                "mesa sin decir palabra.",
            "Él miró el reloj de la pared y no dijo nada.",
            "—¿Dónde estuviste?",
            "—En la biblioteca, hasta que cerraron.",
            "Ella no contestó.",
            "—¿Y no pensaste en avisar?",
            "—Sí.",
            "Afuera seguía lloviendo sobre los tejados.",
            "Él dejó el abrigo en el respaldo de la silla.",
            "Nadie volvió a hablar de aquella noche.",
        ).joinToString("\n")
    }

    "una cita sangrada entera es un párrafo, no uno por renglón" {
        val text = listOf(
            "El maestro repetía siempre la misma frase, y ninguno de sus",
            "alumnos la entendió hasta mucho después:",
            "",
            "    La luz no es de quien la enciende, sino de quien la necesita en",
            "    mitad de la tormenta, cuando ya no quedan estrellas en el cielo",
            "    y el mar se ha vuelto una pared negra.",
            "",
            "Nadie apuntó la frase aquella tarde, y al día siguiente ya nadie",
            "recordaba las palabras exactas con las que la había dicho.",
        ).joinToString("\n")
        body(text) shouldBe listOf(
            "El maestro repetía siempre la misma frase, y ninguno de sus alumnos la entendió hasta mucho después:",
            "La luz no es de quien la enciende, sino de quien la necesita en mitad de la tormenta, cuando ya no " +
                "quedan estrellas en el cielo y el mar se ha vuelto una pared negra.",
            "Nadie apuntó la frase aquella tarde, y al día siguiente ya nadie recordaba las palabras exactas " +
                "con las que la había dicho.",
        ).joinToString("\n")
    }

    "cortado a ancho fijo: el párrafo acaba en línea corta con punto, no en una llena ni ante minúscula" {
        // a 66 columnas; «etc.» deja la línea corta, pero la minúscula de abajo la continúa
        val text = listOf(
            "La memoria de trabajo apenas retiene unos pocos elementos a la",
            "vez, y por eso conviene leer despacio cuando el texto es denso y",
            "difícil. Esta línea es llena y acaba en punto, y el párrafo sigue.",
            "Y termina en una línea corta.",
            "El segundo párrafo empieza sin sangría y ocupa también varias",
            "líneas completas, cortadas donde ya no cabía la palabra siguiente",
            "del texto, como hacían los editores de consola, etc.",
            "inevitablemente, sin que nadie lo notara.",
            "Tercer párrafo, de una sola línea que acaba el texto.",
        ).joinToString("\n")
        body(text) shouldBe listOf(
            "La memoria de trabajo apenas retiene unos pocos elementos a la vez, y por eso conviene leer " +
                "despacio cuando el texto es denso y difícil. Esta línea es llena y acaba en punto, y el párrafo " +
                "sigue. Y termina en una línea corta.",
            "El segundo párrafo empieza sin sangría y ocupa también varias líneas completas, cortadas donde ya " +
                "no cabía la palabra siguiente del texto, como hacían los editores de consola, etc. " +
                "inevitablemente, sin que nadie lo notara.",
            "Tercer párrafo, de una sola línea que acaba el texto.",
        ).joinToString("\n")
    }

    "un título muy corto sin línea en blanco detrás no se pega al párrafo" {
        val paragraph = "El faro de la isla llevaba veinte años apagado cuando llegó la nueva farera, que traía " +
            "dos maletas, un gato gris y una caja de libros que pesaba más que todo lo demás junto, y los " +
            "pescadores la miraron con desconfianza desde el muelle hasta que se perdió de vista."
        val text = "CAPÍTULO PRIMERO\n" + wrap(paragraph, 64).joinToString("\n") + "\n\nCAPÍTULO SEGUNDO\n" +
            wrap(paragraph, 64).joinToString("\n")
        body(text) shouldBe "CAPÍTULO PRIMERO\n$paragraph\nCAPÍTULO SEGUNDO\n$paragraph"
    }

    "cortado a ancho fijo con líneas en blanco solo entre capítulos: los párrafos se separan por su forma" {
        val chapters = listOf(
            "CAPÍTULO I" to listOf(
                "El faro de la isla llevaba veinte años apagado cuando llegó la nueva farera. Traía dos maletas, " +
                    "un gato gris y una caja de libros que pesaba más que todo lo demás junto.",
                "Aquella misma noche subió los ciento doce escalones de la torre y limpió los cristales uno por " +
                    "uno, sin prisa y sin descanso.",
            ),
            "CAPÍTULO II" to listOf(
                "Nadie en el pueblo supo nunca cómo lo había conseguido. Las herramientas seguían en su caja, " +
                    "intactas, y el cuarto de las máquinas olía a cerrado.",
                "El gato gris, en cambio, nunca volvió a bajar de la torre, y los niños del pueblo aprendieron a " +
                    "saludarlo desde el muelle.",
            ),
        )
        val text = chapters.joinToString("\n\n") { (title, paragraphs) ->
            title + "\n\n" + paragraphs.joinToString("\n") { wrap(it, 64).joinToString("\n") }
        }
        body(text) shouldBe chapters.flatMap { (title, paragraphs) -> listOf(title) + paragraphs }.joinToString("\n")
    }

    "un párrafo por línea con líneas en blanco solo junto a los títulos no se une en un bloque" {
        val long = "Este párrafo está escrito entero en una sola línea, como los deja un procesador de textos " +
            "al guardar como texto plano, y pasa con holgura de cualquier ancho de corte a mano."
        val text = "Capítulo 1\n\n$long\n$long\nUno corto.\n\nCapítulo 2\n\n$long"
        body(text) shouldBe listOf("Capítulo 1", long, long, "Uno corto.", "Capítulo 2", long).joinToString("\n")
    }

    "los guiones de final de línea se quedan: los une el limpiador de palabras cortadas" {
        val doc = parser.parse("Un párrafo con la concen-\ntración partida en dos líneas.")
        val first = doc.allLines().first()
        first.text shouldBe "Un párrafo con la concen-"
        first.breakAfter shouldBe LineBreak.SPACE
        DocumentComposer.compose(doc).body shouldBe "Un párrafo con la concen- tración partida en dos líneas."
    }

    "párrafos separados por líneas en blanco y cortados a cualquier ancho vuelven enteros (propiedad)" {
        checkAll(propConfig, Fixtures.paragraphs(), Arb.int(60..90)) { paragraphs, width ->
            val text = paragraphs.joinToString("\n\n") { wrap(it, width).joinToString("\n") }
            body(text) shouldBe paragraphs.joinToString("\n")
        }
    }

    "párrafos sangrados sin líneas en blanco vuelven enteros (propiedad)" {
        checkAll(propConfig, Fixtures.paragraphs(), Arb.int(60..90), Arb.boolean()) { paragraphs, width, tab ->
            val indent = if (tab) "\t" else "    "
            val text = paragraphs.joinToString("\n") { indent + wrap(it, width - indent.length).joinToString("\n") }
            body(text) shouldBe paragraphs.joinToString("\n")
        }
    }

    "un párrafo por línea, sin líneas en blanco, se queda como está (propiedad)" {
        checkAll(propConfig, Fixtures.paragraphs(minWords = 30)) { paragraphs ->
            body(paragraphs.joinToString("\n")) shouldBe paragraphs.joinToString("\n")
        }
    }

    "un párrafo corto por línea, sin corte fijo, se queda como está (propiedad)" {
        checkAll(propConfig, Fixtures.shortParagraphs()) { paragraphs ->
            body(paragraphs.joinToString("\n")) shouldBe paragraphs.joinToString("\n")
        }
    }

    "un título y una línea en blanco delante no cambian nada (propiedad)" {
        checkAll(propConfig, Fixtures.shortParagraphs()) { paragraphs ->
            body("Capítulo 3\n\n" + paragraphs.joinToString("\n")) shouldBe
                "Capítulo 3\n" + paragraphs.joinToString("\n")
        }
    }

    "ninguna forma de escribir el texto pierde, inventa ni desordena palabras (propiedad)" {
        checkAll(propConfig, Fixtures.paragraphs(minWords = 10), Arb.int(30..130), Arb.int(0..3)) {
                paragraphs,
                width,
                style,
            ->
            val text = when (style) {
                0 -> paragraphs.joinToString("\n\n") { wrap(it, width).joinToString("\n") }
                1 -> paragraphs.joinToString("\n") { "  " + wrap(it, width).joinToString("\n") }
                2 -> paragraphs.joinToString("\n") { wrap(it, width).joinToString("\n") }
                else -> paragraphs.joinToString("\n")
            }
            val doc = parser.parse(text)
            Fixtures.words(DocumentComposer.compose(doc).body) shouldContainExactly Fixtures.words(text)
            doc.allLines().last().breakAfter shouldBe LineBreak.PARAGRAPH
        }
    }
})

/**
 * Una escena de diálogo tal como la deja un procesador de textos: un párrafo por línea, sin líneas en
 * blanco, con las réplicas y la narración alternándose. Casi toda línea acaba en punto y va seguida de
 * una raya, que es lo que confundía a la detección de párrafos marcados.
 */
private val DIALOGUE_LINES = listOf(
    "—¿Dónde estuviste toda la tarde?",
    "—En la biblioteca, hasta que cerraron.",
    "Ella no contestó. Se levantó, fue a la cocina y volvió con dos tazas.",
    "—¿Y no pensaste en avisar? —preguntó él sin mirarla.",
    "—Sí.",
    "Afuera seguía lloviendo sobre los tejados de la plaza.",
    "—Mentira. La biblioteca cierra a las ocho.",
    "Él dejó el abrigo en el respaldo y se sentó despacio.",
)
