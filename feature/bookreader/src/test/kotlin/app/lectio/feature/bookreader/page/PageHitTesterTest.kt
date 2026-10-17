package app.lectio.feature.bookreader.page

import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.feature.bookreader.page.RichPageFixture.BODY
import app.lectio.feature.bookreader.page.RichPageFixture.B_START
import app.lectio.feature.bookreader.page.RichPageFixture.CANVAS_WIDTH
import app.lectio.feature.bookreader.page.RichPageFixture.GAP_PX
import app.lectio.feature.bookreader.page.RichPageFixture.LEFT_PX
import app.lectio.feature.bookreader.page.RichPageFixture.MARK
import app.lectio.feature.bookreader.page.RichPageFixture.PARAGRAPH_A
import io.kotest.assertions.withClue
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El toque sobre la página rica (§4 «Selección y toque»): qué carácter, qué palabra y qué rectángulo del
 * **cuerpo** hay bajo un punto. Con Robolectric y gráficos NATIVE, porque cada respuesta sale de la maqueta
 * de verdad, en la pantalla de las capturas (411 × 891 dp a 420 dpi), sobre [RichPageFixture]: un párrafo del
 * que la página solo enseña los renglones de en medio y otro del que enseña los dos primeros.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageHitTesterTest {
    @Test
    fun elCentroDeCadaLetraQueSeVeDaSuOffsetDelCuerpo() {
        val fixture = RichPageFixture.twoSlices()
        listOf(fixture.a to fixture.layoutA, fixture.b to fixture.layoutB).forEach { (slice, layout) ->
            val chars = fixture.visibleChars(slice, layout)
            chars.size shouldBeGreaterThan 0
            chars.forEach { char ->
                val center = slice.originOf(layout) + layout.getBoundingBox(char).center
                val body = slice.offsets.toBody(char)
                withClue("«${layout.layoutInput.text[char]}» en el offset $char de su maqueta") {
                    BODY[body] shouldBe layout.layoutInput.text[char]
                    PageHitTester.offsetAt(fixture.page, center.x, center.y) shouldBe body
                }
            }
        }
    }

    /** La costura de los guiones (ajuste 5): la maqueta lleva caracteres que el cuerpo no tiene. */
    @Test
    fun conUnaMaquetaQueNoEsElCuerpoCadaLetraVuelveASuOffsetDelCuerpo() {
        val (text, map) = RichPageFixture.marked(PARAGRAPH_A, marks())
        val fixture = RichPageFixture.twoSlices(RichPageFixture.measure(text), map)
        val chars = fixture.visibleChars(fixture.a, fixture.layoutA).filterNot { text[it] == MARK }
        chars.size shouldBeGreaterThan 0
        chars.forEach { char ->
            val center = fixture.a.originOf(fixture.layoutA) + fixture.layoutA.getBoundingBox(char).center
            val body = map.toBody(char)
            withClue("«${text[char]}» en el offset $char de la maqueta") {
                BODY[body] shouldBe text[char]
                PageHitTester.offsetAt(fixture.page, center.x, center.y) shouldBe body
            }
        }
        // y el mapa mueve de verdad lo que se prueba: la ü de «pingüino» no está donde estaría sin marcas
        val u = BODY.indexOf("pingüino") + "pingü".lastIndex
        map.toLayout(u) shouldNotBe u
    }

    @Test
    fun unPuntoFueraDeLosTrozosDaElCaracterMasCercanoSinSalirDeSusRenglones() {
        val f = RichPageFixture.twoSlices()
        val x = LEFT_PX + RichPageFixture.COLUMN_PX / 2f
        val firstMiddle = middleOf(f.a, f.layoutA, f.a.firstLine)
        // encima del primer trozo, donde iría el renglón de la página anterior: el primero que se ve
        val above = PageHitTester.offsetAt(f.page, x, f.a.top - 5f).shouldNotBeNull()
        f.layoutA.getLineForOffset(above) shouldBe f.a.firstLine
        above shouldBe PageHitTester.offsetAt(f.page, x, firstMiddle)
        // en el aire entre los dos, más cerca del primero: su último renglón
        val between = PageHitTester.offsetAt(f.page, x, f.a.bottomOf(f.layoutA) + 5f).shouldNotBeNull()
        f.layoutA.getLineForOffset(between) shouldBe f.a.lastLine
        // más cerca del segundo: su primer renglón
        val nearB = PageHitTester.offsetAt(f.page, x, f.b.top - 5f).shouldNotBeNull()
        f.layoutB.getLineForOffset(nearB - B_START) shouldBe 0
        // muy por debajo, donde iría el tercer renglón de B, que es de la página siguiente: el segundo
        val below = PageHitTester.offsetAt(f.page, x, f.b.bottomOf(f.layoutB) + 200f).shouldNotBeNull()
        f.layoutB.getLineForOffset(below - B_START) shouldBe f.b.lastLine
        // a la izquierda del renglón, su primer carácter; a la derecha, el último
        PageHitTester.offsetAt(f.page, 5f, firstMiddle) shouldBe f.layoutA.getLineStart(f.a.firstLine)
        PageHitTester.offsetAt(f.page, CANVAS_WIDTH - 5f, firstMiddle) shouldBe
            f.layoutA.getLineEnd(f.a.firstLine) - 1
    }

    @Test
    fun unaPaginaSinTextoNoTieneOffsetsNiPalabrasNiRectangulos() {
        val scene = LaidOutSlice(null, 0, 1, 100f, LEFT_PX, Decoration.SCENE_BREAK, OffsetMap.startingAt(0))
        val page = LaidOutPage(SectionKey(0, 0), 0, 0, 0, listOf(scene))
        PageHitTester.offsetAt(page, 500f, 120f).shouldBeNull()
        PageHitTester.wordAt(page, 500f, 120f).shouldBeNull()
        PageHitTester.boundsOf(page, 0, 10).shouldBeNull()
    }

    @Test
    fun unaPulsacionLargaSobreCualquierLetraDaLaPalabraEnteraConTildesYEnes() {
        val f = RichPageFixture.twoSlices()
        listOf("Quién", "pingüino", "Nadie", "Íñigo", "canción", "último", "señora", "Muñoz").forEach { word ->
            val start = BODY.indexOf(word)
            word.indices.forEach { i ->
                val center = f.centerOf(start + i)
                withClue("«${word[i]}» de «$word»") {
                    PageHitTester.wordAt(f.page, center.x, center.y) shouldBe (start until start + word.length)
                }
            }
        }
    }

    @Test
    fun unaRayaElAireEntreBloquesYLosMargenesNoSonPalabra() {
        val f = RichPageFixture.twoSlices()
        val dash = f.centerOf(BODY.indexOf('—'))
        PageHitTester.wordAt(f.page, dash.x, dash.y).shouldBeNull()
        val quien = f.centerOf(BODY.indexOf("Quién"))
        PageHitTester.wordAt(f.page, LEFT_PX / 2f, quien.y).shouldBeNull()
        PageHitTester.wordAt(f.page, CANVAS_WIDTH - LEFT_PX / 2f, quien.y).shouldBeNull()
        PageHitTester.wordAt(f.page, quien.x, f.a.bottomOf(f.layoutA) + GAP_PX / 2f).shouldBeNull()
        // donde iría el primer renglón del párrafo, que es de la página anterior
        PageHitTester.wordAt(f.page, quien.x, f.a.top - 10f).shouldBeNull()
    }

    @Test
    fun conUnaMaquetaQueNoEsElCuerpoLaPalabraYSuRectanguloSonDelCuerpo() {
        val (text, map) = RichPageFixture.marked(PARAGRAPH_A, marks())
        val f = RichPageFixture.twoSlices(RichPageFixture.measure(text), map)
        val start = BODY.indexOf("cansada")
        val end = start + "cansada".length
        val center = f.centerOf(start + 2)
        PageHitTester.wordAt(f.page, center.x, center.y) shouldBe (start until end)
        // el rectángulo cubre las letras de la maqueta que son esa palabra del cuerpo, no las de su offset
        val bounds = PageHitTester.boundsOf(f.page, start, end).shouldNotBeNull()
        val origin = f.a.originOf(f.layoutA)
        val first = f.layoutA.getBoundingBox(map.toLayout(start)).translate(origin)
        val last = f.layoutA.getBoundingBox(map.toLayout(end) - 1).translate(origin)
        text.substring(map.toLayout(start), map.toLayout(end)) shouldBe "cansada"
        bounds.left shouldBe (first.left plusOrMinus 1f)
        bounds.right shouldBe (last.right plusOrMinus 1f)
        bounds.top shouldBe (first.top plusOrMinus 1f)
        bounds.bottom shouldBe (first.bottom plusOrMinus 1f)
    }

    @Test
    fun elRectanguloDeUnTramoQueCruzaDosTrozosVaDelPrimeroAlSegundo() {
        val f = RichPageFixture.twoSlices()
        val start = f.layoutA.getLineStart(f.a.lastLine) + 2
        val end = B_START + f.layoutB.getLineEnd(0) - 3
        val bounds = PageHitTester.boundsOf(f.page, start, end).shouldNotBeNull()
        val topOfA = f.a.originOf(f.layoutA).y + f.layoutA.getLineTop(f.a.lastLine)
        val bottomOfB = f.b.originOf(f.layoutB).y + f.layoutB.getLineBottom(0)
        bounds.top shouldBe (topOfA plusOrMinus 1f)
        bounds.bottom shouldBe (bottomOfB plusOrMinus 1f)
        bounds.left shouldBe (LEFT_PX + f.layoutB.getLineLeft(0) plusOrMinus 1f)
    }

    @Test
    fun unTramoQueNoSeVeEnLaPaginaNoTieneRectangulo() {
        val f = RichPageFixture.twoSlices()
        // el primer renglón del párrafo A y el tercero del B son de otras páginas
        PageHitTester.boundsOf(f.page, 0, f.layoutA.getLineEnd(0)).shouldBeNull()
        val thirdOfB = B_START + f.layoutB.getLineStart(2)
        PageHitTester.boundsOf(f.page, thirdOfB, B_START + f.layoutB.getLineEnd(2)).shouldBeNull()
        // y un tramo vacío no es nada
        val inside = f.layoutA.getLineStart(f.a.firstLine) + 3
        PageHitTester.boundsOf(f.page, inside, inside).shouldBeNull()
    }

    /** Dónde poner las marcas de [RichPageFixture.marked]: antes de las palabras que se prueban, y entre ellas. */
    private fun marks(): List<Int> = listOf("Aque".length, PARAGRAPH_A.indexOf("ción"), PARAGRAPH_A.indexOf("güino"))

    /** La altura, en la página, de la mitad del renglón [line] del trozo. */
    private fun middleOf(
        slice: LaidOutSlice,
        layout: TextLayoutResult,
        line: Int,
    ): Float = slice.originOf(layout).y + (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f
}
