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
    /** La ficha no se pudo leer. No es lo mismo que no existir: aquí lo que falló fue leerla. */
    val failed: Boolean = false,
    val content: TextDetailContent? = null,
    /** El mensaje de lo que pasó al quitarlo; mientras es null, el texto sigue ahí. */
    @StringRes val removedMessage: Int? = null,
    /** El diálogo de confirmación de «quitar de la biblioteca». */
    val removeAsked: Boolean = false,
    /** El selector de género (docs/10 §71b). */
    val genrePickerOpen: Boolean = false,
    /** Las notas al pie (docs/10 §63b). null = la hoja está cerrada; vacía = abierta y sin notas. */
    val notes: List<String>? = null,
    /** La bibliografía apartada al importar (docs/10 §64b), como [notes]: null = hoja cerrada. */
    val bibliography: List<String>? = null,
    /** Un texto de la fase 1 se trocea antes de abrirlo, y eso tarda. */
    val preparing: Boolean = false,
    /**
     * El trozo que la navegación tiene que abrir después de trocear un texto sin trozos. Va en el
     * estado y no por un flujo de eventos: el estado sobrevive a una rotación en mitad del troceo y
     * un evento suelto no —se perdería sin que nadie se enterara—. La pantalla avisa con
     * [TextDetailIntent.ChunkOpened] cuando ya ha navegado.
     */
    val openSegmentId: String? = null,
    /** La última acción que falló, hasta que el usuario cierra el aviso. */
    val error: TextDetailError? = null,
)

/** Lo que pudo salir mal, con lo que se le dice al usuario. */
enum class TextDetailError(@get:StringRes val message: Int) {
    PREPARE(R.string.library_error_prepare),
    REMOVE(R.string.library_error_remove),
    GENRE(R.string.library_error_genre),
    NOTES(R.string.library_error_notes),
    BIBLIOGRAPHY(R.string.library_error_bibliography),
}

/** Lo que se sabe del texto, ya traducido a lo que se pinta. */
data class TextDetailContent(
    val header: TextHeader,
    /** Un elemento con etiqueta vacía = el texto no tiene títulos: van los trozos y nada más. */
    val chapters: List<ChapterSection>,
    val continueWith: ChunkTarget?,
    val repeat: ChunkTarget?,
    val finished: Boolean,
    val noteCount: Int,
    /** Entradas de la bibliografía apartada al importar (docs/10 §64b), como [noteCount]. */
    val bibliographyCount: Int,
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
    /**
     * Se leyó entero antes de que existieran los trozos (`LibraryEntry.readWholeBeforeChunks`). La
     * ficha lo dice con esas palabras en lugar de «0 de N trozos», que de un texto leído no es
     * verdad; releerlo por trozos sigue pendiente, así que no cuenta como terminado.
     */
    val readWholeBeforeChunks: Boolean,
    /** Los textos del corpus curado no se quitan de la biblioteca (`Removal.NOT_ALLOWED`). */
    val removable: Boolean,
) {
    val finished: Boolean get() = chunkCount > 0 && chunksRead >= chunkCount
}

/**
 * Un capítulo con sus trozos; desplegable cuando tiene un título que tocar (docs/10 §65b).
 *
 * [collapsible] y [expanded] salen los dos del mapeo y no de la pantalla, porque si cada uno se
 * decidiera por su cuenta habría capítulos sin cabecera —nada que tocar— y con los trozos plegados.
 * Pasa de verdad: lo que va antes del primer título es un capítulo sin etiqueta (`SegmentPlanner`),
 * o sea el prólogo o la dedicatoria de casi cualquier libro.
 */
data class ChapterSection(
    val id: String,
    /** Vacía si el texto no tiene títulos, o si es el tramo anterior al primero. */
    val label: String,
    val chunks: List<ChunkRow>,
    /** Tiene cabecera que despliega y pliega; sin título no hay nada que tocar. */
    val collapsible: Boolean,
    /** Si no es [collapsible], siempre true: sus trozos no tendrían cómo salir. */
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

    /**
     * Abrir un trozo en el **modo 1**: sin ritmo impuesto, solo cronometrado (docs/07 §2.4).
     *
     * Lo resuelve la navegación en el acto, como [OpenChunk], y no deja rastro en el estado: son
     * dos pantallas distintas y no hay nada que recordar entre una y otra.
     */
    data class ReadConventional(val segmentId: String) : TextDetailIntent

    /**
     * Abrir un trozo en el **modo 5**, fijaciones guiadas (docs/07 §2.3): texto real que no se mueve
     * y una zona que avanza por cada renglón. Lo resuelve la navegación, como [ReadConventional].
     */
    data class ReadGuided(val segmentId: String) : TextDetailIntent

    /**
     * Abrir un trozo en el modo 1 **con marcapasos** (docs/07 §2.4): otro modo, `CONVENTIONAL_PACED`
     * (docs/10 §54d), y no un ajuste del modo 1. Lo resuelve la navegación.
     */
    data class ReadPaced(val segmentId: String) : TextDetailIntent

    /** Un texto sin trozos: se trocea y se abre el primero. */
    data object ReadWholeText : TextDetailIntent

    /** La navegación ya abrió [TextDetailUiState.openSegmentId]: no hay que volver a abrirlo. */
    data object ChunkOpened : TextDetailIntent

    data object DismissError : TextDetailIntent

    data class ToggleChapter(val chapterId: String) : TextDetailIntent

    data object OpenGenrePicker : TextDetailIntent

    data object CloseGenrePicker : TextDetailIntent

    data class ChangeGenre(val genre: TextGenre) : TextDetailIntent

    data object OpenNotes : TextDetailIntent

    data object CloseNotes : TextDetailIntent

    data object OpenBibliography : TextDetailIntent

    data object CloseBibliography : TextDetailIntent

    data object AskRemove : TextDetailIntent

    data object CancelRemove : TextDetailIntent

    data object ConfirmRemove : TextDetailIntent

    data object Back : TextDetailIntent
}
