package app.lectio.feature.bookreader.page

/**
 * Mide los bloques de un libro y monta sus páginas (§4 «Pereza y caché»): da a cada [PageFlow] las métricas
 * de sus bloques, ya colocados, y convierte una página cortada en una [LaidOutPage] lista para dibujar.
 *
 * Los bloques medidos se guardan en una caché de los [BLOCK_CACHE] 🟦 más recientes: un párrafo que se
 * reparte entre dos páginas se mide una vez, y la página que se acaba de cortar se monta con **las mismas**
 * maquetas con que se cortó. Una página de más atrás se monta midiendo otra vez sus bloques, con el mismo
 * texto, el mismo estilo y el mismo ancho: la maqueta sale igual renglón a renglón, que es lo que hace que
 * guardar solo las fronteras de un capítulo baste (ajuste 13).
 *
 * Las coordenadas de lo que monta son de la pantalla entera: [LaidOutSlice.top] lleva ya el margen de
 * arriba y [LaidOutSlice.left] el de la izquierda y lo que se mete el bloque (una cita, un epígrafe), así
 * que el lienzo no necesita la geometría para dibujar.
 *
 * Sin cerrojo: lo usa solo el hilo del paginador.
 */
internal class PageAssembler(
    private val index: BookIndex,
    private val paragraphs: ParagraphMeasurer,
    private val geometry: ComfortGeometry,
) : FlowSource {
    private val measured = Lru<BlockKey, MeasuredBlock>(BLOCK_CACHE)

    override val pageHeight: Float get() = geometry.pageHeightPx

    override fun blockCount(chapter: Int): Int = index.blocksOf(chapter).size

    override fun metrics(
        chapter: Int,
        block: Int,
    ): BlockMetrics {
        val placement = BlockPlacement.of(index.blocksOf(chapter), block, paragraphs.lineHeightPx, pageHeight)
        return measuredBlock(chapter, block).metrics(placement)
    }

    /** La página en [position] de [flow], montada: cada trozo con su maqueta, su sitio y su mapa al cuerpo. */
    fun layOut(
        flow: PageFlow,
        position: Int,
    ): LaidOutPage {
        val model = flow.pages[position]
        val slices = model.slices.map { slice ->
            val block = measuredBlock(flow.chapter, slice.block)
            LaidOutSlice(
                layout = block.layout,
                firstLine = slice.firstLine,
                lastLine = minOf(slice.lastLine, block.layout.lineCount - 1),
                top = geometry.topPx + slice.top,
                left = geometry.leftPx + block.left,
                decoration = block.decoration,
                offsets = block.offsets,
            )
        }
        return LaidOutPage(
            section = index.sectionAt(flow.chapter, model.startOffset),
            index = if (flow.isReal) model.index else null,
            startOffset = model.startOffset,
            endOffset = model.endOffset,
            slices = slices,
        )
    }

    /** Suelta los bloques medidos. */
    fun release() {
        measured.clear()
    }

    private fun measuredBlock(
        chapter: Int,
        block: Int,
    ): MeasuredBlock = measured.getOrPut(BlockKey(chapter, block)) {
        paragraphs.measure(index.blocksOf(chapter)[block])
    }
}

/** Un bloque del libro: el capítulo (su posición) y su número en el flujo del capítulo. */
internal data class BlockKey(
    val chapter: Int,
    val block: Int,
)

/** Cuántos bloques medidos se guardan 🟦: los de unas cuantas páginas de diálogo, de renglón en renglón. */
internal const val BLOCK_CACHE: Int = 96
