package app.lectio.feature.reader.block

import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import app.lectio.domain.ReadingMaterial
import app.lectio.domain.chunkTiming
import app.lectio.domain.naturalParams
import app.lectio.domain.orpConfig
import app.lectio.domain.timingMode
import app.lectio.engine.chunking.ChunkConfig
import app.lectio.engine.chunking.Chunker
import app.lectio.engine.chunking.charsIn
import app.lectio.engine.orp.AnchorPlacement
import app.lectio.engine.orp.OrpResolver
import app.lectio.engine.orp.Proportional
import app.lectio.engine.rsvp.Grouping
import app.lectio.engine.rsvp.ItemKind
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.tokenizer.SpanishSyllables
import app.lectio.engine.tokenizer.Token

/**
 * Mide todo el texto antes de empezar (docs/04 §3.2, docs/02 §5): qué palabras no caben y por
 * dónde partirlas, el desplazamiento de cada ítem para que su letra ancla caiga sobre el ancla,
 * y el `TextLayoutResult` que se dibujará. Corre en `Dispatchers.Default`; durante la
 * presentación no se mide nada.
 */
class BlockCompiler(
    private val measurer: TextMeasurer,
    private val style: TextStyle,
    /** Geometría en px: márgenes izquierdo y derecho del área de texto y la x del ancla. */
    private val leftPx: Float,
    private val rightPx: Float,
    private val anchorXPx: Float,
) {
    fun compile(material: ReadingMaterial): CompiledBlock {
        val text = material.content
        val tokens = material.tokens
        val snapshot = material.snapshot
        val resolver = OrpResolver(snapshot.orpConfig(), material.sentenceCount)
        val splits: (Int) -> IntArray? = { t -> splitsFor(material, resolver, t) }
        val timing = snapshot.chunkTiming()
        val items = if (timing == null) {
            RsvpItems.layout(tokens, snapshot.timingMode(), snapshot.naturalParams(), splits)
        } else {
            // modo 4: primero medir para agrupar, luego disponer los grupos (docs/04 §4.2)
            val grouping = Grouping(groupsOf(material), timing) { tokens.charsIn(text, it) }
            RsvpItems.layoutGroups(tokens, snapshot.timingMode(), snapshot.naturalParams(), grouping, splits)
        }
        val n = items.size
        val display = Array(n) { i -> displayOf(text, tokens, items, i) }
        val layouts = Array(n) { i -> measure(display[i]) }
        val placements = Placements(n)
        for (i in 0 until n) {
            placements.set(i, anchorOf(material, items, resolver, i, display[i]), layouts[i])
        }
        return CompiledBlock(
            items = items,
            display = display,
            layouts = layouts,
            anchorDisplayIndex = placements.displayIndex,
            anchorCoreIndex = placements.coreIndex,
            anchorStrategyId = placements.strategyId,
            offsetPx = placements.offset,
            anchorRelaxed = placements.relaxed,
            anchorGlyphLeftPx = placements.glyphLeft,
            anchorGlyphRightPx = placements.glyphRight,
        )
    }

    /** Dónde cae el ancla de un ítem: en el núcleo entero (lo que se audita) y en la cadena que se pinta. */
    private class ItemAnchor(
        val coreIndex: Int,
        val displayIndex: Int,
        val strategyId: String?,
    ) {
        companion object {
            val CENTERED = ItemAnchor(coreIndex = -1, displayIndex = -1, strategyId = null)
        }
    }

    private fun anchorOf(
        material: ReadingMaterial,
        items: RsvpItems,
        resolver: OrpResolver,
        i: Int,
        display: String,
    ): ItemAnchor {
        val kind = items.kinds[i]
        if (kind == ItemKind.GROUP) return groupAnchorOf(material, items, resolver, i, display)
        val token = material.tokens[items.tokenIndex[i]]
        val sentence = material.sentenceIndices[items.tokenIndex[i]]
        val core = material.content.substring(items.charStart[i], items.charEnd[i])
        val coreIndex = if (kind == ItemKind.WORD || kind == ItemKind.WORD_PART) {
            resolver.anchorIndex(core, token.kind, sentence)
        } else {
            OrpResolver.CENTERED
        }
        val lead = if (kind == ItemKind.WORD_PART && items.partIndex[i] > 0) 1 else token.leadingPunct.length
        // en un trozo, el índice se guarda dentro del núcleo entero: es lo que se audita
        return if (coreIndex == OrpResolver.CENTERED) {
            ItemAnchor.CENTERED
        } else {
            ItemAnchor(
                coreIndex = coreIndex + (items.charStart[i] - token.start),
                displayIndex = lead + coreIndex,
                strategyId = resolver.strategyIdFor(sentence),
            )
        }
    }

    /**
     * El ancla de un grupo: «se calcula igual que el de una palabra» (docs/07 §2.2), aplicando la
     * estrategia al grupo tratado como unidad (docs/04 §4.4, punto 3); centrado con el ORP apagado.
     *
     * Dos cosas que un grupo no tiene como una palabra, y lo que se decide sobre ellas:
     * - El índice que se guarda para auditar (`presentation_sample.orpIndex`) es la letra dentro del
     *   grupo **sin sus signos de apertura**, no dentro del núcleo de uno de sus tokens: es lo que se
     *   ancló, y con el índice del ítem y el texto el grupo se reconstruye.
     * - La estrategia de A/B se resuelve por frase, y un grupo puede estar a caballo de dos (docs/10
     *   §50b lo permite). Manda la frase de su **primer** token, que es la que se estaba leyendo al
     *   aparecer el grupo.
     */
    private fun groupAnchorOf(
        material: ReadingMaterial,
        items: RsvpItems,
        resolver: OrpResolver,
        i: Int,
        display: String,
    ): ItemAnchor {
        val first = items.tokenIndex[i]
        val lead = material.tokens[first].leadingPunct.length
        val sentence = material.sentenceIndices[first]
        val coreIndex = resolver.anchorIndex(display.substring(lead), Token.Kind.WORD, sentence)
        return if (coreIndex == OrpResolver.CENTERED) {
            ItemAnchor.CENTERED
        } else {
            ItemAnchor(
                coreIndex = coreIndex,
                displayIndex = lead + coreIndex,
                strategyId = resolver.strategyIdFor(sentence),
            )
        }
    }

    /**
     * Los grupos del modo 4 (docs/04 §4.2), con el ancho medido en píxeles (docs/10 §47c).
     *
     * El objetivo sale de las palabras por fijación y del ancho medio de una palabra **de este
     * texto** con esta letra: «tres palabras» son 9 caracteres o 34 según cuáles, y lo que limita es
     * el ancho. El máximo de palabras es el que se pidió, así que la cifra de la pantalla —«3
     * palabras/fijación»— es un tope honesto: un grupo puede llevar menos si sus palabras son largas,
     * nunca más.
     *
     * El ancho de un rango se suma token a token más los espacios, en vez de medir cada candidato:
     * entre dos palabras hay un espacio y el interletraje no lo cruza, así que la suma es la medida
     * salvo por redondeos, y cuesta una medición por token en vez de seis.
     */
    private fun groupsOf(material: ReadingMaterial): List<IntRange> {
        val tokens = material.tokens
        val widths = TokenWidths(material)
        val perFixation = material.snapshot.wordsPerFixation
        val maxPx = maxGroupPx(material)
        if (widths.meanWordPx <= 0f || maxPx <= 0f) return tokens.indices.map { it..it }
        val target = (perFixation * widths.meanWordPx).coerceAtMost(maxPx)
        return Chunker(ChunkConfig(targetPx = target, maxPx = maxPx, maxSpan = perFixation), widths::of).chunk(tokens)
    }

    /**
     * El grupo más ancho que se puede anclar sin desplazar el ancla (docs/04 §3.2). No es el ancho
     * del texto: con el ancla a la izquierda del centro y la letra ancla a un 35 % del grupo, lo que
     * limita es el lado más corto. Se calcula con la proporción del ORP y con el centro, y se toma el
     * menor; si aun así un grupo no cabe, el compilador relaja su ancla y lo deja registrado, igual
     * que con una palabra.
     */
    private fun maxGroupPx(material: ReadingMaterial): Float {
        val snapshot = material.snapshot
        val left = anchorXPx - leftPx
        val right = rightPx - anchorXPx
        val fractions = if (snapshot.orpEnabled) {
            listOf((snapshot.orpProportion ?: Proportional.DEFAULT_PROPORTION).toFloat(), CENTER)
        } else {
            listOf(CENTER)
        }
        return fractions
            .filter { it > 0f && it < 1f }
            .minOf { f -> minOf(left / f, right / (1f - f)) }
    }

    /** El ancho de cada token tal y como se pinta, con sumas acumuladas para medir un rango sin medirlo. */
    private inner class TokenWidths(material: ReadingMaterial) {
        private val tokens = material.tokens
        private val prefixWidth = FloatArray(tokens.size + 1)
        private val prefixShown = IntArray(tokens.size + 1)
        private val space: Float = measure("x x").size.width - 2f * measure("x").size.width

        /** El ancho medio de una palabra de este texto, con el espacio que la separa de la siguiente. */
        val meanWordPx: Float

        init {
            var wordWidth = 0f
            var words = 0
            for (t in tokens.indices) {
                val token = tokens[t]
                val shown = token.kind != Token.Kind.PARAGRAPH_BREAK
                val w = if (shown) measure(token.display(material.content)).size.width.toFloat() else 0f
                prefixWidth[t + 1] = prefixWidth[t] + w
                prefixShown[t + 1] = prefixShown[t] + if (shown) 1 else 0
                if (token.isWord) {
                    wordWidth += w
                    words++
                }
            }
            meanWordPx = if (words == 0) 0f else wordWidth / words + space
        }

        fun of(
            start: Int,
            end: Int,
        ): Float {
            val shown = prefixShown[end] - prefixShown[start]
            return prefixWidth[end] - prefixWidth[start] + (shown - 1).coerceAtLeast(0) * space
        }
    }

    /** Los arrays por ítem que el lector consulta en cada fotograma, ya calculados. */
    private inner class Placements(n: Int) {
        val displayIndex = IntArray(n)
        val coreIndex = IntArray(n)
        val strategyId = arrayOfNulls<String>(n)
        val offset = FloatArray(n)
        val relaxed = BooleanArray(n)
        val glyphLeft = FloatArray(n)
        val glyphRight = FloatArray(n)

        fun set(
            i: Int,
            anchor: ItemAnchor,
            layout: TextLayoutResult,
        ) {
            displayIndex[i] = anchor.displayIndex
            coreIndex[i] = anchor.coreIndex
            strategyId[i] = anchor.strategyId
            val centered = anchor.displayIndex < 0
            if (centered) {
                glyphLeft[i] = -1f
                glyphRight[i] = -1f
            } else {
                glyphLeft[i] = layout.getHorizontalPosition(anchor.displayIndex, usePrimaryDirection = true)
                glyphRight[i] = layout.getHorizontalPosition(anchor.displayIndex + 1, usePrimaryDirection = true)
            }
            val placement = placementOf(layout, anchor.displayIndex)
            offset[i] = placement.offsetPx
            relaxed[i] = placement.relaxed && !centered
        }
    }

    /**
     * Por dónde partir un token que no cabe con su letra ancla sobre el ancla (docs/10 §44b): el
     * menor número de cortes silábicos tal que cada trozo, con su guion y sus signos y anclado por
     * su propia letra, quepa. Desplazar el ancla es la opción que §44 descartó; solo si ni el trozo
     * más corto cabe se corta igual y el ancla se relaja, y queda registrado (docs/04 §3.2).
     */
    private fun splitsFor(
        material: ReadingMaterial,
        resolver: OrpResolver,
        tokenIndex: Int,
    ): IntArray? {
        val token = material.tokens[tokenIndex]
        if (token.kind != Token.Kind.WORD) return null
        val sentence = material.sentenceIndices[tokenIndex]
        val core = material.content.substring(token.start, token.end)
        val fit = WordFit(token, core) { part -> resolver.anchorIndex(part, token.kind, sentence) }
        return when {
            fit.fits(from = 0, to = core.length, last = true) -> null
            else -> SpanishSyllables.hyphenationPoints(core).takeIf { it.isNotEmpty() }?.let { fit.choose(it) }
        }
    }

    /** Un token que quizá no quepa: si cada trozo suyo cabe anclado, y qué cortes elegir. */
    private inner class WordFit(
        private val token: Token,
        private val core: String,
        private val anchorOf: (String) -> Int,
    ) {
        /** El trozo `[from, to)` con su guion o sus signos, como lo compone [displayOf]. */
        fun fits(
            from: Int,
            to: Int,
            last: Boolean,
        ): Boolean {
            val lead = if (from == 0) token.leadingPunct else HYPHEN
            val trail = if (last) token.trailingPunct else hyphenAfter(core.substring(from, to))
            val part = core.substring(from, to)
            val anchor = anchorOf(part)
            val displayIndex = if (anchor == OrpResolver.CENTERED) -1 else lead.length + anchor
            return !placementOf(measure(lead + part + trail), displayIndex).relaxed
        }

        fun choose(cuts: IntArray): IntArray {
            val chosen = ArrayList<Int>()
            var start = 0
            var done = false
            while (!done) {
                val candidates = cuts.filter { it > start }
                if (candidates.isEmpty()) {
                    done = true
                } else {
                    // el corte más lejano cuyo trozo cabe; si ninguno cabe, el más cercano
                    val cut = candidates.lastOrNull { fits(start, it, last = false) } ?: candidates.first()
                    chosen += cut
                    start = cut
                    done = fits(start, core.length, last = true)
                }
            }
            return chosen.toIntArray()
        }
    }

    /** Dónde se dibuja [layout] para que su glifo [displayIndex] (o su centro, si es -1) caiga en el ancla. */
    private fun placementOf(
        layout: TextLayoutResult,
        displayIndex: Int,
    ): AnchorPlacement {
        val width = layout.size.width.toFloat()
        val glyphCenter = if (displayIndex < 0) {
            width / 2f
        } else {
            (
                layout.getHorizontalPosition(displayIndex, usePrimaryDirection = true) +
                    layout.getHorizontalPosition(displayIndex + 1, usePrimaryDirection = true)
                ) / 2f
        }
        return AnchorPlacement.place(glyphCenter, width, anchorXPx, leftPx, rightPx)
    }

    private fun displayOf(
        text: String,
        tokens: List<Token>,
        items: RsvpItems,
        i: Int,
    ): String {
        val token = tokens[items.tokenIndex[i]]
        val part = text.substring(items.charStart[i], items.charEnd[i])
        return when (items.kinds[i]) {
            ItemKind.WORD, ItemKind.SYMBOL -> token.leadingPunct + part + token.trailingPunct
            ItemKind.WORD_PART -> {
                val first = items.partIndex[i] == 0
                val last = items.partIndex[i] == items.partCount[i] - 1
                (if (first) token.leadingPunct else HYPHEN) + part +
                    (if (last) token.trailingPunct else hyphenAfter(part))
            }
            ItemKind.SENTENCE_PAUSE, ItemKind.PARAGRAPH_PAUSE -> ""
            // cada token con sus signos y un espacio, NUNCA el tramo del original: `leadingPunct`
            // puede haberse quedado con signos anteriores, y el original trae saltos de línea
            ItemKind.GROUP -> (items.tokenIndex[i] until items.tokenEnd[i])
                .filter { tokens[it].kind != Token.Kind.PARAGRAPH_BREAK }
                .joinToString(" ") { tokens[it].display(text) }
        }
    }

    private fun measure(display: String): TextLayoutResult =
        measurer.measure(display, style, softWrap = false, maxLines = 1, constraints = Constraints())

    private companion object {
        const val HYPHEN = "-"

        /** El ancla en el centro del grupo: la letra de en medio. */
        const val CENTER = 0.5f

        /** El guion de corte, salvo si el trozo ya acaba en el guion de una palabra compuesta («teórico-»). */
        fun hyphenAfter(part: String): String = if (part.endsWith(HYPHEN)) "" else HYPHEN
    }
}
