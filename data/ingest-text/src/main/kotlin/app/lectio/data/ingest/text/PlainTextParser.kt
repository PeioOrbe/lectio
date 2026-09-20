package app.lectio.data.ingest.text

import app.lectio.engine.ingest.DocMeta
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextLine
import app.lectio.engine.ingest.TextRun
import kotlin.math.ceil

/**
 * Umbrales de [PlainTextParser]. Las longitudes son de la línea sin sangría ni espacios finales,
 * en caracteres. Los valores salen de cómo se cortan los textos a mano: a 60–80 columnas casi
 * siempre (Project Gutenberg, el correo, los editores de consola), a más de 100 casi nunca, y un
 * párrafo escrito en una sola línea tiene cientos de caracteres.
 */
data class PlainTextConfig(
    /** Columnas de sangría, respecto de la línea anterior o de la base del texto, que empiezan párrafo. */
    val indentColumns: Int = 2,
    /** Columnas que cuenta un tabulador. Con cualquier valor ≥ [indentColumns], un tabulador es sangría. */
    val tabColumns: Int = 4,
    /** Percentil de las longitudes que se toma como ancho del texto: el máximo lo estropea una línea que desborda. */
    val widthPercentile: Double = 0.9,
    /** Por debajo, no se habla de corte a ancho fijo: una lista de palabras sueltas no está cortada. */
    val minWrapWidth: Int = 30,
    /**
     * Por encima, nadie corta a mano: con un ancho mayor, cada línea es un párrafo escrito de un
     * tirón, como los que deja «Guardar como texto» de un procesador o un texto copiado de la web.
     */
    val maxWrapWidth: Int = 120,
    /** Una línea es llena si mide al menos esta fracción del ancho: el corte llegó al margen. */
    val fullLineRatio: Double = 0.8,
    /**
     * Una línea más corta que esta fracción del ancho no se cortó por falta de sitio (haría falta una
     * palabra de más de medio renglón): es un título, un verso o el final de un párrafo.
     */
    val shortLineRatio: Double = 0.5,
    /** Proporción mínima de líneas llenas, entre las que se unirían, para dar el texto por cortado. */
    val minFullLineShare: Double = 0.5,
    /**
     * Proporción máxima de líneas llenas que acaban en punto, entre las que se unirían. En prosa
     * cortada, una frase acaba justo en el margen una vez cada 10–20 líneas; en un texto con un
     * párrafo por línea, casi siempre.
     */
    val maxTerminalShare: Double = 0.4,
    /** Líneas que se unirían, como mínimo, para fiarse de [minFullLineShare]; con menos, no hay corte fijo. */
    val minSample: Int = 5,
    /**
     * Líneas llenas que se unirían, como mínimo, para fiarse de [maxTerminalShare]. Es lo menos que
     * deja pasar [minFullLineShare] con [minSample] líneas: nunca se da un texto por cortado sin haber
     * mirado cómo acaban sus líneas llenas.
     */
    val minFullSample: Int = 3,
    /**
     * Si al menos esta proporción de las líneas con forma de final de párrafo (cortas y con punto)
     * va seguida de una línea en blanco o sangrada, el texto marca sus párrafos y la forma no se usa.
     */
    val minMarkedShare: Double = 0.5,
    /**
     * Una línea que empieza por raya o guion tras otra que acaba en punto empieza párrafo, salvo que
     * tras la raya venga minúscula: en español cada intervención de un diálogo va en párrafo aparte,
     * y los TXT los suelen escribir uno bajo otro, sin línea en blanco; pero «¿Vienes? —preguntó
     * García» es un inciso dentro de la misma frase (docs/04 §1, G11). Los puntos de una lista entran
     * por la misma regla.
     */
    val dialogueStartsParagraph: Boolean = true,
)

/**
 * TXT → [DocumentModel] (docs/05 §2.3): decide, para cada salto de línea, si separa párrafos
 * ([LineBreak.PARAGRAPH]) o es un corte dentro del párrafo ([LineBreak.SPACE]). Sin geometría: una
 * sola página sin medidas y [DocMeta.hasGeometry] a false. El texto llega ya decodificado y con los
 * saltos normalizados ([TextDecoding]).
 *
 * Las **marcas** del texto separan párrafos pase lo que pase: el final del texto, una línea en
 * blanco y la sangría de primera línea (una línea más sangrada que la anterior, o igual de sangrada
 * tras un punto). Nunca separa párrafos una palabra partida (`concen-` ante `tración`), y una raya
 * tras punto los separa con [PlainTextConfig.dialogueStartsParagraph]. Los demás saltos dependen de
 * cómo está escrito el texto entero ([Layout]):
 *
 * - **Una línea, un párrafo** si las líneas son más anchas que cualquier corte a mano, o si las que
 *   se unirían acaban casi todas en punto; y también si no hay marcas suficientes ni corte fijo. Ni
 *   aquí se parte una frase: una línea sin puntuación final ante otra en minúscula sigue abajo.
 * - **Párrafos marcados** por líneas en blanco o por sangría, cuando las marcas explican dónde
 *   acaban los párrafos: las líneas de cada uno se unen, y en un texto cortado a ancho fijo solo una
 *   línea muy corta (un título sin línea en blanco detrás) lo termina.
 * - **Cortado a ancho fijo** sin marcas que lo expliquen: se unen las líneas, y el párrafo acaba en
 *   una línea corta con punto final o en una muy corta, si la siguiente no empieza en minúscula (en
 *   español, una minúscula al principio de línea es continuación casi siempre, docs/05 §3.5).
 *
 * Esto amplía la regla de partida (con líneas en blanco, cada bloque es un párrafo): un TXT
 * exportado con un párrafo por línea y líneas en blanco solo alrededor de los títulos uniría
 * capítulos enteros en un párrafo, y uno cortado a ancho fijo con líneas en blanco solo entre
 * capítulos también. Y la acota: un pasaje sangrado entero (una cita, una carta) es un párrafo, no
 * uno por renglón, porque la sangría que marca párrafo es la de la primera línea.
 *
 * Los guiones de final de línea se quedan como están, con el salto como espacio: los une o los
 * conserva el limpiador de palabras cortadas (§3.4), que es quien tiene el léxico.
 */
class PlainTextParser(private val config: PlainTextConfig = PlainTextConfig()) {
    fun parse(
        text: String,
        title: String? = null,
    ): DocumentModel {
        val analysis = Analysis(text.split('\n'), config)
        val lines = analysis.content.indices.map { k ->
            TextLine(listOf(TextRun(analysis.content[k].text)), breakAfter = analysis.breakAfter(k))
        }
        return DocumentModel(
            pages = listOf(Page(index = 0, widthPt = 0f, heightPt = 0f, lines = lines)),
            meta = DocMeta(title = title, hasGeometry = false),
        )
    }

    /** Cómo marca sus párrafos un texto (ver [PlainTextParser]). */
    private enum class Layout {
        ONE_PER_LINE,
        MARKED,
        WRAPPED,
    }

    /** Una línea con contenido: su texto sin espacios en los extremos y su sangría en columnas. */
    private class Line(
        /** Índice en el texto, contando las líneas en blanco. */
        val index: Int,
        val text: String,
        val indent: Int,
    ) {
        val length: Int get() = text.length
    }

    /** Las líneas de un texto y lo que se deduce de todas ellas antes de decidir cada salto. */
    private class Analysis(
        raw: List<String>,
        private val config: PlainTextConfig,
    ) {
        val content: List<Line> = raw.mapIndexedNotNull { i, s ->
            if (s.isBlank()) null else Line(i, s.trim(), indentOf(s, config.tabColumns))
        }
        private val baseIndent: Int = baseIndent()

        /** El ancho del texto: el percentil [PlainTextConfig.widthPercentile] de las longitudes. */
        private val width: Int = percentile(content.map { it.length }, config.widthPercentile)

        /**
         * Por línea: si el salto que la sigue lo marca el texto —el final, una línea en blanco o la
         * sangría— y separa párrafos pase lo que pase.
         */
        private val hard: BooleanArray = BooleanArray(content.size) { k ->
            // una línea en blanco es un hueco en los índices del texto, que cuentan también las vacías
            k == content.lastIndex ||
                content[k + 1].index > content[k].index + 1 ||
                indentStarts(content[k], content[k + 1])
        }

        /** Las líneas cuyo salto depende de cómo está escrito el texto: las que se unirían. */
        private val joinable: List<Line> = content.filterIndexed { k, _ -> !hard[k] }
        private val fullJoinable: List<Line> = joinable.filter { isFull(it) }

        val wrapped: Boolean = joinable.size >= config.minSample &&
            width in config.minWrapWidth..config.maxWrapWidth &&
            share(fullJoinable.size, joinable.size) >= config.minFullLineShare

        val layout: Layout = layout()

        fun breakAfter(k: Int): LineBreak =
            if (hard[k] || endsParagraph(content[k], content[k + 1])) LineBreak.PARAGRAPH else LineBreak.SPACE

        /** Para un salto que no está marcado: si [line] acaba párrafo según cómo está escrito el texto. */
        private fun endsParagraph(
            line: Line,
            next: Line,
        ): Boolean {
            // `concen-` ante `tración`: la palabra partida sigue abajo, se escriba como se escriba el texto
            if (endsWithCut(line.text) && startsLowercase(next)) return false
            return startsTurn(line, next) ||
                when (layout) {
                    // una minúscula al principio de línea continúa la frase de arriba (docs/05 §3.5): ni
                    // donde cada línea es un párrafo se parte una frase a la mitad
                    Layout.ONE_PER_LINE -> endsTerminal(line.text) || !startsLowercase(next)
                    Layout.MARKED -> wrapped && isVeryShort(line) && !startsLowercase(next)
                    Layout.WRAPPED -> (isVeryShort(line) || isShortTerminal(line)) && !startsLowercase(next)
                }
        }

        /**
         * Si [next] empieza una intervención de un diálogo (ver [PlainTextConfig.dialogueStartsParagraph]).
         * Tras la raya no puede venir minúscula: «¿Vienes? —preguntó García» es un inciso de la misma
         * frase, no una intervención, y partirlo metería la pausa de párrafo en medio de la réplica.
         */
        private fun startsTurn(
            line: Line,
            next: Line,
        ): Boolean = config.dialogueStartsParagraph &&
            endsTerminal(line.text) &&
            startsTurnMark(next.text) &&
            !startsLowercase(next)

        private fun layout(): Layout {
            val terminalHeavy = fullJoinable.size >= config.minFullSample &&
                share(fullJoinable.count { endsTerminal(it.text) }, fullJoinable.size) > config.maxTerminalShare
            // las líneas con forma de final de párrafo, salvo la última, que lo es por ser la última
            val paragraphEnds = (0 until content.lastIndex).filter { isShortTerminal(content[it]) }
            // solo cuentan las marcas del texto ([hard]), no la raya de diálogo: en un texto con un
            // párrafo por línea y diálogo, casi toda línea corta con punto va seguida de una raya, y
            // darlo por «marcado» pegaría la narración a la réplica anterior
            val marked = paragraphEnds.isNotEmpty() &&
                share(paragraphEnds.count { hard[it] }, paragraphEnds.size) >= config.minMarkedShare
            // las marcas del texto mandan sobre cualquier cuenta: en un texto cortado a ancho fijo, una
            // frase acaba justo en el margen una vez cada dos o tres líneas, y eso no lo convierte en un
            // texto con un párrafo por línea si la sangría o las líneas en blanco dicen dónde acaban
            return when {
                width > config.maxWrapWidth -> Layout.ONE_PER_LINE
                marked -> Layout.MARKED
                terminalHeavy -> Layout.ONE_PER_LINE
                wrapped -> Layout.WRAPPED
                else -> Layout.ONE_PER_LINE
            }
        }

        /**
         * Si [next] empieza párrafo por su sangría, que en un texto es la de la primera línea (docs/05
         * §2.3): basta con que esté más sangrada que la línea anterior con contenido. Dentro de un pasaje
         * sangrado entero (una cita, una carta), donde todos los renglones comparten la sangría, hace
         * falta además que la anterior cierre frase y que esta no empiece en minúscula: así la cita queda
         * en un párrafo y no en uno por renglón, y las réplicas sangradas de una línea siguen aparte.
         * Volver al margen no empieza párrafo: es la continuación de una primera línea sangrada.
         */
        private fun indentStarts(
            line: Line,
            next: Line,
        ): Boolean = when {
            next.indent - line.indent >= config.indentColumns -> true
            isIndented(next) && next.indent == line.indent -> endsTerminal(line.text) && !startsLowercase(next)
            else -> false
        }

        private fun isIndented(line: Line): Boolean = line.indent - baseIndent >= config.indentColumns

        private fun isFull(line: Line): Boolean = line.length >= config.fullLineRatio * width

        private fun isVeryShort(line: Line): Boolean = width >= config.minWrapWidth &&
            line.length < config.shortLineRatio * width

        private fun isShortTerminal(line: Line): Boolean = endsTerminal(line.text) && !isFull(line)

        /**
         * La sangría de base: la menor de las líneas que continúan una frase —la anterior no la cerró, o
         * empiezan en minúscula—, que son las que están en el margen del texto. Si no hay ninguna, la
         * menor de todas; un título pegado al margen no cuenta, porque no continúa nada. Tomar la
         * sangría más repetida daba la de primera línea en cuanto los párrafos cabían casi todos en una
         * línea (una escena de diálogo, un cuento), y entonces la sangría dejaba de separar párrafos.
         */
        private fun baseIndent(): Int {
            val continued = (1..content.lastIndex).filter {
                !endsTerminal(content[it - 1].text) || startsLowercase(content[it])
            }
            val indents = if (continued.isEmpty()) content.map { it.indent } else continued.map { content[it].indent }
            return indents.minOrNull() ?: 0
        }
    }

    private companion object {
        /** Lo que cierra una frase o anuncia lo que sigue, antes de las comillas o paréntesis de cierre. */
        const val TERMINAL = ".?!…:"
        const val CLOSING = "»”\"’')]"

        /** Raya, barra horizontal, semirraya y guion: las marcas de diálogo que se ven en los TXT; y la viñeta. */
        const val TURN_MARKS = "—―–-•"

        fun endsTerminal(text: String): Boolean {
            val core = text.trimEnd { it in CLOSING }
            return core.isNotEmpty() && core.last() in TERMINAL
        }

        /** Si la línea empieza por una marca de intervención: la raya del diálogo o la viñeta de una lista. */
        fun startsTurnMark(text: String): Boolean = text.first() in TURN_MARKS

        /** Si la línea acaba en letra y guion: una palabra cortada, o un compuesto, que decide §3.4. */
        fun endsWithCut(text: String): Boolean =
            text.length >= 2 && text.last() == '-' && text[text.length - 2].isLetter()

        /** Si la primera letra o cifra de la línea es una minúscula: la línea continúa la frase anterior. */
        fun startsLowercase(line: Line): Boolean = line.text.firstOrNull { it.isLetterOrDigit() }?.isLowerCase() == true

        /** Las columnas de espacio en blanco al principio de [s]; un tabulador cuenta [tabColumns]. */
        fun indentOf(
            s: String,
            tabColumns: Int,
        ): Int {
            var columns = 0
            for (c in s) {
                when {
                    c == '\t' -> columns += tabColumns
                    c.isWhitespace() -> columns++
                    else -> return columns
                }
            }
            return columns
        }

        fun share(
            count: Int,
            total: Int,
        ): Double = if (total == 0) 0.0 else count.toDouble() / total

        fun percentile(
            values: List<Int>,
            p: Double,
        ): Int {
            if (values.isEmpty()) return 0
            val sorted = values.sorted()
            val rank = ceil(p * sorted.size).toInt().coerceIn(1, sorted.size)
            return sorted[rank - 1]
        }
    }
}
