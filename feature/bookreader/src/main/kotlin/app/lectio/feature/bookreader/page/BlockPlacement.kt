package app.lectio.feature.bookreader.page

/**
 * Cómo se coloca un bloque en el flujo de su capítulo, que es lo que [BlockMetrics] lleva además de sus
 * renglones: el aire de encima, si se pega a lo que le sigue y si empieza página.
 */
internal data class Placement(
    val spaceBefore: Float,
    val keepWithNext: Boolean,
    val breakBefore: Boolean,
)

/**
 * Las marcas de colocación de los bloques de un capítulo (§4 «Corte» y el informe de C1-c), Kotlin puro.
 * Dependen del bloque y de su anterior en el flujo, nunca de la página en que caigan: eso lo decide
 * [PageBreaker], que es quien descarta el aire de arriba de una página.
 *
 * - **Empieza página** solo el primer bloque del capítulo (ajuste 13: las secciones no cortan página).
 * - **Se pega a lo siguiente** un título, de cualquier clase.
 * - **El aire**, en renglones del cuerpo salvo el primero:
 *   - la página de título deja en blanco el 18 % 🟦 de su alto encima del título del capítulo;
 *   - entre el título y un subtítulo, medio renglón 🟦;
 *   - detrás del arranque del capítulo —su título y sus subtítulos—, dos renglones;
 *   - encima de un título de dentro, un renglón 🟦, y medio 🟦 detrás;
 *   - detrás del epígrafe, un renglón 🟦;
 *   - al entrar en una cita y al salir de ella, medio renglón 🟦; entre dos párrafos de la misma cita, nada;
 *   - y entre dos párrafos, nada: los separa la sangría, como en un libro. El cambio de escena trae su hueco
 *     de dos renglones dentro ([ComfortTypography]).
 */
internal object BlockPlacement {
    /** La parte del alto de la página que queda en blanco encima del título de un capítulo 🟦. */
    const val TITLE_PAGE_BLANK: Float = 0.18f

    const val AIR_AFTER_TITLE_LINES: Float = 2f
    const val SUBTITLE_GAP_LINES: Float = 0.5f
    const val INNER_HEADING_GAP_LINES: Float = 1f
    const val AFTER_INNER_HEADING_LINES: Float = 0.5f
    const val AFTER_EPIGRAPH_LINES: Float = 1f
    const val QUOTE_GAP_LINES: Float = 0.5f

    /** La colocación del bloque [index] de [blocks], con renglones de [lineHeightPx] y páginas de [pageHeightPx]. */
    fun of(
        blocks: List<RichBlock>,
        index: Int,
        lineHeightPx: Float,
        pageHeightPx: Float,
    ): Placement {
        val block = blocks[index]
        val space = when {
            index > 0 -> gapLines(blocks[index - 1], block) * lineHeightPx
            block is RichBlock.Heading -> TITLE_PAGE_BLANK * pageHeightPx
            else -> 0f
        }
        return Placement(spaceBefore = space, keepWithNext = block is RichBlock.Heading, breakBefore = index == 0)
    }

    /** El aire entre [previous] y [block], en renglones del cuerpo. */
    fun gapLines(
        previous: RichBlock,
        block: RichBlock,
    ): Float {
        val before = paragraphKindOf(previous)
        val now = paragraphKindOf(block)
        val afterTitle = roleOf(previous) == HeadingRole.TITLE || roleOf(previous) == HeadingRole.SUBTITLE
        return when {
            roleOf(block) == HeadingRole.SUBTITLE -> SUBTITLE_GAP_LINES
            afterTitle -> AIR_AFTER_TITLE_LINES
            roleOf(block) == HeadingRole.INNER -> INNER_HEADING_GAP_LINES
            roleOf(previous) == HeadingRole.INNER -> AFTER_INNER_HEADING_LINES
            before == ParagraphKind.EPIGRAPH && now != ParagraphKind.EPIGRAPH -> AFTER_EPIGRAPH_LINES
            (before == ParagraphKind.QUOTE) != (now == ParagraphKind.QUOTE) -> QUOTE_GAP_LINES
            else -> 0f
        }
    }

    private fun roleOf(block: RichBlock): HeadingRole? = (block as? RichBlock.Heading)?.role

    private fun paragraphKindOf(block: RichBlock): ParagraphKind? = (block as? RichBlock.Paragraph)?.kind
}

/**
 * Dónde empieza una página provisional que lleva [offset] (ajuste 13): en el párrafo del ancla —el último que
 * empieza en él o antes— con los títulos y los cambios de escena que tenga justo delante, que van con él. Sin
 * párrafo antes, en el primer bloque.
 */
internal fun provisionalStartOf(
    blocks: List<RichBlock>,
    offset: Int,
): Int {
    var start = blocks.indexOfLast { it is RichBlock.Paragraph && it.bodyStart <= offset }.coerceAtLeast(0)
    while (start > 0 && blocks[start - 1] !is RichBlock.Paragraph) start--
    return start
}
