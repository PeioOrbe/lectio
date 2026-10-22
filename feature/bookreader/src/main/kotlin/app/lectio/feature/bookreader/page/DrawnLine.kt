package app.lectio.feature.bookreader.page

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import kotlin.math.abs

/**
 * Un renglón de una maqueta tal como se **dibuja** (C3-1): dónde cae cada carácter y qué carácter hay bajo una
 * x, en coordenadas de la maqueta. Es lo que usan el toque ([PageHitTester]), los subrayados y la selección
 * ([HighlightPaths]); el dibujo no, que lo hace Android.
 *
 * Hace falta porque Android no responde con lo que dibuja. Un renglón justificado se dibuja con cada espacio
 * ensanchado —o encogido, cuando el corte de alta calidad lo aprieta— por el reparto
 * `(ancho del renglón − ancho natural) / espacios` (`TextLine.justify`, en `Layout.drawText` y en
 * `getLineExtent`), pero las posiciones que da la maqueta (`getHorizontalPosition`, `getBoundingBox`,
 * `getPathForRange`, `getOffsetForPosition`) salen de `Layout.getHorizontal`, que mide el renglón **sin
 * justificar** (Android 14). El desfase crece con cada espacio: al final de un renglón del móvil pasa de los
 * 15 px, y el subrayado cortaba la última letra de una frase.
 *
 * Así que el reparto se mide renglón a renglón y se suma a mano: lo dibujado es lo natural más el reparto por
 * cada espacio que haya antes, dentro de lo visible del renglón. El ancho dibujado sale de `getLineRight`, que
 * sí justifica; el natural, de las posiciones de la maqueta. **Si una versión de Android ya diera la posición
 * justificada**, los dos anchos coincidirían, el reparto saldría 0 y nada se corregiría dos veces: el arreglo
 * se apaga solo, renglón a renglón.
 *
 * Solo hay reparto en un párrafo de izquierda a derecha justificado con `TextStyle.textAlign` (el del lector
 * cómodo); en cualquier otro renglón lo dibujado es lo natural. Los blancos del final de un renglón no se
 * dibujan: aquí no ocupan nada y quedan todos donde acaba lo visible.
 */
internal class DrawnLine private constructor(
    private val layout: TextLayoutResult,
    private val line: Int,
    /** Su primer offset de la maqueta. */
    val start: Int,
    /** Su final, el de `getLineEnd`: con los blancos de detrás. */
    val end: Int,
    /** El final de lo que se dibuja, sin esos blancos. */
    private val visibleEnd: Int,
) {
    /** Dónde acaba, sin justificar, lo visible del renglón: lo que se mide una vez y solo si hace falta. */
    private val naturalEnd: NaturalEnd by lazy(LazyThreadSafetyMode.NONE) {
        naturalEndOf(layout, start, end, visibleEnd)
    }

    /** Lo que el dibujo añade a cada espacio de lo visible (negativo si lo encoge); 0 sin justificar. */
    val extraPerSpace: Float by lazy(LazyThreadSafetyMode.NONE) { extraOf() }

    /**
     * La x dibujada del borde izquierdo del carácter [offset] del renglón o, en lo visible acabado, la de su
     * final, sin el guion que el corte de una palabra le pone detrás.
     */
    fun x(offset: Int): Float {
        val at = offset.coerceIn(start, visibleEnd)
        val natural = if (at == visibleEnd) {
            naturalEnd.text
        } else {
            layout.getHorizontalPosition(at, usePrimaryDirection = true)
        }
        val extra = extraPerSpace
        return if (extra == 0f) natural else natural + extra * stretchableIn(layout.text(), start, at)
    }

    /**
     * El carácter del renglón cuya caja dibujada contiene [x]: el último cuyo borde izquierdo queda en [x] o
     * antes. A la izquierda del renglón, el primero; a la derecha de lo visible, el último —un blanco de
     * detrás, si lo tiene—.
     */
    fun charAt(x: Float): Int {
        if (end <= start) return start
        var low = start
        var high = end - 1
        // las x crecen con el offset en un renglón de izquierda a derecha: búsqueda binaria
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (x(middle) <= x) low = middle else high = middle - 1
        }
        return low
    }

    /**
     * El reparto por espacio: la diferencia entre el ancho dibujado de lo visible y el natural, entre sus
     * espacios. 0 si Android no justifica el renglón (`Layout.isJustificationRequired`: ni el último ni el que
     * acaba en un salto de línea), si no tiene espacios que estirar o si los dos anchos ya coinciden.
     */
    private fun extraOf(): Float {
        val text = layout.text()
        val justified = layout.layoutInput.style.textAlign == TextAlign.Justify &&
            line < layout.lineCount - 1 &&
            end < text.length &&
            end > start &&
            text[end - 1] != '\n' &&
            layout.getParagraphDirection(start) == ResolvedTextDirection.Ltr
        val spaces = if (justified) stretchableIn(text, start, visibleEnd) else 0
        if (spaces == 0) return 0f
        // los dos son x de la maqueta, con la sangría dentro: su diferencia es la de los anchos
        return justificationExtra(layout.getLineRight(line), naturalEnd.drawn, spaces)
    }

    companion object {
        /** El renglón [line] de [layout]. */
        fun of(
            layout: TextLayoutResult,
            line: Int,
        ): DrawnLine {
            val start = layout.getLineStart(line)
            val end = layout.getLineEnd(line)
            val visibleEnd = layout.getLineEnd(line, visibleEnd = true).coerceIn(start, end)
            return DrawnLine(layout, line, start, end, visibleEnd)
        }
    }
}

/**
 * El reparto por espacio de un renglón justificado de [spaces] espacios cuyo final dibujado está en
 * [drawnRight] y el natural en [naturalRight]: lo que hay que sumar a cada uno para ir del segundo al primero.
 * **0 si los dos coinciden** —en menos de medio píxel—: es lo que pasa si Android ya da las posiciones
 * justificadas, y así el arreglo no corrige dos veces.
 */
internal fun justificationExtra(
    drawnRight: Float,
    naturalRight: Float,
    spaces: Int,
): Float {
    val gap = drawnRight - naturalRight
    return if (spaces <= 0 || abs(gap) < SAME_WIDTH_PX) 0f else gap / spaces
}

/**
 * El camino del tramo de la maqueta `[start, end)` tal como se dibuja: un rectángulo por renglón, de techo a
 * suelo del renglón, como el de `getPathForRange` de Android —en un tramo de varios renglones, el primero
 * llega hasta el borde derecho de la maqueta, los de en medio van de borde a borde y el último empieza en el
 * izquierdo— pero con las x de [DrawnLine]. Vacío si el tramo lo está.
 */
internal fun TextLayoutResult.drawnPathOf(
    start: Int,
    end: Int,
): Path {
    val path = Path()
    if (start >= end) return path
    val width = size.width.toFloat()
    val first = getLineForOffset(start)
    val last = getLineForOffset(end - 1)
    for (line in first..last) {
        val left = if (line == first) DrawnLine.of(this, line).x(start) else 0f
        val right = if (line == last) DrawnLine.of(this, line).x(end).coerceAtMost(width) else width
        if (right > left) path.addRect(Rect(left, getLineTop(line), right, getLineBottom(line)))
    }
    return path
}

/**
 * Dónde acaba, sin justificar, lo visible de un renglón: [text] tras su último carácter y [drawn] tras lo que
 * se dibuja, que es lo mismo salvo cuando el renglón parte una palabra y Android le pone un guion detrás.
 */
private class NaturalEnd(
    val text: Float,
    val drawn: Float,
)

/**
 * El [NaturalEnd] de un renglón. Con blancos detrás, o en el último renglón, es la posición del final de lo
 * visible, que la maqueta da en este renglón. Si no —un renglón que acaba en una raya, un guion o una palabra
 * partida—, la maqueta lo resuelve en el renglón siguiente, o da el borde derecho ya justificado
 * (`getBoundingBox`), y el guion de corte no lo ve: se mide el último trozo de palabra, con su guion si lo
 * lleva, con el mismo estilo, y se pone en su sitio.
 */
private fun naturalEndOf(
    layout: TextLayoutResult,
    start: Int,
    end: Int,
    visibleEnd: Int,
): NaturalEnd {
    val text = layout.text()
    if (visibleEnd < end || end >= text.length) {
        val x = layout.getHorizontalPosition(visibleEnd, usePrimaryDirection = true)
        return NaturalEnd(x, x)
    }
    // Android corta así, con guion, solo en una palabra: entre dos letras
    val hyphenated = text[end - 1].isLetter() && text[end].isLetter()
    val from = (text.lastIndexOf(' ', end - 1) + 1).coerceAtLeast(start)
    val fragment = measureFragment(layout, from, end, hyphenated)
    val x = layout.getHorizontalPosition(from, usePrimaryDirection = true)
    return NaturalEnd(
        text = x + fragment.getHorizontalPosition(end - from, usePrimaryDirection = true),
        drawn = x + fragment.getLineRight(0) - fragment.getLineLeft(0),
    )
}

/**
 * El trozo `[from, to)` de la maqueta medido en un renglón suelto con su estilo —sin sangría ni justificado— y,
 * si [hyphenated], con el guion de corte detrás, que lleva la cursiva o la negrita de la última letra. Android
 * dibuja el guion de U+2010 si la letra lo tiene y si no el de U+002D; en las letras del lector son el mismo
 * glifo, y este es el que no puede faltar.
 */
private fun measureFragment(
    layout: TextLayoutResult,
    from: Int,
    to: Int,
    hyphenated: Boolean,
): TextLayoutResult {
    val input = layout.layoutInput
    val fragment = input.text.subSequence(from, to)
    val measured = if (!hyphenated) {
        fragment
    } else {
        buildAnnotatedString {
            append(fragment)
            append(HYPHEN)
            fragment.spanStyles.forEach { if (it.end == fragment.length) addStyle(it.item, fragment.length, length) }
        }
    }
    val style = input.style.copy(textAlign = TextAlign.Start, textIndent = TextIndent.None, hyphens = Hyphens.None)
    return TextMeasurer(input.fontFamilyResolver, input.density, input.layoutDirection, cacheSize = 0)
        .measure(measured, style, softWrap = false, maxLines = 1)
}

/**
 * Los espacios de `[from, to)` que la justificación estira: solo U+0020, como cuenta Android
 * (`TextLine.isStretchableWhitespace`). Uno de no separación no se estira, y tampoco lo hace el dibujo.
 */
private fun stretchableIn(
    text: String,
    from: Int,
    to: Int,
): Int {
    var count = 0
    for (i in from until to) if (text[i] == ' ') count++
    return count
}

private fun TextLayoutResult.text(): String = layoutInput.text.text

/** El guion de corte que se mide. */
private const val HYPHEN = "-"

/** Por debajo de esta diferencia, en píxeles, el ancho dibujado y el natural son el mismo: no hay reparto. */
private const val SAME_WIDTH_PX = 0.5f
