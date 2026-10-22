package app.lectio.feature.importer

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.TextGenre
import app.lectio.core.ui.text.extractionQualityPercent
import app.lectio.domain.DocumentInfo
import app.lectio.domain.DocumentRef
import app.lectio.domain.ImportDetails
import app.lectio.domain.ReviewSnapshot
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.ComposedText
import kotlin.math.roundToInt

/** Lo que el usuario rellena en la revisión; [chosenGenre] null = no ha tocado el género. */
internal data class ReviewForm(
    val title: String = "",
    val author: String = "",
    val chosenGenre: TextGenre? = null,
) {
    /**
     * Si no tocó el género se guarda el propuesto con `HEURISTIC`; si eligió uno, aunque fuera el
     * mismo, con `USER` (docs/10 §71b).
     */
    fun details(suggestedGenre: TextGenre): ImportDetails = ImportDetails(
        title = title.trim(),
        author = author.trim().ifEmpty { null },
        genre = chosenGenre ?: suggestedGenre,
        genreAssignedBy = if (chosenGenre != null) AssignedBy.USER else AssignedBy.HEURISTIC,
    )
}

/**
 * De una [ReviewSnapshot] a lo que enseña la pantalla de revisión (docs/05 §4). Sin Android: se
 * prueba con instantáneas fabricadas.
 */
internal object ReviewMapping {
    /** La vista previa llega hasta aquí: el principio del texto, no el libro entero. */
    const val PREVIEW_WORDS = 160
    const val PREVIEW_BLOCKS = 8

    fun toUi(
        snapshot: ReviewSnapshot,
        form: ReviewForm,
        showPages: Boolean,
    ): ReviewUi {
        val disabled = snapshot.choices.disabledCleaners
        return ReviewUi(
            wordCount = snapshot.metrics.wordCount,
            paragraphCount = snapshot.metrics.paragraphCount,
            chunkCount = snapshot.plan.chunks.size,
            chapterCount = snapshot.plan.chapters.size,
            suggestedGenre = snapshot.suggestedGenre,
            difficulty = snapshot.difficultyScore,
            inflesz = snapshot.metrics.inflesz,
            qualityPercent = extractionQualityPercent(snapshot.quality.score),
            qualityLow = snapshot.quality.isLow,
            title = form.title,
            author = form.author,
            genre = form.chosenGenre ?: snapshot.suggestedGenre,
            genreChosen = form.chosenGenre != null,
            cleaners = CleanerIds.ORDER.map { id ->
                val result = snapshot.pipeline.step(id)?.result
                CleanerRowUi(
                    id = id,
                    enabled = id !in disabled,
                    affected = if (id in disabled) 0 else result?.affected ?: 0,
                    hasDetails = result != null && (result.removed.isNotEmpty() || result.changed.any { it.applied }),
                )
            },
            pendingJoins = snapshot.pendingJoins.size,
            preview = preview(snapshot.composed),
            edited = snapshot.choices.editedText != null,
            showPages = showPages,
            editableChars = snapshot.editable.length,
            editorTooLong = editorTooLong(snapshot),
            lostStyleSpans = snapshot.lostSpans,
            lostStyleSpansByCap = snapshot.lostSpansByCap,
        )
    }

    /**
     * Si el texto pasa del tope del editor (`ImportFileViewModel.EDITOR_MAX_CHARS`, docs/05 §4): por
     * encima no se abre. Es la misma cuenta que mira el ViewModel al pedir el editor.
     */
    fun editorTooLong(snapshot: ReviewSnapshot): Boolean =
        snapshot.editable.length > ImportFileViewModel.EDITOR_MAX_CHARS

    /**
     * Lo que quitó o apartó un limpiador, y los cambios que aplicó (las uniones), en el orden en que
     * los encontró: la hoja de [ver].
     */
    fun removedItems(
        snapshot: ReviewSnapshot,
        cleanerId: String,
        showPages: Boolean,
    ): List<RemovedItemUi> {
        val result = snapshot.pipeline.step(cleanerId)?.result ?: return emptyList()
        fun page(index: Int): Int? = if (showPages) index + 1 else null
        return result.removed.map { RemovedItemUi(page = page(it.pageIndex), text = it.text) } +
            result.changed.filter { it.applied }.map {
                RemovedItemUi(page = page(it.pageIndex), text = cutForm(it.before), replacement = it.after)
            }
    }

    /** Las uniones dudosas, todas marcadas para unir: es lo que propone el limpiador (docs/10 §62b). */
    fun joins(snapshot: ReviewSnapshot): List<JoinUi> = snapshot.pendingJoins.map {
        JoinUi(key = it.key, before = cutForm(it.before), after = it.after, join = true)
    }

    /**
     * El corte tal como estaba: el limpiador de guiones da las dos palabras separadas por `|`
     * (`concen-|tración`), y aquí se enseñan con un espacio, como se ven en el papel.
     */
    fun cutForm(before: String): String = before.replace('|', ' ')

    /**
     * El principio del texto compuesto: párrafos hasta pasar de [PREVIEW_WORDS] palabras o llegar a
     * [PREVIEW_BLOCKS] bloques, con los títulos donde empiezan sus secciones.
     *
     * El tope cuenta también los títulos. Los que quedan pendientes en el mismo `bodyOffset` salen
     * todos juntos —`DocumentComposer` los deja así—, y el índice de un libro son cien renglones que
     * `HeadingCleaner` marca como títulos antes del primer párrafo: sin el tope, la «Vista previa» de
     * docs/05 §4 sería ese índice en lugar de los primeros párrafos.
     */
    fun preview(composed: ComposedText): List<PreviewBlock> {
        val blocks = ArrayList<PreviewBlock>()
        var words = 0
        var offset = 0
        var nextHeading = 0
        val paragraphs = if (composed.body.isEmpty()) emptyList() else composed.body.split('\n')
        for (paragraph in paragraphs) {
            if (words >= PREVIEW_WORDS || blocks.size >= PREVIEW_BLOCKS) break
            while (nextHeading < composed.headings.size &&
                composed.headings[nextHeading].bodyOffset <= offset &&
                blocks.size < PREVIEW_BLOCKS
            ) {
                val h = composed.headings[nextHeading++]
                blocks += PreviewBlock.Heading(h.text, h.level)
            }
            // si los títulos han llenado el tope, este párrafo ya no cabe y el bucle se para arriba
            if (blocks.size < PREVIEW_BLOCKS) {
                blocks += PreviewBlock.Paragraph(paragraph)
                words += paragraph.split(WHITESPACE).count { it.isNotEmpty() }
                offset += paragraph.length + 1
            }
        }
        if (paragraphs.isEmpty()) {
            composed.headings.take(PREVIEW_BLOCKS).forEach { blocks += PreviewBlock.Heading(it.text, it.level) }
        }
        return blocks
    }

    /**
     * El título con que se abre la revisión: el del documento o, si no trae, el nombre del fichero sin
     * su extensión y con los guiones bajos como espacios (G905): un nombre sin espacios se partía por la
     * mitad en la portada y en la ficha, y el título del documento se respeta tal cual.
     */
    fun defaultTitle(
        info: DocumentInfo?,
        ref: DocumentRef?,
    ): String {
        info?.title?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val name = ref?.displayName?.trim().orEmpty()
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0 && name.length - dot - 1 in 1..MAX_EXTENSION) name.substring(0, dot) else name
        return stem.replace('_', ' ').replace(WHITESPACE, " ").trim()
    }

    private const val MAX_EXTENSION = 8
    private val WHITESPACE = Regex("\\s+")
}

/**
 * Las etiquetas de la escala INFLESZ (docs/04 §5.1) con que se explica el índice en la revisión:
 * < 40 muy difícil, 40–55 algo difícil, 55–65 normal, 65–80 bastante fácil, > 80 muy fácil. La tabla
 * comparte los extremos entre tramos; aquí cada uno va al tramo de arriba salvo el 80, que el
 * «> 80» deja en «bastante fácil».
 *
 * Se decide sobre la cifra redondeada que se enseña, para que nunca se lea «55 (algo difícil)».
 */
enum class InfleszBand {
    VERY_HARD,
    SOMEWHAT_HARD,
    NORMAL,
    FAIRLY_EASY,
    VERY_EASY,
    ;

    companion object {
        private const val SOMEWHAT_HARD_FROM = 40
        private const val NORMAL_FROM = 55
        private const val FAIRLY_EASY_FROM = 65
        private const val VERY_EASY_ABOVE = 80

        fun of(shown: Int): InfleszBand = when {
            shown < SOMEWHAT_HARD_FROM -> VERY_HARD
            shown < NORMAL_FROM -> SOMEWHAT_HARD
            shown < FAIRLY_EASY_FROM -> NORMAL
            shown <= VERY_EASY_ABOVE -> FAIRLY_EASY
            else -> VERY_EASY
        }

        /** La cifra que se enseña: el índice redondeado al entero. */
        fun shown(inflesz: Double): Int = inflesz.roundToInt()
    }
}
