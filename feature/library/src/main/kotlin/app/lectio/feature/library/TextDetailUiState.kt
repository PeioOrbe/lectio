package app.lectio.feature.library

import androidx.annotation.StringRes
import app.lectio.core.model.TextGenre

/**
 * La ficha de un texto (docs/05 §6): de dónde salió, cuánto se ha leído, qué toca ahora —seguir o
 * repetir (docs/10 §70d)— y sus capítulos con sus trozos.
 *
 * Valores de presentación, no objetos del dominio (docs/02 §3.1). Sin WPM: no hay comprensión
 * medida que lo acompañe (CLAUDE.md, regla 2).
 */
data class TextDetailUiState(
    val loading: Boolean = true,
    /** El texto no existe, o se quitó de la biblioteca mientras la ficha estaba abierta. */
    val missing: Boolean = false,
    val content: TextDetailContent? = null,
    /** El mensaje de lo que pasó al quitarlo; mientras es null, el texto sigue ahí. */
    @StringRes val removedMessage: Int? = null,
    /** El diálogo de confirmación de «quitar de la biblioteca». */
    val removeAsked: Boolean = false,
    /** El selector de género (docs/10 §71b). */
    val genrePickerOpen: Boolean = false,
    /** Las notas al pie, cuando su hoja está abierta (docs/10 §63b); vacío = no hay ninguna. */
    val notes: List<String>? = null,
    /** Un texto de la fase 1 se trocea antes de abrirlo, y eso tarda. */
    val preparing: Boolean = false,
)

/** Lo que se sabe del texto, ya traducido a lo que se pinta. */
data class TextDetailContent(
    val header: TextHeader,
    /** Un elemento con etiqueta vacía = el texto no tiene títulos: van los trozos y nada más. */
    val chapters: List<ChapterSection>,
    val continueWith: ChunkTarget?,
    val repeat: ChunkTarget?,
    val finished: Boolean,
    val noteCount: Int,
    /** Sin trozos (un texto de la fase 1): antes de leer hay que trocearlo. */
    val needsSegments: Boolean,
)

data class TextHeader(
    val title: String,
    val author: String?,
    val genre: TextGenre,
    /** Lo eligió el usuario; si no, lo propuso la app y se puede confirmar (docs/10 §71b). */
    val genreByUser: Boolean,
    @StringRes val source: Int,
    val wordCount: Int,
    /** 0..1, ordinal y sin calibrar (docs/04 §5.3). */
    val difficulty: Float,
    @StringRes val difficultyLabel: Int,
    /** El porcentaje de calidad de la extracción, solo cuando hay que avisar (docs/05 §7). */
    val lowQualityPercent: Int?,
    val chunksRead: Int,
    val chunkCount: Int,
    /** Los textos del corpus curado no se quitan de la biblioteca (`Removal.NOT_ALLOWED`). */
    val removable: Boolean,
) {
    val finished: Boolean get() = chunkCount > 0 && chunksRead >= chunkCount
}

/** Un capítulo con sus trozos; desplegable cuando el texto tiene títulos (docs/10 §65b). */
data class ChapterSection(
    val id: String,
    /** Vacía si el texto no tiene títulos. */
    val label: String,
    val chunks: List<ChunkRow>,
    val expanded: Boolean,
)

data class ChunkRow(
    val segmentId: String,
    /** Su número entre todos los trozos del texto, desde 1. */
    val number: Int,
    val wordCount: Int,
    val read: Boolean,
)

/** Un trozo al que lleva un botón: seguir, repetir o uno de la lista. */
data class ChunkTarget(
    val segmentId: String,
    val number: Int,
    val total: Int,
    /** La etiqueta de su capítulo; vacía si el texto no tiene títulos. */
    val chapterLabel: String,
)

sealed interface TextDetailIntent {
    /** Abrir un trozo: el de seguir, el de repetir o uno de la lista. */
    data class OpenChunk(val segmentId: String) : TextDetailIntent

    /** Un texto sin trozos: se trocea y se abre el primero. */
    data object ReadWholeText : TextDetailIntent

    data class ToggleChapter(val chapterId: String) : TextDetailIntent

    data object OpenGenrePicker : TextDetailIntent

    data object CloseGenrePicker : TextDetailIntent

    data class ChangeGenre(val genre: TextGenre) : TextDetailIntent

    data object OpenNotes : TextDetailIntent

    data object CloseNotes : TextDetailIntent

    data object AskRemove : TextDetailIntent

    data object CancelRemove : TextDetailIntent

    data object ConfirmRemove : TextDetailIntent

    data object Back : TextDetailIntent
}
