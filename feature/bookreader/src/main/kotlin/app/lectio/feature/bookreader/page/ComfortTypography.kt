package app.lectio.feature.bookreader.page

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lectio.core.designsystem.theme.LectioFontFamily
import app.lectio.core.designsystem.theme.LiterataFontFamily
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.FontFamilyId
import app.lectio.core.model.StyleKind

/**
 * La letra del lector cómodo por su identificador de `FontFamilyId` (G590): Literata, Atkinson Hyperlegible
 * Next o la del sistema. Un identificador que el lector cómodo no ofrece se pinta con la del sistema, como
 * hace el RSVP con lo que no conoce; los ajustes ya pasan por `coherent()`, que lo devuelve a Literata.
 *
 * Con Atkinson la cursiva sale **sintética**: su familia no trae ningún fichero en cursiva, así que el
 * sistema inclina la redonda (G590), y el panel «Aa» lo dice.
 */
fun comfortFontFamily(id: String): FontFamily = when (id) {
    FontFamilyId.LITERATA -> LiterataFontFamily
    FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT -> LectioFontFamily
    else -> FontFamily.Default
}

/**
 * Los estilos con que se mide cada bloque de la página rica (§4 «Bloques» y «Medida»), para unos ajustes
 * del lector cómodo y el idioma de un texto. Lo que dice aquí es lo que se mide **y** lo que se dibuja: el
 * `TextLayoutResult` es el mismo (G602), así que ningún estilo se decide al pintar salvo el color, que no
 * mueve un renglón y va en `drawText` (por eso el tema no está aquí).
 *
 * - **Párrafo.** La letra y el tamaño de los ajustes, el interlineado en em con los renglones centrados y
 *   todos del mismo alto, también el primero y el último ([paragraphLineHeightStyle]: así un párrafo mide justo
 *   `renglones × interlineado` y los párrafos se apilan sin saltos, con las tres letras y los tres
 *   interlineados), justificado o a la izquierda, guiones automáticos o ninguno, el corte de renglón de
 *   párrafo, el idioma **del texto** en el `TextStyle` (no en un `ParagraphStyle`: es lo que lee la partición
 *   con guiones, G604) y sin el relleno de la fuente. La sangría de 1,5 em, solo si el bloque la pide.
 * - **Cita.** Al 0,95× y metida 1,5 em por cada lado ([boxOf]).
 * - **Epígrafe.** Cursiva al 0,9×, a la izquierda, en el 70 % derecho de la columna. Lo que el libro trae en
 *   cursiva dentro de un epígrafe se pone en redonda, que es como se marca un énfasis dentro de una cursiva.
 * - **Títulos.** Centrados, sin guiones y con el corte de renglón de los títulos: el del capítulo a 1,45× en
 *   seminegrita, los subtítulos a 1,1× en cursiva y los de dentro a 1,15× 🟦 en seminegrita. Su interlineado
 *   apretado (1,25 em) queda por debajo del alto de Literata y de Atkinson, y conservan el relleno con que
 *   Compose protege entonces sus glifos: un título nunca se apila contra un párrafo sin aire, así que ese
 *   relleno no deja un hueco que se note.
 * - **Cambio de escena.** Un renglón en blanco de doble interlineado: el hueco de dos renglones del cuerpo,
 *   que el lienzo adorna con sus tres puntos ([Decoration.SCENE_BREAK]).
 */
internal class ComfortTypography(
    comfort: ComfortPreferences,
    language: String,
) {
    private val sizeSp: Float = comfort.fontSizeSp
    private val lineHeightEm: Float = comfort.lineHeightEm

    /** El párrafo normal sin sangría: el estilo del que salen todos los demás. */
    val body: TextStyle = TextStyle(
        fontFamily = comfortFontFamily(comfort.font),
        fontSize = sizeSp.sp,
        lineHeight = lineHeightEm.em,
        lineHeightStyle = paragraphLineHeightStyle(comfort.font, lineHeightEm),
        textAlign = if (comfort.justified) TextAlign.Justify else TextAlign.Start,
        hyphens = if (comfort.hyphenated) Hyphens.Auto else Hyphens.None,
        lineBreak = LineBreak.Paragraph,
        localeList = LocaleList(language.trim().ifEmpty { FALLBACK_LANGUAGE }),
        platformStyle = NO_FONT_PADDING,
    )

    private val indented: TextStyle = body.copy(textIndent = TextIndent(firstLine = INDENT_EM.em))
    private val quote: TextStyle = body.copy(fontSize = (sizeSp * QUOTE_SCALE).sp)
    private val epigraph: TextStyle = body.copy(
        fontSize = (sizeSp * EPIGRAPH_SCALE).sp,
        fontStyle = FontStyle.Italic,
        textAlign = TextAlign.Start,
        // un verso partido con guion en la columna estrecha del móvil no se lee como verso (G906)
        hyphens = Hyphens.None,
    )
    private val title: TextStyle = heading(TITLE_SCALE, FontWeight.SemiBold, FontStyle.Normal)
    private val subtitle: TextStyle = heading(SUBTITLE_SCALE, FontWeight.Normal, FontStyle.Italic)
    private val inner: TextStyle = heading(INNER_SCALE, FontWeight.SemiBold, FontStyle.Normal)
    private val scene: TextStyle = body.copy(
        lineHeight = (lineHeightEm * SCENE_BREAK_LINES).em,
        // dos renglones pasan siempre del alto de la letra: sin recortar, el renglón mide justo eso
        lineHeightStyle = CENTERED_UNTRIMMED,
        textAlign = TextAlign.Start,
        hyphens = Hyphens.None,
    )

    /** El alto de un renglón del cuerpo, en píxeles con [density] y sin la escala de letra del sistema. */
    fun lineHeightPx(density: Float): Float = sizeSp * lineHeightEm * density

    /** El estilo con que se mide [block]. */
    fun styleOf(block: RichBlock): TextStyle = when (block) {
        is RichBlock.Paragraph -> when (block.kind) {
            ParagraphKind.NORMAL -> if (block.indentFirstLine) indented else body
            ParagraphKind.QUOTE -> quote
            ParagraphKind.EPIGRAPH -> epigraph
        }
        is RichBlock.Heading -> when (block.role) {
            HeadingRole.TITLE -> title
            HeadingRole.SUBTITLE -> subtitle
            HeadingRole.INNER -> inner
        }
        is RichBlock.SceneBreak -> scene
    }

    /**
     * El texto que se mide de [block]: la subcadena exacta de [bookBody] —el cuerpo entero del libro— con su
     * cursiva y su negrita en un párrafo, el texto del título en un título y un blanco en un cambio de escena,
     * que no tiene texto.
     */
    fun textOf(
        block: RichBlock,
        bookBody: String,
    ): AnnotatedString = when (block) {
        is RichBlock.Paragraph -> paragraphText(block, bookBody)
        is RichBlock.Heading -> AnnotatedString(block.text)
        is RichBlock.SceneBreak -> AnnotatedString(SCENE_BREAK_TEXT)
    }

    /**
     * Dónde va [block] dentro de una columna de [columnPx] píxeles: cuánto se mete por la izquierda y qué
     * ancho mide. La cita se mete 1,5 em del cuerpo por cada lado; el epígrafe ocupa el 70 % de la derecha.
     */
    fun boxOf(
        block: RichBlock,
        columnPx: Float,
        density: Float,
    ): BlockBox {
        val kind = (block as? RichBlock.Paragraph)?.kind
        return when (kind) {
            ParagraphKind.QUOTE -> {
                val inset = INDENT_EM * sizeSp * density
                BlockBox(left = inset, width = columnPx - 2 * inset)
            }
            ParagraphKind.EPIGRAPH ->
                BlockBox(left = columnPx * EPIGRAPH_START, width = columnPx * (1 - EPIGRAPH_START))
            else -> BlockBox(left = 0f, width = columnPx)
        }
    }

    private fun heading(
        scale: Float,
        weight: FontWeight,
        style: FontStyle,
    ): TextStyle = body.copy(
        fontSize = (sizeSp * scale).sp,
        fontWeight = weight,
        fontStyle = style,
        lineHeight = HEADING_LINE_HEIGHT_EM.em,
        // con el relleno de Compose: un interlineado tan apretado recortaría los rasgos de abajo de sus glifos
        lineHeightStyle = CENTERED_UNTRIMMED,
        textAlign = TextAlign.Center,
        hyphens = Hyphens.None,
        lineBreak = LineBreak.Heading,
    )

    private fun paragraphText(
        block: RichBlock.Paragraph,
        bookBody: String,
    ): AnnotatedString {
        val text = bookBody.substring(block.bodyStart, block.bodyEnd)
        val inItalics = block.kind == ParagraphKind.EPIGRAPH
        return buildAnnotatedString {
            append(text)
            for (span in block.spans) {
                val start = span.start.coerceIn(0, text.length)
                val end = span.end.coerceIn(start, text.length)
                if (end > start) addStyle(spanStyleOf(span.kind, inItalics), start, end)
            }
        }
    }

    private fun spanStyleOf(
        kind: StyleKind,
        inItalics: Boolean,
    ): SpanStyle = when (kind) {
        StyleKind.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)
        // el énfasis dentro de una cursiva va en redonda
        else -> SpanStyle(fontStyle = if (inItalics) FontStyle.Normal else FontStyle.Italic)
    }
}

/** Cuánto se mete un bloque por la izquierda dentro de la columna y qué ancho mide, en píxeles. */
internal data class BlockBox(
    val left: Float,
    val width: Float,
)

/** El idioma con que se parte un texto que no dice el suyo: la app es primero en español. */
private const val FALLBACK_LANGUAGE = "es"

/** La sangría del primer renglón y lo que se mete una cita por cada lado, en em del cuerpo (§4). */
private const val INDENT_EM = 1.5f

private const val QUOTE_SCALE = 0.95f
private const val EPIGRAPH_SCALE = 0.9f

/** El epígrafe empieza en el 30 % de la columna y ocupa el resto (§4 «Bloques»). */
private const val EPIGRAPH_START = 0.3f

private const val TITLE_SCALE = 1.45f
private const val SUBTITLE_SCALE = 1.1f

/** Un título de dentro del capítulo 🟦: entre el subtítulo y el del capítulo. */
private const val INNER_SCALE = 1.15f

/** Los títulos van más apretados que el cuerpo 🟦: con el interlineado de leer, uno de dos renglones se parte. */
private const val HEADING_LINE_HEIGHT_EM = 1.25f

/** El hueco de un cambio de escena: dos renglones del cuerpo (§4 «Bloques»). */
private const val SCENE_BREAK_LINES = 2f

/** Lo que se mide en un cambio de escena: un blanco, que da un renglón sin nada que pintar. */
private const val SCENE_BREAK_TEXT = " "

/**
 * Cómo reparte el interlineado [lineHeightEm] un párrafo con la letra [font]: los renglones centrados y **todos
 * del mismo alto**, el primero y el último también, para que un párrafo mida `renglones × interlineado` y dos
 * párrafos se apilen sin hueco (entre ellos no hay aire, [BlockPlacement]). Ningún estilo de Compose lo da con
 * cualquier interlineado (`LineHeightStyleSpan` y `TextLayout`, ui-text 1.12):
 *
 * - **Desde el alto natural de la letra** ([naturalLineHeightEm]), `Fixed` sin recortar: todos los renglones
 *   miden el interlineado. `Tight` recortando los extremos quitaría el medio interlineado de encima del primero
 *   y de debajo del último.
 * - **Por debajo** —Literata a 1,4: su letra mide 1,485 em—, `Fixed` encoge todos los renglones pero añade al
 *   párrafo un relleno arriba y otro abajo, para no recortar los glifos del primero y del último, y entre cada
 *   dos párrafos queda un hueco que no es un renglón. Ahí va `Tight` recortando los dos extremos, que deja todos
 *   los renglones en el interlineado sin relleno; sin recortar, `Tight` haría el primero y el último más altos.
 *   Los glifos caben igual: los de Literata van de −0,230 a 0,951 em, y un renglón de 1,4 centrado deja unos
 *   1,13 em encima de la línea base y 0,27 debajo.
 *
 * La comparación es en em, sin la densidad: Compose redondea al píxel el interlineado y las métricas de la
 * letra, así que a un píxel del umbral (con 1 px por dp y letra pequeña) un párrafo puede medir uno o dos
 * píxeles de más o de menos. Con los interlineados y las letras que se ofrecen, en un móvil no pasa.
 */
internal fun paragraphLineHeightStyle(
    font: String,
    lineHeightEm: Float,
): LineHeightStyle = if (lineHeightEm < naturalLineHeightEm(font)) CENTERED_TIGHT else CENTERED_UNTRIMMED

/**
 * El alto natural de la letra [font], en em: su ascendente más su descendente, lo que mide un renglón sin
 * interlineado y sin el relleno de la fuente. Las dos empaquetadas, de sus tablas (`hhea`, que coincide con
 * `OS/2` y su `USE_TYPO_METRICS`; las mismas en la redonda, la cursiva y todos los pesos): Literata 1177 + 308
 * y Atkinson Hyperlegible Next 984 + 316 por cada 1000. La del sistema cambia de un móvil a otro y se le pregunta
 * a Android.
 */
internal fun naturalLineHeightEm(font: String): Float = when (font) {
    FontFamilyId.LITERATA -> LITERATA_NATURAL_EM
    FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT -> ATKINSON_NATURAL_EM
    else -> systemNaturalEm
}

private const val LITERATA_NATURAL_EM = 1.485f
private const val ATKINSON_NATURAL_EM = 1.3f

/** El alto natural de la letra del sistema, la de `FontFamily.Default`, medido una vez. */
private val systemNaturalEm: Float by lazy {
    val paint = Paint().apply {
        typeface = Typeface.DEFAULT
        textSize = METRICS_TEXT_SIZE_PX
    }
    paint.fontMetrics.let { (it.descent - it.ascent) / METRICS_TEXT_SIZE_PX }
}

/** El tamaño con que se le piden a Android las métricas de una letra: grande, para que el redondeo no cuente. */
private const val METRICS_TEXT_SIZE_PX = 1_000f

private val CENTERED_UNTRIMMED = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

private val CENTERED_TIGHT = LineHeightStyle(
    LineHeightStyle.Alignment.Center,
    LineHeightStyle.Trim.Both,
    LineHeightStyle.Mode.Tight,
)

private val NO_FONT_PADDING = PlatformTextStyle(includeFontPadding = false)
