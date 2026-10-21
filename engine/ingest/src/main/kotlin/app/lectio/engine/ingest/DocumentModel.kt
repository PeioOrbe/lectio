package app.lectio.engine.ingest

/**
 * Modelo intermedio común a todos los formatos (docs/05 §1). La clave es conservar la geometría:
 * sin coordenadas no se pueden detectar encabezados ni pies de forma fiable.
 *
 * Cambia respecto al esbozo de docs/05 §1 en tres cosas, decididas al abrir la fase 2:
 *
 * - La unidad es la **línea** ([TextLine]), hecha de **trozos** ([TextRun]) con su fuente. Casi
 *   todos los limpiadores razonan por líneas (una cabecera, un número de página, un final de línea
 *   con guion), y los trozos conservan lo que solo se ve dentro de la línea, como una llamada de
 *   nota volada.
 * - Cada línea lleva su **papel** ([LineRole]) y **cómo se une con la siguiente** ([LineBreak]).
 *   Los limpiadores no borran lo que no es cuerpo, lo marcan: así la revisión puede enseñarlo y la
 *   composición ([DocumentComposer]) sabe qué va al texto que se lee y qué no.
 * - Los formatos sin geometría (TXT, Markdown) entran igual, con [DocMeta.hasGeometry] a false:
 *   los limpiadores geométricos no hacen nada sobre ellos.
 *
 * Desde la fase 11 (G598) los trozos llevan también su cursiva ([TextRun.isItalic]) y las líneas su
 * bloque ([TextLine.block]) y su cambio de escena ([TextLine.sceneBreakBefore]). Ninguno es texto: los
 * limpiadores los conservan sin mirarlos —salvo para no unir a través de ellos (§3.4 y §3.5)— y la
 * composición los da aparte, como estilos del cuerpo.
 */
data class DocumentModel(
    val pages: List<Page>,
    val meta: DocMeta = DocMeta(),
) {
    /** Las líneas de todas las páginas, en el orden en que están. */
    fun allLines(): Sequence<TextLine> = pages.asSequence().flatMap { it.lines.asSequence() }

    /** El mismo documento con las páginas que devuelve [transform]. */
    fun mapPages(transform: (Page) -> Page): DocumentModel = copy(pages = pages.map(transform))
}

data class DocMeta(
    val title: String? = null,
    val author: String? = null,
    /** Etiqueta BCP 47, si el formato la declara. */
    val language: String? = null,
    /**
     * false en TXT y Markdown: no hay coordenadas ni tamaños de fuente, y los limpiadores que se
     * guían por ellos (§3.2, §3.3, §3.6 y las notas de §3.8) devuelven el documento tal cual.
     */
    val hasGeometry: Boolean = true,
    /**
     * true si el formato marca él mismo sus títulos (fase 11, G598): el EPUB los trae en `<h1>`–`<h6>` y en su
     * índice, y la estructura «ya está marcada» (docs/05 §2.2). Entonces `HeadingCleaner` no adivina títulos en
     * el cuerpo, ni por el patrón ni por el nombre de la bibliografía: un «1. El problema» o un «Capítulo 1» en
     * un `<p>` son párrafos, y los capítulos son los que el libro marca (revisión de la capa B, B1 y B3). false
     * en PDF, TXT y Markdown, donde la detección de §3.7 sigue como estaba.
     */
    val structured: Boolean = false,
)

data class Page(
    /**
     * Número de la página en el documento original, desde 0. Con un rango de páginas (docs/05 §5)
     * se conserva el del original: la página 12 sigue siendo la 12 aunque sea la primera extraída.
     */
    val index: Int,
    val widthPt: Float,
    val heightPt: Float,
    /** En el orden en que las entregó el extractor; el limpiador de columnas (§3.6) las reordena. */
    val lines: List<TextLine>,
)

/**
 * Un renglón continuo de texto. El extractor corta la línea donde hay un hueco horizontal mayor
 * que el de una separación entre palabras, así que en un PDF a dos columnas cada renglón da dos
 * líneas, una por columna, y el limpiador de columnas puede reordenarlas.
 *
 * Los trozos van de izquierda a derecha y llevan sus propios espacios: [text] es su simple
 * concatenación. Las medidas de la línea son las de su trozo **dominante**, el que más letras
 * tiene: una llamada de nota volada o una palabra en cursiva no cambian la línea base ni el
 * tamaño de la línea.
 */
data class TextLine(
    val runs: List<TextRun>,
    val role: LineRole = LineRole.BODY,
    val breakAfter: LineBreak = LineBreak.UNDECIDED,
    /** Solo en [LineRole.HEADING]: 1 es el nivel más alto (capítulo); 0 en el resto. */
    val headingLevel: Int = 0,
    /**
     * El bloque al que pertenece la línea (fase 11, G598): una cita en bloque la marca el extractor que
     * la ve —el EPUB, por su `<blockquote>`— y la composición la da como un tramo QUOTE de párrafos
     * enteros. Los formatos que no la distinguen dejan [LineBlock.NONE].
     */
    val block: LineBlock = LineBlock.NONE,
    /**
     * Hay un cambio de escena justo antes de esta línea (G598). La marca **no lleva texto**: el
     * separador del original («* * *», una viñeta, un hueco) no se escribe en ninguna línea, y la
     * composición pone un tramo vacío al principio de la primera línea de cuerpo que venga detrás.
     * Si la cadena aparta esta línea —un título, una nota, un encabezado que se quita—, la marca pasa a
     * la siguiente que sí se lee. Es del principio de un párrafo: quien la pone acaba la línea anterior
     * en fin de párrafo, y la reconstrucción de párrafos (§3.5) lo fuerza si nadie lo decidió.
     */
    val sceneBreakBefore: Boolean = false,
) {
    init {
        require(runs.isNotEmpty()) { "una línea sin trozos" }
    }

    val text: String get() = runs.joinToString(separator = "") { it.text }

    val x: Float get() = runs.first().x

    /** Borde derecho del último trozo. */
    val right: Float get() = runs.maxOf { it.x + it.width }

    val width: Float get() = right - x

    /** Línea base del trozo dominante, en puntos desde el borde superior. */
    val y: Float get() = dominant.y

    val height: Float get() = dominant.height

    val fontSize: Float get() = dominant.fontSize

    val fontName: String? get() = dominant.fontName

    /** Negrita si lo están todos los trozos con letras: una palabra en negrita no hace título a la línea. */
    val isBold: Boolean get() = runs.filter { r -> r.text.any { it.isLetter() } }.let {
        it.isNotEmpty() &&
            it.all(TextRun::isBold)
    }

    /** El trozo con más letras o cifras; en empate, el primero. */
    val dominant: TextRun get() = runs.maxBy { r -> r.text.count { it.isLetterOrDigit() } }

    /** La misma línea con otro texto, en un solo trozo con las medidas y el estilo del dominante. */
    fun withText(newText: String): TextLine = copy(runs = listOf(dominant.copy(text = newText, x = x, width = width)))
}

/**
 * Un trozo de texto con una sola fuente. Coordenadas en puntos, con el origen arriba a la
 * izquierda y la y creciendo hacia abajo, como `xDirAdj` y `yDirAdj` de PdfBox. En los formatos
 * sin geometría todo vale 0.
 */
data class TextRun(
    val text: String,
    /** Borde izquierdo. */
    val x: Float = 0f,
    /** Línea base. */
    val y: Float = 0f,
    val width: Float = 0f,
    val height: Float = 0f,
    val fontSize: Float = 0f,
    val fontName: String? = null,
    val isBold: Boolean = false,
    /**
     * Cursiva (fase 11, G598). Como [isBold], la da el extractor que la sabe —el EPUB por sus `<em>` e
     * `<i>`— y los limpiadores la conservan al reescribir el trozo; la composición la convierte en
     * tramos ITALIC sobre el cuerpo. No cambia el texto ni la huella.
     */
    val isItalic: Boolean = false,
)

/** Qué es una línea. Solo [BODY] va al texto que se lee; el resto se enseña en la revisión. */
enum class LineRole {
    BODY,

    /** Título de sección (§3.7): da nombre a un segmento y no cuenta como palabra del cuerpo (docs/10 §65b). */
    HEADING,

    /** Nota al pie (§3.8): se separa del flujo y queda accesible (docs/10 §63b). */
    FOOTNOTE,

    /** Bibliografía o referencias (§3.8): se detecta y se ofrece excluirla (docs/10 §64b). */
    BIBLIOGRAPHY,
}

/**
 * El bloque de una línea (fase 11, G598): lo que el formato marca alrededor de un párrafo entero y no de
 * unas palabras. Va por nombre en el código y no se guarda: la forma guardada es el tramo QUOTE.
 */
enum class LineBlock {
    /** Prosa normal. */
    NONE,

    /** Una cita en bloque (`<blockquote>`). */
    QUOTE,
}

/** Cómo se une el final de una línea con la línea de cuerpo que la sigue en el flujo. */
enum class LineBreak {
    /** Nadie lo ha decidido: se compone como fin de párrafo, que es lo que no inventa texto. */
    UNDECIDED,

    /** Fin de párrafo. */
    PARAGRAPH,

    /** Mismo párrafo: el salto de línea se convierte en un espacio. */
    SPACE,

    /** Misma palabra: sin espacio. Lo pone la unión de palabras cortadas por guion (§3.4). */
    NONE,
}
