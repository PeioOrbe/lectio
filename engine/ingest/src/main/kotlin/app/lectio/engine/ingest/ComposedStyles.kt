package app.lectio.engine.ingest

import app.lectio.core.model.StyleKind
import app.lectio.core.model.StyleSpan
import app.lectio.core.model.StyledHeading
import app.lectio.core.model.TextStyles
import app.lectio.engine.ingest.cleaners.CharacterNormalizer

/**
 * Los párrafos de un cuerpo compuesto: lo que hay entre dos saltos de línea. La composición no deja
 * párrafos vacíos, pero aquí no se supone: un cuerpo vacío no tiene ninguno, y cualquier otro tiene uno
 * más que saltos de línea.
 */
internal class Paragraphs(private val body: String) {
    private val starts: IntArray = if (body.isEmpty()) {
        IntArray(0)
    } else {
        val found = ArrayList<Int>()
        found += 0
        body.forEachIndexed { i, c -> if (c == '\n') found += i + 1 }
        found.toIntArray()
    }

    val size: Int get() = starts.size

    fun start(k: Int): Int = starts[k]

    /** Donde acaba el párrafo [k], sin su salto de línea. */
    fun end(k: Int): Int = if (k + 1 < starts.size) starts[k + 1] - 1 else body.length

    fun text(k: Int): String = body.substring(start(k), end(k))

    /** El párrafo donde cae [offset]: el último que empieza en él o antes; -1 sin párrafos. */
    fun indexAt(offset: Int): Int {
        val found = starts.binarySearch(offset)
        return if (found >= 0) found else -found - 2
    }
}

/**
 * [DocumentComposer.tidy] sabiendo adónde va a parar cada carácter de la línea original: [at] da, para
 * cada posición del original —de 0 a su longitud, ambas incluidas—, cuántos caracteres del texto
 * arreglado salen antes de ella. Así el tramo `[a, b)` de un trozo queda en `[at(a), at(b))`.
 *
 * Hace lo mismo que [DocumentComposer.tidy], en una pasada: quitar los espacios de los extremos, escribir
 * como «-» el guion blando que acaba la línea, quitar los demás y dejar un solo espacio donde había varios
 * espacios o tabuladores, también si un guion blando quitado los separaba. Quien compone escribe el cuerpo
 * con `tidy` y usa esto solo para los tramos, y solo si los dos textos coinciden: el cuerpo no depende nunca
 * de esta copia.
 */
internal class TidiedLine private constructor(
    val text: String,
    private val positions: IntArray,
) {
    fun at(index: Int): Int = positions[index]

    companion object {
        fun of(raw: String): TidiedLine {
            val positions = IntArray(raw.length + 1)
            val first = raw.indexOfFirst { !it.isWhitespace() }
            if (first < 0) return TidiedLine("", positions)
            val end = raw.indexOfLast { !it.isWhitespace() } + 1
            val out = StringBuilder(end - first)
            var inSpaces = false
            for (i in first until end) {
                positions[i] = out.length
                // el guion blando que acaba la línea se ve; los demás se quitan sin cortar una racha de espacios
                val c = if (i == end - 1 && raw[i] == SOFT_HYPHEN) '-' else raw[i]
                if (c != SOFT_HYPHEN) {
                    val space = c == ' ' || c == '\t'
                    if (!space || !inSpaces) out.append(if (space) ' ' else c)
                    inSpaces = space
                }
            }
            for (i in end..raw.length) positions[i] = out.length
            return TidiedLine(out.toString(), positions)
        }

        private const val SOFT_HYPHEN = CharacterNormalizer.SOFT_HYPHEN
    }
}

/**
 * Los estilos de una composición (fase 11, G599), con offsets exactos sobre el cuerpo que se está
 * escribiendo. [DocumentComposer] le pasa cada línea de cuerpo con el sitio donde empezó y cada cambio de
 * escena que encuentra, y al acabar [build] los junta:
 *
 * - **Cursiva y negrita**, una por trozo marcado, sobre su texto ya arreglado y sin los espacios de sus
 *   extremos. Dos tramos del mismo tipo separados solo por el espacio de una unión, o por nada (una palabra
 *   cortada que se unió), son uno: el de una frase en cursiva que salta de renglón. Solo con [runStyles]: en
 *   un documento sin geometría, cuyo extractor **declara** el estilo de cada trozo —el EPUB, por sus `<em>` y
 *   `<strong>`—. En uno con geometría (el PDF) la negrita del trozo es una conjetura sacada del nombre y del
 *   peso de la fuente, que vale para buscar títulos (§3.7) pero no para pintar: una fuente matemática en
 *   negrita no es un énfasis. El PDF se queda como antes de la fase 11, sin cursivas ni negritas, y sus
 *   estilos son sus títulos o nada (revisión de la capa B, B22).
 * - **Citas**, una por párrafo cuyas líneas son todas de [LineBlock.QUOTE], del principio al final del
 *   párrafo. Un párrafo con una línea de cita y otra que no lo es no se da por cita: lo que no se sabe no se
 *   pinta.
 * - **Cambios de escena**, vacíos, al principio de la primera línea de cuerpo con texto que sigue a la
 *   marca, venga esta de una línea de cuerpo, de un título, de una nota o de una línea en blanco. Varias
 *   marcas seguidas son un solo cambio, y una marca sin cuerpo detrás no da nada: no hay párrafo al que
 *   preceda.
 * - **Los títulos de todos los niveles**, los mismos de [ComposedText.headings] y en el mismo punto.
 *
 * Nada de esto toca el cuerpo: lo escribe [DocumentComposer] con [DocumentComposer.tidy], igual que antes
 * de la fase 11, y la huella no cambia.
 */
internal class StyleCollector(
    /** Si la cursiva y la negrita de los trozos son estilos que pintar: true sin geometría (ver arriba). */
    private val runStyles: Boolean,
) {
    private val italic = ArrayList<StyleSpan>()
    private val bold = ArrayList<StyleSpan>()
    private val scenes = ArrayList<StyleSpan>()
    private val lines = ArrayList<BodyLine>()
    private var scenePending = false

    /** Hay un cambio de escena antes de lo que venga. */
    fun sceneBreak() {
        scenePending = true
    }

    /** La línea de cuerpo [line], que se escribió como [text] a partir de [start]. [text] no está vacío. */
    fun bodyLine(
        line: TextLine,
        text: String,
        start: Int,
    ) {
        if (scenePending) {
            scenes += StyleSpan(StyleKind.SCENE_BREAK, start, start)
            scenePending = false
        }
        lines += BodyLine(start, start + text.length, quote = line.block == LineBlock.QUOTE)
        if (runStyles && line.runs.any { it.isItalic || it.isBold }) {
            val tidied = TidiedLine.of(line.text)
            // siempre coinciden; si algún día no, la línea se queda sin tramos antes que con unos torcidos
            if (tidied.text == text) runSpans(line, tidied, start)
        }
    }

    fun build(
        body: String,
        headings: List<Heading>,
    ): TextStyles {
        val spans = merged(italic, body) + merged(bold, body) + scenes + quotes(body)
        return TextStyles(
            spans = spans.sortedWith(SPAN_ORDER),
            headings = headings.map { StyledHeading(it.text, it.level.coerceAtLeast(1), it.bodyOffset) },
        )
    }

    private fun runSpans(
        line: TextLine,
        tidied: TidiedLine,
        lineStart: Int,
    ) {
        var offset = 0
        for (run in line.runs) {
            val from = tidied.at(offset)
            offset += run.text.length
            val range = trimmed(tidied.text, from, tidied.at(offset))
            if (range != null && run.isItalic) italic += span(StyleKind.ITALIC, range, lineStart)
            if (range != null && run.isBold) bold += span(StyleKind.BOLD, range, lineStart)
        }
    }

    /** Una cita por párrafo cuyas líneas son todas de cita. */
    private fun quotes(body: String): List<StyleSpan> {
        if (lines.none { it.quote }) return emptyList()
        val paragraphs = Paragraphs(body)
        val out = ArrayList<StyleSpan>()
        var next = 0 // la primera línea que puede tocar el párrafo que se mira
        for (k in 0 until paragraphs.size) {
            val start = paragraphs.start(k)
            val end = paragraphs.end(k)
            while (next < lines.size && lines[next].end <= start) next++
            if (allQuoted(next, end)) out += StyleSpan(StyleKind.QUOTE, start, end)
        }
        return out
    }

    /** Si hay alguna línea entre la [from] y la última que empieza antes de [end], y todas son de cita. */
    private fun allQuoted(
        from: Int,
        end: Int,
    ): Boolean {
        var line = from
        while (line < lines.size && lines[line].start < end) {
            if (!lines[line].quote) return false
            line++
        }
        return line > from
    }

    private class BodyLine(
        val start: Int,
        val end: Int,
        val quote: Boolean,
    )

    private companion object {
        /** Por dónde empiezan, y a igual inicio por tipo y por final: un orden fijo para el mismo documento. */
        val SPAN_ORDER: Comparator<StyleSpan> = compareBy({ it.start }, { it.kind.ordinal }, { it.end })

        fun span(
            kind: StyleKind,
            range: IntRange,
            lineStart: Int,
        ): StyleSpan = StyleSpan(kind, lineStart + range.first, lineStart + range.last + 1)

        /** `[from, to)` de [text] sin los espacios de sus extremos, o null si no queda nada. */
        fun trimmed(
            text: String,
            from: Int,
            to: Int,
        ): IntRange? {
            var start = from
            var end = to
            while (start < end && text[start].isWhitespace()) start++
            while (end > start && text[end - 1].isWhitespace()) end--
            return if (start < end) start until end else null
        }

        /**
         * Los tramos de un tipo, en el orden del cuerpo, con los que se tocan unidos: los separa nada (una
         * palabra cortada que se unió) o solo el espacio de una unión. Un salto de párrafo los separa siempre.
         */
        fun merged(
            raw: List<StyleSpan>,
            body: String,
        ): List<StyleSpan> {
            val out = ArrayList<StyleSpan>(raw.size)
            for (span in raw) {
                val last = out.lastOrNull()
                if (last != null && touches(last, span, body)) {
                    out[out.lastIndex] = last.copy(end = maxOf(last.end, span.end))
                } else {
                    out += span
                }
            }
            return out
        }

        /** [next] empieza donde acaba [last], o un espacio después. */
        fun touches(
            last: StyleSpan,
            next: StyleSpan,
            body: String,
        ): Boolean {
            val gap = next.start - last.end
            return gap <= 0 || (gap == 1 && body[last.end] == ' ')
        }
    }
}
