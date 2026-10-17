package app.lectio.feature.library

import androidx.annotation.StringRes
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.TextGenre
import app.lectio.core.ui.text.BookPlaceLabel

/**
 * La ficha de un texto (docs/05 §6): de dónde salió, cuánto se ha leído, qué toca ahora —seguir o
 * repetir (docs/10 §70d), de corrido si es propio (fase 9)—, sus capítulos con sus trozos, sus lecturas,
 * cada una con su comprensión, y la tarjeta de las preguntas del libro.
 *
 * Valores de presentación, no objetos del dominio (docs/02 §3.1). Sin WPM: la ficha no enseña ninguno
 * (docs/05 §6), y así ninguno puede quedarse sin su comprensión al lado (CLAUDE.md, regla 2).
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
    /**
     * La tarjeta «Preguntas del libro» (fase 9, [BookQuizCard]); null si no sale —un texto del corpus o
     * reservado, o la función apagada sin nada que enseñar— y también si la oferta no se pudo leer: eso
     * no tumba la ficha, que sigue sirviendo para leer.
     */
    val bookQuiz: BookQuizCardUi? = null,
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
    /** Las lecturas del texto, la más reciente primero: las libres y los pasos de las sesiones con plan. */
    val readings: List<ReadingRow> = emptyList(),
    /**
     * «Seguir leyendo» va **de corrido** (fase 9): al acabar un trozo empieza el siguiente, sin resumen ni
     * preguntas por trozo. Solo en un texto propio: el primer uso de un texto curado gasta variantes que
     * solo sirven como medida (docs/06 §2.5, regla 8), así que ese sigue trozo a trozo. Repetir, el modo
     * 1, el marcapasos, el modo 5 y los trozos de la lista van siempre trozo a trozo, con sus preguntas.
     */
    val continuous: Boolean = false,
    /**
     * Dónde va la lectura del libro —capítulo, página y porcentaje— en la palabra por la que sigue
     * «Seguir leyendo». Solo de corrido y con algo que seguir: terminado, lo dice «Terminado».
     */
    val place: BookPlaceLabel? = null,
    /**
     * Hay alguna lectura del texto —un trozo leído o una lectura empezada—: el botón de corrido dice
     * entonces «Seguir leyendo»; sin ninguna, «Empezar a leer».
     */
    val anyReading: Boolean = false,
)

/**
 * Una lectura del texto: un paso que lo leyó, sea el paso 0 de una lectura de un texto o un paso de una
 * sesión con plan (fase 6), con su comprensión o «sin medir».
 *
 * @property key única en la ficha: la sesión y el paso.
 * @property epochDay el día en que empezó, en la zona del dispositivo; la pantalla lo formatea con su idioma.
 * @property chunkNumber su trozo, desde 1; null si leyó el texto entero (fase 1) o el trozo ya no está.
 * @property plan la clase de su sesión; en una lectura de un texto no se dice, basta el modo.
 * @property stepNumber en una sesión con plan, su paso, desde 1, de [stepCount]; null en una de un texto.
 * @property finished dejó el trozo leído: lo vio entero de una vez o lo terminó una continuación que
 *   empezó a mitad (`finishedChunk`, v11); si no, se dice «sin terminar». Una continuación que llegó al
 *   final no está sin terminar, aunque no sea `completed`.
 */
data class ReadingRow(
    val key: String,
    val epochDay: Long,
    val mode: ReadingMode,
    val chunkNumber: Int?,
    val chunkCount: Int,
    val plan: SessionPlanKind,
    val stepNumber: Int?,
    val stepCount: Int?,
    val finished: Boolean,
    val comprehension: ReadingScore,
)

/** La comprensión de una lectura, como se enseña: un porcentaje, un recuento o «sin medir». */
sealed interface ReadingScore {
    /** Sin preguntas respondidas que puntúen: «sin medir», no un cero (docs/00 P1). */
    data object NotMeasured : ReadingScore

    /** La comprensión bruta en porcentaje (docs/10 §76b), con los ítems suficientes para ser una medida. */
    data class Percent(val value: Int) : ReadingScore

    /**
     * Con menos ítems de los que hacen una medida por sí sola (G51) —los tres de un paso del par—, el
     * recuento: «2 de 3» y no un porcentaje que fingiría una resolución que no hay.
     */
    data class Count(
        val correct: Int,
        val of: Int,
    ) : ReadingScore
}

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

    /**
     * «Seguir leyendo» de corrido (fase 9): el lector elige el trozo y la palabra por el marcador, así que
     * no lleva trozo. Lo resuelve la navegación, como [OpenChunk].
     */
    data object ReadContinuously : TextDetailIntent

    /**
     * «Leer en páginas» (fase 11): el lector cómodo, a gusto y fuera de la medida, en el marcador del libro. Solo
     * en un texto propio ([TextDetailContent.continuous]); un curado no se abre en páginas (G579). Lo resuelve la
     * navegación, como [ReadContinuously].
     */
    data object ReadInPages : TextDetailIntent

    /** Abrir el cuestionario del libro desde su tarjeta. Lo resuelve la navegación. */
    data object OpenBookQuiz : TextDetailIntent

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
