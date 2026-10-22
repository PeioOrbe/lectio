package app.lectio.feature.bookreader.page

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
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
 *
 * Para los renglones justificados (C3-1) hay además un párrafo de palabras largas ([STRETCHED]) con sangría,
 * en una página de un trozo ([stretched]), con guiones o sin ellos, y lo que hace falta para comparar lo que
 * se calcula con la **tinta** que se dibuja: los grupos de tinta de cada renglón ([OneSlicePage.inkRuns]) y
 * dónde queda la tinta de una palabra dibujada sola ([solo]), que da sus márgenes laterales.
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

    /**
     * Un párrafo de palabras largas: sin guiones, sus renglones justificados llevan los espacios estirados
     * decenas de píxeles —lo que en un móvil hacen las palabras largas y los renglones cortos—, así que una x
     * calculada sin justificar se va a otra palabra. Es el cuerpo entero de las páginas de [stretched].
     */
    const val STRETCHED =
        "Entonces el desconocimiento extraordinariamente comprensible de aquella circunstancia " +
            "desesperadamente incomprensible hizo que el bibliotecario, perplejo, interrumpiera su " +
            "conversación con el administrador del ayuntamiento, y saliera a la calle sin despedirse de nadie."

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
    fun measure(
        text: String,
        style: TextStyle = STYLE,
    ): TextLayoutResult {
        val context = RuntimeEnvironment.getApplication()
        val measurer = TextMeasurer(createFontFamilyResolver(context), Density(context), LayoutDirection.Ltr, 0)
        return measurer.measure(AnnotatedString(text), style, constraints = Constraints(maxWidth = COLUMN_PX))
    }

    /**
     * La página de un solo trozo con [STRETCHED] entero, medido como un párrafo del lector cómodo —con la
     * sangría de 1,5 em— y con [hyphens] y [align]: a partir de [TOP_PX], todos sus renglones.
     */
    fun stretched(
        hyphens: Hyphens = Hyphens.None,
        align: TextAlign = TextAlign.Justify,
    ): OneSlicePage {
        val style = STYLE.copy(textIndent = TextIndent(firstLine = INDENT_EM.em), hyphens = hyphens, textAlign = align)
        val layout = measure(STRETCHED, style)
        val slice = LaidOutSlice(layout, 0, layout.lineCount - 1, TOP_PX, LEFT_PX, null, OffsetMap.startingAt(0))
        val page = LaidOutPage(SectionKey(0, 0), 0, 0, STRETCHED.length, listOf(slice))
        return OneSlicePage(page, slice, layout)
    }

    /**
     * Dónde queda la tinta de [text] dibujado solo, en un renglón, con el estilo de la página: la primera y la
     * última columna con tinta, contadas desde el borde izquierdo de su primer carácter, y la x del borde
     * izquierdo del carácter [mark] (o del final, si es su largo). Lo que separa la tinta de una palabra de
     * su caja son sus márgenes laterales, que dependen de la letra y no de dónde se dibuje.
     */
    fun solo(
        text: String,
        mark: Int = text.length,
    ): SoloInk {
        val style = STYLE.copy(textAlign = TextAlign.Start)
        val layout = measure(text, style)
        val pixels = render(layout.size.width + 2 * SOLO_PAD, layout.size.height) {
            drawText(layout, color = Color.Black, topLeft = Offset(SOLO_PAD.toFloat(), 0f))
        }
        val runs = inkRuns(pixels, 0 until pixels.height, Int.MAX_VALUE)
        check(runs.size == 1) { "«$text» solo no da tinta" }
        return SoloInk(runs[0].first - SOLO_PAD, runs[0].last - SOLO_PAD, layout.getHorizontalPosition(mark, true))
    }

    /**
     * Las columnas con tinta de las filas [rows] de [pixels], agrupadas: dos columnas con tinta van al mismo
     * grupo si entre ellas hay [gap] columnas sin tinta o menos. Con tinta, lo que pinta más que un borde
     * suavizado.
     */
    fun inkRuns(
        pixels: PixelMap,
        rows: IntRange,
        gap: Int,
    ): List<IntRange> {
        val runs = mutableListOf<IntRange>()
        var first = -1
        var last = -1
        for (x in 0 until pixels.width) {
            if (rows.none { y -> pixels[x, y].alpha > INK_ALPHA }) continue
            if (first >= 0 && x - last - 1 > gap) {
                runs += first..last
                first = -1
            }
            if (first < 0) first = x
            last = x
        }
        if (first >= 0) runs += first..last
        return runs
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

    /**
     * Las columnas sin tinta que separan dos palabras de [STRETCHED] en un renglón justificado: más que las
     * que hay entre dos letras de una palabra (hasta 8 px, entre la «e» y la «j» de «vieja»), menos que un
     * espacio sin estirar con los márgenes de sus dos letras (unos 14 px).
     */
    const val WORD_GAP_PX = 10

    /** La sangría del primer renglón de un párrafo del lector cómodo, en em. */
    private const val INDENT_EM = 1.5f

    /** Lo que pinta un borde suavizado y no cuenta como tinta. */
    private const val INK_ALPHA = 0.3f

    /** El margen del lienzo de [solo] a cada lado, para que la tinta que asome no se pierda. */
    private const val SOLO_PAD = 30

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
     * El centro, en la página, de la letra del cuerpo [bodyOffset] **donde se dibuja** ([drawnCenterOf]), o un
     * error si no se ve en ella: así una prueba no puede pasar porque su palabra se fue a un renglón de otra
     * página.
     */
    fun centerOf(bodyOffset: Int): Offset {
        val shown = listOf(a to layoutA, b to layoutB).firstOrNull { (slice, layout) ->
            val local = slice.offsets.toLayout(bodyOffset)
            local in 0 until layout.layoutInput.text.length &&
                layout.getLineForOffset(local) in slice.firstLine..slice.lastLine &&
                slice.offsets.toBody(local) == bodyOffset
        } ?: error("el offset $bodyOffset del cuerpo no se ve en la página de prueba")
        val (slice, layout) = shown
        return slice.drawnCenterOf(layout, slice.offsets.toLayout(bodyOffset))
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

/**
 * El centro, en la página, del carácter [char] de la maqueta de este trozo donde se dibuja: a media altura de
 * su renglón y entre los bordes de su caja dibujada ([DrawnLine]), que en un renglón justificado no son los de
 * `getBoundingBox`. Que [DrawnLine] sigue a la tinta lo prueban `HighlightPathsTest` y `PageHitTesterTest`.
 */
internal fun LaidOutSlice.drawnCenterOf(
    layout: TextLayoutResult,
    char: Int,
): Offset {
    val line = layout.getLineForOffset(char)
    val drawn = DrawnLine.of(layout, line)
    val x = (drawn.x(char) + drawn.x(char + 1)) / 2f
    return originOf(layout) + Offset(x, (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f)
}

/**
 * Dónde queda la tinta de un texto dibujado solo ([RichPageFixture.solo]): [first] y [last], sus columnas
 * extremas, y [mark], la x del carácter que se pidió; todo desde el borde izquierdo de su primer carácter.
 */
internal class SoloInk(
    val first: Int,
    val last: Int,
    val mark: Float,
)

/** Una página de [RichPageFixture.stretched]: un solo trozo con todos los renglones de su maqueta. */
internal class OneSlicePage(
    val page: LaidOutPage,
    val slice: LaidOutSlice,
    val layout: TextLayoutResult,
) {
    /** El alto del lienzo: el del trozo, con un renglón de margen debajo. */
    val height: Int get() = (slice.bottomOf(layout) + layout.getLineBottom(0)).toInt()

    /** Los renglones que Android justifica: todos menos el último del párrafo. */
    val justifiedLines: IntRange get() = 0 until layout.lineCount - 1

    /** Lo que [drawComfortPage] dibuja de la página, en negro sobre transparente: su tinta. */
    fun ink(): PixelMap = RichPageFixture.render(RichPageFixture.CANVAS_WIDTH, height) {
        drawComfortPage(page, Color.Black, Color.Black, emptyList(), null)
    }

    /** Los grupos de tinta del renglón [line] en [ink]: uno por palabra en un renglón estirado. */
    fun inkRuns(
        ink: PixelMap,
        line: Int,
    ): List<IntRange> {
        val top = slice.originOf(layout).y + layout.getLineTop(line)
        val bottom = slice.originOf(layout).y + layout.getLineBottom(line)
        return RichPageFixture.inkRuns(ink, top.toInt() until bottom.toInt(), RichPageFixture.WORD_GAP_PX)
    }

    /** Las palabras del renglón [line] como se escriben —con sus signos—, en offsets del cuerpo: `[inicio, fin)`. */
    fun tokensOf(line: Int): List<IntRange> {
        val start = layout.getLineStart(line)
        val text = layout.layoutInput.text.text
        return Regex("[^ ]+").findAll(text.substring(start, layout.getLineEnd(line))).map {
            slice.offsets.toBody(start + it.range.first) until slice.offsets.toBody(start + it.range.last + 1)
        }.toList()
    }

    /** Si [token] es el trozo de una palabra que el renglón parte con guion (lo que sigue es una letra). */
    fun isSplit(token: IntRange): Boolean = token.last + 1 < RichPageFixture.STRETCHED.length &&
        RichPageFixture.STRETCHED[token.last].isLetter() &&
        RichPageFixture.STRETCHED[token.last + 1].isLetter()

    /** La altura, en la página, de la mitad del renglón [line]. */
    fun middleOf(line: Int): Float =
        slice.originOf(layout).y + (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f
}
