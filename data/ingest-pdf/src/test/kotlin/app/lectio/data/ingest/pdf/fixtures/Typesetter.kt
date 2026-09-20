package app.lectio.data.ingest.pdf.fixtures

import app.lectio.engine.tokenizer.SpanishSyllables
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.util.Matrix

/*
 * Un componedor mínimo para los fixtures de docs/05 §7: justificado, sangría, guiones de corte por
 * sílabas y llamadas voladas, con las métricas reales de las fuentes estándar de PdfBox. No busca
 * el mejor corte del párrafo (Knuth-Plass): llena cada línea y parte la palabra siguiente solo si la
 * línea quedaría floja, como hacen los procesadores de texto.
 */

/** Una fuente a un tamaño. */
internal class Face(
    val font: PDFont,
    val size: Float,
) {
    fun width(text: String): Float = if (text.isEmpty()) 0f else font.getStringWidth(text) / 1000f * size

    val space: Float = width(" ")
}

/** El cuerpo de un bloque de texto, la fuente de sus llamadas voladas y cuánto suben. */
internal class BodyStyle(
    val face: Face,
    val callFace: Face = face,
    val callRise: Float = 0f,
) {
    fun width(word: LineWord): Float = word.pieces.fold(0f) { acc, piece ->
        acc + (if (piece.isCall) callFace else face).width(piece.text)
    }
}

/** Un trozo de palabra: texto normal o la cifra de una llamada volada. */
internal data class Piece(
    val text: String,
    val isCall: Boolean = false,
)

internal class LineWord(
    val pieces: List<Piece>,
) {
    constructor(text: String) : this(listOf(Piece(text)))

    val calls: List<Int> get() = pieces.filter { it.isCall }.map { it.text.toInt() }

    override fun toString(): String = pieces.joinToString("") { if (it.isCall) "{${it.text}}" else it.text }
}

/** Una línea compuesta. Solo las justificadas reparten el hueco sobrante entre sus espacios. */
internal class SetLine(
    val words: List<LineWord>,
    val indent: Float,
    val justified: Boolean,
    val pageBreakAfter: Boolean = false,
) {
    val calls: List<Int> get() = words.flatMap { it.calls }

    override fun toString(): String = words.joinToString(" ")
}

internal data class BreakerConfig(
    val hyphenate: Boolean = true,
    /**
     * Se intenta partir la palabra que no cabe solo si, sin partirla, cada espacio de la línea
     * crecería más que esta fracción de su ancho natural.
     */
    val hyphenateAbove: Float = 0.5f,
    /**
     * Hueco máximo entre palabras de una línea justificada, en cuerpos. El extractor parte la línea
     * a partir de 1,5 cuerpos; una línea más floja que esto es un fallo del texto fuente, que hay
     * que retocar, y el generador la denuncia.
     */
    val maxGap: Float = 0.8f,
    /** Letras mínimas de una palabra para partirla. */
    val minHyphenatedWord: Int = 5,
)

/**
 * Parte un párrafo en líneas de [measure] puntos. Las marcas del texto fuente ([FixtureSource])
 * fuerzan cortes; el resto lo decide el llenado de líneas. Los problemas de composición (una línea
 * demasiado floja, un corte forzado que no cabe) se acumulan en [problems] con el texto de la línea.
 */
internal class LineBreaker(
    private val style: BodyStyle,
    private val measure: Float,
    private val problems: MutableList<String>,
    private val config: BreakerConfig = BreakerConfig(),
) {
    fun lines(
        paragraph: String,
        indent: Float,
    ): List<SetLine> {
        val state = State(indent)
        val words = paragraph.split(' ').filter(String::isNotEmpty)
        words.forEachIndexed { i, raw ->
            val marker = raw.indexOf('|')
            // La última palabra no se parte: dejaría una línea final de tres letras.
            if (marker >= 0) forced(state, raw, marker) else flowing(state, raw, mayHyphenate = i < words.lastIndex)
        }
        state.emit(justified = false)
        return state.out
    }

    fun extraSpace(line: SetLine): Float {
        val gaps = line.words.size - 1
        if (!line.justified || gaps <= 0) return 0f
        return (measure - line.indent - natural(line.words)) / gaps
    }

    private fun forced(
        state: State,
        raw: String,
        marker: Int,
    ) {
        val pageBreak = raw.startsWith("||", marker)
        val left = raw.substring(0, marker)
        val right = raw.substring(marker + if (pageBreak) 2 else 1)
        val head = LineWord(if (right.isNotEmpty() && !left.endsWith('-')) "$left-" else left)
        if (!fits(state.current + head, state.indent)) {
            problems += "corte forzado que no cabe: «${state.current.joinToString(" ")} $head»"
            state.emit(justified = true)
        }
        state.current += head
        state.emit(justified = true, pageBreak = pageBreak)
        if (right.isNotEmpty()) state.current += LineWord(right)
    }

    private fun flowing(
        state: State,
        raw: String,
        mayHyphenate: Boolean,
    ) {
        val word = parseCalls(raw)
        if (fits(state.current + word, state.indent)) {
            state.current += word
            return
        }
        val split = if (config.hyphenate && mayHyphenate) hyphenate(state, raw, word) else null
        if (split != null) {
            state.current += split.first
            state.emit(justified = true)
            state.current += split.second
        } else {
            state.emit(justified = true)
            state.current += word
        }
    }

    private fun hyphenate(
        state: State,
        raw: String,
        word: LineWord,
    ): Pair<LineWord, LineWord>? {
        val gaps = state.current.size - 1
        val slack = measure - state.indent - natural(state.current)
        val loose = gaps <= 0 || slack / gaps > config.hyphenateAbove * style.face.space
        // Solo palabras de letras, sin llamadas y en minúscula, y solo si sin partirla la línea quedaría floja.
        val match = CORE.matchEntire(raw)?.takeIf {
            val core = it.groupValues[2]
            loose && word.pieces.size == 1 && core.length >= config.minHyphenatedWord && !core.first().isUpperCase()
        } ?: return null
        val (lead, core, trail) = match.destructured
        return SpanishSyllables.hyphenationPoints(core).reversed().asSequence()
            .map { LineWord(lead + core.substring(0, it) + "-") to LineWord(core.substring(it) + trail) }
            .firstOrNull { fits(state.current + it.first, state.indent) }
    }

    private fun parseCalls(raw: String): LineWord {
        val pieces = ArrayList<Piece>()
        var from = 0
        for (call in FixtureSource.CALL.findAll(raw)) {
            if (call.range.first > from) pieces += Piece(raw.substring(from, call.range.first))
            pieces += Piece(call.groupValues[1], isCall = true)
            from = call.range.last + 1
        }
        if (from < raw.length) pieces += Piece(raw.substring(from))
        return LineWord(pieces)
    }

    private fun natural(words: List<LineWord>): Float =
        words.fold(0f) { acc, w -> acc + style.width(w) } + style.face.space * (words.size - 1).coerceAtLeast(0)

    private fun fits(
        words: List<LineWord>,
        indent: Float,
    ): Boolean = indent + natural(words) <= measure + EPSILON

    private inner class State(
        var indent: Float,
    ) {
        val out = ArrayList<SetLine>()
        val current = ArrayList<LineWord>()

        fun emit(
            justified: Boolean,
            pageBreak: Boolean = false,
        ) {
            if (current.isEmpty()) return
            val line = SetLine(current.toList(), indent, justified && current.size > 1, pageBreak)
            val gap = style.face.space + extraSpace(line)
            if (gap > config.maxGap * style.face.size) {
                problems += "línea demasiado floja (hueco de %.1f pt): «%s»".format(gap, line)
            }
            out += line
            current.clear()
            indent = 0f
        }
    }

    private companion object {
        /** Puntuación delante, letras, puntuación detrás: solo se parten palabras de letras. */
        val CORE = Regex("^([^\\p{L}]*)(\\p{L}+)([^\\p{L}]*)$")
        const val EPSILON = 0.01f
    }
}

/**
 * Dibuja sobre una página de PdfBox con la y medida desde arriba, como la da el extractor: así las
 * medidas del generador y las de los tests son las mismas.
 */
internal class PageDraw(
    private val cs: PDPageContentStream,
    private val pageHeight: Float,
) {
    fun text(
        face: Face,
        x: Float,
        baseline: Float,
        text: String,
    ) {
        cs.beginText()
        cs.setFont(face.font, face.size)
        cs.newLineAtOffset(x, pageHeight - baseline)
        cs.showText(text)
        cs.endText()
    }

    fun centered(
        face: Face,
        pageWidth: Float,
        baseline: Float,
        text: String,
    ) = text(face, (pageWidth - face.width(text)) / 2f, baseline, text)

    /**
     * Una línea como la escribe un procesador de textos: espacios de verdad y el justificado en el
     * espaciado entre palabras (`Tw`).
     */
    fun lineWithSpaces(
        style: BodyStyle,
        x: Float,
        baseline: Float,
        line: SetLine,
        extra: Float,
    ) {
        cs.beginText()
        cs.setFont(style.face.font, style.face.size)
        cs.setWordSpacing(extra)
        cs.newLineAtOffset(x + line.indent, pageHeight - baseline)
        line.words.forEachIndexed { i, word ->
            if (i > 0) cs.showText(" ")
            pieces(style, word)
        }
        cs.setWordSpacing(0f)
        cs.endText()
    }

    /**
     * Una línea como la escribe pdfTeX: cada palabra en su sitio y ningún espacio en el PDF. El
     * extractor deduce los espacios de los huecos.
     */
    fun linePositioned(
        style: BodyStyle,
        x: Float,
        baseline: Float,
        line: SetLine,
        extra: Float,
    ) {
        cs.beginText()
        cs.setFont(style.face.font, style.face.size)
        var at = x + line.indent
        for (word in line.words) {
            cs.setTextMatrix(Matrix.getTranslateInstance(at, pageHeight - baseline))
            pieces(style, word)
            at += style.width(word) + style.face.space + extra
        }
        cs.endText()
    }

    /** Un filete horizontal, como el que separa las notas del cuerpo. */
    fun rule(
        x: Float,
        y: Float,
        length: Float,
        thickness: Float,
    ) {
        cs.setLineWidth(thickness)
        cs.moveTo(x, pageHeight - y)
        cs.lineTo(x + length, pageHeight - y)
        cs.stroke()
    }

    private fun pieces(
        style: BodyStyle,
        word: LineWord,
    ) {
        for (piece in word.pieces) {
            if (piece.isCall) {
                cs.setFont(style.callFace.font, style.callFace.size)
                cs.setTextRise(style.callRise)
                cs.showText(piece.text)
                cs.setTextRise(0f)
                cs.setFont(style.face.font, style.face.size)
            } else {
                cs.showText(piece.text)
            }
        }
    }
}
