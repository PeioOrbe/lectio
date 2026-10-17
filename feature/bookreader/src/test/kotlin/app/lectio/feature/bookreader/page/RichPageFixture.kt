package app.lectio.feature.bookreader.page

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lectio.core.designsystem.theme.LiterataFontFamily
import org.robolectric.RuntimeEnvironment

/**
 * Páginas ricas de prueba con maqueta **de verdad**: dos párrafos del cuerpo medidos con un `TextMeasurer`
 * como los mide el lector cómodo —Literata a 19 sp, interlineado 1,6 centrado, justificado y en español— y
 * colocados en una página como dos trozos ([twoSlices]): del primero, los renglones de en medio (el primero
 * es de la página anterior y el último de la siguiente); del segundo, sus dos primeros. Así cada prueba ve lo
 * que pasa con los renglones que la maqueta lleva y la página no enseña.
 *
 * Sin guiones (`Hyphens.None`), para que ninguna palabra quede partida entre dos renglones y la palabra bajo
 * el dedo no dependa de los patrones de partición del sistema. Solo bajo Robolectric con gráficos NATIVE.
 */
internal object RichPageFixture {
    /** Las palabras de las pruebas van en medio, lejos del primer renglón y del último, que no se ven. */
    const val PARAGRAPH_A =
        "Aquella tarde de otoño el andén estaba vacío y el reloj de la estación llevaba años parado. " +
            "¿Quién cantó aquella canción del pingüino? —Nadie, respondió Íñigo con una sonrisa cansada, " +
            "mientras la lluvia golpeaba los cristales de la vieja sala de espera y el último tren se alejaba " +
            "despacio hacia el norte, cargado de cartas que nadie iba a leer jamás."

    const val PARAGRAPH_B =
        "Al día siguiente, la señora Muñoz abrió la ventana del desván y encontró el cuaderno azul, " +
            "húmedo todavía, con las páginas pegadas por la tinta corrida y un nombre escrito a lápiz en la " +
            "cubierta."

    /** El cuerpo: los dos párrafos, separados por un salto de línea. */
    const val BODY = PARAGRAPH_A + "\n" + PARAGRAPH_B

    /** Dónde empieza el segundo párrafo en el cuerpo. */
    val B_START: Int = PARAGRAPH_A.length + 1

    /** El ancho del renglón, en píxeles: unos 37 caracteres de Literata a 19 sp en la pantalla de 420 dpi. */
    const val COLUMN_PX = 900

    /** El margen izquierdo de la página de prueba. */
    const val LEFT_PX = 60f

    /** El techo del primer trozo: deja sitio encima para que se viera el renglón de antes si no se recortara. */
    const val TOP_PX = 240f

    /** El aire entre los dos trozos, como el de encima de un bloque. */
    const val GAP_PX = 36f

    /** El ancho del lienzo: el renglón con un margen igual a cada lado (G618). */
    const val CANVAS_WIDTH = 1_020

    /** El interlineado del lector cómodo por defecto. */
    private const val LINE_HEIGHT_EM = 1.6f

    /** El estilo con que mide el lector cómodo, sin guiones (ver arriba). */
    val STYLE = TextStyle(
        fontFamily = LiterataFontFamily,
        fontSize = 19.sp,
        lineHeight = LINE_HEIGHT_EM.em,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        textAlign = TextAlign.Justify,
        localeList = LocaleList("es"),
        hyphens = Hyphens.None,
        lineBreak = LineBreak.Paragraph,
    )

    /** [text] medido en el renglón de la página. Un medidor por llamada: cada prueba tiene su aplicación. */
    fun measure(text: String): TextLayoutResult {
        val context = RuntimeEnvironment.getApplication()
        val measurer = TextMeasurer(createFontFamilyResolver(context), Density(context), LayoutDirection.Ltr, 0)
        return measurer.measure(AnnotatedString(text), STYLE, constraints = Constraints(maxWidth = COLUMN_PX))
    }

    /**
     * Un cambio de escena medido como lo mide el lector cómodo: un espacio, en un renglón con el alto de dos
     * del cuerpo y sin justificar.
     */
    fun measureSceneBreak(): TextLayoutResult {
        val context = RuntimeEnvironment.getApplication()
        val measurer = TextMeasurer(createFontFamilyResolver(context), Density(context), LayoutDirection.Ltr, 0)
        val style = STYLE.copy(lineHeight = (LINE_HEIGHT_EM * 2).em, textAlign = TextAlign.Start)
        return measurer.measure(AnnotatedString(" "), style, constraints = Constraints(maxWidth = COLUMN_PX))
    }

    /**
     * La página de dos trozos: los renglones `1 .. n−2` de [layoutA] (el párrafo A, o lo que la maqueta haga
     * de él, con su [mapA]) a partir de [TOP_PX], y [GAP_PX] más abajo los renglones 0 y 1 del párrafo B.
     */
    fun twoSlices(
        layoutA: TextLayoutResult = measure(PARAGRAPH_A),
        mapA: OffsetMap = OffsetMap.startingAt(0),
    ): TwoSlicePage {
        val layoutB = measure(PARAGRAPH_B)
        check(layoutA.lineCount >= MIN_LINES_A) { "el párrafo A da ${layoutA.lineCount} renglones" }
        check(layoutB.lineCount >= MIN_LINES_B) { "el párrafo B da ${layoutB.lineCount} renglones" }
        val a = LaidOutSlice(layoutA, 1, layoutA.lineCount - 2, TOP_PX, LEFT_PX, null, mapA)
        val b = LaidOutSlice(layoutB, 0, 1, a.bottomOf(layoutA) + GAP_PX, LEFT_PX, null, OffsetMap.startingAt(B_START))
        val page = LaidOutPage(
            section = SectionKey(0, 0),
            index = 0,
            startOffset = mapA.toBody(layoutA.getLineStart(a.firstLine)),
            endOffset = B_START + layoutB.getLineEnd(b.lastLine),
            slices = listOf(a, b),
        )
        return TwoSlicePage(page, a, layoutA, b, layoutB)
    }

    /**
     * [text] con una [MARK] metida en la maqueta delante de cada posición de [before] (del texto, en orden),
     * y el mapa que lo deshace: una maqueta que no es la subcadena exacta del cuerpo, como la que dejarían los
     * guiones blandos de D5 (ajuste 5). La marca se ve, para que mueva las letras de verdad.
     */
    fun marked(
        text: String,
        before: List<Int>,
        bodyStart: Int = 0,
    ): Pair<String, OffsetMap> {
        val layoutText = buildString {
            text.forEachIndexed { i, c ->
                if (i in before) append(MARK)
                append(c)
            }
        }
        // la marca k cae en la maqueta en before[k] + k; su propio offset va al carácter que la sigue
        val marksInLayout = before.mapIndexed { k, p -> p + k }
        val map = OffsetMap(
            toBody = { layout -> bodyStart + layout - marksInLayout.count { it < layout } },
            toLayout = { body -> (body - bodyStart).let { local -> local + before.count { it <= local } } },
        )
        return layoutText to map
    }

    /** La marca de [marked]: un punto medio, como el que separa sílabas. */
    const val MARK = '·'

    /** Dibuja [block] en un lienzo de [width] × [height] píxeles, transparente, y devuelve sus píxeles. */
    fun render(
        width: Int,
        height: Int,
        block: DrawScope.() -> Unit,
    ): PixelMap {
        val bitmap = ImageBitmap(width, height)
        val size = Size(width.toFloat(), height.toFloat())
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), size, block)
        return bitmap.toPixelMap()
    }

    private const val MIN_LINES_A = 6
    private const val MIN_LINES_B = 3
}

/** Una página de [RichPageFixture.twoSlices], con sus dos trozos y sus maquetas a mano. */
internal class TwoSlicePage(
    val page: LaidOutPage,
    val a: LaidOutSlice,
    val layoutA: TextLayoutResult,
    val b: LaidOutSlice,
    val layoutB: TextLayoutResult,
) {
    /** El alto del lienzo: con sitio debajo para que se vieran los renglones de B que no son de la página. */
    val height: Int get() = (b.bottomOf(layoutB) + layoutB.size.height).toInt()

    /**
     * El centro, en la página, de la letra del cuerpo [bodyOffset], o un error si no se ve en ella: así una
     * prueba no puede pasar porque su palabra se fue a un renglón de otra página.
     */
    fun centerOf(bodyOffset: Int): Offset {
        val shown = listOf(a to layoutA, b to layoutB).firstOrNull { (slice, layout) ->
            val local = slice.offsets.toLayout(bodyOffset)
            local in 0 until layout.layoutInput.text.length &&
                layout.getLineForOffset(local) in slice.firstLine..slice.lastLine &&
                slice.offsets.toBody(local) == bodyOffset
        } ?: error("el offset $bodyOffset del cuerpo no se ve en la página de prueba")
        val (slice, layout) = shown
        return slice.originOf(layout) + layout.getBoundingBox(slice.offsets.toLayout(bodyOffset)).center
    }

    /** Los offsets de la maqueta de cada letra que se ve en [slice] (sin los blancos), renglón a renglón. */
    fun visibleChars(
        slice: LaidOutSlice,
        layout: TextLayoutResult,
    ): List<Int> = (slice.firstLine..slice.lastLine).flatMap { line ->
        (layout.getLineStart(line) until layout.getLineEnd(line)).filterNot {
            layout.layoutInput.text[it].isWhitespace()
        }
    }
}
