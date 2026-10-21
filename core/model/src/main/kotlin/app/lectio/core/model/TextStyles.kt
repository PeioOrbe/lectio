package app.lectio.core.model

/**
 * Los estilos de un texto (fase 11, G591): la cursiva, la negrita, los cambios de escena y las citas que
 * pinta la página rica del lector cómodo, y los títulos de todos los niveles, que salen del cuerpo al
 * componerlo (G599). Todos los offsets son de carácter sobre el **cuerpo entero** del texto
 * (`texts/{id}.txt`), no sobre el de un trozo: así sobreviven a volver a trocear el texto.
 *
 * **Viven en un fichero junto al cuerpo, `texts/{id}.styles`, y no en una tabla**, y es una desviación
 * consciente del encargo de la fase (escrita en G591 y en docs/08 §8). Tres razones, y las tres son del
 * respaldo: el cuerpo no viaja en la copia de la nube, que tiene un tope de 25 MB (docs/03 §5.1); unos
 * estilos sin su cuerpo no sirven para nada, porque sus offsets no apuntan a ningún sitio; y una novela
 * trae miles de tramos de cursiva, que en `lectio.db` se comerían ese tope para nada. Juntos al cuerpo, se
 * van y vuelven con él: la restauración repone el `.styles` aunque el cuerpo ya estuviera.
 *
 * [EMPTY] es el de un texto en el que no se encontró ninguno. Uno sin fichero —cualquiera importado antes
 * de la v12— se pinta igual, en redonda y sin títulos, porque es lo único que se sabe de él. La forma
 * guardada la escribe y la lee [TextStylesCodec].
 */
data class TextStyles(
    /** En el orden en que se compusieron; el códec lo conserva. */
    val spans: List<StyleSpan>,
    /** En el orden del cuerpo, de todos los niveles. */
    val headings: List<StyledHeading>,
) {
    companion object {
        val EMPTY: TextStyles = TextStyles(spans = emptyList(), headings = emptyList())
    }
}

/**
 * Un tramo con estilo, `[start, end)` en offsets de carácter del cuerpo entero. Dos tipos tienen forma
 * propia, y es parte del contrato:
 *
 * - [StyleKind.SCENE_BREAK] **no tiene texto**: va con `start == end`, al principio del párrafo al que
 *   precede, porque un cambio de escena es un hueco entre dos párrafos y no unas palabras (G598).
 * - [StyleKind.QUOTE] cubre **párrafos enteros**, del principio del primero al final del último: una cita
 *   es una bandera de bloque, no de palabras.
 *
 * Lo que no se puede comprobar sin el cuerpo —que los offsets caigan dentro, que una cita empiece en un
 * párrafo— es de quien compone. Aquí solo lo que no depende de él, y falla al construir: un tramo al revés
 * o un cambio de escena con texto es un error de quien lo hizo, no un dato.
 */
data class StyleSpan(
    val kind: StyleKind,
    val start: Int,
    val end: Int,
) {
    init {
        require(isValidSpan(kind, start, end)) { "tramo $kind imposible: [$start, $end)" }
    }

    companion object {
        /**
         * El tramo, o null si sería imposible: para quien lee o recoloca tramos que no ha calculado él —el
         * fichero, o los estilos de un párrafo editado en la revisión (G599)— y no puede lanzar.
         */
        fun orNull(
            kind: StyleKind,
            start: Int,
            end: Int,
        ): StyleSpan? = if (isValidSpan(kind, start, end)) StyleSpan(kind, start, end) else null
    }
}

/** Los tipos de tramo. En el fichero van con su código de una letra ([TextStylesCodec]), nunca por su ordinal. */
enum class StyleKind {
    ITALIC,
    BOLD,

    /** El cambio de escena: un tramo vacío al principio del párrafo que sigue al hueco. */
    SCENE_BREAK,

    /** Una cita en bloque: párrafos enteros. */
    QUOTE,
}

/**
 * Un título del texto con su nivel —1 el más alto, como `h1`— y el offset del cuerpo entero donde
 * empieza. [text] es el título tal como vino; el fichero es de una línea por elemento, así que un salto
 * dentro de un título (`\r\n`, `\r` o `\n`) se guarda como un espacio ([TextStylesCodec.encode]).
 */
data class StyledHeading(
    val text: String,
    val level: Int,
    val bodyOffset: Int,
) {
    init {
        require(isValidHeading(level, bodyOffset)) { "título imposible: nivel $level en $bodyOffset" }
    }

    companion object {
        /** El título, o null si sería imposible; como [StyleSpan.orNull]. */
        fun orNull(
            text: String,
            level: Int,
            bodyOffset: Int,
        ): StyledHeading? = if (isValidHeading(level, bodyOffset)) StyledHeading(text, level, bodyOffset) else null
    }
}

/**
 * La forma guardada de [TextStyles] en `texts/{id}.styles` (G591): texto plano, una línea por elemento,
 * que se puede abrir y leer a mano cuando algo ha ido mal. La primera línea es la versión del formato,
 * [FORMAT]; después, en el orden de las listas, un tramo por línea y luego un título por línea, con los
 * campos separados por tabuladores (aquí, →; lo de la derecha es un comentario y no va en el fichero):
 *
 * ```
 * styles1
 * I→120→134               una cursiva, [120, 134)
 * B→200→210               una negrita
 * S→900→900               un cambio de escena, vacío
 * Q→1200→1480             una cita en bloque
 * H→2→0→Capítulo 1. El puerto
 * ```
 *
 * El texto de un título es el último campo y llega hasta el final de la línea, así que puede llevar
 * tabuladores o cualquier otro carácter; lo único que no puede llevar es un salto de línea, y [encode] lo
 * cambia por un espacio. Por eso un título con saltos no vuelve igual: vuelve con espacios, y es lo único
 * que el formato no conserva.
 *
 * [decode] **nunca lanza**: devuelve null ante cualquier cosa que no sea exactamente este formato —otra
 * cabecera (una versión futura o un fichero ajeno), un código desconocido, un número que no son dígitos o
 * no cabe en un Int, un tramo al revés, un cambio de escena con texto, una línea vacía en medio—. Un
 * fichero de estilos que no se entiende se trata como un texto sin estilos, que se lee igual.
 */
object TextStylesCodec {
    const val FORMAT: String = "styles1"

    private const val SEPARATOR = '\t'
    private const val NEWLINE = '\n'
    private const val HEADING = "H"

    /** Las líneas de los tramos llevan tres campos: código, inicio y fin. */
    private const val SPAN_FIELDS = 3

    /** Las de los títulos, cuatro: código, nivel, offset y el texto hasta el final de la línea. */
    private const val HEADING_FIELDS = 4

    private val LINE_BREAK = Regex("\r\n|\r|\n")

    fun encode(styles: TextStyles): String = buildString {
        append(FORMAT).append(NEWLINE)
        for (span in styles.spans) {
            append(codeOf(span.kind)).append(SEPARATOR)
            append(span.start).append(SEPARATOR)
            append(span.end).append(NEWLINE)
        }
        for (heading in styles.headings) {
            append(HEADING).append(SEPARATOR)
            append(heading.level).append(SEPARATOR)
            append(heading.bodyOffset).append(SEPARATOR)
            append(heading.text.replace(LINE_BREAK, " ")).append(NEWLINE)
        }
    }

    fun decode(text: String): TextStyles? {
        val lines = text.lines().let { if (it.size > 1 && it.last().isEmpty()) it.dropLast(1) else it }
        if (lines.firstOrNull() != FORMAT) return null
        // los títulos y los tramos, cada uno en su orden; una sola línea que no se entiende lo tumba todo
        val (headingLines, spanLines) = lines.drop(1).partition { it.substringBefore(SEPARATOR) == HEADING }
        val spans = spanLines.mapNotNull { spanOf(it) }
        val headings = headingLines.mapNotNull { headingOf(it) }
        val complete = spans.size == spanLines.size && headings.size == headingLines.size
        return if (complete) TextStyles(spans = spans, headings = headings) else null
    }

    private fun spanOf(line: String): StyleSpan? {
        val fields = line.split(SEPARATOR)
        val kind = fields.takeIf { it.size == SPAN_FIELDS }?.let { kindOf(it.first()) }
        val start = fields.getOrNull(1)?.let { number(it) }
        val end = fields.getOrNull(2)?.let { number(it) }
        return if (kind != null && start != null && end != null) StyleSpan.orNull(kind, start, end) else null
    }

    private fun headingOf(line: String): StyledHeading? {
        val fields = line.split(SEPARATOR, limit = HEADING_FIELDS)
        // con cuatro campos, el último es el texto entero del título, tabuladores incluidos
        val level = fields.takeIf { it.size == HEADING_FIELDS }?.let { number(it[1]) }
        val offset = fields.getOrNull(2)?.let { number(it) }
        return if (level != null && offset != null) StyledHeading.orNull(fields.last(), level, offset) else null
    }

    /** Dígitos ASCII y nada más —ni signo, ni espacios—, y que quepan en un Int; si no, null. */
    private fun number(field: String): Int? =
        if (field.isNotEmpty() && field.all { it in '0'..'9' }) field.toIntOrNull() else null

    /** El código de cada tipo, escrito a mano en las dos direcciones: el ordinal no es un formato (G433). */
    private fun codeOf(kind: StyleKind): String = when (kind) {
        StyleKind.ITALIC -> "I"
        StyleKind.BOLD -> "B"
        StyleKind.SCENE_BREAK -> "S"
        StyleKind.QUOTE -> "Q"
    }

    private fun kindOf(code: String): StyleKind? = when (code) {
        "I" -> StyleKind.ITALIC
        "B" -> StyleKind.BOLD
        "S" -> StyleKind.SCENE_BREAK
        "Q" -> StyleKind.QUOTE
        else -> null
    }
}

/** Lo que [StyleSpan] exige y [StyleSpan.orNull] comprueba antes de construir, para no lanzar. */
private fun isValidSpan(
    kind: StyleKind,
    start: Int,
    end: Int,
): Boolean = start >= 0 && end >= start && (kind != StyleKind.SCENE_BREAK || start == end)

/** Lo mismo para [StyledHeading]: el nivel empieza en 1 y el offset no es negativo. */
private fun isValidHeading(
    level: Int,
    bodyOffset: Int,
): Boolean = level >= 1 && bodyOffset >= 0
