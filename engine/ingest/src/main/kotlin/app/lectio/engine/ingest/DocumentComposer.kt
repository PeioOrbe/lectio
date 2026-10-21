package app.lectio.engine.ingest

import app.lectio.core.model.TextStyles
import app.lectio.engine.ingest.cleaners.CharacterNormalizer

/**
 * El texto final de un documento limpio (docs/05 §1, «Texto final»): lo que se guarda en
 * `filesDir/texts/{id}.txt` y se lee, más lo que se apartó de él.
 */
data class ComposedText(
    /** El cuerpo: párrafos separados por un salto de línea, sin títulos, notas ni bibliografía. */
    val body: String,
    /** Los títulos, en orden, cada uno con el punto del cuerpo donde empieza su sección. */
    val headings: List<Heading> = emptyList(),
    /** Las notas al pie apartadas (docs/10 §63b), una por elemento. */
    val footnotes: List<String> = emptyList(),
    /** Las entradas de la bibliografía apartada (docs/10 §64b), una por elemento. */
    val bibliography: List<String> = emptyList(),
    /**
     * La cursiva, la negrita, las citas, los cambios de escena y los títulos de todos los niveles, con
     * offsets exactos sobre [body] (fase 11, G599): lo que se guarda en `texts/{id}.styles` y pinta el lector
     * cómodo. No entran en el cuerpo ni en su huella. [TextStyles.EMPTY] en lo que no sale de componer un
     * documento —el texto pegado, el editado en la revisión—: quien edita los recoloca con [StyleRemap]. En
     * un documento con geometría (el PDF) son solo sus títulos: ni cursiva ni negrita ([StyleCollector]).
     */
    val styles: TextStyles = TextStyles.EMPTY,
)

/**
 * Un título de sección (§3.7). No está en [ComposedText.body] (docs/10 §65b): da nombre al
 * segmento que empieza en [bodyOffset], que siempre es el principio de un párrafo o el final del
 * cuerpo.
 */
data class Heading(
    val text: String,
    /** 1 es el más alto. */
    val level: Int,
    val bodyOffset: Int,
)

/**
 * Compone el texto final a partir del documento limpio. Recorre las líneas en orden, de página
 * en página, y:
 *
 * - une las líneas de cuerpo según el [LineBreak] de la anterior: fin de párrafo (también si nadie
 *   lo decidió), espacio o nada;
 * - convierte cada título en un [Heading] y fuerza un fin de párrafo antes de lo que le sigue; en un
 *   documento con geometría ([DocMeta.hasGeometry]), dos títulos seguidos del mismo nivel, sin
 *   cuerpo entre ellos, son uno solo: son las dos líneas de un mismo título de PDF («CAPÍTULO 3» y
 *   «La memoria»). Sin geometría no se unen: en Markdown cada `## ` es un título aparte, y `## A`
 *   seguido de `## B` son dos [Heading] en el mismo punto del cuerpo, que el editor vuelve a escribir
 *   como dos líneas (revisión de la fase 2, 19-09-2026). El capítulo de la biblioteca lo compone
 *   `SegmentPlanner` (:domain), que une con « · » las etiquetas de los títulos seguidos del mismo
 *   nivel y no guarda un capítulo sin palabras: en la biblioteca serán un capítulo «A · B», no dos;
 * - aparta las notas y la bibliografía, cada una con sus propias uniones;
 * - quita los espacios de los extremos de cada línea y deja uno solo donde había varios, y descarta
 *   las líneas vacías, que cuentan como fin de párrafo;
 * - escribe como «-» el guion blando que acaba una línea y quita los demás ([tidy]);
 * - y, sin cambiar nada de lo anterior, calcula los estilos del cuerpo ([ComposedText.styles], fase 11):
 *   la cursiva y la negrita de los trozos de cuerpo —solo sin geometría, donde el extractor las declara; la
 *   negrita que un PDF deduce de su fuente no se pinta—, las citas en bloque por párrafos, los cambios de
 *   escena —también el de una línea que no es de cuerpo, que pasa a la siguiente que sí lo es— y los
 *   títulos. El detalle, en [StyleCollector].
 *
 * Las líneas que no son de cuerpo no cortan el flujo: una nota al pie entre el final de una página
 * y el principio de la siguiente no impide unir las dos líneas de cuerpo que la rodean.
 */
object DocumentComposer {
    fun compose(doc: DocumentModel): ComposedText {
        val composition = Composition(mergeHeadings = doc.meta.hasGeometry, runStyles = !doc.meta.hasGeometry)
        for (line in doc.allLines()) {
            // la marca va con la línea que sea; la recoge la primera de cuerpo con texto
            if (line.sceneBreakBefore) composition.sceneBreak()
            val text = tidy(line.text)
            when (line.role) {
                LineRole.BODY -> composition.body(line, text)
                LineRole.HEADING -> if (text.isNotEmpty()) composition.heading(text, line.headingLevel)
                LineRole.FOOTNOTE -> if (text.isNotEmpty()) composition.footnotes.append(text, line.breakAfter)
                LineRole.BIBLIOGRAPHY -> if (text.isNotEmpty()) composition.bibliography.append(text, line.breakAfter)
            }
        }
        return composition.build()
    }

    /**
     * Sin espacios en los extremos, con uno solo donde había varios (tabuladores incluidos) y sin
     * guiones blandos (U+00AD, docs/05 §1.4). El que acaba la línea se escribe como un guion «-»: es
     * el corte de un renglón que la normalización (§3.1) deja ahí para el limpiador de uniones, y si
     * ese limpiador está apagado nadie más lo trata. Es la convención que ya sigue el limpiador
     * cuando el usuario decide no unir un guion blando: el corte se ve como un guion normal, igual
     * que uno duro («pala-»). Cualquier otro guion blando es invisible y se quita: en el cuerpo
     * partiría una palabra en dos para el tokenizador sin que se viera.
     */
    internal fun tidy(text: String): String {
        val trimmed = text.trim()
        val visible = if (trimmed.endsWith(SOFT_HYPHEN)) trimmed.dropLast(1) + "-" else trimmed
        return visible.replace(SOFT_HYPHEN.toString(), "").replace(SPACES, " ")
    }

    private const val SOFT_HYPHEN = CharacterNormalizer.SOFT_HYPHEN

    private val SPACES = Regex("[ \\t]+")

    private data class PendingHeading(
        val text: String,
        val level: Int,
    )

    /**
     * El estado de una composición: los tres flujos y los títulos que esperan su primer párrafo. Con
     * [mergeHeadings], un título seguido de otro del mismo nivel sin cuerpo en medio se une a él. Con
     * [runStyles], la cursiva y la negrita de los trozos dan tramos ([StyleCollector]).
     */
    private class Composition(
        private val mergeHeadings: Boolean,
        runStyles: Boolean,
    ) {
        val bodyFlow = FlowBuilder()
        val footnotes = FlowBuilder()
        val bibliography = FlowBuilder()
        private val headings = ArrayList<Heading>()
        private val pending = ArrayList<PendingHeading>()
        private val styles = StyleCollector(runStyles)
        private var lastWasHeading = false

        fun sceneBreak() = styles.sceneBreak()

        /** La línea de cuerpo [line], ya arreglada como [text]. */
        fun body(
            line: TextLine,
            text: String,
        ) {
            if (text.isEmpty()) {
                bodyFlow.breakParagraph()
            } else {
                val start = bodyFlow.append(text, line.breakAfter)
                flushHeadings(start)
                styles.bodyLine(line, text, start)
            }
            lastWasHeading = false
        }

        fun heading(
            text: String,
            level: Int,
        ) {
            val last = pending.lastOrNull()?.takeIf { mergeHeadings && lastWasHeading && it.level == level }
            if (last != null) {
                pending[pending.lastIndex] = last.copy(text = last.text + " " + text)
            } else {
                pending += PendingHeading(text, level)
            }
            bodyFlow.breakParagraph()
            lastWasHeading = true
        }

        fun build(): ComposedText {
            val body = bodyFlow.build()
            flushHeadings(body.length)
            val all = headings.toList()
            return ComposedText(
                body = body,
                headings = all,
                footnotes = footnotes.paragraphs(),
                bibliography = bibliography.paragraphs(),
                styles = styles.build(body, all),
            )
        }

        private fun flushHeadings(at: Int) {
            pending.forEach { headings += Heading(it.text, it.level, at) }
            pending.clear()
        }
    }

    /** Acumula líneas con sus uniones; el separador de cada línea lo decide la anterior. */
    private class FlowBuilder {
        private val sb = StringBuilder()
        private var pending: LineBreak? = null

        /** Añade [text] y devuelve dónde empieza en el resultado. */
        fun append(
            text: String,
            breakAfter: LineBreak,
        ): Int {
            if (sb.isNotEmpty()) {
                when (pending) {
                    LineBreak.SPACE -> sb.append(' ')
                    LineBreak.NONE -> Unit
                    LineBreak.PARAGRAPH, LineBreak.UNDECIDED, null -> sb.append('\n')
                }
            }
            val start = sb.length
            sb.append(text)
            pending = breakAfter
            return start
        }

        fun breakParagraph() {
            if (sb.isNotEmpty()) pending = LineBreak.PARAGRAPH
        }

        fun build(): String = sb.toString()

        fun paragraphs(): List<String> = if (sb.isEmpty()) emptyList() else sb.split('\n')
    }
}

/**
 * El texto que se edita a mano en la revisión (docs/05 §4, «editor de texto plano»): el cuerpo con
 * los títulos intercalados como líneas que empiezan por `#`, uno por nivel (`# Capítulo 3`,
 * `## La memoria`), como en Markdown. Así el usuario puede corregir, quitar o añadir títulos sin
 * salir del texto, y al volver se reconstruyen el cuerpo y los segmentos.
 *
 * Un párrafo del cuerpo que empezara de verdad por `# ` se leería como título al volver; en prosa
 * no pasa, y la revisión lo enseñaría como título, que es lo que el usuario vería antes de empezar.
 */
object EditableText {
    private const val MAX_LEVEL = 6
    private val HEADING_LINE = Regex("^(#{1,$MAX_LEVEL})\\s+(.+)$")

    fun from(composed: ComposedText): String {
        val out = StringBuilder()
        var next = 0 // siguiente título por colocar
        var offset = 0
        val paragraphs = if (composed.body.isEmpty()) emptyList() else composed.body.split('\n')
        fun line(s: String) {
            if (out.isNotEmpty()) out.append('\n')
            out.append(s)
        }
        for (paragraph in paragraphs) {
            while (next < composed.headings.size && composed.headings[next].bodyOffset <= offset) {
                line(headingLine(composed.headings[next++]))
            }
            line(paragraph)
            offset += paragraph.length + 1
        }
        while (next < composed.headings.size) line(headingLine(composed.headings[next++]))
        return out.toString()
    }

    /** El cuerpo y los títulos de un texto editado; las notas y la bibliografía no pasan por el editor. */
    fun parse(edited: String): ComposedText {
        val body = StringBuilder()
        val headings = ArrayList<Heading>()
        for (raw in edited.lines()) {
            val line = DocumentComposer.tidy(raw)
            if (line.isEmpty()) continue
            val match = HEADING_LINE.matchEntire(line)
            if (match != null) {
                val offset = if (body.isEmpty()) 0 else body.length + 1
                headings += Heading(match.groupValues[2].trim(), match.groupValues[1].length, offset)
            } else {
                if (body.isNotEmpty()) body.append('\n')
                body.append(line)
            }
        }
        val text = body.toString()
        return ComposedText(
            body = text,
            headings = headings.map {
                it.copy(bodyOffset = it.bodyOffset.coerceAtMost(text.length))
            },
        )
    }

    private fun headingLine(h: Heading): String = "#".repeat(h.level.coerceIn(1, MAX_LEVEL)) + " " + h.text
}
