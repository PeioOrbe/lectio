package app.lectio.feature.importer

import androidx.compose.ui.graphics.ImageBitmap
import app.lectio.core.model.TextGenre

/**
 * Importar un fichero (docs/05 §1, §2, §4 y §5): elegirlo, abrirlo, escoger sus páginas, extraerlo y
 * revisarlo antes de leer. Son valores de presentación, no objetos del dominio: la pantalla se puede
 * previsualizar y capturar sin extractores ni casos de uso.
 */
data class ImportFileUiState(
    val step: ImportStep = ImportStep.Opening,
    /** El nombre del fichero, tal como lo da el sistema; null hasta abrirlo o si no lo da. */
    val fileName: String? = null,
)

/** En qué punto de la importación se está. */
sealed interface ImportStep {
    /** Esperando al selector de ficheros del sistema; [launched] evita abrirlo dos veces al girar. */
    data class Picking(val launched: Boolean = false) : ImportStep

    data object Opening : ImportStep

    /**
     * El PDF pide contraseña (docs/05 §2.1). [attempt] cambia en cada intento para vaciar el campo;
     * la contraseña no pasa por aquí: el diálogo la tiene mientras se escribe y la entrega al abrir.
     */
    data class Password(
        val wrong: Boolean,
        val attempt: Int = 0,
    ) : ImportStep

    /** Qué páginas de un PDF de más de una (docs/05 §5). */
    data class Pages(val selection: PageSelectionUi) : ImportStep

    /**
     * Extrayendo: [done] de [total] (docs/05 §2.1, un PDF grande tarda), contados en [unit]. Con [cleaning], ya
     * extraído, la cadena de limpiadores y las medidas de la primera revisión.
     */
    data class Extracting(
        val done: Int,
        val total: Int,
        val cleaning: Boolean = false,
        val unit: ExtractionUnit = ExtractionUnit.PAGES,
    ) : ImportStep

    /**
     * No hay nada que revisar; [reason] solo en [ImportProblem.UNREADABLE].
     *
     * Con [canChoosePages] se puede volver al selector del mismo PDF sin elegir otro fichero
     * (`ImportFileIntent.ChoosePagesAgain`): las páginas elegidas no tenían texto
     * ([ImportProblem.EMPTY]), o un PDF de varias páginas parece escaneado y puede tener páginas con
     * texto, como el anexo escaneado de un libro digital ([ImportProblem.SCANNED]).
     */
    data class Failed(
        val problem: ImportProblem,
        val reason: String? = null,
        val canChoosePages: Boolean = false,
    ) : ImportStep

    data class Review(val review: ReviewUi) : ImportStep
}

/** En qué cuenta la extracción su progreso: lo que el extractor recorre, con su nombre. */
enum class ExtractionUnit {
    /** Las páginas del PDF original. */
    PAGES,

    /**
     * Las partes del fichero: los documentos de un EPUB, uno por fichero XHTML, o el texto entero de un TXT.
     * No son páginas de ningún lector, y decir «12 de 27 páginas» sería falso (revisión de la capa B, B25).
     */
    PARTS,
}

enum class ImportProblem {
    /** Parece escaneado: sin OCR en la fase 2 (docs/10 §60). */
    SCANNED,

    /** Ningún extractor lo sabe leer. */
    UNSUPPORTED,

    /** Se leyó y no tiene texto de cuerpo. */
    EMPTY,

    UNREADABLE,

    /**
     * Un EPUB con DRM: el extractor lo reconoce y no intenta descifrarlo (G598), y se dice con su propia
     * frase en vez de con el motivo del puerto, que es una constante en español.
     */
    DRM,
}

/**
 * El selector de páginas (docs/05 §5): todo el documento, o lo escrito en el campo (`12-18, 25, 40-`)
 * y lo marcado en las miniaturas, que son la misma selección vista de dos formas.
 */
data class PageSelectionUi(
    val pageCount: Int,
    val wholeDocument: Boolean = true,
    val rangeText: String = "",
    /**
     * Las páginas marcadas (índices desde 0) cuando no es el documento entero: las de lo último que
     * se escribió bien, porque mientras lo escrito no vale las miniaturas enseñan lo anterior.
     */
    val selected: Set<Int> = emptySet(),
    /** Por qué no vale lo escrito; null si vale o si todavía no se ha escrito nada. */
    val error: RangeError? = null,
    /** false si el PDF está cifrado o el sistema no sabe dibujarlo: basta el campo de texto. */
    val thumbnailsAvailable: Boolean = false,
    /** Las miniaturas ya dibujadas, por página; las demás se piden al aparecer en la rejilla. */
    val thumbnails: Map<Int, ImageBitmap> = emptyMap(),
) {
    fun isSelected(page: Int): Boolean = wholeDocument || page in selected

    /** Las páginas que se importarán. */
    val selectedCount: Int get() = if (wholeDocument) pageCount else selected.size

    val canContinue: Boolean get() = wholeDocument || (error == null && selected.isNotEmpty())
}

/** Los errores de `PageRanges.parse`, para explicarlos (docs/05 §5). */
sealed interface RangeError {
    data object Empty : RangeError

    data class Syntax(val item: String) : RangeError

    data class Reversed(
        val item: String,
        val from: Int,
        val to: Int,
    ) : RangeError

    /** [page] desde 1; 0 si se escribió 0. */
    data class OutOfRange(
        val item: String,
        val page: Int,
        val pageCount: Int,
    ) : RangeError
}

/** La pantalla de revisión (docs/05 §4), sin «velocidad sugerida» hasta la fase 5. */
data class ReviewUi(
    val wordCount: Int,
    val paragraphCount: Int,
    val chunkCount: Int,
    val chapterCount: Int,
    val suggestedGenre: TextGenre,
    /** 0..1 (docs/04 §5.3). */
    val difficulty: Double,
    val inflesz: Double?,
    /**
     * La calidad de la extracción como porcentaje entero (docs/05 §7): es la unidad en la que se
     * dice, aquí y en la ficha del texto (`extractionQualityPercent`, en :core:ui). La proporción
     * con dos decimales que llegaba antes prometía una precisión que la fórmula no tiene.
     */
    val qualityPercent: Int,
    val qualityLow: Boolean,
    val title: String,
    val author: String,
    /** El género que se guardará: el propuesto mientras el usuario no elija ([genreChosen]). */
    val genre: TextGenre,
    /** Si el usuario eligió género, aunque fuera el propuesto (docs/10 §71b). */
    val genreChosen: Boolean,
    /** Uno por limpiador, en el orden de `CleanerIds.ORDER`. */
    val cleaners: List<CleanerRowUi>,
    /** Uniones dudosas sin decidir (docs/10 §62b). */
    val pendingJoins: Int,
    /** El principio del texto que se leería, con sus títulos. */
    val preview: List<PreviewBlock>,
    /** Si el texto que se guardaría es uno editado a mano. */
    val edited: Boolean,
    /** Se está volviendo a evaluar la revisión tras un cambio. */
    val evaluating: Boolean = false,
    val saving: Boolean = false,
    val failure: ReviewFailure? = null,
    val sheet: ReviewSheet? = null,
    /** Hay un cambio que descartaría la edición a mano, esperando a que el usuario lo confirme. */
    val confirmDiscardEdit: Boolean = false,
    /**
     * El texto con el que se abre el editor; null si está cerrado. Lo que se escribe se queda en el
     * editor y solo vuelve al guardar (`ImportFileIntent.SaveEditor`): es el documento entero —cientos
     * de miles de caracteres en un libro— y copiarlo en el estado por cada tecla congela la pantalla.
     */
    val editor: String? = null,
    /**
     * Si las páginas significan algo (un PDF de varias): en un TXT todo está en la «página» 1, y un EPUB
     * no tiene páginas.
     */
    val showPages: Boolean = false,
    /** Los caracteres del texto que abriría el editor (`ReviewSnapshot.editable`). */
    val editableChars: Int = 0,
    /**
     * El texto pasa del tope del editor (`ImportFileViewModel.EDITOR_MAX_CHARS`) y no se abre: un solo
     * campo con un libro entero cuelga la pantalla (docs/05 §4). El botón se enseña desactivado y dice
     * por qué.
     */
    val editorTooLong: Boolean = false,
    /**
     * Las cursivas, negritas, citas y cambios de escena que la edición a mano se llevó por delante
     * (`ReviewSnapshot.lostSpans`, G599): los de los párrafos que se cambiaron. 0 sin editar. Se dice junto
     * a «Editado a mano», porque el formato solo se ve en la lectura en páginas y no aquí.
     */
    val lostStyleSpans: Int = 0,
    /**
     * Los que se perdieron porque la edición era demasiado grande para emparejar los párrafos
     * (`ReviewSnapshot.lostSpansByCap`): siguen en el texto con las mismas palabras, así que no se dicen como
     * «de los párrafos que editaste», sino con su propia frase (revisión de la capa B, B21 y B27).
     */
    val lostStyleSpansByCap: Int = 0,
) {
    val titleMissing: Boolean get() = title.isBlank()

    val canStart: Boolean get() = !evaluating && !saving && !titleMissing && wordCount > 0
}

enum class ReviewFailure {
    EVALUATE,
    SAVE,
}

/** Una fila de «Limpiezas aplicadas». */
data class CleanerRowUi(
    /** Uno de `CleanerIds`. */
    val id: String,
    val enabled: Boolean,
    /** La cifra del limpiador (`CleanResult.affected`); 0 si está apagado. */
    val affected: Int,
    /** Si quitó, apartó o cambió algo que se pueda enseñar con [ver]. */
    val hasDetails: Boolean,
)

sealed interface PreviewBlock {
    data class Heading(
        val text: String,
        val level: Int,
    ) : PreviewBlock

    data class Paragraph(val text: String) : PreviewBlock
}

sealed interface ReviewSheet {
    /** Lo que quitó o apartó un limpiador: tachado y en gris, no desaparece sin más (docs/05 §4). */
    data class Removed(
        val cleanerId: String,
        val items: List<RemovedItemUi>,
    ) : ReviewSheet

    /** Las uniones dudosas, cada una con su decisión mientras la hoja está abierta. */
    data class Joins(val items: List<JoinUi>) : ReviewSheet
}

data class RemovedItemUi(
    /** Desde 1; null si el formato no tiene páginas. */
    val page: Int?,
    val text: String,
    /** En un cambio (una unión aplicada), lo que quedó en su lugar; null si se quitó sin más. */
    val replacement: String? = null,
)

data class JoinUi(
    /** `ChangedSpan.key`: por ella se guarda la decisión. */
    val key: String,
    /** Las dos mitades como estaban, con el guion: `concen- tración`. */
    val before: String,
    val after: String,
    val join: Boolean,
)

/** Lo que la pantalla avisa al abrir el lector. */
enum class ImportNotice {
    ALREADY_IN_LIBRARY,
    RESTORED,

    /**
     * El texto está en la biblioteca, pero sus estilos o su portada no se pudieron escribir
     * (`ImportOutcome.assetsFailed`): no es un fallo del guardado, y volver a importar el mismo fichero lo
     * intenta otra vez (revisión de la capa B, B26).
     */
    ASSETS_NOT_SAVED,
}

/** Sucesos de una sola vez: los recoge la Route. */
sealed interface ImportFileEvent {
    /** Guardado: se abre el lector en el primer trozo ([segmentId], null en un texto sin trozos). */
    data class OpenReader(
        val textId: String,
        val segmentId: String?,
        val notice: ImportNotice?,
    ) : ImportFileEvent
}

sealed interface ImportFileIntent {
    data object Back : ImportFileIntent

    // --- el fichero ---
    data object PickerLaunched : ImportFileIntent

    data class Picked(val uri: String) : ImportFileIntent

    data object PickAnother : ImportFileIntent

    /** Vuelve al selector de páginas del mismo PDF, si el fallo lo permite ([ImportStep.Failed.canChoosePages]). */
    data object ChoosePagesAgain : ImportFileIntent

    /** No es una data class: su `toString` no enseña la contraseña, que no se guarda en ningún sitio. */
    class SubmitPassword(val password: String) : ImportFileIntent {
        override fun toString(): String = "SubmitPassword(***)"
    }

    // --- las páginas ---
    data object WholeDocument : ImportFileIntent

    data object SpecificPages : ImportFileIntent

    data class RangeChanged(val text: String) : ImportFileIntent

    data class TogglePage(val page: Int) : ImportFileIntent

    data class ThumbnailNeeded(val page: Int) : ImportFileIntent

    data object ExtractPages : ImportFileIntent

    // --- la revisión ---
    data class TitleChanged(val title: String) : ImportFileIntent

    data class AuthorChanged(val author: String) : ImportFileIntent

    data class GenreChosen(val genre: TextGenre) : ImportFileIntent

    data class ToggleCleaner(val id: String) : ImportFileIntent

    data object ConfirmDiscardEdit : ImportFileIntent

    data object CancelDiscardEdit : ImportFileIntent

    data class ShowRemoved(val cleanerId: String) : ImportFileIntent

    data object ShowJoins : ImportFileIntent

    data class ToggleJoin(val key: String) : ImportFileIntent

    data object ConfirmAllJoins : ImportFileIntent

    data object ApplyJoins : ImportFileIntent

    data object CloseSheet : ImportFileIntent

    data object OpenEditor : ImportFileIntent

    /** [text] es lo que el editor tiene al guardar: lo escrito no viaja tecla a tecla ([ReviewUi.editor]). */
    data class SaveEditor(val text: String) : ImportFileIntent

    data object CloseEditor : ImportFileIntent

    /** Vuelve al texto de la cadena de limpiadores, sin la edición a mano. */
    data object RevertEdit : ImportFileIntent

    data object Start : ImportFileIntent
}
