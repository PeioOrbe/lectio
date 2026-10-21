package app.lectio.data.ingest.epub

/**
 * Lo que el índice dice de los títulos del libro (G598): **el índice fija el nivel del título al que apunta,
 * sin emitirlo dos veces**. Cada entrada se resuelve a un sitio de un documento del spine (por su ruta, sin
 * distinguir mayúsculas ni la forma Unicode: [SpinePaths]) y al título que le toca.
 *
 * **Dónde busca su título una entrada.** Siempre al principio de lo que nombra (B4): en su **bloque de
 * título**, los bloques que abren ese sitio y hacen de título —títulos y párrafos que lo parecen
 * ([TitleText.isTitleLike]) o que dicen lo mismo que la etiqueta—, como mucho [MAX_TITLE_BLOCK] y sin contar
 * los cambios de escena. Lo que nombra es:
 *
 * - Sin fragmento, o con uno que no está, el documento entero.
 * - Con un fragmento de un título o de algo de dentro de un título, ese título.
 * - Con el de un elemento con bloques (una `<section>`), sus bloques; con un ancla vacía (un `<a id>` vacío,
 *   o algo que no se lee), lo que viene detrás.
 *
 * De ese bloque se queda, por este orden, con el que dice lo mismo que la etiqueta; si no hay ninguno, con
 * un título de lo que nombra (no de un ancla vacía) que lo diga, aunque no esté al principio (la entrada
 * nombra ese título, y el capítulo empieza en él); si no, con el primer título del bloque; y si no, con su
 * primer párrafo, que **pasa a ser el título** en vez de poner la etiqueta delante de él (B1): un capítulo
 * de InDesign o de Calibre con su título en un `<p class="titulo">`. Los párrafos del bloque que van antes
 * del título que se queda (el «1» de `<p>1</p><h1>La partida</h1>`) son título también, al mismo nivel. Un
 * subtítulo ([XhtmlBlock.Title.subtitleOf]) no lo reclama nadie: va con su título.
 *
 * Un título nombrado por el índice toma la profundidad de la entrada como nivel y **su propio texto**, no
 * el de la etiqueta. Si varias entradas dan con el mismo título, se lo queda la que lo nombra igual (sin
 * distinguir mayúsculas ni espacios), o la primera; las demás se ponen como títulos propios en su sitio,
 * salvo las que lo nombran igual, que ya están. Una entrada que no da con ningún título pone su etiqueta
 * como título, a su nivel, en su sitio. Así nunca salen la etiqueta y el título juntos, que darían un
 * capítulo «X · X».
 *
 * Un título que el índice no nombra queda **por debajo de todos los del índice**: con un índice de dos
 * niveles, un `<h1>` suelto (la portadilla, una nota del traductor) es de nivel 3, y no parte el libro en
 * capítulos que el índice no tiene; un `<h4>` sigue en el 4. Sin índice, cada título conserva el nivel de su
 * etiqueta. Y **un índice que se queda corto no manda** (B6): si los títulos que bajaría al suelo son más que
 * los sitios del libro que nombra (`Coverage`), como el índice de calibre que solo trae «Cover» o «Inicio»,
 * cada título conserva el nivel de su etiqueta, también los que nombra, y las etiquetas no suben por encima
 * del título más alto del libro. Si no, el libro entero quedaría bajo la etiqueta «Cover», en un capítulo.
 */
internal class TocLayout private constructor(
    /** Los bloques que el índice hace títulos, con su nivel: títulos del libro y párrafos que hacen de título. */
    private val claimed: Map<BlockRef, Int>,
    private val labels: Map<BlockRef, List<Label>>,
    /** Si el índice manda en los niveles de los títulos del libro. */
    private val decisive: Boolean,
    /** El nivel mínimo de un título que el índice no nombra; 1 sin índice o si el índice no manda. */
    val floor: Int,
) {
    /** Una etiqueta del índice que va como título donde el libro no tiene ninguno. */
    class Label(
        val text: String,
        val level: Int,
    )

    /** Las etiquetas que van antes del bloque [block] del documento [document], en el orden del índice. */
    fun labelsAt(
        document: Int,
        block: Int,
    ): List<Label> = labels[BlockRef(document, block)].orEmpty()

    /** Si el índice nombra el bloque: un título suyo, o un párrafo que hace de título. */
    fun isClaimed(
        document: Int,
        block: Int,
    ): Boolean = BlockRef(document, block) in claimed

    /** El nivel del párrafo [block] si el índice lo hace título; null si es cuerpo. */
    fun paragraphLevel(
        document: Int,
        block: Int,
    ): Int? = claimed[BlockRef(document, block)]

    /** El nivel del título [title], que es el bloque [block] del documento [document]. */
    fun titleLevel(
        document: Int,
        block: Int,
        title: XhtmlBlock.Title,
    ): Int = if (decisive) claimed[BlockRef(document, block)] ?: maxOf(title.level, floor) else title.level

    companion object {
        /** Un número, el título y un subtítulo: lo más que abre un capítulo. 🟦 */
        const val MAX_TITLE_BLOCK = 3

        fun of(
            documents: List<SpineDocument>,
            toc: List<TocEntry>,
            paths: SpinePaths,
            notes: NoteBodies,
        ): TocLayout {
            val indexes = HashMap<Int, TitleIndex>()
            val targets = toc.withIndex().mapNotNull { (order, entry) ->
                paths.indexOf(entry.path)?.takeUnless(notes::isNotesDocument)?.let { document ->
                    val index = indexes.getOrPut(document) { TitleIndex(documents[document].content) }
                    index.targetOf(order, entry, document)
                }
            }
            val claims = Claims.of(targets, documents)
            val depth = targets.maxOfOrNull { it.entry.depth } ?: 0
            val coverage = Coverage(documents, notes)
            val decisive = coverage.decides(targets, claims.claimed, depth)
            // sin mandar, una etiqueta (o un párrafo que hace de título) no sube por encima del título más alto
            val top = if (decisive) 1 else coverage.topTitleLevel()
            val claimed = claims.claimed.mapValues { (ref, level) ->
                val paragraph = documents[ref.document].content.blocks[ref.block] is XhtmlBlock.Paragraph
                if (paragraph) maxOf(level, top) else level
            }
            val labels = claims.placed.filter { it.entry.label.isNotBlank() }
                .sortedBy { it.order }
                .groupBy({ BlockRef(it.document, it.position) }, { Label(it.entry.label, maxOf(it.entry.depth, top)) })
            return TocLayout(claimed, labels, decisive, floor = if (decisive) depth + 1 else 1)
        }
    }
}

/**
 * Dónde cae una entrada: [position] es su sitio; [claim], el bloque que le toca, y [promoted], los párrafos de
 * su bloque de título que van delante de él.
 */
private class Target(
    val order: Int,
    val entry: TocEntry,
    val document: Int,
    val position: Int,
    val claim: Int?,
    val promoted: List<Int>,
)

/** Los títulos que se quedan las entradas, con su nivel, y las entradas que van como etiqueta. */
private class Claims(
    val claimed: Map<BlockRef, Int>,
    val placed: List<Target>,
) {
    companion object {
        fun of(
            targets: List<Target>,
            documents: List<SpineDocument>,
        ): Claims {
            val claimed = HashMap<BlockRef, Int>()
            val placed = targets.filter { it.claim == null }.toMutableList()
            val rivalsByBlock = targets.filter { it.claim != null }.groupBy { BlockRef(it.document, it.claim ?: 0) }
            for ((ref, rivals) in rivalsByBlock) {
                val text = documents[ref.document].content.blocks[ref.block].text
                val winner = rivals.firstOrNull { TitleText.same(it.entry.label, text) } ?: rivals.first()
                claimed[ref] = winner.entry.depth
                winner.promoted.forEach { claimed.putIfAbsent(BlockRef(ref.document, it), winner.entry.depth) }
                placed += rivals.filter { it !== winner && !TitleText.same(it.entry.label, text) }
            }
            return Claims(claimed, placed)
        }
    }
}

/**
 * Si el índice basta para mandar en los niveles (B6): manda si los títulos del libro que no nombra y bajaría al
 * suelo —los de una etiqueta tan alta como sus entradas o como los títulos que sí nombra— no son más que los
 * sitios de documentos con texto a los que llega. El índice de calibre con solo «Cover» no llega a ninguno y
 * bajaría todos los capítulos; uno que nombra los capítulos y deja fuera la portadilla, sí manda. 🟦
 */
private class Coverage(
    private val documents: List<SpineDocument>,
    private val notes: NoteBodies,
) {
    /** Los documentos con algún párrafo que se lee, calculados una vez (B16). */
    private val withText: BooleanArray by lazy {
        BooleanArray(documents.size) { d ->
            val blocks = documents[d].content.blocks
            blocks.indices.any { b -> blocks[b] is XhtmlBlock.Paragraph && !notes.isNote(d, b) }
        }
    }

    fun decides(
        targets: List<Target>,
        claimed: Map<BlockRef, Int>,
        depth: Int,
    ): Boolean {
        val reached = targets.filter { withText[it.document] }
            .mapTo(HashSet()) { BlockRef(it.document, it.claim ?: it.position) }
        val claimedLevels = claimed.keys.mapNotNull { title(it.document, it.block)?.level }
        val threshold = maxOf(depth, claimedLevels.maxOrNull() ?: 0)
        val unnamed = titles().count { (ref, title) -> ref !in claimed && title.level <= threshold }
        return unnamed <= reached.size
    }

    /** El nivel de etiqueta del título más alto del libro; 1 si no tiene títulos. */
    fun topTitleLevel(): Int = titles().minOfOrNull { it.second.level } ?: 1

    /** Los títulos del libro que se pueden nombrar: sin los subtítulos ni los de un fichero de notas. */
    private fun titles(): Sequence<Pair<BlockRef, XhtmlBlock.Title>> = documents.indices.asSequence()
        .filterNot(notes::isNotesDocument)
        .flatMap { d -> documents[d].content.blocks.indices.asSequence().map { BlockRef(d, it) } }
        .mapNotNull { ref -> title(ref.document, ref.block)?.takeIf { it.subtitleOf == null }?.let { ref to it } }

    private fun title(
        document: Int,
        block: Int,
    ): XhtmlBlock.Title? = documents[document].content.blocks[block] as? XhtmlBlock.Title
}

/** Lo que el índice necesita de un documento, calculado una vez para todas sus entradas (B16). */
private class TitleIndex(private val content: XhtmlContent) {
    private val blocks = content.blocks

    /** Los títulos que se pueden reclamar, por su texto ([TitleText.key]) y en orden. */
    private val titlesByKey: Map<String, List<Int>> by lazy {
        blocks.indices.filter(::claimableTitle).groupBy { TitleText.key(blocks[it].text) }
    }

    fun targetOf(
        order: Int,
        entry: TocEntry,
        document: Int,
    ): Target {
        val anchor = entry.fragment?.let { content.anchors[it] }
        val choice = when {
            anchor == null -> choose(0, blocks.size, entry.label, searchAll = true)
            anchor.inHeading -> Choice(headingAt(anchor.start), emptyList())
            anchor.end > anchor.start -> choose(anchor.start, anchor.end, entry.label, searchAll = true)
            else -> choose(anchor.start, blocks.size, entry.label, searchAll = false)
        }
        return Target(order, entry, document, position = anchor?.start ?: 0, choice.claim, choice.promoted)
    }

    private class Choice(
        val claim: Int?,
        val promoted: List<Int>,
    )

    /** El título que toca a una entrada que nombra `[from, until)`, con los párrafos que van delante de él. */
    private fun choose(
        from: Int,
        until: Int,
        label: String,
        searchAll: Boolean,
    ): Choice {
        val members = titleBlock(from, until, label)
        val named = members.firstOrNull { claimable(it) && TitleText.same(label, blocks[it].text) }
        val elsewhere = if (named == null && searchAll) titleNamed(label, from, until) else null
        val claim = named ?: elsewhere
            ?: members.firstOrNull(::claimableTitle)
            ?: members.firstOrNull { blocks[it] is XhtmlBlock.Paragraph }
        val ahead = members.filter { claim != null && it < claim && blocks[it] is XhtmlBlock.Paragraph }
        return Choice(claim, if (elsewhere == null) ahead else emptyList())
    }

    /** Los bloques que abren `[from, until)` y hacen de título, sin los cambios de escena. */
    private fun titleBlock(
        from: Int,
        until: Int,
        label: String,
    ): List<Int> {
        val members = ArrayList<Int>(TocLayout.MAX_TITLE_BLOCK)
        val end = minOf(until, blocks.size, from + MAX_TITLE_SCAN)
        var i = from
        var open = true
        while (open && i < end && members.size < TocLayout.MAX_TITLE_BLOCK) {
            when {
                blocks[i] is XhtmlBlock.SceneBreak -> Unit
                isMember(blocks[i], label) -> members += i
                else -> open = false
            }
            i++
        }
        return members
    }

    private fun isMember(
        block: XhtmlBlock,
        label: String,
    ): Boolean = when (block) {
        is XhtmlBlock.Title -> true
        is XhtmlBlock.Paragraph ->
            !block.quote && (TitleText.isTitleLike(block.text) || TitleText.same(label, block.text))
        XhtmlBlock.SceneBreak -> false
    }

    /** El primer título reclamable de `[from, until)` que dice lo mismo que [label]; null si no hay ninguno. */
    private fun titleNamed(
        label: String,
        from: Int,
        until: Int,
    ): Int? {
        val titles = titlesByKey[TitleText.key(label)] ?: return null
        val at = titles.binarySearch(from).let { if (it >= 0) it else -it - 1 }
        return titles.getOrNull(at)?.takeIf { it < until }
    }

    /** El título del bloque [block], o el de su grupo si es un subtítulo; null si no es un título. */
    private fun headingAt(block: Int): Int? =
        (blocks.getOrNull(block) as? XhtmlBlock.Title)?.let { it.subtitleOf ?: block }

    private fun claimable(block: Int): Boolean = blocks[block] is XhtmlBlock.Paragraph || claimableTitle(block)

    private fun claimableTitle(block: Int): Boolean =
        (blocks[block] as? XhtmlBlock.Title)?.let { it.subtitleOf == null } == true

    private companion object {
        const val MAX_TITLE_SCAN = 6
    }
}
