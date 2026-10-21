package app.lectio.feature.bookreader.page

import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.StyleKind
import app.lectio.core.model.StyleSpan
import app.lectio.core.model.StyledHeading
import app.lectio.core.model.TextStyles
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.property.RandomSource
import io.kotest.property.arbitrary.single
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Libros de prueba para el paginador: prosa española sorteada con semilla ([SpanishText]), en capítulos
 * seguidos que cubren el cuerpo entero, con trozos de unas [CHUNK_WORDS] palabras que empiezan en un párrafo
 * y, si se pide, con todo lo que la página rica sabe pintar —título y subtítulo, epígrafe, citas, cambios de
 * escena, títulos de dentro, cursiva y negrita—. Las pantallas, las de las capturas: 411 × 891 dp a 420 dpi
 * y la tableta de 900 × 1440 dp a 320 dpi.
 */
internal object ComfortBooks {
    const val CHUNK_WORDS = 250

    /** Un párrafo del cuerpo, `[start, end)`, sin blancos en los extremos. */
    data class Para(
        val start: Int,
        val end: Int,
    )

    /**
     * Un libro de tantos capítulos como [words] —cada uno de unas tantas palabras—, sorteado con [seed]. Con
     * [chapters] a false es un texto sin capítulos (la lista va vacía); con [rich] lleva estilos.
     */
    fun book(
        seed: Long,
        words: List<Int>,
        chapters: Boolean = true,
        rich: Boolean = true,
        language: String = "es",
    ): BookLayoutInput {
        val bodies = words.mapIndexed { i, w ->
            SpanishText.text(w, w + w / 20 + 1).single(RandomSource.seeded(seed + i))
        }
        val body = bodies.joinToString("\n")
        val starts = bodies.runningFold(0) { at, text -> at + text.length + 1 }.dropLast(1)
        val ranges = starts.mapIndexed { i, start ->
            val end = if (i == starts.lastIndex) body.length else starts[i + 1]
            ChapterRange(i, "cap-${i + 1}", "Capítulo ${i + 1}", start, end)
        }
        val styles = if (rich) stylesOf(body, ranges, Random(seed)) else TextStyles.EMPTY
        return BookLayoutInput(
            body = body,
            styles = styles,
            chapters = if (chapters) ranges else emptyList(),
            chunks = ranges.flatMap { chunksOf(body, it) },
            language = language,
        )
    }

    /** Los párrafos de `[from, to)` de [body], en orden. */
    fun paragraphs(
        body: String,
        from: Int = 0,
        to: Int = body.length,
    ): List<Para> {
        val found = ArrayList<Para>()
        var at = from
        while (at < to) {
            val newline = body.indexOf('\n', at).let { if (it < 0 || it > to) to else it }
            var start = at
            while (start < newline && body[start].isWhitespace()) start++
            var end = newline
            while (end > start && body[end - 1].isWhitespace()) end--
            if (end > start) found += Para(start, end)
            at = newline + 1
        }
        return found
    }

    /** El principio de la palabra que hay en [fraction] de `[from, to)`: un offset que no es blanco. */
    fun wordAt(
        body: String,
        from: Int,
        to: Int,
        fraction: Double,
    ): Int {
        var at = (from + (to - from) * fraction).toInt().coerceIn(from, to - 1)
        while (at < to - 1 && body[at].isWhitespace()) at++
        while (at > from && !body[at - 1].isWhitespace()) at--
        return at
    }

    /** La pantalla del móvil de las capturas con los ajustes [comfort]. */
    fun phone(comfort: ComfortPreferences = ComfortPreferences()): LayoutSpec =
        spec(PHONE_W, PHONE_H, PHONE_DENSITY, comfort)

    /** La tableta de las capturas con los ajustes [comfort]. */
    fun tablet(comfort: ComfortPreferences = ComfortPreferences()): LayoutSpec =
        spec(TABLET_W, TABLET_H, TABLET_DENSITY, comfort).copy(tablet = true)

    private fun spec(
        widthDp: Int,
        heightDp: Int,
        density: Float,
        comfort: ComfortPreferences,
    ): LayoutSpec = LayoutSpec(
        widthPx = (widthDp * density).roundToInt(),
        heightPx = (heightDp * density).roundToInt(),
        density = density,
        cutoutTopPx = 0,
        cutoutBottomPx = 0,
        comfort = comfort,
        tablet = false,
    )

    /** Trozos de unas [CHUNK_WORDS] palabras dentro de [chapter], cada uno desde el principio de un párrafo. */
    private fun chunksOf(
        body: String,
        chapter: ChapterRange,
    ): List<ChunkRange> {
        val chunks = ArrayList<ChunkRange>()
        var start = chapter.bodyStart
        var words = 0
        for (para in paragraphs(body, chapter.bodyStart, chapter.bodyEnd)) {
            if (words >= CHUNK_WORDS) {
                chunks += ChunkRange(start, words)
                start = para.start
                words = 0
            }
            words += wordsIn(body, para)
        }
        chunks += ChunkRange(start, words)
        return chunks
    }

    private fun wordsIn(
        body: String,
        para: Para,
    ): Int = body.substring(para.start, para.end).split(' ').count { word -> word.any { it.isLetterOrDigit() } }

    /**
     * Estilos sorteados: el primer capítulo con título, subtítulo y un epígrafe; en todos, de cuando en cuando
     * —nunca en el primer párrafo de un capítulo— una cursiva, una negrita, un cambio de escena, una cita o un
     * título de dentro. Los demás capítulos toman su título de la etiqueta.
     */
    private fun stylesOf(
        body: String,
        chapters: List<ChapterRange>,
        random: Random,
    ): TextStyles {
        val spans = ArrayList<StyleSpan>()
        val headings = ArrayList<StyledHeading>()
        headings += StyledHeading("Capítulo primero", 1, chapters.first().bodyStart)
        headings += StyledHeading("El puerto", 2, chapters.first().bodyStart)
        for (chapter in chapters) {
            val paras = paragraphs(body, chapter.bodyStart, chapter.bodyEnd)
            if (chapter.index == 0) paras.firstOrNull()?.let { spans += StyleSpan(StyleKind.QUOTE, it.start, it.end) }
            paras.drop(1).forEach { roll(body, it, random, spans, headings) }
        }
        return TextStyles(spans, headings.sortedBy { it.bodyOffset })
    }

    /** Lo que le toca a [para], si le toca algo: cursiva o negrita en su primera palabra, escena, cita o título. */
    private fun roll(
        body: String,
        para: Para,
        random: Random,
        spans: MutableList<StyleSpan>,
        headings: MutableList<StyledHeading>,
    ) {
        val firstWord = body.indexOf(' ', para.start).let { if (it < 0 || it > para.end) para.end else it }
        when (random.nextInt(ROLL)) {
            0, 1 -> spans += StyleSpan(StyleKind.ITALIC, para.start, firstWord)
            2 -> spans += StyleSpan(StyleKind.BOLD, para.start, firstWord)
            3 -> spans += StyleSpan(StyleKind.SCENE_BREAK, para.start, para.start)
            4 -> spans += StyleSpan(StyleKind.QUOTE, para.start, para.end)
            5 -> headings += StyledHeading("II", 2, para.start)
        }
    }

    private const val ROLL = 14

    private const val PHONE_W = 411
    private const val PHONE_H = 891
    private const val PHONE_DENSITY = 2.625f
    private const val TABLET_W = 900
    private const val TABLET_H = 1440
    private const val TABLET_DENSITY = 2f
}
