package app.lectio.feature.bookreader.page

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.feature.bookreader.page.RichPageFixture.BODY
import app.lectio.feature.bookreader.page.RichPageFixture.CANVAS_WIDTH
import app.lectio.feature.bookreader.page.RichPageFixture.LEFT_PX
import app.lectio.feature.bookreader.page.RichPageFixture.PARAGRAPH_B
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El dibujo de una página rica (§4 «Dibujo»), mirando los píxeles: cada trozo enseña sus renglones y ninguno
 * más, el texto va encima de la selección y de los subrayados, bajo cada letra hay una sola capa (S5: dentro
 * de la selección no se pinta ningún subrayado, y dos subrayados no se suman) y un cambio de escena son tres
 * puntos centrados. Con Robolectric y gráficos NATIVE, sobre [RichPageFixture], en un lienzo transparente:
 * todo lo que no es transparente lo ha pintado [drawComfortPage].
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageCanvasTest {
    /**
     * Cada maqueta lleva el párrafo entero: sin el recorte, el renglón de antes del primer trozo saldría
     * encima de él, el de después en el aire entre los dos y el tercero de B debajo de la página.
     */
    @Test
    fun cadaTrozoEnsenaSusRenglonesYNingunoMas() {
        val f = RichPageFixture.twoSlices()
        val pixels = RichPageFixture.render(CANVAS_WIDTH, f.height) {
            drawComfortPage(f.page, Color.Blue, Color.Green, emptyList(), null)
        }
        val topOfA = f.a.top.toInt()
        val bottomOfA = f.a.bottomOf(f.layoutA).toInt()
        val topOfB = f.b.top.toInt()
        val bottomOfB = f.b.bottomOf(f.layoutB).toInt()
        withClue("encima del primer trozo") { pixels.paintedRows(0 until topOfA - 1) shouldBe 0 }
        withClue("entre los dos trozos") { pixels.paintedRows(bottomOfA + 1 until topOfB - 1) shouldBe 0 }
        withClue("debajo del segundo") { pixels.paintedRows(bottomOfB + 1 until f.height) shouldBe 0 }
        withClue("el texto de los dos trozos, del color que se le pasa") {
            pixels.count(topOfA..bottomOfA) { it == Color.Blue } shouldBeGreaterThan 0
            pixels.count(topOfB..bottomOfB) { it == Color.Blue } shouldBeGreaterThan 0
        }
    }

    /**
     * S5: dentro de la selección no se pinta el subrayado —la selección manda—, así que bajo cada letra
     * seleccionada solo está ella. Fuera de la selección el subrayado sigue, y el texto va encima de los dos.
     */
    @Test
    fun dentroDeLaSeleccionNoSePintaElSubrayadoYElTextoVaEncima() {
        val f = RichPageFixture.twoSlices()
        val start = BODY.indexOf("cristales")
        val selected = start until start + "cristales".length
        val underlined = start until BODY.indexOf("vieja") + "vieja".length
        val pixels = RichPageFixture.render(CANVAS_WIDTH, f.height) {
            drawComfortPage(
                f.page,
                Color.Blue,
                Color.Green,
                HighlightPaths.of(f.page, listOf(underlined to Color.Red)),
                HighlightPaths.pathOf(f.page, selected),
            )
        }
        val inSelection = pixels.within(boxOf(f, selected))
        withClue("en la selección, nada del subrayado") { inSelection.count { it.red > 0f } shouldBe 0 }
        withClue("las letras encima") { inSelection.count { it == Color.Blue } shouldBeGreaterThan 0 }
        withClue("y entre letra y letra, solo la selección: el azul del texto al 25 %") {
            inSelection.count { it.blue > 0f && it.alpha in SELECTION_ALPHA } shouldBeGreaterThan 0
        }
        val vieja = BODY.indexOf("vieja")
        val outside = pixels.within(boxOf(f, vieja until vieja + "vieja".length))
        withClue("fuera de la selección el subrayado sigue") { outside.count { it == Color.Red } shouldBeGreaterThan 0 }
    }

    /**
     * S5: dos subrayados que se solapan no se suman. En el solape se ve uno solo —el primero de la lista, con
     * su transparencia y nada del segundo—, y fuera de él cada uno el suyo.
     */
    @Test
    fun dosSubrayadosQueSeSolapanNoSeSuman() {
        val f = RichPageFixture.twoSlices()
        val de = BODY.indexOf("de la vieja")
        val first = BODY.indexOf("cristales") until de + "de la".length
        val second = BODY.indexOf("la vieja") until BODY.indexOf("vieja") + "vieja".length
        val red = Color.Red.copy(alpha = 0.5f)
        val green = Color.Green.copy(alpha = 0.5f)
        val pixels = RichPageFixture.render(CANVAS_WIDTH, f.height) {
            drawComfortPage(
                f.page,
                Color.Blue,
                Color.Green,
                HighlightPaths.of(f.page, listOf(first to red, second to green)),
                null,
            )
        }
        val la = BODY.indexOf("la vieja")
        val overlap = pixels.within(boxOf(f, la until la + "la".length))
        withClue("en el solape, nada del segundo") { overlap.count { it.green > 0f } shouldBe 0 }
        withClue("y entre letra y letra, el primero solo, al 50 %") {
            overlap.count { it.red > 0.99f && it.alpha in HALF } shouldBeGreaterThan 0
        }
        val vieja = BODY.indexOf("vieja")
        val onlySecond = pixels.within(boxOf(f, vieja until vieja + "vieja".length))
        withClue("fuera del solape, el segundo") {
            onlySecond.count { it.red > 0f } shouldBe 0
            onlySecond.count { it.green > 0.99f && it.alpha in HALF } shouldBeGreaterThan 0
        }
    }

    @Test
    fun unCambioDeEscenaSonTresPuntosCentradosEnSusDosRenglones() {
        val text = RichPageFixture.measure(PARAGRAPH_B)
        val line = text.getLineBottom(1) - text.getLineTop(1)
        val paragraph = LaidOutSlice(text, 1, 2, 100f, LEFT_PX, null, OffsetMap.startingAt(0))
        val sceneTop = paragraph.bottomOf(text) + 20f
        val scene = LaidOutSlice(null, 0, 1, sceneTop, LEFT_PX, Decoration.SCENE_BREAK, OffsetMap.startingAt(0))
        val page = LaidOutPage(SectionKey(0, 0), 0, 0, 0, listOf(paragraph, scene))
        val height = (sceneTop + 4 * line).toInt()
        val pixels = RichPageFixture.render(CANVAS_WIDTH, height) {
            drawComfortPage(page, Color.Blue, Color.Green, emptyList(), null)
        }
        val green = buildList {
            for (y in 0 until height) {
                for (x in 0 until CANVAS_WIDTH) {
                    if (pixels[x, y].isGreen()) add(x to y)
                }
            }
        }
        withClue("hay adorno, y solo en sus dos renglones") {
            green.size shouldBeGreaterThan 0
            green.all { (_, y) -> y >= sceneTop && y <= sceneTop + 2 * line } shouldBe true
        }
        val middle = (green.minOf { it.second } + green.maxOf { it.second }) / 2
        withClue("a media altura de sus dos renglones") { middle.toFloat() shouldBe (sceneTop + line plusOrMinus 2f) }
        val runs = greenRuns(pixels, middle)
        withClue("tres puntos, el de en medio en el centro y los otros dos a la misma distancia") {
            runs shouldHaveSize 3
            runs[1].center() shouldBe (CANVAS_WIDTH / 2f plusOrMinus 1.5f)
            (runs[1].center() - runs[0].center()) shouldBe (runs[2].center() - runs[1].center() plusOrMinus 1.5f)
        }
        pixels[runs[1].center().toInt(), middle] shouldBe Color.Green
    }

    /**
     * Como lo deja el paginador: una maqueta en blanco de un solo renglón con el alto de dos, que solo marca la
     * franja. Los puntos van en su centro, del tamaño de un renglón del cuerpo, y el blanco no pinta nada.
     */
    @Test
    fun conLaMaquetaEnBlancoDelPaginadorLosPuntosVanEnElCentroDeSuFranja() {
        val text = RichPageFixture.measure(PARAGRAPH_B)
        val line = text.getLineBottom(1) - text.getLineTop(1)
        val blank = RichPageFixture.measureSceneBreak()
        val paragraph = LaidOutSlice(text, 0, 1, 100f, LEFT_PX, null, OffsetMap.startingAt(0))
        val sceneTop = paragraph.bottomOf(text) + 20f
        val scene = LaidOutSlice(blank, 0, 0, sceneTop, LEFT_PX, Decoration.SCENE_BREAK, OffsetMap.startingAt(0))
        val page = LaidOutPage(SectionKey(0, 0), 0, 0, 0, listOf(paragraph, scene))
        val height = (scene.bottomOf(blank) + line).toInt()
        val pixels = RichPageFixture.render(CANVAS_WIDTH, height) {
            drawComfortPage(page, Color.Blue, Color.Green, emptyList(), null)
        }
        withClue("la franja mide dos renglones del cuerpo") {
            (scene.bottomOf(blank) - sceneTop) shouldBe (2 * line plusOrMinus 2f)
        }
        val green = buildList {
            for (y in 0 until height) {
                for (x in 0 until CANVAS_WIDTH) {
                    if (pixels[x, y].isGreen()) add(x to y)
                }
            }
        }
        withClue("hay adorno, y solo en su franja") {
            green.size shouldBeGreaterThan 0
            green.all { (_, y) -> y >= sceneTop && y <= scene.bottomOf(blank) } shouldBe true
        }
        val middle = (green.minOf { it.second } + green.maxOf { it.second }) / 2
        withClue("a media altura de la franja") { middle.toFloat() shouldBe (sceneTop + line plusOrMinus 2f) }
        withClue("tres puntos, el de en medio en el centro") {
            val runs = greenRuns(pixels, middle)
            runs shouldHaveSize 3
            runs[1].center() shouldBe (CANVAS_WIDTH / 2f plusOrMinus 1.5f)
        }
        withClue("el texto de la maqueta en blanco no pinta nada del color del texto") {
            pixels.count(sceneTop.toInt()..scene.bottomOf(blank).toInt()) { it == Color.Blue } shouldBe 0
        }
    }

    /** Si el corte de página parte el adorno, el trozo de su segundo renglón es solo un renglón en blanco. */
    @Test
    fun laSegundaMitadDeUnCambioDeEscenaNoRepiteElAdorno() {
        val text = RichPageFixture.measure(PARAGRAPH_B)
        val scene = LaidOutSlice(null, 1, 1, 40f, LEFT_PX, Decoration.SCENE_BREAK, OffsetMap.startingAt(0))
        val paragraph = LaidOutSlice(text, 0, 1, 200f, LEFT_PX, null, OffsetMap.startingAt(0))
        val page = LaidOutPage(SectionKey(0, 0), 0, 0, 0, listOf(scene, paragraph))
        val pixels = RichPageFixture.render(CANVAS_WIDTH, paragraph.bottomOf(text).toInt() + 40) {
            drawComfortPage(page, Color.Blue, Color.Green, emptyList(), null)
        }
        pixels.count(0 until pixels.height) { it.isGreen() } shouldBe 0
    }

    /** El rectángulo del tramo del cuerpo [range] en la página de [f], sin los dos píxeles de su borde. */
    private fun boxOf(
        f: TwoSlicePage,
        range: IntRange,
    ): Rect = PageHitTester.boundsOf(f.page, range.first, range.last + 1).shouldNotBeNull().deflate(2f)

    /** Los píxeles de [box]. */
    private fun PixelMap.within(box: Rect): List<Color> = (box.top.toInt()..box.bottom.toInt()).flatMap { y ->
        (box.left.toInt()..box.right.toInt()).map { x -> this[x, y] }
    }

    /** Cuántas filas de [rows] tienen algún píxel pintado. */
    private fun PixelMap.paintedRows(rows: IntRange): Int =
        rows.count { y -> (0 until width).any { x -> this[x, y].alpha > 0f } }

    /** Cuántos píxeles de las filas [rows] cumplen [predicate]. */
    private fun PixelMap.count(
        rows: IntRange,
        predicate: (Color) -> Boolean,
    ): Int = rows.sumOf { y -> (0 until width).count { x -> predicate(this[x, y]) } }

    /** Los tramos seguidos de verde de la fila [y], de izquierda a derecha. */
    private fun greenRuns(
        pixels: PixelMap,
        y: Int,
    ): List<IntRange> {
        val runs = mutableListOf<IntRange>()
        var start = -1
        for (x in 0..pixels.width) {
            val green = x < pixels.width && pixels[x, y].isGreen()
            if (green && start < 0) start = x
            if (!green && start >= 0) {
                runs += start until x
                start = -1
            }
        }
        return runs
    }

    private fun IntRange.center(): Float = (first + last) / 2f

    private fun Color.isGreen(): Boolean = alpha > 0f && green > 0.9f && red < 0.1f && blue < 0.1f

    private companion object {
        /** La transparencia de la selección, 25 %, con lo que se pierde al guardarla en 8 bits. */
        val SELECTION_ALPHA = 0.24f..0.26f

        /** La de un subrayado de prueba al 50 %, igual. */
        val HALF = 0.49f..0.51f
    }
}
