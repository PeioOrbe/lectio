package app.lectio.feature.bookreader.page

import android.content.Context
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/**
 * El medidor de la página rica (§4 «Medida»): sin caché propia —la de las páginas y los bloques es del
 * paginador—, con la densidad de la pantalla y **sin la escala de letra del sistema**, porque el tamaño del
 * lector cómodo es el suyo, el de «Aa», y es el que se congela (regla 6). Un `TextMeasurer` no se comparte
 * entre hilos: el que da esto se usa en un solo hilo ([BookPaginator]).
 */
internal fun comfortTextMeasurer(
    context: Context,
    density: Float,
): TextMeasurer = TextMeasurer(
    createFontFamilyResolver(context),
    Density(density, fontScale = 1f),
    LayoutDirection.Ltr,
    cacheSize = 0,
)

/**
 * Mide los bloques de la página rica (G602): cada uno con su estilo ([ComfortTypography]), en el ancho de su
 * caja dentro de la columna. Lo que devuelve lleva el `TextLayoutResult` **que se dibuja**: las métricas con
 * que [PageBreaker] corta salen de él, así que paginar y pintar cortan igual por construcción.
 *
 * No es seguro entre hilos, como el `TextMeasurer` que usa: lo llama solo el hilo del paginador.
 */
internal class ParagraphMeasurer(
    private val measurer: TextMeasurer,
    private val body: String,
    private val typography: ComfortTypography,
    private val columnPx: Float,
    private val density: Float,
) {
    /** Cuántos bloques ha medido: lo que los tests miran para saber que pasar página no mide nada. */
    @Volatile
    var measured: Int = 0
        private set

    /** El alto de un renglón del cuerpo: la unidad del aire entre bloques ([BlockPlacement]). */
    val lineHeightPx: Float get() = typography.lineHeightPx(density)

    fun measure(block: RichBlock): MeasuredBlock {
        val box = typography.boxOf(block, columnPx, density)
        val layout = measurer.measure(
            text = typography.textOf(block, body),
            style = typography.styleOf(block),
            constraints = Constraints.fixedWidth(box.width.toInt().coerceAtLeast(1)),
        )
        measured++
        return when (block) {
            is RichBlock.Paragraph -> MeasuredBlock(layout, box.left, OffsetMap.startingAt(block.bodyStart), null, true)
            is RichBlock.Heading -> MeasuredBlock(layout, box.left, pinnedTo(block.bodyOffset), null, false)
            is RichBlock.SceneBreak ->
                MeasuredBlock(layout, box.left, pinnedTo(block.bodyOffset), Decoration.SCENE_BREAK, false)
        }
    }
}

/**
 * Un bloque medido: su maqueta, cuánto se mete por la izquierda dentro de la columna ([left]), cómo pasan sus
 * offsets al cuerpo y su adorno. [isText] solo en un párrafo: sus renglones son del cuerpo.
 */
internal class MeasuredBlock(
    val layout: TextLayoutResult,
    val left: Float,
    val offsets: OffsetMap,
    val decoration: Decoration?,
    val isText: Boolean,
) {
    /**
     * Lo que [PageBreaker] necesita de él, colocado con [placement]: los techos y los suelos de sus renglones
     * tal como los da su maqueta y el offset del cuerpo donde empieza cada uno —en un título o un cambio de
     * escena, que no están en el cuerpo, el de su sitio—.
     */
    fun metrics(placement: Placement): BlockMetrics {
        val lines = layout.lineCount
        return BlockMetrics(
            lineTops = FloatArray(lines) { layout.getLineTop(it) },
            lineBottoms = FloatArray(lines) { layout.getLineBottom(it) },
            lineStarts = IntArray(lines) { offsets.toBody(layout.getLineStart(it)) },
            spaceBefore = placement.spaceBefore,
            keepWithNext = placement.keepWithNext,
            breakBefore = placement.breakBefore,
            isText = isText,
        )
    }
}

/**
 * El mapa de un bloque que no está en el cuerpo —un título, un cambio de escena—: todos sus offsets son el de
 * su sitio, [bodyOffset], y ningún tramo del cuerpo cae dentro de él (un subrayado o un acierto de búsqueda
 * no lo pintan).
 */
internal fun pinnedTo(bodyOffset: Int): OffsetMap = OffsetMap(toBody = { bodyOffset }, toLayout = { 0 })
