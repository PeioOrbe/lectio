package app.lectio.feature.bookreader.page

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.feature.bookreader.page.RichPageFixture.BODY
import app.lectio.feature.bookreader.page.RichPageFixture.B_START
import app.lectio.feature.bookreader.page.RichPageFixture.CANVAS_WIDTH
import app.lectio.feature.bookreader.page.RichPageFixture.LEFT_PX
import app.lectio.feature.bookreader.page.RichPageFixture.PARAGRAPH_A
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Los caminos de los subrayados (§4 «Dibujo»): de tramos del cuerpo a formas en la página, cada una dentro de
 * los renglones que la página enseña. Con Robolectric y gráficos NATIVE, sobre [RichPageFixture]; lo que se
 * pinta se comprueba dibujando el camino y mirando los píxeles.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HighlightPathsTest {
    @Test
    fun unaPalabraSePintaJustoSobreSusLetras() {
        val f = RichPageFixture.twoSlices()
        val start = BODY.indexOf("pingüino")
        val end = start + "pingüino".length
        val paint = HighlightPaths.of(f.page, listOf((start until end) to Color.Yellow)).single()
        paint.color shouldBe Color.Yellow
        val bounds = paint.path.getBounds()
        val origin = f.a.originOf(f.layoutA)
        val first = f.layoutA.getBoundingBox(start).translate(origin)
        val last = f.layoutA.getBoundingBox(end - 1).translate(origin)
        bounds.left shouldBe (first.left plusOrMinus 1f)
        bounds.right shouldBe (last.right plusOrMinus 1f)
        bounds.top shouldBe (first.top plusOrMinus 1f)
        bounds.bottom shouldBe (first.bottom plusOrMinus 1f)
    }

    @Test
    fun unTramoQueCruzaDeUnTrozoAOtroSePintaEnLosDosYEnNadaMas() {
        val f = RichPageFixture.twoSlices()
        val start = f.layoutA.getLineStart(f.a.lastLine) + 2
        val end = B_START + f.layoutB.getLineEnd(0) - 3
        val paint = HighlightPaths.of(f.page, listOf((start until end) to Color.Red)).single()
        val pixels = RichPageFixture.render(CANVAS_WIDTH, f.height) { drawPath(paint.path, Color.Red) }
        withClue("dentro del tramo, en los dos trozos") {
            pixels.paintedAt(f.centerOf(start)) shouldBe true
            pixels.paintedAt(f.centerOf(B_START)) shouldBe true
            pixels.paintedAt(f.centerOf(end - 1)) shouldBe true
        }
        withClue("fuera del tramo") {
            pixels.paintedAt(f.centerOf(start - 1)) shouldBe false
            pixels.paintedAt(f.centerOf(end)) shouldBe false
            pixels.paintedAt(f.centerOf(f.layoutA.getLineStart(f.a.lastLine - 1) + 1)) shouldBe false
            pixels.paintedAt(f.centerOf(B_START + f.layoutB.getLineStart(1) + 1)) shouldBe false
        }
        withClue("ni en el aire entre los dos trozos") {
            val gap = (f.a.bottomOf(f.layoutA) + f.b.top) / 2f
            pixels.paintedAt(Offset(LEFT_PX + RichPageFixture.COLUMN_PX / 2f, gap)) shouldBe false
        }
    }

    @Test
    fun unParrafoEnteroSoloSePintaEnLosRenglonesQueSeVen() {
        val f = RichPageFixture.twoSlices()
        val paint = HighlightPaths.of(f.page, listOf((0 until PARAGRAPH_A.length) to Color.Red)).single()
        val bounds = paint.path.getBounds()
        bounds.top shouldBe (f.a.top plusOrMinus 1f)
        bounds.bottom shouldBe (f.a.bottomOf(f.layoutA) plusOrMinus 1f)
        val pixels = RichPageFixture.render(CANVAS_WIDTH, f.height) { drawPath(paint.path, Color.Red) }
        val outside = (0 until (f.a.top - 1f).toInt()) + ((f.a.bottomOf(f.layoutA) + 1f).toInt() until f.height)
        outside.count { y -> (0 until CANVAS_WIDTH).any { x -> pixels[x, y].alpha > 0f } } shouldBe 0
    }

    /**
     * Un tramo que acaba al final de un renglón acaba donde empieza el siguiente: sus límites no pueden
     * alargarse a ese renglón, que es por donde se coloca la barra de la selección.
     */
    @Test
    fun unTramoQueAcabaAlFinalDeUnRenglonNoSeAlargaAlSiguiente() {
        val f = RichPageFixture.twoSlices()
        val line = f.a.firstLine + 1
        val start = f.layoutA.getLineStart(line)
        val end = f.layoutA.getLineEnd(line)
        val origin = f.a.originOf(f.layoutA)
        val path = HighlightPaths.pathOf(f.page, start until end).shouldNotBeNull()
        val bounds = path.getBounds()
        bounds.top shouldBe (origin.y + f.layoutA.getLineTop(line) plusOrMinus 1f)
        bounds.bottom shouldBe (origin.y + f.layoutA.getLineBottom(line) plusOrMinus 1f)
        PageHitTester.boundsOf(f.page, start, end) shouldBe bounds
        // y el renglón entero se pinta, su última letra también
        val lastLetter = (start until end).last { !PARAGRAPH_A[it].isWhitespace() }
        val pixels = RichPageFixture.render(CANVAS_WIDTH, f.height) { drawPath(path, Color.Red) }
        pixels.paintedAt(f.centerOf(start)) shouldBe true
        pixels.paintedAt(f.centerOf(lastLetter)) shouldBe true
        pixels.paintedAt(f.centerOf(f.layoutA.getLineStart(line + 1) + 1)) shouldBe false
    }

    @Test
    fun unTramoQueNoSeVeEnLaPaginaNoDaCamino() {
        val f = RichPageFixture.twoSlices()
        val firstOfA = 0 until f.layoutA.getLineEnd(0)
        val thirdOfB = B_START + f.layoutB.getLineStart(2) until B_START + f.layoutB.getLineEnd(2)
        HighlightPaths.of(f.page, listOf(firstOfA to Color.Red, thirdOfB to Color.Blue)).shouldBeEmpty()
        HighlightPaths.pathOf(f.page, IntRange.EMPTY).shouldBeNull()
    }

    @Test
    fun cadaTramoQueSeVeDaSuPinturaConSuColorYEnSuOrden() {
        val f = RichPageFixture.twoSlices()
        val quien = BODY.indexOf("Quién")
        val munoz = BODY.indexOf("Muñoz")
        val ranges = listOf(
            (munoz until munoz + "Muñoz".length) to Color.Green,
            (0 until 3) to Color.Red,
            (quien until quien + "Quién".length) to Color.Blue,
        )
        HighlightPaths.of(f.page, ranges).map { it.color } shouldContainExactly listOf(Color.Green, Color.Blue)
    }

    /** La costura de los guiones (ajuste 5): el tramo del cuerpo pasa a la maqueta por el mapa del trozo. */
    @Test
    fun conUnaMaquetaQueNoEsElCuerpoSePintanLasLetrasDeEseTramoDelCuerpo() {
        val marks = listOf("Aque".length, PARAGRAPH_A.indexOf("ción"))
        val (text, map) = RichPageFixture.marked(PARAGRAPH_A, marks)
        val f = RichPageFixture.twoSlices(RichPageFixture.measure(text), map)
        val start = BODY.indexOf("canción")
        val end = start + "canción".length
        text.substring(map.toLayout(start), map.toLayout(end)) shouldBe "canción"
        val bounds = HighlightPaths.of(f.page, listOf((start until end) to Color.Red)).single().path.getBounds()
        val origin = f.a.originOf(f.layoutA)
        val first = f.layoutA.getBoundingBox(map.toLayout(start)).translate(origin)
        val last = f.layoutA.getBoundingBox(map.toLayout(end) - 1).translate(origin)
        bounds.left shouldBe (first.left plusOrMinus 1f)
        bounds.right shouldBe (last.right plusOrMinus 1f)
    }

    /**
     * Un título no está en el cuerpo (docs/10 §65b): su mapa lleva todos sus caracteres al offset del párrafo
     * al que da nombre, así que no cubre ningún carácter del cuerpo y un subrayado de ese párrafo no lo toca.
     */
    @Test
    fun unTituloQueNoEstaEnElCuerpoNoSeSubraya() {
        val f = RichPageFixture.twoSlices()
        val title = RichPageFixture.measure("Capítulo segundo")
        val collapsed = OffsetMap(toBody = { B_START }, toLayout = { 0 })
        val heading = LaidOutSlice(title, 0, 0, 40f, LEFT_PX, null, collapsed)
        val page = LaidOutPage(SectionKey(0, 0), 0, B_START, f.page.endOffset, listOf(heading, f.b))
        val paint = HighlightPaths.of(page, listOf((B_START until B_START + 20) to Color.Red)).single()
        // solo el primer renglón de B, que empieza muy por debajo del título
        paint.path.getBounds().top shouldBeGreaterThanOrEqual f.b.top - 1f
    }

    @Test
    fun unAdornoSinMaquetaNoSeSubraya() {
        val scene = LaidOutSlice(null, 0, 1, 40f, LEFT_PX, Decoration.SCENE_BREAK, OffsetMap.startingAt(0))
        val page = LaidOutPage(SectionKey(0, 0), 0, 0, 10, listOf(scene))
        HighlightPaths.of(page, listOf((0 until 10) to Color.Red)).shouldBeEmpty()
    }

    private fun PixelMap.paintedAt(point: Offset): Boolean = this[point.x.toInt(), point.y.toInt()].alpha > 0f
}
