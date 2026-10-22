package app.lectio.feature.importer

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.TextGenre
import app.lectio.domain.ReviewChoices
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.ComposedText
import app.lectio.engine.ingest.Heading
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/** De la instantánea de la revisión a la pantalla de docs/05 §4. */
class ReviewMappingTest : StringSpec({
    val form = ReviewForm(title = "Libro", author = "")

    "la cabecera: palabras, párrafos, trozos, capítulos, dificultad, INFLESZ y calidad" {
        val ui = ReviewMapping.toUi(ImportSamples.snapshot(qualityLow = true), form, showPages = true)
        ui.wordCount shouldBe 1_847
        ui.paragraphCount shouldBe 14
        ui.chunkCount shouldBe 4
        ui.chapterCount shouldBe 2
        ui.difficulty shouldBe 0.58
        ui.inflesz shouldBe 52.3
        // En porcentaje entero, la unidad en la que se dice la calidad aquí y en la ficha del texto:
        // la proporción con dos decimales prometía una precisión que la fórmula no tiene (docs/05 §7).
        ui.qualityPercent shouldBe 41
        ui.qualityLow shouldBe true
    }

    "la calidad se redondea al entero más cercano" {
        val buena = ReviewMapping.toUi(ImportSamples.snapshot(qualityLow = false), form, showPages = true)

        buena.qualityPercent shouldBe 93
        buena.qualityLow shouldBe false
    }

    "una fila por limpiador, en el orden de CleanerIds.ORDER; los apagados, sin cifra" {
        val choices = ReviewChoices(disabledCleaners = setOf(CleanerIds.COLUMNS, CleanerIds.PAGE_NUMBERS))
        val ui = ReviewMapping.toUi(ImportSamples.snapshot(choices), form, showPages = true)
        ui.cleaners.map { it.id } shouldContainExactly CleanerIds.ORDER
        val byId = ui.cleaners.associateBy { it.id }
        byId.getValue(CleanerIds.PAGE_NUMBERS).enabled shouldBe false
        byId.getValue(CleanerIds.PAGE_NUMBERS).affected shouldBe 0
        byId.getValue(CleanerIds.PAGE_NUMBERS).hasDetails shouldBe false
        byId.getValue(CleanerIds.HEADERS_FOOTERS).affected shouldBe 12
        byId.getValue(CleanerIds.HEADERS_FOOTERS).hasDetails shouldBe true
        // las uniones aplicadas se pueden ver aunque no quiten nada
        byId.getValue(CleanerIds.HYPHENATION).hasDetails shouldBe true
        // los párrafos cuentan saltos, pero no hay nada quitado que enseñar
        byId.getValue(CleanerIds.PARAGRAPHS).affected shouldBe 41
        byId.getValue(CleanerIds.PARAGRAPHS).hasDetails shouldBe false
    }

    "el formato que se llevó la edición llega tal cual a la pantalla; sin editar, nada (G599)" {
        ReviewMapping.toUi(ImportSamples.snapshot(), form, showPages = true).lostStyleSpans shouldBe 0
        val edited = ImportSamples.snapshot(ReviewChoices(editedText = "Texto nuevo.")).copy(lostSpans = 3)
        ReviewMapping.toUi(edited, form, showPages = true).lostStyleSpans shouldBe 3
        // lo que se perdió por el tope del emparejamiento va aparte, con su cifra (B21, B27)
        val capped = edited.copy(lostSpans = 1, lostSpansByCap = 40)
        with(ReviewMapping.toUi(capped, form, showPages = true)) {
            lostStyleSpans shouldBe 1
            lostStyleSpansByCap shouldBe 40
        }
        ReviewMapping.toUi(edited, form, showPages = true).lostStyleSpansByCap shouldBe 0
    }

    "cada limpiador tiene nombre y unidad para su cifra" {
        CleanerIds.ORDER.forEach { id ->
            cleanerName(id).shouldNotBeNull()
            cleanerCount(id).shouldNotBeNull()
        }
    }

    "lo quitado lleva su página desde 1 en un PDF y ninguna en un texto; las uniones, lo que quedó" {
        val snapshot = ImportSamples.snapshot()
        val pdf = ReviewMapping.removedItems(snapshot, CleanerIds.PAGE_NUMBERS, showPages = true)
        pdf shouldHaveSize 18
        pdf.first() shouldBe RemovedItemUi(page = 1, text = "12")
        ReviewMapping.removedItems(snapshot, CleanerIds.PAGE_NUMBERS, showPages = false).first().page shouldBe null
        ReviewMapping.removedItems(snapshot, CleanerIds.HYPHENATION, showPages = true) shouldContainExactly listOf(
            RemovedItemUi(page = 1, text = "concen- tración", replacement = "concentración"),
            RemovedItemUi(page = 2, text = "teórico- práctico", replacement = "teórico-práctico"),
        )
        ReviewMapping.removedItems(snapshot, "no-existe", showPages = true) shouldBe emptyList()
    }

    "las uniones dudosas llegan todas marcadas para unir, que es lo que propone el limpiador" {
        val snapshot = ImportSamples.snapshot(pendingJoins = listOf(ImportSamples.join("k1"), ImportSamples.join("k2")))
        ReviewMapping.joins(snapshot) shouldContainExactly listOf(
            JoinUi("k1", "concen- tración", "concentración", join = true),
            JoinUi("k2", "concen- tración", "concentración", join = true),
        )
        ReviewMapping.toUi(snapshot, form, showPages = true).pendingJoins shouldBe 2
    }

    "género sin tocar: el propuesto, con HEURISTIC; elegido aunque sea el mismo, USER (docs/10 §71b)" {
        val untouched = ReviewForm(title = " Libro ", author = "  ")
        val details = untouched.details(TextGenre.ENSAYO)
        details.genre shouldBe TextGenre.ENSAYO
        details.genreAssignedBy shouldBe AssignedBy.HEURISTIC
        details.title shouldBe "Libro"
        details.author shouldBe null

        val same = untouched.copy(chosenGenre = TextGenre.ENSAYO).details(TextGenre.ENSAYO)
        same.genre shouldBe TextGenre.ENSAYO
        same.genreAssignedBy shouldBe AssignedBy.USER

        val ui = ReviewMapping.toUi(ImportSamples.snapshot(suggestedGenre = TextGenre.ENSAYO), untouched, true)
        ui.genre shouldBe TextGenre.ENSAYO
        ui.genreChosen shouldBe false
    }

    "la escala INFLESZ de docs/04 §5.1, con sus extremos" {
        listOf(
            -5 to InfleszBand.VERY_HARD,
            39 to InfleszBand.VERY_HARD,
            40 to InfleszBand.SOMEWHAT_HARD,
            54 to InfleszBand.SOMEWHAT_HARD,
            55 to InfleszBand.NORMAL,
            64 to InfleszBand.NORMAL,
            65 to InfleszBand.FAIRLY_EASY,
            80 to InfleszBand.FAIRLY_EASY,
            81 to InfleszBand.VERY_EASY,
            120 to InfleszBand.VERY_EASY,
        ).forEach { (shown, band) -> InfleszBand.of(shown) shouldBe band }
    }

    "la etiqueta va con la cifra que se enseña: 54,6 se lee «55 (normal)»" {
        InfleszBand.shown(54.6) shouldBe 55
        InfleszBand.of(InfleszBand.shown(54.6)) shouldBe InfleszBand.NORMAL
        InfleszBand.shown(54.4) shouldBe 54
    }

    "la vista previa pone cada título donde empieza su sección" {
        ReviewMapping.preview(ImportSamples.composed) shouldContainExactly listOf(
            PreviewBlock.Heading("Capítulo 1", 1),
            PreviewBlock.Paragraph(ImportSamples.body.lines()[0]),
            PreviewBlock.Heading("La atención", 2),
            PreviewBlock.Paragraph(ImportSamples.body.lines()[1]),
            PreviewBlock.Paragraph(ImportSamples.body.lines()[2]),
        )
    }

    "la vista previa es el principio del texto, en orden, y no pasa nunca del tope de bloques" {
        checkAll(
            PropTestConfig(seed = SEED, iterations = 200),
            SpanishText.text(minWords = 5, maxWords = 400),
            Arb.int(0..12),
        ) { prose, titles ->
            // el cuerpo compuesto: un párrafo por línea, sin líneas vacías (ComposedText.body)
            val paragraphs = prose.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val body = paragraphs.joinToString("\n")
            // los títulos pendientes en el mismo bodyOffset salen juntos: así los deja DocumentComposer
            val headings = List(titles) { Heading("Título ${it + 1}", 1, 0) }
            val preview = ReviewMapping.preview(ComposedText(body, headings))
            val shown = preview.filterIsInstance<PreviewBlock.Paragraph>().map { it.text }
            shown shouldBe paragraphs.take(shown.size)
            // mientras los títulos dejen sitio, siempre se enseña texto
            if (titles < ReviewMapping.PREVIEW_BLOCKS) shown.isNotEmpty() shouldBe true
            fun count(p: String) = p.split(Regex("\\s+")).count { it.isNotEmpty() }
            // se para en el primer párrafo que pasa del tope de palabras, o en el tope de bloques
            (shown.dropLast(1).sumOf(::count) < ReviewMapping.PREVIEW_WORDS) shouldBe true
            (preview.size <= ReviewMapping.PREVIEW_BLOCKS) shouldBe true
            // y no antes: si falta texto, es porque se llegó a un tope
            if (shown.size < paragraphs.size) {
                (
                    shown.sumOf(
                        ::count,
                    ) >= ReviewMapping.PREVIEW_WORDS ||
                        preview.size >= ReviewMapping.PREVIEW_BLOCKS
                    ) shouldBe
                    true
            }
        }
    }

    /*
     * El índice de un libro son cien renglones cortos que HeadingCleaner marca como títulos, todos
     * antes del primer párrafo: la «Vista previa» de docs/05 §4 enseña los primeros párrafos, no el
     * índice entero.
     */
    "un libro con índice no llena la vista previa de títulos" {
        val headings = List(120) { Heading("Capítulo ${it + 1}", 1, 0) }
        val body = (1..5).joinToString("\n") { "Párrafo $it del cuerpo del libro." }
        val preview = ReviewMapping.preview(ComposedText(body, headings))
        preview shouldHaveSize ReviewMapping.PREVIEW_BLOCKS
        preview.count { it is PreviewBlock.Heading } shouldBe ReviewMapping.PREVIEW_BLOCKS

        // sin cuerpo tampoco: los títulos solos también se cortan
        ReviewMapping.preview(ComposedText("", headings)) shouldHaveSize ReviewMapping.PREVIEW_BLOCKS
    }

    "el título por defecto: el del documento, o el nombre del fichero sin su extensión y sin guiones bajos (G905)" {
        listOf(
            Triple("El título", "Libro.pdf", "El título"),
            Triple("Con_guion_bajo", "Libro.pdf", "Con_guion_bajo"),
            Triple(null, "Informe final.pdf", "Informe final"),
            Triple(null, "informe_final__v2.pdf", "informe final v2"),
            Triple("  ", "notas.markdown", "notas"),
            Triple(null, "notas", "notas"),
            Triple(null, ".bashrc", ".bashrc"),
            Triple(null, null, ""),
        ).forEach { (title, file, expected) ->
            ReviewMapping.defaultTitle(ImportSamples.info(title = title), ImportSamples.ref(file)) shouldBe expected
        }
    }
}) {
    private companion object {
        const val SEED = 20260919L
    }
}
