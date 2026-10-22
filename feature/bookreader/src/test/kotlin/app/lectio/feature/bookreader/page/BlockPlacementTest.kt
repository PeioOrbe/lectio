package app.lectio.feature.bookreader.page

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * La colocación de los bloques en el flujo (§4 «Corte»): el blanco de la página de título, los dos renglones
 * de aire detrás del arranque del capítulo, el aire de los títulos de dentro, del epígrafe y de las citas, y
 * que solo el primer bloque empiece página y solo un título se pegue a lo siguiente. Y dónde empieza una
 * página provisional (ajuste 13). Kotlin puro: las filas se cuentan a mano.
 */
class BlockPlacementTest : StringSpec({

    "el aire entre dos bloques, en renglones del cuerpo" {
        listOf(
            Row(TITLE, SUBTITLE, BlockPlacement.SUBTITLE_GAP_LINES),
            Row(SUBTITLE, SUBTITLE, BlockPlacement.SUBTITLE_GAP_LINES),
            Row(TITLE, NORMAL, BlockPlacement.AIR_AFTER_TITLE_LINES),
            Row(SUBTITLE, NORMAL, BlockPlacement.AIR_AFTER_TITLE_LINES),
            Row(TITLE, EPIGRAPH, BlockPlacement.AIR_AFTER_TITLE_LINES),
            Row(SUBTITLE, INNER, BlockPlacement.AIR_AFTER_TITLE_LINES),
            Row(NORMAL, INNER, BlockPlacement.INNER_HEADING_GAP_LINES),
            Row(QUOTE, INNER, BlockPlacement.INNER_HEADING_GAP_LINES),
            Row(INNER, NORMAL, BlockPlacement.AFTER_INNER_HEADING_LINES),
            Row(EPIGRAPH, EPIGRAPH, 0f),
            Row(EPIGRAPH, NORMAL, BlockPlacement.AFTER_EPIGRAPH_LINES),
            Row(NORMAL, QUOTE, BlockPlacement.QUOTE_GAP_LINES),
            Row(QUOTE, NORMAL, BlockPlacement.QUOTE_GAP_LINES),
            Row(QUOTE, QUOTE, 0f),
            Row(NORMAL, NORMAL, 0f),
            Row(NORMAL, SCENE, 0f),
            Row(SCENE, NORMAL, 0f),
        ).forEach { (previous, block, lines) ->
            withClue("$previous → $block") { BlockPlacement.gapLines(previous, block) shouldBe lines }
        }
    }

    "el primer bloque empieza página, y si es el título deja en blanco el 18 % de arriba" {
        val titled = listOf(TITLE, SUBTITLE, NORMAL, NORMAL)
        BlockPlacement.of(titled, 0, LINE, PAGE) shouldBe
            Placement(spaceBefore = 0.18f * PAGE, keepWithNext = true, breakBefore = true)
        BlockPlacement.of(titled, 1, LINE, PAGE) shouldBe
            Placement(spaceBefore = 0.5f * LINE, keepWithNext = true, breakBefore = false)
        BlockPlacement.of(titled, 2, LINE, PAGE) shouldBe
            Placement(spaceBefore = 2f * LINE, keepWithNext = false, breakBefore = false)
        BlockPlacement.of(titled, 3, LINE, PAGE) shouldBe Placement(0f, keepWithNext = false, breakBefore = false)
        // sin título, el capítulo empieza arriba del todo
        BlockPlacement.of(listOf(NORMAL, NORMAL), 0, LINE, PAGE) shouldBe
            Placement(0f, keepWithNext = false, breakBefore = true)
    }

    "una página provisional empieza en el párrafo del ancla, con lo que lleva delante" {
        // título 0 · párrafo 1 [10, 20) · escena 2 · título 3 · párrafo 4 [30, 40) · párrafo 5 [40, 50)
        val blocks = listOf(
            RichBlock.Heading("I", HeadingRole.TITLE, 1, 10),
            para(10, 20),
            RichBlock.SceneBreak(30),
            RichBlock.Heading("II", HeadingRole.INNER, 2, 30),
            para(30, 40),
            para(40, 50),
        )
        provisionalStartOf(blocks, 45) shouldBe 5
        provisionalStartOf(blocks, 40) shouldBe 5
        provisionalStartOf(blocks, 35) shouldBe 2
        provisionalStartOf(blocks, 30) shouldBe 2
        provisionalStartOf(blocks, 25) shouldBe 0
        provisionalStartOf(blocks, 15) shouldBe 0
        provisionalStartOf(blocks, 5) shouldBe 0
        provisionalStartOf(emptyList(), 5) shouldBe 0
    }
}) {
    private data class Row(
        val previous: RichBlock,
        val block: RichBlock,
        val lines: Float,
    )

    private companion object {
        const val LINE = 30f
        const val PAGE = 1_000f

        val TITLE = RichBlock.Heading("Capítulo 1", HeadingRole.TITLE, 1, 0)
        val SUBTITLE = RichBlock.Heading("El puerto", HeadingRole.SUBTITLE, 2, 0)
        val INNER = RichBlock.Heading("II", HeadingRole.INNER, 2, 0)
        val SCENE = RichBlock.SceneBreak(0)
        val NORMAL = para(0, 1)
        val QUOTE = RichBlock.Paragraph(0, 1, ParagraphKind.QUOTE, false, emptyList())
        val EPIGRAPH = RichBlock.Paragraph(0, 1, ParagraphKind.EPIGRAPH, false, emptyList())

        fun para(
            start: Int,
            end: Int,
        ) = RichBlock.Paragraph(start, end, ParagraphKind.NORMAL, true, emptyList())
    }
}
