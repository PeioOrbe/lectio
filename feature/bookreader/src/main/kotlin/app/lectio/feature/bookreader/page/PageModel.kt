package app.lectio.feature.bookreader.page

import androidx.compose.ui.text.TextLayoutResult
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.StyleKind
import app.lectio.core.model.TextStyles
import kotlinx.coroutines.flow.StateFlow

// Los tipos de la página rica del lector cómodo (fase 11, capa C; G602 y el ajuste 13 del diseño). Todo lo
// que no es la maqueta de Compose es Kotlin puro: los bloques del cuerpo ([RichBlocks]), las secciones de
// cálculo ([Sections]) y el corte en páginas ([PageBreaker]) se prueban en la JVM. Lo único de Compose es
// el `TextLayoutResult` de [LaidOutSlice], que es lo que se mide y se dibuja: el mismo, para que paginar y
// pintar corten igual por construcción.
//
// Los offsets son siempre de carácter sobre el **cuerpo entero** del texto (`texts/{id}.txt`), como los de
// [TextStyles]; los de una maqueta pasan al cuerpo por su [OffsetMap].

/**
 * Un capítulo del libro tal como lo pagina la página rica: su posición en el libro ([index], desde 0), el
 * segmento CHAPTER que lo nombra —null en un texto sin capítulos, que es un solo capítulo `[0, longitud)`—,
 * su etiqueta y su tramo del cuerpo, `[bodyStart, bodyEnd)`. Es lo único que empieza página (ajuste 13).
 */
data class ChapterRange(
    val index: Int,
    val segmentId: String?,
    val label: String,
    val bodyStart: Int,
    val bodyEnd: Int,
)

/** Un trozo: dónde empieza en el cuerpo y cuántas palabras tiene (su `wordCount`). Ningún trozo cruza un capítulo. */
data class ChunkRange(
    val bodyStart: Int,
    val words: Int,
)

/** Lo que la maqueta necesita del libro, y nada más: ningún identificador de la base. */
data class BookLayoutInput(
    val body: String,
    val styles: TextStyles,
    val chapters: List<ChapterRange>,
    val chunks: List<ChunkRange>,
    /** El idioma del texto, como lo guarda el texto (`es`, `en`…): parte las palabras con guion (G604). */
    val language: String,
)

/**
 * La pantalla sobre la que se maqueta y los ajustes con que se hace: lo que, si cambia, obliga a repaginar
 * (el tema no: el color va al dibujar).
 */
data class LayoutSpec(
    val widthPx: Int,
    val heightPx: Int,
    val density: Float,
    /** Lo que ocupa arriba el recorte de la cámara, que la página no pisa. */
    val cutoutTopPx: Int,
    val cutoutBottomPx: Int,
    val comfort: ComfortPreferences,
    /** `screenWidthDp ≥ 700` 🟦 (G618): la clase de ancho que cambia los márgenes de arriba y abajo. */
    val tablet: Boolean,
)

/**
 * Dónde va el texto en la página, ya resuelto para un [LayoutSpec] (G618). Esta es la forma; el cálculo
 * es de la capa C2.
 */
data class ComfortGeometry(
    /** El ancho del renglón: el de la pantalla menos los márgenes, con el tope de unos 65 caracteres. */
    val columnPx: Float,
    /** Dónde empieza el renglón por la izquierda. */
    val leftPx: Float,
    /** El margen de arriba, con el recorte de la cámara dentro. */
    val topPx: Float,
    /** El margen de abajo, con el recorte dentro. */
    val bottomPx: Float,
    /** El alto que queda para el texto: lo que reparte [PageBreaker]. */
    val pageHeightPx: Float,
    /** El margen lateral resuelto, en dp: el que congela `asComfort` (G588), no el del ajuste. */
    val marginDp: Int,
)

/**
 * Una sección de cálculo (ajuste 13, que sustituye a G625): el tramo de un capítulo que se mide de una
 * vez. **No empieza página**: el corte fluye por el capítulo entero y la sección solo acota cuánto se mide
 * seguido. [index] es su posición dentro del capítulo [chapter], desde 0.
 */
data class SectionKey(
    val chapter: Int,
    val index: Int,
)

/** Una sección con su tramo del cuerpo, `[bodyStart, bodyEnd)`; empieza en el principio de un párrafo. */
data class SectionRange(
    val key: SectionKey,
    val bodyStart: Int,
    val bodyEnd: Int,
)

/**
 * Lo que [PageBreaker] necesita de un bloque ya medido, en el orden del flujo: la altura de cada renglón en
 * las coordenadas de su maqueta ([lineTops] y [lineBottoms], las de `getLineTop` y `getLineBottom`), el
 * offset del cuerpo donde empieza cada uno ([lineStarts]) y cómo se coloca.
 *
 * - [spaceBefore]: el aire de encima del bloque. Se descarta cuando el bloque cae arriba de una página, salvo
 *   si la empieza a propósito ([breakBefore]): ese blanco es el de la página de título.
 * - [keepWithNext]: un título, que no se queda al pie de una página sin los primeros renglones de lo que le
 *   sigue.
 * - [breakBefore]: empieza página; solo lo lleva lo que abre un capítulo.
 * - [isText]: renglones del cuerpo, que dan el offset de la página y a los que se aplican las viudas y las
 *   huérfanas. Un título no está en el cuerpo ([RichBlock.Heading]): sus renglones llevan el offset donde va.
 *
 * Las tres listas tienen el mismo largo. No es una `data class` porque lleva arrays.
 */
@Suppress("LongParameterList") // los tres arrays de renglones y las cuatro marcas del bloque, cada uno con su nombre
class BlockMetrics(
    val lineTops: FloatArray,
    val lineBottoms: FloatArray,
    val lineStarts: IntArray,
    val spaceBefore: Float,
    val keepWithNext: Boolean,
    val breakBefore: Boolean,
    val isText: Boolean,
) {
    init {
        require(lineTops.size == lineBottoms.size && lineTops.size == lineStarts.size) {
            "renglones descuadrados: ${lineTops.size} techos, ${lineBottoms.size} suelos y ${lineStarts.size} offsets"
        }
    }

    val lineCount: Int get() = lineStarts.size

    /** El alto de los renglones [first] a [last], los dos incluidos: del techo del primero al suelo del último. */
    fun heightOf(
        first: Int,
        last: Int,
    ): Float = lineBottoms[last] - lineTops[first]

    /** Cuántos renglones seguidos, desde [from], caben en [available]; 0 si ni el primero. */
    fun linesWithin(
        from: Int,
        available: Float,
    ): Int {
        var count = 0
        while (from + count < lineCount && heightOf(from, from + count) <= available + FIT_TOLERANCE_PX) count++
        return count
    }
}

/** Lo que se perdona al encajar renglones: el error de sumar alturas en coma flotante, no un píxel de verdad. */
internal const val FIT_TOLERANCE_PX = 0.01f

/**
 * Los renglones [firstLine] a [lastLine], incluidos, del bloque [block] —su posición en el flujo del
 * capítulo, desde el primero que se dio a [PageBreaker]— colocados en una página con el techo del primero a
 * [top] píxeles de su borde de arriba.
 */
data class PageSlice(
    val block: Int,
    val firstLine: Int,
    val lastLine: Int,
    val top: Float,
)

/**
 * Una página cortada, sin maqueta: lo que se guarda de un capítulo ya calculado (ajuste 13). [index] es su
 * posición en el capítulo, desde 0; [startOffset] es el offset del cuerpo de su primer renglón de texto —el
 * del primer renglón que lleve, si no tiene ninguno— y [endOffset] es el [startOffset] de la siguiente, o el
 * final del flujo en la última. Las páginas de un capítulo son contiguas: ninguna palabra queda entre dos.
 */
data class PageModel(
    val index: Int,
    val startOffset: Int,
    val endOffset: Int,
    val slices: List<PageSlice>,
)

/**
 * Cómo pasan los offsets de una maqueta a los del cuerpo y al revés: la costura de los guiones (G637 y el
 * ajuste 5). Hoy el texto maquetado es la subcadena **exacta** del cuerpo, así que es la identidad, o la
 * identidad desplazada al principio del párrafo ([startingAt]); si los guiones del sistema cortan mal en
 * español y entran guiones blandos (D5), solo cambia quién construye el mapa, no quien lo usa: la selección,
 * los subrayados, la búsqueda y el toque pasan siempre por aquí.
 */
class OffsetMap(
    /** De un offset de la maqueta al del cuerpo. */
    val toBody: (Int) -> Int,
    /** De un offset del cuerpo al de la maqueta. */
    val toLayout: (Int) -> Int,
) {
    companion object {
        /** La maqueta y el cuerpo cuentan igual. */
        val IDENTITY: OffsetMap = OffsetMap(toBody = { it }, toLayout = { it })

        /** Una maqueta que es exactamente el cuerpo desde [bodyStart]: su offset 0 es el [bodyStart] del cuerpo. */
        fun startingAt(bodyStart: Int): OffsetMap = OffsetMap(
            toBody = { it + bodyStart },
            toLayout = { it - bodyStart },
        )
    }
}

/** Lo que se dibuja en un trozo de página sin texto. */
enum class Decoration {
    /** Tres puntos centrados, dibujados y no un glifo. */
    SCENE_BREAK,
}

/**
 * Un trozo de página maquetado: los renglones [firstLine] a [lastLine] de [layout], dibujados con su techo a
 * [top] píxeles del borde de arriba de la página y con su borde izquierdo en [left]. Un cambio de escena lleva
 * [decoration]: el paginador le da una maqueta en blanco que solo marca su franja, y el lienzo dibuja ahí sus
 * puntos y nunca su texto. [offsets] lleva los de [layout] al cuerpo y vuelve.
 *
 * El [layout] es **el mismo** que se midió para cortar (G602): paginar y dibujar no pueden discrepar.
 */
@Suppress("LongParameterList") // la maqueta, sus renglones, su sitio en la página, el adorno y el mapa al cuerpo
class LaidOutSlice(
    val layout: TextLayoutResult?,
    val firstLine: Int,
    val lastLine: Int,
    val top: Float,
    val left: Float,
    val decoration: Decoration?,
    val offsets: OffsetMap,
)

/**
 * Una página lista para dibujar. Empieza en la sección [section] —la de su [startOffset]; puede acabar en la
 * siguiente, porque las secciones no cortan página (ajuste 13)— y [index] es su posición en el capítulo
 * `section.chapter`, desde 0: lo que dice «Página X de Y» (G607).
 *
 * **[index] es null en una página provisional** (ajuste 13): la que se enseña cuando se aterriza más allá de
 * lo que el capítulo lleva calculado, que empieza en el párrafo del ancla. Su número no se sabe hasta que las
 * fronteras llegan a ella, y entonces se cambia una vez por la de verdad que contiene la misma palabra.
 */
class LaidOutPage(
    val section: SectionKey,
    val index: Int?,
    val startOffset: Int,
    val endOffset: Int,
    val slices: List<LaidOutSlice>,
) {
    val provisional: Boolean get() = index == null
}

/**
 * Las páginas maquetadas que **empiezan** en una sección: la unidad de la caché de maquetas (§4 «Pereza y
 * caché»). La última puede acabar en la sección siguiente.
 */
class PaginatedSection(
    val range: SectionRange,
    val pages: List<LaidOutPage>,
)

/**
 * Las páginas de un libro para unas medidas y unos ajustes dados (ajuste 13). Corta el capítulo de cada
 * página **desde su principio**, en segundo plano y guardando solo las fronteras; maqueta a demanda la que se
 * pide y sus vecinas. Un cambio de «Aa» o de pantalla es otra fuente: esta no se repagina.
 */
interface PageSource {
    val geometry: ComfortGeometry

    /** Las secciones de cálculo de todo el libro, en el orden del cuerpo. */
    val sections: List<SectionRange>

    /**
     * La página que contiene [bodyOffset]. Si las fronteras de su capítulo ya llegan hasta él, la de verdad;
     * si no, una provisional ([LaidOutPage.provisional]) que empieza en el párrafo de [bodyOffset].
     *
     * Para ir a la página de una **palabra** —el marcador, el regreso del RSVP, la primera de la página que se
     * veía antes de repaginar— se pide con `BodyWordMap.landingOffsetOf(palabra)`, el último carácter de su
     * núcleo, y no con `startOffsetOf`: una palabra partida entre dos páginas empieza en la anterior y es de la
     * siguiente.
     */
    suspend fun pageAt(bodyOffset: Int): LaidOutPage

    /** La que sigue a [page] —tras la última de un capítulo, la primera del siguiente—, o null tras la última. */
    suspend fun next(page: LaidOutPage): LaidOutPage?

    /** La que precede a [page], o null antes de la primera del libro. */
    suspend fun previous(page: LaidOutPage): LaidOutPage?

    /**
     * Cuántas páginas tiene cada capítulo, por su [ChapterRange.index]: **solo** los que ya están cortados
     * enteros (G607). Mientras no está, «Página X de Y» no sale.
     */
    val chapterPageCounts: StateFlow<Map<Int, Int>>

    /**
     * Hasta dónde llegan las fronteras ya calculadas de cada capítulo: el [PageModel.endOffset] de su última
     * página cortada. Una provisional que empieza antes ya tiene su página de verdad, y se pide otra vez.
     */
    val paginatedUpTo: StateFlow<Map<Int, Int>>

    /** Suelta lo calculado y para el trabajo en segundo plano; después no se usa. */
    fun close()
}

/**
 * Un bloque del cuerpo de un capítulo, en el orden en que se lee ([RichBlocks]): un título, un cambio de
 * escena o un párrafo. [bodyOffset] es dónde va en el cuerpo.
 */
sealed interface RichBlock {
    val bodyOffset: Int

    /**
     * Un título. No está en el cuerpo (docs/10 §65b): [bodyOffset] es el principio del párrafo al que da nombre.
     * [level] es el de los estilos, 1 el más alto.
     */
    data class Heading(
        val text: String,
        val role: HeadingRole,
        val level: Int,
        override val bodyOffset: Int,
    ) : RichBlock

    /** Un cambio de escena: un hueco de dos renglones con su adorno, sin texto, delante del párrafo de [bodyOffset]. */
    data class SceneBreak(override val bodyOffset: Int) : RichBlock

    /**
     * Un párrafo: la subcadena **exacta** `body.substring(bodyStart, bodyEnd)`, sin saltos de línea y sin
     * blancos en los extremos. [spans] son su cursiva y su negrita, recortadas a él y en offsets locales.
     */
    data class Paragraph(
        val bodyStart: Int,
        val bodyEnd: Int,
        val kind: ParagraphKind,
        /** Sangría de 1,5 em en el primer renglón: no detrás de un título, una escena o una cita. */
        val indentFirstLine: Boolean,
        val spans: List<LocalSpan>,
    ) : RichBlock {
        override val bodyOffset: Int get() = bodyStart
    }
}

/** Qué título es: el del capítulo, los que lo acompañan en su arranque (en cursiva) o uno de dentro. */
enum class HeadingRole {
    TITLE,
    SUBTITLE,
    INNER,
}

/** Qué párrafo es: uno normal, una cita en bloque o el epígrafe que va justo detrás del título. */
enum class ParagraphKind {
    NORMAL,
    QUOTE,
    EPIGRAPH,
}

/** Una cursiva o una negrita dentro de un párrafo, `[start, end)` desde su primer carácter. */
data class LocalSpan(
    val kind: StyleKind,
    val start: Int,
    val end: Int,
)
