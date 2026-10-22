package app.lectio.feature.bookreader.page

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.feature.bookreader.page.RichPageFixture.BODY
import app.lectio.feature.bookreader.page.RichPageFixture.B_START
import app.lectio.feature.bookreader.page.RichPageFixture.CANVAS_WIDTH
import app.lectio.feature.bookreader.page.RichPageFixture.LEFT_PX
import app.lectio.feature.bookreader.page.RichPageFixture.PARAGRAPH_A
import app.lectio.feature.bookreader.page.RichPageFixture.STRETCHED
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Los caminos de los subrayados (§4 «Dibujo»): de tramos del cuerpo a formas en la página, cada una dentro de
 * los renglones que la página enseña y detrás de las letras **como se dibujan**, también en un renglón
 * justificado (C3-1). Con Robolectric y gráficos NATIVE, sobre [RichPageFixture]; lo que se pinta se comprueba
 * dibujando el camino y mirando los píxeles, y dónde caen las letras, mirando la tinta.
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
        val line = f.layoutA.getLineForOffset(start)
        val drawn = DrawnLine.of(f.layoutA, line)
        bounds.left shouldBe (origin.x + drawn.x(start) plusOrMinus 1f)
        bounds.right shouldBe (origin.x + drawn.x(end) plusOrMinus 1f)
        bounds.top shouldBe (origin.y + f.layoutA.getLineTop(line) plusOrMinus 1f)
        bounds.bottom shouldBe (origin.y + f.layoutA.getLineBottom(line) plusOrMinus 1f)
    }

    /**
     * G904: la señal de la nota va donde acaba el subrayado —el borde derecho de su último renglón, en el techo del
     * renglón—, que es la esquina por donde acaba su camino; un tramo vacío o fuera de la página no da ninguna.
     */
    @Test
    fun laSenalDeLaNotaVaDondeAcabaElSubrayado() {
        val f = RichPageFixture.twoSlices()
        val start = BODY.indexOf("pingüino")
        val end = start + "pingüino".length
        val mark = HighlightPaths.noteMarkOf(f.page, start until end).shouldNotBeNull()
        val origin = f.a.originOf(f.layoutA)
        val line = f.layoutA.getLineForOffset(start)
        mark.x shouldBe (origin.x + DrawnLine.of(f.layoutA, line).x(end) plusOrMinus 1f)
        mark.y shouldBe (origin.y + f.layoutA.getLineTop(line) plusOrMinus 1f)
        withClue("coincide con la esquina de arriba a la derecha del camino") {
            val bounds = HighlightPaths.pathOf(f.page, start until end).shouldNotBeNull().getBounds()
            mark.x shouldBe (bounds.right plusOrMinus 1f)
            mark.y shouldBe (bounds.top plusOrMinus 1f)
        }
        HighlightPaths.noteMarkOf(f.page, IntRange.EMPTY).shouldBeNull()
        HighlightPaths.noteMarkOf(f.page, BODY.length until BODY.length + 5).shouldBeNull()
    }

    /**
     * C3-1: en un renglón justificado Android estira los espacios al dibujar, pero sus posiciones las da sin
     * estirar. El rectángulo de cada palabra tiene que caer sobre **su tinta**: el grupo de columnas con tinta
     * de esa palabra, menos los márgenes laterales que tiene la misma palabra dibujada sola. Con guiones y sin
     * ellos, y con la sangría del primer renglón: en el trozo de palabra que acaba un renglón con guion, el
     * guion va detrás del rectángulo, y su tinta, en el borde de la columna.
     */
    @Test
    fun enUnRenglonJustificadoCadaPalabraSePintaSobreSuTinta() {
        listOf(Hyphens.None, Hyphens.Auto).forEach { hyphens ->
            val f = RichPageFixture.stretched(hyphens)
            val ink = f.ink()
            f.justifiedLines.forEach { line ->
                val runs = f.inkRuns(ink, line)
                val tokens = f.tokensOf(line)
                withClue(
                    "$hyphens, renglón $line: una palabra por grupo de tinta y, con más de una, la columna llena",
                ) {
                    runs.size shouldBe tokens.size
                    // un renglón de una sola palabra no tiene espacios que estirar: Android no lo justifica
                    if (tokens.size > 1) {
                        runs.last().last.toFloat() shouldBe
                            (LEFT_PX + RichPageFixture.COLUMN_PX - 1 plusOrMinus EDGE_PX)
                    }
                }
                tokens.zip(runs).forEach { (token, run) ->
                    val word = STRETCHED.substring(token.first, token.last + 1)
                    val split = f.isSplit(token)
                    val solo = RichPageFixture.solo(if (split) "$word-" else word, word.length)
                    val box = HighlightPaths.pathOf(f.page, token).shouldNotBeNull().getBounds()
                    withClue(
                        "$hyphens, «$word» en el renglón $line: tinta $run, rectángulo ${box.left}..${box.right}",
                    ) {
                        run.first.toFloat() shouldBe (box.left + solo.first plusOrMinus INK_PX)
                        run.last.toFloat() shouldBe (box.right - solo.mark + solo.last plusOrMinus INK_PX)
                        if (split) box.right shouldBeLessThan run.last.toFloat()
                    }
                }
            }
        }
    }

    /**
     * C3-1: el subrayado de una frase que va de un renglón justificado al siguiente cubre toda la tinta de sus
     * palabras, y nada de la palabra de antes ni de la coma de después, que va pegada a la última.
     */
    @Test
    fun elSubrayadoDeUnaFraseDeDosRenglonesCubreSuTintaYNoLaDeLaComa() {
        val f = RichPageFixture.stretched()
        val phrase = "su conversación con el administrador del ayuntamiento"
        val start = STRETCHED.indexOf(phrase)
        val end = start + phrase.length
        STRETCHED[end] shouldBe ','
        val first = f.layout.getLineForOffset(start)
        val last = f.layout.getLineForOffset(end)
        withClue("la frase va de un renglón justificado al siguiente") {
            last shouldBe first + 1
            (last in f.justifiedLines) shouldBe true
        }
        val ink = f.ink()
        val paint = HighlightPaths.of(f.page, listOf((start until end) to Color.Red)).single()
        val painted = RichPageFixture.render(CANVAS_WIDTH, f.height) { drawPath(paint.path, Color.Red) }
        val firstRuns = f.inkRuns(ink, first)
        val firstTokens = f.tokensOf(first)
        val su = firstTokens.indexOfFirst { it.first == start }
        val lastRuns = f.inkRuns(ink, last)
        withClue("una palabra por grupo de tinta en los dos renglones") {
            firstRuns.size shouldBe firstTokens.size
            lastRuns.size shouldBe f.tokensOf(last).size
        }
        // la última palabra con su coma: la coma es su último borrón de tinta, separado de la «o»
        val tail = lastRuns[f.tokensOf(last).indexOfFirst { STRETCHED[it.last] == ',' }]
        val comma = RichPageFixture.inkRuns(ink, rowsOf(f, last), 0).last { it.first in tail }
        withClue("la coma es un borrón pequeño al final de «ayuntamiento,»") {
            comma.last shouldBe tail.last
            (comma.last - comma.first) shouldBeLessThan COMMA_MAX_PX
        }
        val phraseInk = firstRuns.drop(su).map { first to it } +
            lastRuns.take(lastRuns.indexOf(tail)).map { last to it } + (last to (tail.first until comma.first))
        val phrasePixels = phraseInk.flatMap { (line, columns) -> inkPixels(ink, f, line, columns) }
        withClue("toda la tinta de la frase está subrayada") {
            phrasePixels.size shouldBeGreaterThan 0
            phrasePixels.count { !painted.has(it) } shouldBe 0
        }
        withClue("ni la palabra de antes ni la coma") {
            inkPixels(ink, f, first, firstRuns[su - 1]).count { painted.has(it) } shouldBe 0
            inkPixels(ink, f, last, comma).count { painted.has(it) } shouldBe 0
        }
    }

    /**
     * C3-1, la otra mitad: en un renglón que Android no justifica —el último de un párrafo, o todos si el
     * párrafo va sin justificar— lo dibujado es lo que da la maqueta, y el camino de cada palabra es el de
     * `getPathForRange`, sin ningún reparto.
     */
    @Test
    fun enUnRenglonSinJustificarNadaCambia() {
        val justified = RichPageFixture.stretched()
        val ragged = RichPageFixture.stretched(align = TextAlign.Start)
        val lines = listOf(justified to justified.layout.lineCount - 1) +
            (0 until ragged.layout.lineCount).map { ragged to it }
        lines.forEach { (f, line) ->
            val origin = f.slice.originOf(f.layout)
            f.tokensOf(line).forEach { token ->
                val word = STRETCHED.substring(token.first, token.last + 1)
                val ours = HighlightPaths.pathOf(f.page, token).shouldNotBeNull().getBounds()
                val android = f.layout.getPathForRange(token.first, token.last + 1).getBounds().translate(origin)
                withClue("«$word» en el renglón $line") {
                    ours.left shouldBe (android.left plusOrMinus SAME_PX)
                    ours.right shouldBe (android.right plusOrMinus SAME_PX)
                }
            }
        }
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
        val drawn = DrawnLine.of(f.layoutA, f.layoutA.getLineForOffset(map.toLayout(start)))
        bounds.left shouldBe (origin.x + drawn.x(map.toLayout(start)) plusOrMinus 1f)
        bounds.right shouldBe (origin.x + drawn.x(map.toLayout(end)) plusOrMinus 1f)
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

    /**
     * Un cambio de escena como lo deja el paginador —una maqueta en blanco con el offset fijado en el
     * principio del párrafo que lo sigue— no se subraya aunque el tramo pase por ese offset: se pintan los
     * renglones de los párrafos de los dos lados y nada en la franja del adorno.
     */
    @Test
    fun unAdornoDeEscenaNoSeSubraya() {
        val f = RichPageFixture.twoSlices()
        val blank = RichPageFixture.measureSceneBreak()
        val sceneTop = f.a.bottomOf(f.layoutA)
        val scene = LaidOutSlice(blank, 0, 0, sceneTop, LEFT_PX, Decoration.SCENE_BREAK, pinnedTo(B_START))
        val b = LaidOutSlice(f.layoutB, 0, 1, scene.bottomOf(blank), LEFT_PX, null, OffsetMap.startingAt(B_START))
        val page = LaidOutPage(SectionKey(0, 0), 0, f.page.startOffset, f.page.endOffset, listOf(f.a, scene, b))
        val range = f.layoutA.getLineStart(f.a.lastLine) + 2 until B_START + 10
        val bounds = HighlightPaths.of(page, listOf(range to Color.Red)).single().path.getBounds()
        bounds.top shouldBe (f.a.originOf(f.layoutA).y + f.layoutA.getLineTop(f.a.lastLine) plusOrMinus 1f)
        bounds.bottom shouldBe (b.top + f.layoutB.getLineBottom(0) plusOrMinus 1f)
        val pixels = RichPageFixture.render(CANVAS_WIDTH, (b.bottomOf(f.layoutB) + 10f).toInt()) {
            HighlightPaths.of(page, listOf(range to Color.Red)).forEach { drawPath(it.path, it.color) }
        }
        val band = (sceneTop + 1f).toInt() until (scene.bottomOf(blank) - 1f).toInt()
        band.sumOf { y -> (0 until CANVAS_WIDTH).count { x -> pixels[x, y].alpha > 0f } } shouldBe 0
        // y una página que solo tiene el adorno no da nada
        val alone = LaidOutPage(SectionKey(0, 0), 0, B_START, B_START, listOf(scene))
        HighlightPaths.of(alone, listOf((B_START - 5 until B_START + 5) to Color.Red)).shouldBeEmpty()
    }

    private fun PixelMap.paintedAt(point: Offset): Boolean = this[point.x.toInt(), point.y.toInt()].alpha > 0f

    private fun PixelMap.has(point: Pair<Int, Int>): Boolean = this[point.first, point.second].alpha > 0f

    /** Las filas del renglón [line] de [f] en la página. */
    private fun rowsOf(
        f: OneSlicePage,
        line: Int,
    ): IntRange {
        val origin = f.slice.originOf(f.layout)
        return (origin.y + f.layout.getLineTop(line)).toInt() until (origin.y + f.layout.getLineBottom(line)).toInt()
    }

    /** Los píxeles con tinta de las columnas [columns] del renglón [line] de [f]. */
    private fun inkPixels(
        ink: PixelMap,
        f: OneSlicePage,
        line: Int,
        columns: IntRange,
    ): List<Pair<Int, Int>> = rowsOf(f, line).flatMap { y ->
        columns.filter { x -> ink[x, y].alpha > INK_ALPHA }.map { x -> x to y }
    }

    private companion object {
        /** Lo que la tinta puede caer de lo calculado: el suavizado de un borde, no un espacio mal puesto. */
        const val INK_PX = 2f

        /** Lo que la tinta del final de un renglón justificado puede quedar del borde de la columna. */
        const val EDGE_PX = 4f

        /** Lo que se perdona entre dos cuentas en coma flotante de la misma posición. */
        const val SAME_PX = 0.01f

        /** Lo que cuenta como tinta al mirar qué se subraya: más que un borde suavizado. */
        const val INK_ALPHA = 0.5f

        /** Una coma es mucho más estrecha que esto, en píxeles. */
        const val COMMA_MAX_PX = 20
    }
}
