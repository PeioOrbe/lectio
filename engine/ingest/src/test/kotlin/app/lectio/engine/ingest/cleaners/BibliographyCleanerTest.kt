package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.CleaningPipeline
import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.TextLine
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

class BibliographyCleanerTest : StringSpec({
    val cleaner = BibliographyCleaner()
    val prose = ProsePages.column(
        ProsePages.paragraphs(
            "La lectura rápida no consiste en mover los ojos más deprisa. El cerebro humano puede procesar " +
                "información visual con enorme rapidez cuando la atención está dirigida.",
        ),
    )

    fun heading(
        text: String,
        y: Float,
        level: Int = 1,
    ): TextLine = line(text, y = y, fontSize = 14f, role = LineRole.HEADING, headingLevel = level)

    /** Tres referencias con sangría francesa: la primera línea al margen, las continuaciones a 1 em. */
    fun references(top: Float): List<TextLine> = listOf(
        line("García, J. (1998). La memoria de trabajo", y = top),
        line("y la lectura. Madrid: Cátedra.", x = Docs.LEFT + Docs.BODY_SIZE, y = top + 14f),
        line("Pérez, A. (2004). Leer deprisa: mitos y", y = top + 28f),
        line("datos. Barcelona: Ariel.", x = Docs.LEFT + Docs.BODY_SIZE, y = top + 42f),
        line("Núñez, M. (2011). La atención. Bilbao: Desclée.", y = top + 56f),
    )

    val entries = listOf(
        "García, J. (1998). La memoria de trabajo y la lectura. Madrid: Cátedra.",
        "Pérez, A. (2004). Leer deprisa: mitos y datos. Barcelona: Ariel.",
        "Núñez, M. (2011). La atención. Bilbao: Desclée.",
    )

    fun page(lines: List<TextLine>): DocumentModel = Docs.doc(ProsePages.page(0, lines))

    "con su título y densa: el título y las entradas pasan a bibliografía hasta el siguiente título" {
        val after = listOf(heading("Apéndice", y = 360f), line("Un texto que sigue en el cuerpo.", y = 390f))
        val doc = page(prose + heading("Bibliografía", y = 250f) + references(top = 280f) + after)
        val result = cleaner.clean(doc)
        val lines = result.doc.pages.single().lines

        lines.take(prose.size) shouldContainExactly prose
        lines.subList(prose.size, prose.size + 6).map { it.role } shouldBe List(6) { LineRole.BIBLIOGRAPHY }
        lines.subList(prose.size, prose.size + 6).map { it.headingLevel }.distinct() shouldContainExactly listOf(0)
        lines.takeLast(2) shouldContainExactly after
        result.removed.map { it.text } shouldContainExactly listOf("Bibliografía") + entries
        result.affected shouldBe 6

        val composed = DocumentComposer.compose(result.doc)
        composed.bibliography shouldContainExactly listOf("Bibliografía") + entries
        composed.headings.map { it.text } shouldContainExactly listOf("Apéndice")
    }

    "sin el título no se marca nada, por densa que sea la lista" {
        val doc = page(prose + references(top = 280f))
        val result = cleaner.clean(doc)
        result.doc shouldBe doc
        result.removed.shouldBeEmpty()
    }

    "con el título pero con prosa debajo no es bibliografía" {
        val doc = page(listOf(heading("Referencias", y = 40f)) + prose)
        cleaner.clean(doc).doc shouldBe doc
    }

    "los nombres del título, con numeración o sin ella y sin distinguir mayúsculas" {
        listOf(
            "Bibliografía" to true,
            "BIBLIOGRAFÍA" to true,
            "Referencias bibliográficas" to true,
            "7. Referencias" to true,
            "II. Bibliografía" to true,
            "Obras citadas" to true,
            "Works Cited" to true,
            "References:" to true,
            "Bibliography" to true,
            "Referencias cruzadas" to false,
            "Sobre la bibliografía" to false,
        ).forAll { (title, marked) ->
            val doc = page(listOf(heading(title, y = 40f)) + references(top = 70f))
            val roles = cleaner.clean(doc).doc.allLines().map { it.role }.distinct().toList()
            val expected = if (marked) listOf(LineRole.BIBLIOGRAPHY) else listOf(LineRole.HEADING, LineRole.BODY)
            roles shouldContainExactly expected
        }
    }

    "los apartados más profundos quedan dentro; uno del mismo nivel la cierra" {
        val lines = listOf(heading("Bibliografía", y = 60f)) +
            heading("Fuentes primarias", y = 90f, level = 2) +
            references(top = 110f) +
            heading("Fuentes secundarias", y = 190f, level = 2) +
            references(top = 210f) +
            heading("Índice", y = 300f) +
            line("Atención, 12.", y = 330f)
        val result = cleaner.clean(page(lines))
        val roles = result.doc.pages.single().lines.map { it.role }
        roles.dropLast(2).distinct() shouldContainExactly listOf(LineRole.BIBLIOGRAPHY)
        roles.takeLast(2) shouldContainExactly listOf(LineRole.HEADING, LineRole.BODY)
        DocumentComposer.compose(result.doc).bibliography shouldContainExactly
            listOf("Bibliografía", "Fuentes primarias") + entries + "Fuentes secundarias" + entries
    }

    "las notas al pie de la sección siguen siendo notas" {
        val note = line("1 Una nota.", y = 500f, fontSize = 8f, role = LineRole.FOOTNOTE)
        val result = cleaner.clean(page(listOf(heading("Bibliografía", y = 60f)) + references(top = 90f) + note))
        result.doc.pages.single().lines.last() shouldBe note
    }

    "sin geometría: las entradas por las uniones del extractor" {
        val plain = Docs.plain(
            "Referencias" to LineBreak.PARAGRAPH,
            "García, J. (1998). La memoria de trabajo" to LineBreak.SPACE,
            "y la lectura. Madrid: Cátedra." to LineBreak.PARAGRAPH,
            "Pérez, A. (2004). Leer deprisa: mitos y datos. Barcelona: Ariel." to LineBreak.PARAGRAPH,
            // sin uniones decididas: acaba en punto y la siguiente empieza en mayúscula
            "Núñez, M. (2011). La atención. Bilbao: Desclée." to LineBreak.UNDECIDED,
            "Olaizola, K. (2020). Leer en euskera. Donostia: Elkar." to LineBreak.UNDECIDED,
        ).mapPages { p ->
            p.copy(lines = listOf(p.lines[0].copy(role = LineRole.HEADING, headingLevel = 1)) + p.lines.drop(1))
        }
        val result = cleaner.clean(plain)
        DocumentComposer.compose(result.doc).bibliography shouldContainExactly listOf("Referencias") + entries +
            "Olaizola, K. (2020). Leer en euskera. Donostia: Elkar."
        cleaner.id shouldBe CleanerIds.BIBLIOGRAPHY
    }

    "sangría de primera línea: las entradas empiezan sangradas" {
        val lines = listOf(heading("Bibliografía", y = 60f)) + references(top = 90f).map { l ->
            val x = if (l.x > Docs.LEFT) Docs.LEFT else Docs.LEFT + Docs.BODY_SIZE
            l.copy(runs = l.runs.map { it.copy(x = x) })
        }
        DocumentComposer.compose(cleaner.clean(page(lines)).doc).bibliography shouldContainExactly
            listOf("Bibliografía") + entries
    }

    "referencias al estilo Chicago, sin paréntesis y con títulos largos, también son bibliografía" {
        val lines = hanging(CHICAGO, x = Docs.LEFT, top = 90f)
        val result = cleaner.clean(page(prose + heading("Bibliografía", y = 60f) + lines))
        result.doc.pages.single().lines.drop(prose.size).map { it.role }.distinct() shouldContainExactly
            listOf(LineRole.BIBLIOGRAPHY)
        DocumentComposer.compose(result.doc).bibliography shouldContainExactly listOf("Bibliografía") + CHICAGO
    }

    "con márgenes alternos, las entradas de la página impar se separan igual" {
        val even = hanging(CHICAGO.take(3), x = Docs.LEFT, top = 90f)
        val odd = hanging(CHICAGO.drop(3), x = Docs.LEFT + 20f, top = 60f)
        val doc = Docs.doc(
            ProsePages.page(0, prose + heading("Bibliografía", y = 60f) + even),
            ProsePages.page(1, odd),
        )
        DocumentComposer.compose(cleaner.clean(doc).doc).bibliography shouldContainExactly
            listOf("Bibliografía") + CHICAGO
    }

    "una entrada que salta de página sigue siendo una" {
        val all = hanging(CHICAGO.take(4), x = Docs.LEFT, top = 90f)
        // el último renglón de la cuarta entrada pasa a la página siguiente, con los márgenes de la impar
        val tail = all.last().let { l -> l.copy(runs = l.runs.map { it.copy(x = it.x + 20f, y = 60f) }) }
        val rest = hanging(CHICAGO.drop(4), x = Docs.LEFT + 20f, top = 74f)
        val doc = Docs.doc(
            ProsePages.page(0, listOf(heading("Bibliografía", y = 60f)) + all.dropLast(1)),
            ProsePages.page(1, listOf(tail) + rest),
        )
        DocumentComposer.compose(cleaner.clean(doc).doc).bibliography shouldContainExactly
            listOf("Bibliografía") + CHICAGO
    }

    "referencias a dos columnas: cada columna con su margen" {
        val left = hanging(CHICAGO.take(3), x = Docs.LEFT, top = 90f, maxRow = 28)
        val right = hanging(CHICAGO.drop(3), x = ProsePages.RIGHT_X, top = 90f, maxRow = 28)
        val doc = page(listOf(heading("Bibliografía", y = 60f)) + left + right)
        DocumentComposer.compose(cleaner.clean(doc).doc).bibliography shouldContainExactly
            listOf("Bibliografía") + CHICAGO
    }

    "la configuración rechaza valores sin sentido" {
        runCatching { BibliographyConfig(minYearsPerWord = -1.0) }.isFailure shouldBe true
        runCatching { BibliographyConfig(columnGapFraction = 0f) }.isFailure shouldBe true
    }

    "los cuatro limpiadores en su orden: columnas, notas, títulos y bibliografía" {
        val leftText = "El cerebro humano puede procesar información visual con enorme rapidez cuando la " +
            "atención está dirigida. La comprensión depende de la memoria de trabajo."
        val rightText = "La lectura rápida no consiste en mover los ojos más deprisa, sino en reducir las " +
            "regresiones y sostener la atención durante todo el texto."
        val left = ProsePages.column(ProsePages.paragraphs(leftText), width = ProsePages.HALF_WIDTH)
            .map { l -> l.copy(runs = l.runs.map { it.copy(y = it.y + 40f) }) }
        val right = ProsePages.column(
            ProsePages.paragraphs(rightText),
            x = ProsePages.RIGHT_X,
            width = ProsePages.HALF_WIDTH,
        )
            .map { l -> l.copy(runs = l.runs.map { it.copy(y = it.y + 40f) }) }
        // la llamada, detrás de «humano» en el primer renglón de la izquierda
        val first = left.first().runs.single()
        val cut = first.text.indexOf("humano") + "humano".length
        val called = left.first().copy(
            runs = listOf(
                first.copy(text = first.text.substring(0, cut), width = cut * Docs.CHAR_WIDTH),
                first.copy(
                    text = "1",
                    x = first.x + cut * Docs.CHAR_WIDTH,
                    y = first.y - 4f,
                    width = 4f,
                    fontSize = 7f,
                ),
                first.copy(
                    text = first.text.substring(cut),
                    x = first.x + cut * Docs.CHAR_WIDTH + 4f,
                    width = first.width - cut * Docs.CHAR_WIDTH - 4f,
                ),
            ),
        )
        val title = line("CAPÍTULO 1", x = 150f, y = 60f, fontSize = 16f, width = 120f)
        val note = line("1 Una nota al pie de la primera columna.", y = 480f, fontSize = 8f, width = 140f)
        val page0 = ProsePages.page(
            0,
            (listOf(title, note, called) + left.drop(1) + right).sortedWith(
                compareBy({
                    it.y
                }, { it.x }),
            ),
        )
        val page1 = ProsePages.page(1, listOf(line("Bibliografía", y = 60f, fontSize = 14f)) + references(top = 90f))

        val pipeline = CleaningPipeline(
            listOf(ColumnCleaner(), FootnoteCleaner(), HeadingCleaner(), BibliographyCleaner()),
        )
        pipeline.ids shouldContainExactly CleanerIds.ORDER.filter { it in pipeline.ids }
        val composed = DocumentComposer.compose(pipeline.run(Docs.doc(page0, page1)).cleaned)

        composed.headings.map { it.text to it.level } shouldContainExactly listOf("CAPÍTULO 1" to 1)
        composed.body shouldBe (left + right).joinToString("\n") { DocumentComposer.tidy(it.text) }
        composed.footnotes shouldContainExactly listOf("1 Una nota al pie de la primera columna.")
        composed.bibliography shouldContainExactly listOf("Bibliografía") + entries
    }

    "una sección de referencias generada se aparta entera, entrada a entrada (propiedad)" {
        checkAll(SpanishText.config, bibliographies()) { (refs, lines) ->
            val doc = page(prose + heading("Bibliografía", y = 40f) + lines)
            val result = cleaner.clean(doc)
            result.doc.pages.single().lines.drop(prose.size).map { it.role }.distinct() shouldContainExactly
                listOf(LineRole.BIBLIOGRAPHY)
            DocumentComposer.compose(result.doc).bibliography shouldContainExactly listOf("Bibliografía") + refs
            result.affected shouldBe lines.size + 1
        }
    }

    "la prosa bajo un título de «Referencias» no se toca (propiedad)" {
        checkAll(SpanishText.config, ProsePages.singleColumn) { page ->
            val doc = Docs.doc(page.copy(lines = listOf(heading("Referencias", y = 30f)) + page.lines))
            cleaner.clean(doc).doc shouldBe doc
        }
    }
})

/**
 * Seis referencias al estilo Chicago, como las de un ensayo en español: nombre completo, sin
 * paréntesis y con títulos largos. Tienen menos puntuación por palabra que las de APA.
 */
private val CHICAGO = listOf(
    "Cassany, Daniel. Tras las líneas: sobre la lectura contemporánea. Barcelona: Anagrama, 2006.",
    "Cuetos Vega, Fernando. Psicología de la lectura. Barcelona: Wolters Kluwer, 2008.",
    "Dehaene, Stanislas. El cerebro lector: últimas noticias de las neurociencias sobre la lectura, " +
        "la enseñanza, el aprendizaje y la dislexia. Buenos Aires: Siglo Veintiuno, 2014.",
    "Manguel, Alberto. Una historia de la lectura. Madrid: Alianza Editorial, 1998.",
    "Ortega y Gasset, José. La rebelión de las masas. Madrid: Revista de Occidente, 1930.",
    "Cervantes Saavedra, Miguel de. El ingenioso hidalgo don Quijote de la Mancha. Madrid: Juan de la Cuesta, 1605.",
)

/**
 * [refs] con sangría francesa desde [x] y la línea base [top]: la primera línea de cada una al
 * margen, las demás a 1 em, en renglones de [maxRow] caracteres como mucho.
 */
private fun hanging(
    refs: List<String>,
    x: Float,
    top: Float,
    maxRow: Int = MAX_ROW,
): List<TextLine> {
    val lines = ArrayList<TextLine>()
    var y = top
    for (ref in refs) {
        val rows = ArrayList<StringBuilder>()
        for (word in ref.split(' ')) {
            if (rows.isEmpty() || rows.last().length + 1 + word.length > maxRow) rows += StringBuilder()
            if (rows.last().isNotEmpty()) rows.last().append(' ')
            rows.last().append(word)
        }
        rows.forEachIndexed { i, row ->
            lines += line(row.toString(), x = if (i == 0) x else x + Docs.BODY_SIZE, y = y)
            y += Docs.LEADING
        }
    }
    return lines
}

private val SURNAMES = listOf("García", "Martínez", "Ibáñez", "Olaizola", "Núñez", "Pérez", "Etxeberria")
private val CITIES = listOf("Madrid", "Barcelona", "Bilbao", "Salamanca", "México")
private val PUBLISHERS = listOf("Cátedra", "Ariel", "Siglo XXI", "Alianza Editorial", "Desclée")

/** Referencias con sangría francesa, partidas en renglones de 50 caracteres como mucho. */
private fun bibliographies(): Arb<Pair<List<String>, List<TextLine>>> = arbitrary { rs ->
    val random = rs.random
    val refs = List(random.nextInt(1, 12)) {
        val title = List(random.nextInt(2, 9)) { SpanishText.words.random(random) }.joinToString(" ")
            .replaceFirstChar { it.uppercaseChar() }
        "${SURNAMES.random(random)}, ${('A'..'Z').random(random)}. (${random.nextInt(1900, 2027)}). " +
            "$title. ${CITIES.random(random)}: ${PUBLISHERS.random(random)}."
    }
    refs to hanging(refs, x = Docs.LEFT, top = 70f)
}

private const val MAX_ROW = 50
