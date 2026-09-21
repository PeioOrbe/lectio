package app.lectio.feature.reader.paged

import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import app.lectio.core.model.GuideLevel
import app.lectio.domain.AnchorTrace
import app.lectio.domain.ReadingMaterial
import app.lectio.domain.groupTiming
import app.lectio.domain.naturalParams
import app.lectio.domain.orpConfig
import app.lectio.domain.timingMode
import app.lectio.engine.chunking.LineZoner
import app.lectio.engine.orp.OrpResolver
import app.lectio.engine.rsvp.Grouping
import app.lectio.engine.rsvp.ItemKind
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.tokenizer.Token
import app.lectio.feature.reader.block.PagedBlock
import app.lectio.feature.reader.block.ZoneGeometry
import app.lectio.feature.reader.block.groupCoreIndex
import app.lectio.feature.reader.block.groupDisplay

/**
 * Mide el texto como página antes de empezar (docs/02 §5), para el modo 5 (docs/07 §2.3): lo
 * maqueta a la anchura de la columna, lo parte en páginas, parte cada renglón en zonas (docs/04
 * §4.4) y calcula dónde queda cada zona y su punto de fijación. Corre fuera del hilo de interfaz;
 * durante la presentación no se mide nada.
 *
 * Tres decisiones que la especificación no fijaba:
 * - **El ancho con que se parte cada renglón es el de la columna**, no el del texto de ese renglón.
 *   docs/04 §4.4 dice `anchoLinea / k`; con el del texto, el último renglón corto de un párrafo se
 *   partiría en tres zonas de una palabra.
 * - **El ancla de cada zona la pone el mismo resolutor que la del modo 4**, con la frase de su primer
 *   token, y no la estrategia suelta de `LineZoner`: así la estrategia A/B, que alterna por frase,
 *   también vale aquí, y las dos disposiciones anclan igual.
 * - **El ancho de un tramo dentro de un renglón se lee de la maquetación**, que aquí ya existe: no
 *   hace falta sumar palabras como en el modo 4.
 */
class PageCompiler(
    private val measurer: TextMeasurer,
    private val style: TextStyle,
    private val geometry: PageGeometry,
) {
    fun compile(material: ReadingMaterial): PagedBlock {
        val text = material.content
        val tokens = material.tokens
        val snapshot = material.snapshot
        val column = Constraints(maxWidth = geometry.columnWidth.toInt())
        val layout = measurer.measure(text, style, constraints = column)
        val paged = PagedLayout(layout, geometry.pageHeight)
        val lines = paged.tokenLines(tokens)
        val widths = FloatArray(lines.size) { geometry.columnWidth }
        // dentro de un renglón, el ancho de un tramo se lee de la maquetación
        val widthOf: (Int, Int) -> Float = { s, e ->
            visualRight(material, layout, e - 1) - visualLeft(material, layout, s)
        }
        val zoner = LineZoner(strategy = null, widthOf = widthOf)
        val zones = zoner.zonesOf(text, tokens, lines, widths, snapshot.fixationsPerLine)

        val grouping = Grouping(zones.map { it.range }, snapshot.groupTiming(), text)
        val items = RsvpItems.layoutGroups(tokens, snapshot.timingMode(), snapshot.naturalParams(), grouping)
        val resolver = OrpResolver(snapshot.orpConfig(), material.sentenceCount)
        val geometryOfZones = ZoneGeometry(items.size)
        val coreIndex = IntArray(items.size) { OrpResolver.CENTERED }
        val strategy = arrayOfNulls<String>(items.size)
        for (i in 0 until items.size) {
            if (items.kinds[i] == ItemKind.SENTENCE_PAUSE || items.kinds[i] == ItemKind.PARAGRAPH_PAUSE) {
                geometryOfZones.holdPrevious(i)
                continue
            }
            val range = items.tokenIndex[i] until items.tokenEnd[i]
            val core = anchorOf(material, resolver, items, i)
            coreIndex[i] = core
            val anchored = core != OrpResolver.CENTERED
            if (anchored) strategy[i] = resolver.strategyIdFor(material.sentenceIndices[range.first])
            place(material, layout, paged, range, core, geometryOfZones, i)
        }

        return PagedBlock(
            items = items,
            paged = paged,
            geometry = geometry,
            guide = GuideLevel.of(snapshot.guideLevel),
            zones = geometryOfZones,
            anchors = AnchorTrace(coreIndex, strategy, BooleanArray(items.size)),
        )
    }

    /** La letra ancla de la zona dentro de su texto sin signos de apertura; `CENTERED` sin ORP o en un signo suelto. */
    private fun anchorOf(
        material: ReadingMaterial,
        resolver: OrpResolver,
        items: RsvpItems,
        i: Int,
    ): Int {
        if (items.kinds[i] == ItemKind.SYMBOL) return OrpResolver.CENTERED
        val range = items.tokenIndex[i] until items.tokenEnd[i]
        return groupCoreIndex(material, resolver, range.first, groupDisplay(material.content, material.tokens, range))
    }

    /** Página, rectángulo y punto de fijación de la zona `range`, en el ítem [i]. */
    @Suppress("LongParameterList") // lo que hace falta para situar una zona, sin estado propio
    private fun place(
        material: ReadingMaterial,
        layout: TextLayoutResult,
        paged: PagedLayout,
        range: IntRange,
        core: Int,
        out: ZoneGeometry,
        i: Int,
    ) {
        val first = material.tokens[range.first]
        val line = layout.getLineForOffset(first.start)
        out.page[i] = paged.pageOfLine(line)
        out.left[i] = visualLeft(material, layout, range.first)
        out.right[i] = visualRight(material, layout, range.last)
        out.top[i] = layout.getLineTop(line)
        out.bottom[i] = layout.getLineBottom(line)
        out.pointY[i] = layout.getLineBaseline(line)
        out.pointX[i] = if (core == OrpResolver.CENTERED) {
            (out.left[i] + out.right[i]) / 2f
        } else {
            val box = layout.getBoundingBox(offsetOfCore(material, range, core))
            (box.left + box.right) / 2f
        }
    }

    /**
     * El offset en el texto de la letra [core] del texto de la zona sin sus signos de apertura, que
     * es como la cuentan las estrategias de ORP: los tokens con sus signos, separados por un espacio.
     * Si cae en un signo, se lleva a la letra más cercana de su palabra.
     */
    private fun offsetOfCore(
        material: ReadingMaterial,
        range: IntRange,
        core: Int,
    ): Int {
        var pos = 0
        var first = true
        var last = material.tokens[range.first]
        for (t in range) {
            val token = material.tokens[t]
            if (token.kind == Token.Kind.PARAGRAPH_BREAK) continue
            val start = pos + if (first) 0 else token.leadingPunct.length
            val end = start + token.length
            if (core < end) return token.start + (core - start).coerceIn(0, token.length - 1)
            pos = end + token.trailingPunct.length + 1
            first = false
            last = token
        }
        return last.end - 1
    }

    /** Donde empieza a verse el token [t]: sus signos de apertura, si están pegados a él en el texto. */
    private fun visualLeft(
        material: ReadingMaterial,
        layout: TextLayoutResult,
        t: Int,
    ): Float {
        val token = material.tokens[t]
        val lead = token.leadingPunct.length
        val glued = lead > 0 &&
            token.start >= lead &&
            material.content.regionMatches(token.start - lead, token.leadingPunct, 0, lead)
        return layout.getBoundingBox(if (glued) token.start - lead else token.start).left
    }

    /** Donde acaba de verse el token [t]: sus signos de cierre, si están pegados a él en el texto. */
    private fun visualRight(
        material: ReadingMaterial,
        layout: TextLayoutResult,
        t: Int,
    ): Float {
        val token = material.tokens[t]
        val trail = token.trailingPunct.length
        val glued = trail > 0 &&
            token.end + trail <= material.content.length &&
            material.content.regionMatches(token.end, token.trailingPunct, 0, trail)
        return layout.getBoundingBox((if (glued) token.end + trail else token.end) - 1).right
    }
}
