package app.lectio.feature.reader.block

import androidx.compose.ui.text.TextLayoutResult
import app.lectio.domain.ReadingMaterial
import app.lectio.engine.chunking.ChunkConfig
import app.lectio.engine.chunking.Chunker
import app.lectio.engine.orp.OrpResolver
import app.lectio.engine.orp.Proportional
import app.lectio.engine.tokenizer.Token

/**
 * Los grupos del modo 4 (docs/04 §4.2), con el ancho medido en píxeles (docs/10 §47c). Lo usa
 * [BlockCompiler] antes de disponer los ítems: primero se mide para agrupar, luego se dispone.
 *
 * El objetivo sale de las palabras por fijación y del ancho medio de una palabra **de este texto**
 * con esta letra: «tres palabras» son 9 caracteres o 34 según cuáles, y lo que limita es el ancho.
 * El máximo de palabras es el que se pidió, así que la cifra de la pantalla —«3 palabras/fijación»—
 * es un tope honesto: un grupo puede llevar menos si sus palabras son largas, nunca más.
 *
 * El ancho de un rango se suma token a token más los espacios, en vez de medir cada candidato:
 * entre dos palabras hay un espacio y el interletraje no lo cruza, así que la suma es la medida salvo
 * por redondeos, y cuesta una medición por token en vez de seis.
 */
internal class GroupPlanner(
    private val measure: (String) -> TextLayoutResult,
    /** Si [TextLayoutResult] anclado por su glifo `displayIndex` (o su centro, con -1) desplaza el ancla. */
    private val relaxed: (TextLayoutResult, Int) -> Boolean,
    private val leftPx: Float,
    private val rightPx: Float,
    private val anchorXPx: Float,
) {
    fun groupsOf(
        material: ReadingMaterial,
        resolver: OrpResolver,
    ): List<IntRange> {
        val tokens = material.tokens
        val widths = TokenWidths(material)
        val perFixation = material.snapshot.wordsPerFixation
        val maxPx = maxGroupPx(material)
        if (widths.meanWordPx <= 0f || maxPx <= 0f) return tokens.indices.map { it..it }
        val target = (perFixation * widths.meanWordPx).coerceAtMost(maxPx)
        val config = ChunkConfig(targetPx = target, maxPx = maxPx, maxSpan = perFixation)
        val fitter = GroupFitter(material, resolver, widths)
        return Chunker(config, widths::of).chunk(tokens).flatMap { fitter.fit(it, config, depth = 0) }
    }

    /**
     * El grupo más ancho que se puede anclar sin desplazar el ancla (docs/04 §3.2), como primera
     * estimación. No es el ancho del texto: con el ancla a la izquierda del centro y la letra ancla a
     * un 35 % del grupo, lo que limita es el lado más corto. Se calcula con la proporción del ORP y
     * con el centro, y se toma el menor. Es solo una estimación: [GroupFitter] comprueba después cada
     * grupo con su ancla real.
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

    /**
     * Comprueba cada grupo con su ancla **real** y parte el que no cabe. [maxGroupPx] supone una
     * proporción del ancla fija, pero las estrategias de ORP ponen un tope al índice —cinco letras en
     * la proporcional—: en un grupo largo el ancla cae más a la izquierda de lo supuesto y el grupo se
     * sale por la derecha. Lo encontró la revisión de la fase 4, con letra de 18 sp y seis palabras
     * por fijación.
     *
     * Se mide cada grupo ya elegido, una vez, en vez de cada candidato del agrupador: los que no caben
     * son pocos. Un grupo de un solo token no se toca: si no cabe, ya lo parte por sílabas el camino
     * de siempre (docs/10 §44b).
     */
    private inner class GroupFitter(
        private val material: ReadingMaterial,
        private val resolver: OrpResolver,
        private val widths: TokenWidths,
    ) {
        fun fit(
            group: IntRange,
            config: ChunkConfig,
            depth: Int,
        ): List<IntRange> {
            if (group.first == group.last || depth >= MAX_REFITS || anchorsInPlace(group)) return listOf(group)
            // más estrecho que el grupo entero: el agrupador tiene que partirlo por su mejor corte
            val narrower = (widths.of(group.first, group.last + 1) - 1f).coerceAtLeast(1f)
            val tighter = config.copy(maxPx = narrower, targetPx = config.targetPx.coerceAtMost(narrower))
            return Chunker(tighter, widths::of).chunk(material.tokens, group).flatMap { fit(it, tighter, depth + 1) }
        }

        private fun anchorsInPlace(group: IntRange): Boolean {
            val display = groupDisplay(material.content, material.tokens, group)
            val core = groupCoreIndex(material, resolver, group.first, display)
            val lead = material.tokens[group.first].leadingPunct.length
            val displayIndex = if (core == OrpResolver.CENTERED) -1 else lead + core
            return !relaxed(measure(display), displayIndex)
        }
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

    private companion object {
        /** El ancla en el centro del grupo: la letra de en medio. */
        const val CENTER = 0.5f

        /** Veces que se puede volver a partir un grupo: con seis palabras como mucho, sobran. */
        const val MAX_REFITS = 8
    }
}

/**
 * Lo que se dibuja de un grupo: cada token con sus signos y un espacio, **nunca** el tramo del
 * original: `leadingPunct` puede haberse quedado con signos anteriores, y el original trae saltos
 * de línea.
 */
internal fun groupDisplay(
    text: String,
    tokens: List<Token>,
    range: IntRange,
): String = range
    .filter { tokens[it].kind != Token.Kind.PARAGRAPH_BREAK }
    .joinToString(" ") { tokens[it].display(text) }

/** La letra ancla de un grupo dentro de su texto sin signos de apertura; `CENTERED` sin ORP. */
internal fun groupCoreIndex(
    material: ReadingMaterial,
    resolver: OrpResolver,
    firstToken: Int,
    display: String,
): Int {
    val lead = material.tokens[firstToken].leadingPunct.length
    return resolver.anchorIndex(display.substring(lead), Token.Kind.WORD, material.sentenceIndices[firstToken])
}
