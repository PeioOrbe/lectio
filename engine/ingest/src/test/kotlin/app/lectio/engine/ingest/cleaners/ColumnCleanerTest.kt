package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextLine
import app.lectio.engine.ingest.cleaners.ProsePages.HALF_WIDTH
import app.lectio.engine.ingest.cleaners.ProsePages.RIGHT_X
import app.lectio.engine.ingest.testing.Docs
import app.lectio.engine.ingest.testing.Docs.line
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.property.checkAll

class ColumnCleanerTest : StringSpec({
    val cleaner = ColumnCleaner()

    /** Dos columnas de [rows] renglones cada una, entregadas renglón a renglón, desde [top]. */
    fun columns(
        rows: Int,
        top: Float,
    ): Pair<List<TextLine>, List<TextLine>> {
        val left = (0 until rows).map { r ->
            line("izquierda $r de la memoria", x = Docs.LEFT, y = top + r * Docs.LEADING, width = HALF_WIDTH)
        }
        val right = (0 until rows).map { r ->
            line("derecha $r de la atención", x = RIGHT_X, y = top + r * Docs.LEADING, width = HALF_WIDTH)
        }
        return left to right
    }

    fun interleaved(vararg groups: List<TextLine>): List<TextLine> =
        groups.flatMap { it }.sortedWith(compareBy({ it.y }, { it.x }))

    fun doc(lines: List<TextLine>): DocumentModel = Docs.doc(ProsePages.page(0, lines))

    "dos columnas con un título a todo el ancho arriba y un pie a todo el ancho abajo" {
        val title = line("La memoria de trabajo en la lectura", x = 120f, y = 60f, fontSize = 16f, width = 180f)
        val (left, right) = columns(rows = 20, top = 100f)
        val caption = line("Figura 1. Fijaciones por renglón en los dos grupos.", x = Docs.LEFT, y = 500f, width = 320f)
        val result = cleaner.clean(doc(interleaved(listOf(title, caption), left, right)))

        result.doc.pages.single().lines shouldContainExactly listOf(title) + left + right + caption
        result.affected shouldBe 1
        result.confidence shouldBe 1.0
        result.removed shouldBe emptyList()
    }

    "un título a media página separa dos tramos de columnas" {
        val (topLeft, topRight) = columns(rows = 8, top = 60f)
        val middle = line("2. Resultados del experimento", x = 130f, y = 190f, fontSize = 14f, width = 160f)
        val (bottomLeft, bottomRight) = columns(rows = 8, top = 220f)
        val result = cleaner.clean(doc(interleaved(topLeft, topRight, listOf(middle), bottomLeft, bottomRight)))

        result.doc.pages.single().lines shouldContainExactly
            topLeft + topRight + middle + bottomLeft + bottomRight
    }

    "una página de una columna con sangrías y una fecha a la derecha no se toca" {
        val body = (0 until 30).map { r ->
            val indent = if (r % 5 == 0) Docs.BODY_SIZE else 0f
            val width = if (r % 5 == 4) 120f else Docs.COLUMN_WIDTH - indent
            line("renglón $r de un párrafo de prosa", x = Docs.LEFT + indent, y = 60f + r * Docs.LEADING, width = width)
        }
        val date = line("Madrid, 1998", x = 300f, y = 500f, width = 70f)
        val page = ProsePages.page(0, body + date)
        val result = cleaner.clean(Docs.doc(page))

        result.doc.pages.single() shouldBe page
        result.affected shouldBe 0
    }

    "un índice con los números de página a la derecha no es de dos columnas" {
        val entries = (0 until 20).flatMap { r ->
            listOf(
                line("Capítulo $r. La atención", x = Docs.LEFT, y = 60f + r * Docs.LEADING, width = 130f),
                line("${r * 12 + 7}", x = 355f, y = 60f + r * Docs.LEADING, width = 15f),
            )
        }
        val page = ProsePages.page(0, entries)
        cleaner.clean(Docs.doc(page)).doc.pages.single() shouldBe page
    }

    "una página ya en orden de columnas se detecta pero no cuenta como reordenada" {
        val (left, right) = columns(rows = 12, top = 60f)
        val result = cleaner.clean(doc(left + right))

        result.doc.pages.single().lines shouldContainExactly left + right
        result.affected shouldBe 0
    }

    "una línea que empieza en el valle sin cruzarlo baja la confianza sin impedir el reordenado" {
        val (left, right) = columns(rows = 12, top = 100f)
        val stray = line("Resumen", x = 150f, y = 70f, width = 40f)
        val result = cleaner.clean(doc(interleaved(listOf(stray), left, right)))

        result.doc.pages.single().lines shouldContainExactly listOf(stray) + left + right
        result.confidence shouldBeLessThan 1.0
    }

    "un renglón de la izquierda que entra en el hueco se queda en su columna y baja la confianza" {
        val (left, right) = columns(rows = 12, top = 100f)
        // acaba en x = 225: pasa del inicio de la derecha (220) menos de un cuerpo de letra
        val long = line("izquierda 5 de la memoria, más larga", x = Docs.LEFT, y = left[5].y, width = 175f)
        val lefts = left.toMutableList().apply { this[5] = long }
        val result = cleaner.clean(doc(interleaved(lefts, right)))

        result.doc.pages.single().lines shouldContainExactly lefts + right
        result.confidence shouldBeLessThan 1.0
    }

    "columnas con pocas líneas o sin hueco claro se dejan como están" {
        val (left, right) = columns(rows = 3, top = 60f)
        val few = ProsePages.page(0, interleaved(left, right))
        cleaner.clean(Docs.doc(few)).doc.pages.single() shouldBe few

        val (l, r) = columns(rows = 10, top = 60f)
        val crowded = (0 until 10).map { k -> line("valle $k", x = 120f, y = 61f + k * Docs.LEADING, width = 40f) }
        val noValley = ProsePages.page(0, interleaved(l, r, crowded))
        cleaner.clean(Docs.doc(noValley)).doc.pages.single() shouldBe noValley
    }

    "sin geometría no hace nada" {
        val plain = Docs.plain("uno" to LineBreak.SPACE, "dos" to LineBreak.PARAGRAPH)
        cleaner.clean(plain).doc shouldBe plain
        cleaner.id shouldBe CleanerIds.COLUMNS
    }

    "la configuración rechaza valores sin sentido" {
        runCatching { ColumnConfig(binWidthPt = 0f) }.isFailure shouldBe true
        runCatching { ColumnConfig(minLinesPerColumn = 0) }.isFailure shouldBe true
        runCatching { ColumnConfig(minFitFraction = 1.5) }.isFailure shouldBe true
        runCatching { ColumnConfig(maxValleyRatio = -0.1) }.isFailure shouldBe true
    }

    "dos columnas de prosa se leen enteras, primero la izquierda (propiedad)" {
        checkAll(SpanishText.config, ProsePages.twoColumns) { (page, expected) ->
            val result = cleaner.clean(Docs.doc(page))
            result.doc.pages.single().lines shouldContainExactly expected
        }
    }

    "dos columnas de prosa sin justificar se leen enteras, con 20 o con 12 pt de hueco (propiedad)" {
        listOf(20f, 12f).forEach { gutter ->
            checkAll(
                SpanishText.config,
                ProsePages.twoColumnPages(justified = false, gutter = gutter),
            ) { (page, expected) ->
                val result = cleaner.clean(Docs.doc(page))
                result.doc.pages.single().lines shouldContainExactly expected
                result.confidence shouldBe 1.0
            }
        }
    }

    "una columna de prosa con sangrías de párrafo no se toca (propiedad)" {
        checkAll(SpanishText.config, ProsePages.singleColumn) { page ->
            val result = cleaner.clean(Docs.doc(page))
            result.doc.pages.single() shouldBe page
            result.affected shouldBe 0
        }
    }

    "no pierde ni duplica líneas: solo las reordena (propiedad)" {
        checkAll(SpanishText.config, ProsePages.twoColumns, ProsePages.singleColumn) { (two, _), one ->
            val doc = DocumentModel(listOf(two, one.copy(index = 1)))
            val result = cleaner.clean(doc)
            result.doc.pages.map(Page::index) shouldContainExactly listOf(0, 1)
            result.doc.pages.zip(doc.pages).forEach { (after, before) ->
                after.lines shouldContainExactlyInAnyOrder before.lines
            }
        }
    }
})
