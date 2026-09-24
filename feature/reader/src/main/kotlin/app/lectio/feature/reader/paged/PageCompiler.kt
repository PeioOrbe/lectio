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
        val paged = PagedLayout(layout, geometry.pageHeight, geometry.columns)
        val lines = paged.tokenLines(tokens)
        val widths = FloatArray(lines.size) { geometry.columnWidth }
        // dentro de un renglón, el ancho de un tramo se lee de la maquetación
        val widthOf: (Int, Int) -> Float = { s, e ->
            val line = layout.getLineForOffset(tokens[s].start)
            visualRight(material, layout, e - 1, line) - visualLeft(material, layout, s, line)
        }
        val zoner = LineZoner(strategy = null, widthOf = widthOf)
        val zones = zoner.zonesOf(text, tokens, lines, widths, snapshot.fixationsPerLine)

        val grouping = Grouping(zones.map { it.range }, snapshot.groupTiming(), text)
        val items = RsvpItems.layoutGroups(tokens, snapshot.timingMode(), snapshot.naturalParams(), grouping)
        val resolver = OrpResolver(snapshot.orpConfig(), material.sentenceCount)
        val guide = GuideLevel.of(snapshot.guideLevel)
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
            // lo que se registra es el ancla que se marcó: en los niveles de guía que no dibujan punto,
            // ninguna (lo encontró la revisión de la fase 4); el ancla sigue sirviendo para situar el punto
            if (core != OrpResolver.CENTERED && guide.showsFixationPoint) {
                coreIndex[i] = core
                strategy[i] = resolver.strategyIdFor(material.sentenceIndices[range.first])
            }
            place(material, layout, paged, range, core, geometryOfZones, i)
        }

        return PagedBlock(
            items = items,
            paged = paged,
            geometry = geometry,
            guide = guide,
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
        out.left[i] = visualLeft(material, layout, range.first, line)
        // nunca invertida, pase lo que pase con la maquetación: `coerceIn` lanza con un rango vacío
        out.right[i] = maxOf(out.left[i], visualRight(material, layout, range.last, line))
        out.top[i] = layout.getLineTop(line)
        out.bottom[i] = layout.getLineBottom(line)
        out.pointY[i] = layout.getLineBaseline(line)
        out.pointX[i] = if (core == OrpResolver.CENTERED) {
            (out.left[i] + out.right[i]) / 2f
        } else {
            val box = layout.getBoundingBox(offsetOfCore(material.tokens, range, core))
            // si la letra quedó en el renglón siguiente (una palabra partida), el punto se queda en este
            ((box.left + box.right) / 2f).coerceIn(out.left[i], out.right[i])
        }
    }

    /**
     * Donde empieza a verse el token [t] **en el renglón [line]**: sus signos de apertura, si están
     * pegados a él en el texto y en el mismo renglón. La maquetación puede cortar tras una raya
     * —«hablaba—dijo»— y dejarla al final del renglón anterior: su caja está entonces casi en el
     * borde derecho del otro, y la zona salía invertida. Lo encontró la revisión de E, con una
     * excepción al compilar si el ORP estaba activado.
     */
    private fun visualLeft(
        material: ReadingMaterial,
        layout: TextLayoutResult,
        t: Int,
        line: Int,
    ): Float {
        val token = material.tokens[t]
        val lead = token.leadingPunct.length
        val glued = lead > 0 &&
            token.start >= lead &&
            material.content.regionMatches(token.start - lead, token.leadingPunct, 0, lead) &&
            layout.getLineForOffset(token.start - lead) == line
        return layout.getBoundingBox(if (glued) token.start - lead else token.start).left
    }

    /**
     * Donde acaba de verse el token [t] **en el renglón [line]**: sus signos de cierre, si están pegados
     * a él en el texto. La maquetación puede partir una palabra entre dos renglones aunque el
     * tokenizador la deje entera —«teórico-práctico» tras el guion, una dirección más ancha que la
     * columna—, y entonces su final está en el renglón siguiente: la zona acaba en el borde de este.
     * Sin esto el rectángulo salía invertido y el agrupador medía anchos negativos (revisión de la fase 4).
     */
    private fun visualRight(
        material: ReadingMaterial,
        layout: TextLayoutResult,
        t: Int,
        line: Int,
    ): Float {
        val token = material.tokens[t]
        val trail = token.trailingPunct.length
        val glued = trail > 0 &&
            token.end + trail <= material.content.length &&
            material.content.regionMatches(token.end, token.trailingPunct, 0, trail)
        val last = (if (glued) token.end + trail else token.end) - 1
        return if (layout.getLineForOffset(last) ==
            line
        ) {
            layout.getBoundingBox(last).right
        } else {
            layout.getLineRight(line)
        }
    }
}

/**
 * El offset en el texto de la letra [core] del texto de la zona sin sus signos de apertura, que es
 * como la cuentan las estrategias de ORP: los tokens con sus signos, separados por un espacio. Las
 * estrategias cuentan sobre esa cadena tal cual, así que el ancla puede caer en un signo o en un
 * espacio: se lleva a la letra más cercana del mismo lado. Un signo de cierre o el espacio que sigue
 * van a la última letra de la palabra **anterior**; un signo de apertura —«¿», «(», la raya—, a la
 * primera de la **siguiente**, que es la suya (revisiones de D y de E).
 */
internal fun offsetOfCore(
    tokens: List<Token>,
    range: IntRange,
    core: Int,
): Int {
    var pos = 0
    var previous: Token? = null
    var found = -1
    // al compilar, no por fotograma: la secuencia no cuesta nada que se note
    for (token in range.asSequence().map { tokens[it] }.filter { it.kind != Token.Kind.PARAGRAPH_BREAK }) {
        val start = pos + if (previous == null) 0 else token.leadingPunct.length
        val gap = previous
        val end = start + token.length
        found = when {
            // `pos` es donde empiezan los signos de apertura de este token: antes, los de cierre del
            // anterior y el espacio
            core < pos && gap != null -> gap.end - 1
            core < end -> token.start + (core - start).coerceIn(0, token.length - 1)
            else -> -1
        }
        if (found >= 0) break
        pos = end + token.trailingPunct.length + 1
        previous = token
    }
    return if (found >= 0) found else (previous ?: tokens[range.first]).end - 1
}
