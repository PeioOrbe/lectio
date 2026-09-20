package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextLine
import app.lectio.engine.ingest.TextRun
import app.lectio.engine.ingest.testing.Docs
import app.lectio.engine.ingest.testing.Docs.line
import app.lectio.engine.tokenizer.SpanishSyllables
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

class ParagraphCleanerTest : StringSpec({
    val cleaner = ParagraphCleaner()
    val config = ParagraphConfig()

    fun breaks(doc: DocumentModel): List<LineBreak> = cleaner.clean(doc).doc.allLines()
        .filter { it.role == LineRole.BODY }
        .map { it.breakAfter }
        .toList()

    fun body(doc: DocumentModel): String = DocumentComposer.compose(cleaner.clean(doc).doc).body

    "ninguna señal sola basta, dos sí (docs/05 §3.5)" {
        val alone = listOf(
            BreakSignals(terminalPunctuation = true),
            BreakSignals(shortLine = true),
            BreakSignals(indentedNext = true),
            BreakSignals(verticalGap = true),
            BreakSignals(fontChange = true),
        )
        alone.forAll { config.isParagraphEnd(it) shouldBe false }
        listOf(
            BreakSignals(terminalPunctuation = true, indentedNext = true) to true,
            BreakSignals(terminalPunctuation = true, verticalGap = true) to true,
            BreakSignals(terminalPunctuation = true, fontChange = true) to true,
            BreakSignals(shortLine = true, indentedNext = true) to true,
            BreakSignals(indentedNext = true, verticalGap = true) to true,
            // en texto justificado solo la última línea de un párrafo se queda corta
            BreakSignals(terminalPunctuation = true, shortLine = true) to true,
            // en bandera una línea corta no dice tanto
            BreakSignals(terminalPunctuation = true, shortLine = true, justified = false) to false,
            // la minúscula anula una señal fuerte y otra débil, pero no tres
            BreakSignals(terminalPunctuation = true, indentedNext = true, lowercaseNext = true) to false,
            BreakSignals(terminalPunctuation = true, indentedNext = true, verticalGap = true, lowercaseNext = true) to
                true,
        ).forAll { (signals, end) -> config.isParagraphEnd(signals) shouldBe end }
    }

    "sin geometría la línea corta se mide en caracteres, y un punto final solo no basta" {
        // un TXT cortado a mano y sin líneas en blanco: una frase que acaba a final de línea no acaba el párrafo
        val doc = Docs.plain(
            "El cerebro humano puede procesar la información visual con" to LineBreak.UNDECIDED,
            "enorme rapidez. La atención sostenida retiene lo leído." to LineBreak.UNDECIDED,
            "Después la lectura sigue su curso sin detenerse, etc." to LineBreak.UNDECIDED,
            "y sin cansarse." to LineBreak.UNDECIDED,
            "«¿Y ahora qué?»" to LineBreak.UNDECIDED,
            "Otro párrafo" to LineBreak.PARAGRAPH,
            "Último." to LineBreak.UNDECIDED,
        )
        breaks(doc) shouldContainExactly listOf(
            LineBreak.SPACE,
            LineBreak.SPACE,
            LineBreak.SPACE,
            LineBreak.PARAGRAPH,
            LineBreak.PARAGRAPH,
            LineBreak.PARAGRAPH,
            LineBreak.PARAGRAPH,
        )
        cleaner.clean(doc).affected shouldBe 3
        body(doc).lines() shouldContainExactly listOf(
            "El cerebro humano puede procesar la información visual con enorme rapidez. La atención sostenida " +
                "retiene lo leído. Después la lectura sigue su curso sin detenerse, etc. y sin cansarse.",
            "«¿Y ahora qué?»",
            "Otro párrafo",
            "Último.",
        )
    }

    "un punto a final de línea llena, sin sangría detrás, sigue dentro del párrafo" {
        val doc = Docs.doc(
            column(
                0,
                ">El cerebro humano puede procesar información visual con",
                "enorme rapidez cuando la atención está bien dirigida. La",
                "memoria de trabajo retiene lo leído durante unos segundos.",
                "Después, la lectura sigue su curso sin detenerse nunca.¶",
                ">Segundo párrafo, con su sangría, que ocupa una sola línea.¶",
                ">Tercer párrafo.¶",
            ),
        )
        breaks(doc) shouldContainExactly listOf(
            LineBreak.SPACE,
            LineBreak.SPACE,
            LineBreak.SPACE,
            LineBreak.PARAGRAPH,
            LineBreak.PARAGRAPH,
            LineBreak.PARAGRAPH,
        )
    }

    "sin sangría, una línea corta con punto en texto justificado acaba el párrafo" {
        val doc = Docs.doc(
            column(
                0,
                "El cerebro humano puede procesar información visual con",
                "enorme rapidez cuando la atención está bien dirigida y la",
                "memoria de trabajo retiene lo leído.¶",
                "La lectura sigue después su curso sin detenerse, y cada",
                "línea de este bloque llega hasta el margen derecho de la",
                "columna, como en cualquier libro.¶",
            ),
        )
        breaks(doc) shouldContainExactly listOf(
            LineBreak.SPACE,
            LineBreak.SPACE,
            LineBreak.PARAGRAPH,
            LineBreak.SPACE,
            LineBreak.SPACE,
            LineBreak.PARAGRAPH,
        )
    }

    "un salto vertical mayor que el interlineado separa párrafos sin sangría" {
        val y = Docs.FIRST_BASELINE
        val lead = Docs.LEADING
        val page = Page(
            0,
            Docs.PAGE_WIDTH,
            Docs.PAGE_HEIGHT,
            listOf(
                row("El cerebro humano puede procesar información visual con", y),
                row("enorme rapidez cuando la atención está bien dirigida.", y + lead),
                row("La memoria de trabajo retiene lo leído durante unos pocos", y + 2.5f * lead),
                row("segundos y después lo olvida si no se repasa enseguida.", y + 3.5f * lead),
                row("Porque el repaso fija lo aprendido en la memoria larga y", y + 4.5f * lead),
                row("la hace duradera.", y + 5.5f * lead),
            ),
        )
        breaks(Docs.doc(page)) shouldContainExactly listOf(
            LineBreak.SPACE,
            LineBreak.PARAGRAPH,
            LineBreak.SPACE,
            LineBreak.SPACE,
            LineBreak.SPACE,
            LineBreak.PARAGRAPH,
        )
    }

    "una cita en cuerpo menor es otro bloque, y el texto que la presenta también" {
        val y = Docs.FIRST_BASELINE
        val lead = Docs.LEADING
        val page = Page(
            0,
            Docs.PAGE_WIDTH,
            Docs.PAGE_HEIGHT,
            listOf(
                row(">Como escribió el autor en su tratado sobre la memoria:", y),
                line("La memoria es el arte de volver a leer.", x = 70f, y = y + lead, fontSize = 9f, width = 280f),
                line("Así lo dijo en su día.", x = 70f, y = y + 2 * lead, fontSize = 9f, width = 100f),
                row("El resto del capítulo trata de otra cosa muy distinta y", y + 3 * lead),
                row("sigue aquí mismo.¶", y + 4 * lead),
            ),
        )
        breaks(Docs.doc(page)) shouldContainExactly listOf(
            LineBreak.PARAGRAPH,
            LineBreak.SPACE,
            LineBreak.PARAGRAPH,
            LineBreak.SPACE,
            LineBreak.PARAGRAPH,
        )
    }

    "una línea corta sin punto a final de página que sigue en minúscula se une, con una nota en medio" {
        val end = column(
            4,
            ">El cerebro humano puede procesar información visual con",
            "enorme rapidez cuando la atención está bien dirigida y",
            "sostiene lo leído en la memoria de trabajo y¶",
        )
        val note = line("1 Véase el capítulo 2.", y = 540f, fontSize = 8f, role = LineRole.FOOTNOTE)
        val doc = Docs.doc(end.copy(lines = end.lines + note), column(5, "la atención, que no se distrae.¶"))
        breaks(doc) shouldContainExactly listOf(
            LineBreak.SPACE,
            LineBreak.SPACE,
            LineBreak.SPACE,
            LineBreak.PARAGRAPH,
        )
        body(doc) shouldBe "El cerebro humano puede procesar información visual con enorme rapidez cuando la " +
            "atención está bien dirigida y sostiene lo leído en la memoria de trabajo y la atención, que no se distrae."
        DocumentComposer.compose(cleaner.clean(doc).doc).footnotes shouldContainExactly listOf("1 Véase el capítulo 2.")
    }

    "no pisa los saltos que ya decidió otro" {
        val page = column(
            0,
            ">El cerebro humano puede procesar información visual con",
            "enorme rapidez cuando la atención está bien dirigida.¶",
            ">Segundo párrafo, con su sangría.¶",
        )
        val decided = page.copy(
            lines = page.lines.mapIndexed { k, l ->
                l.copy(breakAfter = listOf(LineBreak.PARAGRAPH, LineBreak.SPACE, LineBreak.NONE)[k])
            },
        )
        val result = cleaner.clean(Docs.doc(decided))
        result.doc.pages.single() shouldBeSameInstanceAs decided
        result.affected shouldBe 0
    }

    "la última línea, las líneas en blanco y los títulos acaban párrafo" {
        val doc = Docs.doc(
            Docs.page(0).copy(
                lines = listOf(
                    line("una línea que sigue", y = 60f),
                    line("   ", y = 74f),
                    line("en minúscula tras un blanco", y = 88f),
                    line("CAPÍTULO 2", y = 102f, role = LineRole.HEADING, headingLevel = 1),
                    line("después del título", y = 116f),
                ),
            ),
        )
        breaks(doc) shouldContainExactly List(4) { LineBreak.PARAGRAPH }
        cleaner.clean(Docs.doc()).affected shouldBe 0
    }

    "a dos columnas cada columna tiene sus medidas" {
        val left = listOf(
            ">El cerebro humano",
            "puede procesar la",
            "información visual",
            "con gran rapidez. La",
            "atención ayuda y la",
            "memoria retiene lo",
            "que se ha leído.¶",
        )
        val right = listOf(
            ">Segundo párrafo de",
            "la columna derecha.",
            "Sigue con otra frase",
            "que ocupa la línea y",
            "acaba aquí mismo.¶",
            ">Tercero.¶",
        )
        val page = Page(
            0,
            Docs.PAGE_WIDTH,
            Docs.PAGE_HEIGHT,
            columnLines(left, x = 50f, width = 150f) + columnLines(right, x = 220f, width = 150f),
        )
        breaks(Docs.doc(page)) shouldContainExactly listOf(
            LineBreak.SPACE, LineBreak.SPACE, LineBreak.SPACE, LineBreak.SPACE, LineBreak.SPACE, LineBreak.SPACE,
            LineBreak.PARAGRAPH,
            LineBreak.SPACE, LineBreak.SPACE, LineBreak.SPACE, LineBreak.SPACE,
            LineBreak.PARAGRAPH,
            LineBreak.PARAGRAPH,
        )
    }

    "un resumen a todo el ancho y un autor centrado no juntan las dos columnas" {
        val y = Docs.FIRST_BASELINE
        val lead = Docs.LEADING
        val header = listOf(
            // cruza el medianil, entre 200 y 220; el nombre va en un cuerpo mayor, como en los artículos
            line("Ana Núñez y Juan García", x = 150f, y = y, fontSize = 12f, width = 130f),
            row("Resumen: la atención sostenida mejora la lectura rápida en", y + 2 * lead),
            row("adultos que leen a diario.¶", y + 3 * lead),
        )
        // prosa seguida, con frases que acaban a final de línea sin acabar el párrafo
        val left = listOf(
            ">El cerebro humano procesa",
            "la información visual con",
            "gran rapidez si la atención",
            "está bien dirigida.",
            "La memoria de trabajo",
            "retiene lo leído mientras",
            "se usa.",
            "Después, la lectura sigue",
        )
        val right = listOf(
            "su curso sin detenerse en",
            "ningún momento del día.",
            "Así se lee durante horas",
            "sin notar el cansancio que",
            "se acumula poco a poco en",
            "la vista y en la atención",
            "hasta el final del",
            "capítulo.¶",
        )
        val top = y + 5 * lead
        val page = Page(
            0,
            Docs.PAGE_WIDTH,
            Docs.PAGE_HEIGHT,
            header + columnLines(left, x = 50f, width = 150f, top = top) + columnLines(right, 220f, 150f, top),
        )
        val doc = Docs.doc(page)
        breaks(doc) shouldContainExactly listOf(LineBreak.PARAGRAPH, LineBreak.SPACE, LineBreak.PARAGRAPH) +
            List(15) { LineBreak.SPACE } + LineBreak.PARAGRAPH
        body(doc).lines() shouldContainExactly listOf(
            "Ana Núñez y Juan García",
            "Resumen: la atención sostenida mejora la lectura rápida en adultos que leen a diario.",
            (left + right).joinToString(" ") { it.removePrefix(">").removeSuffix("¶") },
        )
    }

    "en una página de diálogo, con más réplicas de una línea que líneas de continuación, sale cada réplica" {
        // 18 párrafos en 27 líneas: 11 de una línea, 5 de dos y 2 de tres; la moda de las x es la sangría
        val dialogue = listOf(
            listOf("—¿Vienes?"),
            listOf("—No."),
            listOf(
                "—¿Por qué? Ayer dijiste que sí, que vendrías con",
                "nosotros hasta la estación y que después iríamos",
                "a cenar al sitio de siempre.",
            ),
            listOf("—Cambié de idea."),
            listOf("—Siempre haces lo mismo: dices que sí y luego te quedas", "en casa leyendo."),
            listOf("—Es verdad."),
            listOf("—¿Y no te cansas?"),
            listOf("—Nunca."),
            listOf("—Pues nosotros nos vamos ya, que el tren sale a las", "siete y media."),
            listOf("—Id vosotros."),
            listOf("—Como quieras. Si cambias de idea otra vez, ya sabes", "dónde encontrarnos."),
            listOf("—Lo sé."),
            listOf(
                "—¿Seguro que no quieres venir? Luego te arrepentirás de",
                "haberte quedado solo toda la tarde con ese libro que",
                "ya has leído dos veces.",
            ),
            listOf("—Seguro."),
            listOf("—Está bien. Mañana te contamos cómo fue el viaje y", "lo que vimos."),
            listOf("—Gracias."),
            listOf("—De nada. Y no te quedes despierto hasta tarde con", "ese libro."),
            listOf("—Hasta mañana."),
        )
        val rows = dialogue.flatMap { p ->
            p.mapIndexed { k, l -> (if (k == 0) ">" else "") + l + if (k == p.lastIndex) "¶" else "" }
        }
        rows.size shouldBe 27
        val doc = Docs.doc(column(0, *rows.toTypedArray()))
        breaks(doc) shouldContainExactly rows.map { if (it.endsWith("¶")) LineBreak.PARAGRAPH else LineBreak.SPACE }
        body(doc).lines() shouldContainExactly dialogue.map { it.joinToString(" ") }
    }

    "la cursiva y la negrita de TeX no cambian la familia de la letra" {
        val y = Docs.FIRST_BASELINE
        val lead = Docs.LEADING
        fun tex(
            text: String,
            k: Int,
            font: String = "CMR10",
            width: Float = Docs.COLUMN_WIDTH,
        ) = line(text, y = y + k * lead, fontSize = 10f, width = width, fontName = font)
        // el título de la obra, en cursiva, es el trozo dominante de su línea
        val italic = TextLine(
            listOf(
                TextRun("La memoria y el arte de leer deprisa", 50f, y + 2 * lead, 190f, 10f, 10f, "CMTI10"),
                TextRun(", publicado en 1998.", 240f, y + 2 * lead, 130f, 10f, 10f, "CMR10"),
            ),
        )
        val doc = Docs.doc(
            Docs.page(0).copy(
                lines = listOf(
                    tex("El cerebro humano procesa la información visual con", 0),
                    tex("rapidez, como explica García en su célebre tratado.", 1),
                    italic,
                    tex("Allí sostiene que la lectura se entrena como cualquier", 3),
                    tex("otra destreza, con paciencia y con constancia. Así lo", 4, font = "CMBX10"),
                    tex("demuestra.", 5, width = 50f),
                ),
            ),
        )
        breaks(doc) shouldContainExactly List(5) { LineBreak.SPACE } + LineBreak.PARAGRAPH
        listOf(
            "CMR10" to "CMTI10",
            "CMR10" to "CMBX12",
            "CMR10" to "CMSL10",
            "CMR10" to "CMCSC10",
            "CMR10" to "CMBXTI10",
            "CMSS10" to "CMSSBX10",
            "SFRM1000" to "SFTI1000",
            "LinLibertineT" to "LinLibertineTI",
            "LinLibertineT" to "LinLibertineTB",
            "Times-Roman" to "Times-BoldItalic",
            "TimesNewRomanPSMT" to "TimesNewRomanPS-BoldMT",
            "ArialMT" to "Arial,Bold",
            "ABCDEF+MinionPro-Regular" to "GHIJKL+MinionPro-It",
            "FreeSerif" to "FreeSerifBoldItalic",
            "ARIAL" to "ARIALBD",
        ).forAll { (a, b) -> fontFamily(a) shouldBe fontFamily(b) }
        listOf(
            "CMR10" to "CMSS10",
            "CMR10" to "CMTT10",
            "CMR10" to "CMMI10",
            "Times-Roman" to "Helvetica",
            "Times-Roman" to "Courier",
            "LinLibertineT" to "LinBiolinumT",
        ).forAll { (a, b) -> fontFamily(a) shouldNotBe fontFamily(b) }
    }

    "las páginas pares e impares se miden con su margen, también la última y corta" {
        val even = (1..10).map { "Una línea de la página par que llega al margen derecho y" }
        val odd = (1..11).map { "Una línea de la página impar que llega al margen derecho y" } +
            "acaba con un punto en la línea llena de esta página impar."
        val doc = Docs.doc(
            Page(0, Docs.PAGE_WIDTH, Docs.PAGE_HEIGHT, columnLines(even, x = 60f, width = 320f)),
            Page(1, Docs.PAGE_WIDTH, Docs.PAGE_HEIGHT, columnLines(odd, x = 50f, width = 320f)),
            Page(
                2,
                Docs.PAGE_WIDTH,
                Docs.PAGE_HEIGHT,
                columnLines(listOf("García sigue en la página par.¶"), 60f, 320f),
            ),
        )
        // la línea de la página 2 no tiene sangría: empieza donde las de la página 0
        breaks(doc).takeLast(2) shouldContainExactly listOf(LineBreak.SPACE, LineBreak.PARAGRAPH)
    }

    "una página con una sola línea sangrada se mide con las demás" {
        val full = (1..9).map { "Una línea de la página que llega hasta el margen derecho y" } +
            "acaba justo en el margen con el punto final del párrafo."
        val doc = Docs.doc(
            Page(0, Docs.PAGE_WIDTH, Docs.PAGE_HEIGHT, columnLines(full, Docs.LEFT, Docs.COLUMN_WIDTH)),
            column(1, ">Nuevo párrafo, solo en la última página.¶"),
        )
        // con sus propias medidas, la sangría sería el margen y el punto no bastaría
        breaks(doc).takeLast(2) shouldContainExactly listOf(LineBreak.PARAGRAPH, LineBreak.PARAGRAPH)
    }

    "una línea que sale del margen marca párrafo, como en una sangría francesa" {
        val page = Page(
            0,
            Docs.PAGE_WIDTH,
            Docs.PAGE_HEIGHT,
            columnLines(
                listOf(
                    "<García, J. (1998). La memoria de trabajo en la",
                    "lectura rápida. Madrid: Editorial Ejemplo, con",
                    "una segunda línea sangrada.",
                    "<Pérez, A. (2004). Otro libro sobre la atención",
                    "sostenida y la lectura, también en dos líneas",
                    "sangradas.",
                ),
                x = 61f,
                width = 309f,
            ),
        )
        breaks(Docs.doc(page)) shouldContainExactly listOf(
            LineBreak.SPACE,
            LineBreak.SPACE,
            LineBreak.PARAGRAPH,
            LineBreak.SPACE,
            LineBreak.SPACE,
            LineBreak.PARAGRAPH,
        )
    }

    "sin medidas en las líneas se decide como en texto plano" {
        val page = Page(
            0,
            Docs.PAGE_WIDTH,
            Docs.PAGE_HEIGHT,
            listOf(
                "El cerebro humano procesa la información visual con",
                "rapidez.",
                "La atención sostenida retiene lo leído en la memoria.",
                "Y la lectura sigue su curso sin detenerse en nada más",
                "de lo necesario.",
            ).map { line(it, width = 0f) },
        )
        breaks(Docs.doc(page)) shouldContainExactly listOf(
            LineBreak.SPACE,
            LineBreak.PARAGRAPH,
            LineBreak.SPACE,
            LineBreak.SPACE,
            LineBreak.PARAGRAPH,
        )
    }

    "la maquetación de SpanishText vuelve a sus párrafos exactos, justificada o en bandera (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(minWords = 100, maxWords = 900), Arb.boolean()) {
                text,
                justified,
            ->
            val paragraphs = ProseLayout.paragraphs(text)
            val set = ProseLayout.set(paragraphs, hyphenate = false)
            val result = cleaner.clean(ProseLayout.doc(set, justified))
            DocumentComposer.compose(result.doc).body shouldBe paragraphs.joinToString("\n")
            result.affected shouldBe set.count { !it.last }
        }
    }

    "el diálogo de réplicas de una línea vuelve a sus párrafos exactos, justificado o en bandera (propiedad)" {
        checkAll(SpanishText.config, dialogue, Arb.boolean()) { paragraphs, justified ->
            val set = ProseLayout.set(paragraphs, hyphenate = false)
            // más de la mitad de los párrafos son de una línea: la moda de todas las x es la sangría
            set.count { it.first && it.last } * 2 shouldBeGreaterThan paragraphs.size
            val result = cleaner.clean(ProseLayout.doc(set, justified))
            DocumentComposer.compose(result.doc).body shouldBe paragraphs.joinToString("\n")
        }
    }

    "2.000 páginas casi vacías se miden en menos de un segundo".config(timeout = 1.seconds) {
        // diapositivas: cada página tiene menos líneas que minColumnLines y se mide con las cercanas;
        // si cada una recorriera el documento entero, el coste crecería con el cuadrado de las páginas
        val slide = listOf(
            ">La atención sostenida mejora",
            "la lectura rápida de los que",
            "leen cada día un poco más de",
            "lo que leyeron el día antes y",
            "lo recuerdan.¶",
        )
        val pages = (0 until 2_000).map { Page(it, Docs.PAGE_WIDTH, Docs.PAGE_HEIGHT, columnLines(slide, 50f, 150f)) }
        val perSlide = List(slide.size - 1) { LineBreak.SPACE } + LineBreak.PARAGRAPH
        breaks(DocumentModel(pages)) shouldContainExactly List(pages.size) { perSlide }.flatten()
    }

    "solo decide los saltos sin decidir (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(minWords = 50, maxWords = 300), Arb.int()) { text, seed ->
            val random = Random(seed)
            val set = ProseLayout.set(ProseLayout.paragraphs(text), hyphenate = false)
            val doc = ProseLayout.doc(set, justified = true).mapPages { p ->
                p.copy(lines = p.lines.map { it.copy(breakAfter = LineBreak.entries.random(random)) })
            }
            val before = doc.allLines().map { it.breakAfter }.toList()
            val after = cleaner.clean(doc).doc.allLines().map { it.breakAfter }.toList()
            before.zip(after).forAll { (b, a) ->
                val allowed = if (b == LineBreak.UNDECIDED) setOf(LineBreak.SPACE, LineBreak.PARAGRAPH) else setOf(b)
                allowed shouldContain a
            }
        }
    }

    "el limpiador se identifica y valida su configuración" {
        cleaner.id shouldBe CleanerIds.PARAGRAPHS
        shouldThrow<IllegalArgumentException> { ParagraphConfig(shortLineRatio = 1.5f) }
        shouldThrow<IllegalArgumentException> { ParagraphConfig(justifiedShare = -0.1f) }
        shouldThrow<IllegalArgumentException> { ParagraphConfig(minColumnLines = 0) }
        shouldThrow<IllegalArgumentException> { ParagraphConfig(minContinuations = -1) }
        shouldThrow<IllegalArgumentException> { ParagraphConfig(poolPageRadius = -1) }
        shouldThrow<IllegalArgumentException> { ParagraphConfig(plainLengthQuantile = 2f) }
    }
})

class BodyFlowTest : StringSpec({
    "el flujo se salta lo que no es cuerpo y sabe dónde hay un título" {
        val doc = Docs.doc(
            Docs.page(2).copy(
                lines = listOf(
                    line("cabecera", role = LineRole.HEADING, headingLevel = 1),
                    line("uno"),
                    line("nota", role = LineRole.FOOTNOTE),
                ),
            ),
            Docs.page(3).copy(
                lines = listOf(
                    line("dos"),
                    line("Título", role = LineRole.HEADING, headingLevel = 2),
                    line("tres"),
                    line("Pérez (2004).", role = LineRole.BIBLIOGRAPHY),
                ),
            ),
        )
        val flow = BodyFlow.of(doc)
        (0 until flow.size).map { flow.line(it).text } shouldContainExactly listOf("uno", "dos", "tres")
        (0 until flow.size).map { flow.page(it).index } shouldContainExactly listOf(2, 3, 3)
        (0 until flow.size).map { flow.pagePosition(it) } shouldContainExactly listOf(0, 1, 1)
        (0 until flow.size).map { flow.headingAfter(it) } shouldContainExactly listOf(false, true, false)
    }

    "las notas y la bibliografía tienen su propio flujo, y en él un título no corta nada" {
        val doc = Docs.doc(
            Docs.page(0).copy(
                lines = listOf(
                    line("uno"),
                    line("1 Nota", role = LineRole.FOOTNOTE),
                    line("que sigue.", role = LineRole.FOOTNOTE),
                ),
            ),
            Docs.page(1).copy(
                lines = listOf(
                    line("Título", role = LineRole.HEADING, headingLevel = 1),
                    line("2 Otra nota.", role = LineRole.FOOTNOTE),
                    line("García (1998).", role = LineRole.BIBLIOGRAPHY),
                ),
            ),
        )
        val notes = BodyFlow.of(doc, LineRole.FOOTNOTE)
        (0 until notes.size).map { notes.line(it).text } shouldContainExactly
            listOf("1 Nota", "que sigue.", "2 Otra nota.")
        (0 until notes.size).map { notes.page(it).index } shouldContainExactly listOf(0, 0, 1)
        (0 until notes.size).map { notes.headingAfter(it) } shouldContainExactly listOf(false, false, false)
        val bibliography = BodyFlow.of(doc, LineRole.BIBLIOGRAPHY)
        (0 until bibliography.size).map { bibliography.line(it).text } shouldContainExactly listOf("García (1998).")
        BodyFlow.of(doc).headingAfter(0) shouldBe true
        shouldThrow<IllegalArgumentException> { BodyFlow.of(doc, LineRole.HEADING) }
    }

    "reescribir solo toca el cuerpo y deja igual lo que no cambia" {
        val untouched = Docs.page(0, "a", "b")
        val doc = Docs.doc(
            untouched,
            Docs.page(1, "c").copy(lines = listOf(line("c"), line("n", role = LineRole.FOOTNOTE))),
        )
        val flow = BodyFlow.of(doc)
        flow.rewrite { _, l -> l } shouldBeSameInstanceAs doc
        val upper = flow.rewrite { i, l -> if (i == 2) l.withText("C") else l }
        upper.pages[0] shouldBeSameInstanceAs untouched
        upper.pages[1].lines.map { it.text } shouldContainExactly listOf("C", "n")
    }

    "un hueco entre las páginas elegidas termina el párrafo (docs/05 §5)" {
        val texto = "la frase sigue en la línea de al lado y no termina aquí"
        val conHueco = Docs.doc(Docs.page(17, texto), Docs.page(24, "y esta es otra cosa."))
        ParagraphCleaner().clean(conHueco).doc.allLines().first().breakAfter shouldBe LineBreak.PARAGRAPH

        val seguidas = Docs.doc(Docs.page(17, texto), Docs.page(18, "y esta sí continúa."))
        ParagraphCleaner().clean(seguidas).doc.allLines().first().breakAfter shouldBe LineBreak.SPACE
    }
})

/**
 * Una columna justificada en la página A5 de [Docs]: cada línea llega al margen derecho salvo
 * las que acaban en «¶», que son últimas de párrafo y miden lo que su texto; las que empiezan por
 * «>» llevan una eme de sangría y las que empiezan por «<» salen una eme del margen.
 */
private fun column(
    index: Int,
    vararg rows: String,
): Page = Page(index, Docs.PAGE_WIDTH, Docs.PAGE_HEIGHT, columnLines(rows.toList(), Docs.LEFT, Docs.COLUMN_WIDTH))

/** Como [column], en una columna que empieza en [x], mide [width] y tiene su primera línea base en [top]. */
private fun columnLines(
    rows: List<String>,
    x: Float,
    width: Float,
    top: Float = Docs.FIRST_BASELINE,
): List<TextLine> = rows.mapIndexed { k, r -> row(r, top + k * Docs.LEADING, x, width) }

/** Una línea de [column] con su línea base en [y]. */
private fun row(
    text: String,
    y: Float,
    x: Float = Docs.LEFT,
    width: Float = Docs.COLUMN_WIDTH,
): TextLine {
    val indent = when {
        text.startsWith(">") -> Docs.BODY_SIZE
        text.startsWith("<") -> -Docs.BODY_SIZE
        else -> 0f
    }
    val marked = text.removePrefix(">").removePrefix("<")
    val clean = marked.removeSuffix("¶")
    val start = x + indent
    val lineWidth = if (marked.endsWith("¶")) clean.length * Docs.CHAR_WIDTH else x + width - start
    return line(clean, x = start, y = y, width = lineWidth)
}

/**
 * Diálogo de novela, en bloques de cinco párrafos: uno o dos son largos, de dos o tres líneas, y
 * el resto son réplicas cortas de una línea («—¿Vienes?»), con palabras de [SpanishText] de hasta
 * doce letras. Así más de la mitad de los párrafos son de una línea y todas las páginas tienen
 * alguna línea de continuación.
 */
private val dialogue: Arb<List<String>> = arbitrary { rs ->
    val random = rs.random
    val shortWords = SpanishText.words.filter { it.length <= SHORT_WORD }
    List(random.nextInt(4, 24)) {
        val longs = random.nextInt(1, 3)
        List(5) { k -> k < longs }.shuffled(random)
    }.flatten().map { long ->
        val words = if (long) {
            List(random.nextInt(12, 26)) { SpanishText.words.random(random) }
        } else {
            List(random.nextInt(1, 4)) { shortWords.random(random) }
        }
        val body = words.joinToString(" ").replaceFirstChar { it.uppercaseChar() }
        when (random.nextInt(3)) {
            0 -> "—¿$body?"
            1 -> "—¡$body!"
            else -> "—$body."
        }
    }
}

private const val SHORT_WORD = 12

/**
 * Maqueta prosa de [SpanishText] como la entregaría el extractor de un libro: líneas de hasta
 * [CHARS_PER_LINE] caracteres sobre la página A5 de [Docs], [LINES_PER_PAGE] por página, con una
 * eme de sangría en la primera línea de cada párrafo, justificada o en bandera y, si se pide, con
 * la palabra que no cabe cortada por una de sus sílabas (o por su guion, si es compuesta).
 */
internal object ProseLayout {
    const val CHARS_PER_LINE = 60
    const val LINES_PER_PAGE = 35

    enum class Cut { NONE, SYLLABLE, COMPOUND }

    data class SetLine(
        val text: String,
        val first: Boolean,
        val last: Boolean,
        val cut: Cut = Cut.NONE,
    )

    /** Los párrafos de un texto de [SpanishText], como los da la composición. */
    fun paragraphs(text: String): List<String> = text.lines().map(DocumentComposer::tidy).filter { it.isNotEmpty() }

    /**
     * Un léxico con todas las palabras de [paragraphs]: las compuestas no, sino sus partes, como en
     * una lista de frecuencias.
     */
    fun lexiconOf(paragraphs: List<String>): HyphenLexicon {
        val words = paragraphs.flatMap { it.split(' ') }
            .map { it.trim { c -> !c.isLetter() }.lowercase() }
            .flatMap { it.split('-') }
            .filter { it.isNotEmpty() }
            .toSet()
        return HyphenLexicon { it in words }
    }

    fun set(
        paragraphs: List<String>,
        hyphenate: Boolean,
    ): List<SetLine> = paragraphs.flatMap { setParagraph(it, hyphenate) }

    fun doc(
        lines: List<SetLine>,
        justified: Boolean,
    ): DocumentModel = DocumentModel(
        lines.chunked(LINES_PER_PAGE).mapIndexed { p, chunk ->
            Page(
                p,
                Docs.PAGE_WIDTH,
                Docs.PAGE_HEIGHT,
                chunk.mapIndexed { k, l ->
                    val x = if (l.first) Docs.LEFT + Docs.BODY_SIZE else Docs.LEFT
                    val natural = l.text.length * Docs.CHAR_WIDTH
                    val width = if (justified && !l.last) Docs.LEFT + Docs.COLUMN_WIDTH - x else natural
                    line(l.text, x = x, y = Docs.FIRST_BASELINE + k * Docs.LEADING, width = width)
                },
            )
        },
    )

    private fun setParagraph(
        paragraph: String,
        hyphenate: Boolean,
    ): List<SetLine> {
        val lines = ArrayList<SetLine>()
        var current = ""
        for (word in paragraph.split(' ')) {
            val joined = if (current.isEmpty()) word else "$current $word"
            if (joined.length <= CHARS_PER_LINE) {
                current = joined
            } else {
                val parts = if (hyphenate) split(word, room = CHARS_PER_LINE - current.length - 1) else null
                val text = if (parts == null) current else "$current ${parts.first}"
                lines += SetLine(text, first = lines.isEmpty(), last = false, cut = parts?.third ?: Cut.NONE)
                current = parts?.second ?: word
            }
        }
        lines += SetLine(current, first = lines.isEmpty(), last = true)
        return lines
    }

    /** Corta [token] para que su primera parte, con el guion, quepa en [room] caracteres. */
    private fun split(
        token: String,
        room: Int,
    ): Triple<String, String, Cut>? {
        val start = token.indexOfFirst { it.isLetter() }
        val core = if (start < 0) "" else token.substring(start, token.indexOfLast { it.isLetter() } + 1)
        val compound = core.indexOf('-')
        val points = when {
            core.isEmpty() || !core.all { it.isLetter() || it == '-' } -> IntArray(0)
            compound >= 0 -> intArrayOf(compound + 1)
            else -> SpanishSyllables.hyphenationPoints(core)
        }
        val added = if (compound >= 0) 0 else 1
        val cut = points.filter { start + it + added <= room }.maxOrNull()
        return cut?.let {
            val head = token.substring(0, start + it) + if (compound >= 0) "" else "-"
            Triple(head, token.substring(start + it), if (compound >= 0) Cut.COMPOUND else Cut.SYLLABLE)
        }
    }
}
