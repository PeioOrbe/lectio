package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.CleaningPipeline
import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.Heading
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.TextLine
import app.lectio.engine.ingest.cleaners.ProsePages.Paragraph
import app.lectio.engine.ingest.cleaners.ProsePages.Title
import app.lectio.engine.ingest.testing.Docs
import app.lectio.engine.ingest.testing.Docs.line
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll

class HeadingCleanerTest : StringSpec({
    val cleaner = HeadingCleaner()

    val prose = Paragraph(
        "La lectura rápida no consiste en mover los ojos más deprisa. El cerebro humano puede procesar " +
            "información visual con enorme rapidez cuando la atención está dirigida, y la comprensión " +
            "depende de la memoria de trabajo más que de la velocidad de los ojos.",
    )

    fun doc(vararg blocks: ProsePages.Block): DocumentModel =
        Docs.doc(ProsePages.page(0, ProsePages.column(blocks.toList())))

    fun headings(doc: DocumentModel): List<Pair<String, Int>> =
        doc.allLines().filter { it.role == LineRole.HEADING }.map { it.text to it.headingLevel }.toList()

    "por tamaño, por negrita y por patrón, con su nivel" {
        val result = cleaner.clean(
            doc(
                Title("CAPÍTULO 3", fontSize = 18f),
                prose,
                Title("La memoria de trabajo", fontSize = 14f),
                prose,
                Title("Un modelo de la atención", bold = true),
                prose,
                Title("1.2 Resultados del estudio"),
                prose,
                Title("II. La fijación ocular"),
                prose,
            ),
        )
        headings(result.doc) shouldContainExactly listOf(
            "CAPÍTULO 3" to 1,
            "La memoria de trabajo" to 2,
            // negrita del tamaño del cuerpo: detrás de los dos tamaños mayores
            "Un modelo de la atención" to 3,
            "1.2 Resultados del estudio" to 3,
            "II. La fijación ocular" to 3,
        )
        result.removed.map { it.text } shouldContainExactly headings(result.doc).map { it.first }
        result.affected shouldBe 5
        DocumentComposer.compose(result.doc).headings.map(Heading::text) shouldContainExactly
            headings(result.doc).map { it.first }
    }

    "el nivel del patrón, cuando todos tienen el tamaño del cuerpo" {
        listOf(
            "CAPÍTULO 3" to 1,
            "Capítulo 3" to 1,
            "IV. La memoria" to 1,
            "1. Introducción" to 1,
            "1.2 Método" to 2,
            "1.2. Método" to 2,
            "1.2.3 Detalle del método" to 3,
        ).forAll { (title, level) ->
            headings(cleaner.clean(doc(prose, Title(title), prose)).doc) shouldContainExactly listOf(title to level)
        }
    }

    "un título de dos líneas con el mismo estilo es uno solo" {
        val result = cleaner.clean(
            Docs.doc(
                ProsePages.page(
                    0,
                    listOf(
                        line("La memoria de trabajo y", y = 60f, bold = true),
                        line("la atención sostenida", y = 74f, bold = true),
                    ) +
                        ProsePages.column(listOf(prose)).map {
                            it.copy(runs = it.runs.map { r -> r.copy(y = r.y + 40f) })
                        },
                ),
            ),
        )
        headings(result.doc) shouldContainExactly
            listOf("La memoria de trabajo y" to 1, "la atención sostenida" to 1)
        result.removed.single().text shouldBe "La memoria de trabajo y la atención sostenida"
        DocumentComposer.compose(result.doc).headings.single().text shouldBe
            "La memoria de trabajo y la atención sostenida"
    }

    "un título grande en dos renglones con su propio interlineado es uno, aunque el primero acabe en coma" {
        val below = ProsePages.column(listOf(prose)).map { it.copy(runs = it.runs.map { r -> r.copy(y = r.y + 60f) }) }
        val result = cleaner.clean(
            Docs.doc(
                ProsePages.page(
                    0,
                    listOf(
                        line("La memoria de trabajo,", y = 60f, fontSize = 18f),
                        line("la atención y la lectura", y = 81.6f, fontSize = 18f),
                    ) + below,
                ),
            ),
        )
        headings(result.doc) shouldContainExactly
            listOf("La memoria de trabajo," to 1, "la atención y la lectura" to 1)
        result.removed.map { it.text } shouldContainExactly listOf("La memoria de trabajo, la atención y la lectura")
        result.affected shouldBe 1
        DocumentComposer.compose(result.doc).body.startsWith("La lectura rápida") shouldBe true
    }

    "un epígrafe en letra grande de más de doce palabras no es título, ni entero ni a trozos" {
        val below = ProsePages.column(listOf(prose)).map { it.copy(runs = it.runs.map { r -> r.copy(y = r.y + 90f) }) }
        val epigraph = listOf(
            line("Leer es la única manera de vivir", y = 60f, fontSize = 16f),
            line("muchas vidas sin salir de casa", y = 79.2f, fontSize = 16f),
            line("y sin pedir permiso a nadie.", y = 98.4f, fontSize = 16f),
        )
        val result = cleaner.clean(Docs.doc(ProsePages.page(0, epigraph + below)))
        headings(result.doc).shouldBeEmpty()
        result.affected shouldBe 0
    }

    "el punto de los miles no es una numeración, y «CAPITULO» sin tilde sí" {
        val body = ProsePages.column(listOf(prose))
        val y0 = body.last().y
        // un párrafo de una línea con hueco encima y debajo que empieza por una cifra con miles
        val thousands = body + listOf(
            line("20.000 personas se manifestaron ayer.", y = y0 + 40f),
            line("La prosa sigue después de la noticia.", y = y0 + 70f),
        )
        headings(cleaner.clean(Docs.doc(ProsePages.page(0, thousands))).doc).shouldBeEmpty()

        // un título numerado seguido de un párrafo que empieza por «1.500»
        val numbered = body + listOf(
            line("2.1 Participantes", y = y0 + 40f),
            line("1.500 personas contestaron el cuestionario, y de ellas", y = y0 + 70f),
            line("la mitad leyó el texto dos veces.", y = y0 + 84f),
        )
        headings(cleaner.clean(Docs.doc(ProsePages.page(0, numbered))).doc) shouldContainExactly
            listOf("2.1 Participantes" to 2)

        headings(cleaner.clean(doc(prose, Title("CAPITULO 4"), prose)).doc) shouldContainExactly
            listOf("CAPITULO 4" to 1)
    }

    "lo que parece título y no lo es" {
        listOf(
            // un párrafo en negrita de más de doce palabras
            listOf(
                line("Este párrafo va entero en negrita porque el autor quiso", y = 60f, bold = true),
                line("destacarlo sobre el resto del capítulo.", y = 74f, bold = true),
            ),
            // acaba en coma o en guion
            listOf(line("La memoria de trabajo,", y = 60f, fontSize = 16f)),
            listOf(line("La memoria de tra-", y = 60f, fontSize = 16f)),
        ).forAll { top ->
            val lines =
                top +
                    ProsePages.column(listOf(prose)).map { it.copy(runs = it.runs.map { r -> r.copy(y = r.y + 40f) }) }
            headings(cleaner.clean(Docs.doc(ProsePages.page(0, lines))).doc).shouldBeEmpty()
        }
    }

    "el nombre de una bibliografía es título con la letra del cuerpo, si está aislado" {
        listOf(
            "Bibliografía",
            "BIBLIOGRAFÍA",
            "Bibliografía.",
            "Referencias",
            "referencias bibliográficas",
            "Obras citadas",
            "Bibliography",
            "REFERENCES.",
            "Works cited",
            // las dos formas que BibliographyCleaner ya admitía y aquí no llegaban a título
            "Referencias:",
            "7. Bibliografía",
        ).forAll { title ->
            headings(cleaner.clean(withReferences(prose, title, gap = 40f)).doc) shouldContainExactly
                listOf(title to 1)
        }
        // sin hueco encima es una línea más del párrafo, y con algo más que el nombre no es título
        headings(cleaner.clean(withReferences(prose, "Bibliografía", gap = Docs.LEADING)).doc).shouldBeEmpty()
        headings(cleaner.clean(withReferences(prose, "Referencias a la obra de Ortega", gap = 40f)).doc)
            .shouldBeEmpty()
    }

    "con su título en la letra del cuerpo, la bibliografía se detecta (docs/05 §3.8)" {
        // las tres formas que abren sección: el nombre solo, con dos puntos y con su numeración
        listOf("Referencias", "Referencias:", "7. Bibliografía").forAll { title ->
            val doc = withReferences(prose, title, gap = 40f)
            val result = CleaningPipeline(listOf(HeadingCleaner(), BibliographyCleaner())).run(doc)
            DocumentComposer.compose(result.cleaned).bibliography shouldContainExactly listOf(title) + REFERENCES
            // sin el título, la misma lista se queda en el cuerpo
            CleaningPipeline(listOf(BibliographyCleaner())).run(doc).cleaned shouldBe doc
        }
    }

    "sin geometría, el nombre de la bibliografía es título si es un párrafo propio" {
        val own = Docs.plain(
            "Texto del capítulo." to LineBreak.PARAGRAPH,
            "Bibliografía" to LineBreak.PARAGRAPH,
            REFERENCES.first() to LineBreak.PARAGRAPH,
        )
        headings(cleaner.clean(own).doc) shouldContainExactly listOf("Bibliografía" to 1)
        val inside = Docs.plain(
            "El texto sigue con la" to LineBreak.SPACE,
            "Bibliografía" to LineBreak.SPACE,
            "de García." to LineBreak.PARAGRAPH,
        )
        headings(cleaner.clean(inside).doc).shouldBeEmpty()
    }

    "una línea mayor sin hueco encima no es título" {
        val body = ProsePages.column(listOf(prose))
        val tight = line("Una frase en letra mayor", y = body.last().y + Docs.LEADING, fontSize = 13f)
        headings(cleaner.clean(Docs.doc(ProsePages.page(0, body + tight))).doc).shouldBeEmpty()
    }

    "una lista numerada no es título, ni dentro de un párrafo ni aislada" {
        val body = ProsePages.column(listOf(prose))
        val y0 = body.last().y
        val inside = body + listOf(
            line("1. Leer el texto con calma.", y = y0 + 14f),
            line("Después se sigue con la prosa.", y = y0 + 28f),
        )
        headings(cleaner.clean(Docs.doc(ProsePages.page(0, inside))).doc).shouldBeEmpty()

        val isolated = body + listOf(
            line("1. Leer el texto", y = y0 + 40f),
            line("2. Contestar las preguntas", y = y0 + 54f),
            line("3. Repasar los errores", y = y0 + 68f),
            line("Y después se sigue con la prosa del capítulo.", y = y0 + 100f),
        )
        headings(cleaner.clean(Docs.doc(ProsePages.page(0, isolated))).doc).shouldBeEmpty()

        // con hueco entre los puntos, cada uno está aislado: los delata el vecino con la misma numeración
        val spaced = body + listOf(
            line("1. Leer el texto", y = y0 + 40f),
            line("2. Contestar las preguntas", y = y0 + 70f),
            line("3. Repasar los errores", y = y0 + 100f),
            line("Y después se sigue con la prosa del capítulo.", y = y0 + 130f),
        )
        headings(cleaner.clean(Docs.doc(ProsePages.page(0, spaced))).doc).shouldBeEmpty()
    }

    "sin geometría, solo el patrón en un párrafo propio y corto" {
        val plain = Docs.plain(
            "CAPÍTULO 1" to LineBreak.PARAGRAPH,
            "Texto del capítulo que sigue" to LineBreak.SPACE,
            "en otra línea." to LineBreak.PARAGRAPH,
            "1.1 Primeros pasos" to LineBreak.PARAGRAPH,
            "Más texto." to LineBreak.PARAGRAPH,
            "1. Comprar pan" to LineBreak.PARAGRAPH,
            "2. Comprar leche" to LineBreak.PARAGRAPH,
            "1998. Aquel año todo cambió y nada volvió a ser igual en la ciudad de siempre." to LineBreak.PARAGRAPH,
            "2. Una línea que sigue" to LineBreak.SPACE,
            "en la siguiente." to LineBreak.PARAGRAPH,
            "Negrita imposible" to LineBreak.PARAGRAPH,
        )
        val result = cleaner.clean(plain)
        headings(result.doc) shouldContainExactly listOf("CAPÍTULO 1" to 1, "1.1 Primeros pasos" to 2)
    }

    "los títulos que ya llegan marcados se respetan" {
        val marked = Docs.plain("Introducción" to LineBreak.PARAGRAPH, "Texto." to LineBreak.PARAGRAPH).let { d ->
            d.mapPages { p ->
                p.copy(lines = listOf(p.lines[0].copy(role = LineRole.HEADING, headingLevel = 2), p.lines[1]))
            }
        }
        val result = cleaner.clean(marked)
        result.doc shouldBe marked
        result.removed.shouldBeEmpty()
        cleaner.id shouldBe CleanerIds.HEADINGS
    }

    /**
     * B1 y B3 de la revisión de la capa B: en un EPUB los títulos vienen marcados, y adivinarlos por el patrón
     * hacía capítulos que el libro no tiene y duplicaba el título que el índice ya había puesto. El mismo
     * documento sin la marca de estructura sí los promueve: así se ve que la fila no pasa por nada.
     */
    "con estructura propia (un EPUB) no se adivina ningún título: los marcados se quedan y nada más" {
        val lines = Docs.plain(
            "Capítulo 3" to LineBreak.PARAGRAPH,
            "1. El problema" to LineBreak.PARAGRAPH,
            "Texto del primer apartado, con su punto final." to LineBreak.PARAGRAPH,
            "2. La hipótesis" to LineBreak.PARAGRAPH,
            "Texto del segundo apartado." to LineBreak.PARAGRAPH,
            "IV. La fijación ocular" to LineBreak.PARAGRAPH,
            "Capítulo aparte merece su madre." to LineBreak.PARAGRAPH,
            "Bibliografía" to LineBreak.PARAGRAPH,
            REFERENCES.first() to LineBreak.PARAGRAPH,
        ).mapPages { p ->
            // el título que el índice reclamó ya llega como tal, como lo deja el extractor del EPUB
            p.copy(lines = listOf(p.lines[0].copy(role = LineRole.HEADING, headingLevel = 1)) + p.lines.drop(1))
        }
        val structured = lines.copy(meta = lines.meta.copy(structured = true))

        val result = cleaner.clean(structured)

        result.doc shouldBe structured
        result.removed.shouldBeEmpty()
        result.affected shouldBe 0
        DocumentComposer.compose(result.doc).headings shouldContainExactly listOf(Heading("Capítulo 3", 1, 0))
        // sin la marca, la detección de §3.7 sigue como estaba
        headings(cleaner.clean(lines).doc) shouldContainExactly listOf(
            "Capítulo 3" to 1,
            "1. El problema" to 1,
            "2. La hipótesis" to 1,
            "IV. La fijación ocular" to 1,
            "Capítulo aparte merece su madre." to 1,
            "Bibliografía" to 1,
        )
    }

    /** B1: el título de un capítulo escrito en un `<p>`, detrás de la etiqueta del índice, no da «X · X». */
    "con estructura propia, el párrafo que repite el título del índice no se vuelve otro título" {
        val doc = Docs.plain(
            "Capítulo 1" to LineBreak.PARAGRAPH,
            "Capítulo 1" to LineBreak.PARAGRAPH,
            "Era de noche y nadie hablaba en la casa." to LineBreak.PARAGRAPH,
        ).let { d ->
            d.copy(meta = d.meta.copy(structured = true)).mapPages { p ->
                p.copy(lines = listOf(p.lines[0].copy(role = LineRole.HEADING, headingLevel = 1)) + p.lines.drop(1))
            }
        }

        val composed = DocumentComposer.compose(cleaner.clean(doc).doc)

        composed.headings shouldContainExactly listOf(Heading("Capítulo 1", 1, 0))
        composed.body shouldBe "Capítulo 1\nEra de noche y nadie hablaba en la casa."
    }

    "la configuración rechaza valores sin sentido" {
        runCatching { HeadingConfig(maxWords = 0) }.isFailure shouldBe true
        runCatching { HeadingConfig(minSizeRatio = 0.9f) }.isFailure shouldBe true
    }

    "la prosa sin títulos se queda como está, en una columna o en dos (propiedad)" {
        checkAll(SpanishText.config, ProsePages.singleColumn, ProsePages.twoColumns) { one, (two, _) ->
            val doc = DocumentModel(listOf(one, two.copy(index = 1)))
            val result = cleaner.clean(doc)
            result.doc shouldBe doc
            result.affected shouldBe 0
        }
    }

    "encuentra exactamente los títulos que hay entre la prosa, y no toca nada más (propiedad)" {
        checkAll(SpanishText.config, pagesWithTitles()) { (blocks, titles) ->
            val page = ProsePages.page(0, ProsePages.column(blocks, maxLines = 200))
            val result = cleaner.clean(Docs.doc(page))
            val lines = result.doc.pages.single().lines
            lines.filter { it.role == LineRole.HEADING }.map(TextLine::text) shouldContainExactly titles
            lines.map { it.copy(role = LineRole.BODY, headingLevel = 0) } shouldContainExactly page.lines
        }
    }
})

/** Dos referencias de una línea, con su año y su puntuación. */
private val REFERENCES = listOf(
    "García, J. (1998). La memoria de trabajo. Madrid: Cátedra.",
    "Pérez, A. (2004). Leer deprisa. Barcelona: Ariel.",
)

/**
 * Una página con [prose] y, debajo, [title] con la letra del cuerpo a [gap] puntos de la última
 * línea y las [REFERENCES] dos interlineados más abajo.
 */
private fun withReferences(
    prose: ProsePages.Paragraph,
    title: String,
    gap: Float,
): DocumentModel {
    val body = ProsePages.column(listOf(prose))
    val y = body.last().y + gap
    val references = REFERENCES.mapIndexed { i, text -> line(text, y = y + 2 * Docs.LEADING + i * Docs.LEADING) }
    return Docs.doc(ProsePages.page(0, body + line(title, y = y) + references))
}

/** Cifras con punto de miles al principio de un párrafo: no son la numeración de un título. */
private val THOUSANDS = listOf("1.000", "1.500", "20.000", "12.500")

/** Párrafos de al menos treinta palabras (tres renglones o más) con títulos de los tres tipos entre ellos. */
private fun pagesWithTitles(): Arb<Pair<List<ProsePages.Block>, List<String>>> = arbitrary { rs ->
    val random = rs.random
    val words = SpanishText.text(minWords = 200, maxWords = 400).sample(rs).value.split(Regex("\\s+"))
    val paragraphs = words.filter {
        it.isNotEmpty()
    }.chunked(30).filter { it.size == 30 }.map { Paragraph(it.joinToString(" ")) }
    val blocks = ArrayList<ProsePages.Block>()
    val titles = ArrayList<String>()
    for (p in paragraphs) {
        if (random.nextInt(3) == 0) {
            val name = List(random.nextInt(1, 6)) { SpanishText.words.random(random) }.joinToString(" ")
                .replaceFirstChar { it.uppercaseChar() }
            val n = random.nextInt(1, 20)
            val title = when (random.nextInt(5)) {
                0 -> Title(name, fontSize = 16f)
                1 -> Title(name, bold = true)
                2 -> Title("CAPÍTULO $n")
                3 -> Title(listOf("I", "II", "IV", "IX", "XII").random(random) + ". " + name)
                // numerados con una, dos o tres partes, junto a párrafos que empiezan por «1.000»
                else -> {
                    val number = listOf("$n.", "$n.${random.nextInt(1, 10)}", "$n.2.${random.nextInt(1, 10)}")
                    Title(number.random(random) + " " + name)
                }
            }
            blocks += title
            titles += title.text
        }
        blocks += if (random.nextInt(4) == 0) Paragraph(THOUSANDS.random(random) + " " + p.text) else p
    }
    blocks to titles
}
