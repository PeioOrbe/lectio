package app.lectio.feature.library

import androidx.annotation.StringRes
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.TextGenre
import app.lectio.core.ui.cover.CoverUi
import app.lectio.core.ui.marks.MarkKey
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.domain.ReadingReservation
import java.time.Duration

/**
 * La ficha de un texto (docs/05 §6, capa E de la fase 11): la cabecera con su portada, dónde va la lectura, «Seguir
 * leyendo» (las páginas) y «Entrenar» (el RSVP de corrido) en un texto propio, y cuatro pestañas —sus capítulos, sus
 * marcas, las preguntas del libro y lo que se puede medir con sus lecturas—. Un curado no tiene pestañas: enseña lo
 * de «Medir» y sus lecturas (G653), y uno reservado no ofrece ninguna lectura (G668).
 *
 * Valores de presentación, no objetos del dominio (docs/02 §3.1). Sin WPM: la ficha no enseña ninguno (docs/05 §6),
 * y así ninguno puede quedarse sin su comprensión al lado (CLAUDE.md, regla 2). El tiempo leído en páginas es
 * tiempo, nunca palabras ni una velocidad (G656).
 */
data class TextDetailUiState(
    /**
     * El texto del que es todo este estado; null en el de partida, que no es de ninguno. En la tableta, la ficha de al
     * lado cambia de libro y el estado del anterior sigue ahí hasta que llega el del nuevo: `TextDetailHost` no pinta
     * ni manda nada de un estado que no es del libro elegido.
     */
    val textId: String? = null,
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
    /** La pestaña «Preguntas» (G670): la tarjeta del cuestionario del libro, o por qué no hay. */
    val quiz: QuizTab = QuizTab.Loading,
    /** La pestaña elegida; vuelve a la primera al cambiar de libro (G653). Sin pestañas, no se mira. */
    val tab: DetailTab = DetailTab.CHAPTERS,
    /** La pestaña «Marcas» (G655). */
    val marks: DetailMarks = DetailMarks(),
    /**
     * El tiempo leído en páginas (G656), para la tarjeta del pie de «Capítulos». [Duration.ZERO] no se enseña: no es
     * «no se ha leído así» (`ObserveTimeReadInPages`), y un fallo al leerlo también lo deja en cero.
     */
    val timeInPages: Duration = Duration.ZERO,
)

/** Lo que pudo salir mal, con lo que se le dice al usuario. */
enum class TextDetailError(@get:StringRes val message: Int) {
    PREPARE(R.string.library_error_prepare),
    REMOVE(R.string.library_error_remove),
    GENRE(R.string.library_error_genre),
    NOTES(R.string.library_error_notes),
    BIBLIOGRAPHY(R.string.library_error_bibliography),

    /** Quitar una marca desde la pestaña «Marcas». */
    MARK(R.string.library_error_mark),
}

/** Las pestañas de un texto propio troceado y sin reserva, siempre las cuatro y en este orden (G653). */
enum class DetailTab { CHAPTERS, MARKS, QUESTIONS, MEASURE }

/** Lo que enseña la pestaña «Preguntas» (G670). */
sealed interface QuizTab {
    /** La oferta aún no se ha leído: no se pinta nada. */
    data object Loading : QuizTab

    /** La tarjeta del cuestionario del libro, como hoy. */
    data class Card(val card: BookQuizCardUi) : QuizTab

    /** La oferta se leyó y la tarjeta no sale: la función está apagada y no hay nada que enseñar. */
    data object Off : QuizTab

    /**
     * La oferta se leyó y el texto no va al modelo del PC (`SummaryPlanner.isEligible`): uno quitado, del corpus o
     * reservado. No es «apagada»: encender la función no cambiaría nada.
     */
    data object NotEligible : QuizTab

    /** La oferta o los ajustes no se pudieron leer: no se sabe si hay preguntas, y se dice así. */
    data object Unreadable : QuizTab
}

/** Lo que se sabe del texto, ya traducido a lo que se pinta. */
data class TextDetailContent(
    val header: TextHeader,
    /**
     * Los capítulos del libro (G654), uno por segmento CHAPTER y en su orden; vacía si ninguno tiene título, y
     * entonces la pestaña lo dice. El tramo anterior al primer título va con su etiqueta vacía.
     */
    val chapters: List<ChapterRow>,
    /** G669: el trozo que «Medir» propone; null si no queda ninguno sin empezar, si está terminado o reservado. */
    val measure: ChunkTarget?,
    /** G669: el número del trozo de «Seguir leyendo» cuando ya tiene palabras leídas y no es [measure]. */
    val startedMarker: Int?,
    /** El último trozo leído, para «Repetir»; null en un reservado (G668). */
    val repeat: ChunkTarget?,
    val finished: Boolean,
    val noteCount: Int,
    /** Entradas de la bibliografía apartada al importar (docs/10 §64b), como [noteCount]. */
    val bibliographyCount: Int,
    /** Sin trozos (un texto de la fase 1): antes de leer hay que trocearlo, y solo hay «Leer». */
    val needsSegments: Boolean,
    /** Las lecturas del texto, la más reciente primero: las libres y los pasos de las sesiones con plan. */
    val readings: List<ReadingRow> = emptyList(),
    /**
     * Un texto propio: lleva las pestañas y los dos botones, «Seguir leyendo» (las páginas) y «Entrenar» (el RSVP de
     * corrido), los dos en el marcador. Un curado no se abre en páginas (G579) y su primera lectura es una medida
     * (regla 8): enseña lo de «Medir» y nada más.
     */
    val continuous: Boolean = false,
    /** G668: con ella, ninguna acción de lectura: ni «Medir», ni los modos, ni «Repetir». */
    val reservation: ReadingReservation? = null,
    /** La línea de progreso bajo la cabecera; null sin ninguna lectura, en un curado o sin trozos. */
    val progress: DetailProgress? = null,
    /**
     * Hay alguna lectura del texto —un trozo leído o una lectura empezada—: el botón dice entonces «Seguir leyendo»;
     * sin ninguna, «Empezar a leer».
     */
    val anyReading: Boolean = false,
    /**
     * No se pudo mirar qué trozos están sin empezar (`FindFreshChunk` falló): [measure] es null y la pestaña lo dice,
     * en lugar de afirmar que no queda ninguno.
     */
    val measureUnknown: Boolean = false,
) {
    /** G653: propio troceado y sin reserva, las cuatro; cualquier otro, ninguna (un curado pinta «Medir» sin barra). */
    val tabs: List<DetailTab>
        get() = if (continuous && !needsSegments && reservation == null) DetailTab.entries else emptyList()
}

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

/**
 * La cabecera de la ficha (G652, G675): la portada con su pie «autor · serie» (G640), el título, el autor y la
 * serie, «EPUB · 48.300 palabras · 18 capítulos» y «Narrativa · Media» con la nota 🟦 de la dificultad.
 */
data class TextHeader(
    val title: String,
    val author: String?,
    val genre: TextGenre,
    /** Lo eligió el usuario; si no, lo propuso la app y se puede confirmar (docs/10 §71b). */
    val genreByUser: Boolean,
    @StringRes val source: Int,
    val wordCount: Int,
    /** La dificultad compuesta en su tramo, con su etiqueta 🟦 de P2 (G675). */
    @StringRes val difficultyLabel: Int,
    /** El porcentaje de calidad de la extracción, solo cuando hay que avisar (docs/05 §7). */
    val lowQualityPercent: Int?,
    val chunksRead: Int,
    val chunkCount: Int,
    /**
     * Se leyó entero antes de que existieran los trozos (`LibraryEntry.readWholeBeforeChunks`): la línea de
     * progreso lo dice con esas palabras en lugar de un lugar al 0 %, que de un texto leído no es verdad.
     */
    val readWholeBeforeChunks: Boolean,
    /** Los textos del corpus curado no se quitan de la biblioteca (`Removal.NOT_ALLOWED`). */
    val removable: Boolean,
    /** La portada, con el pie largo, «autor · serie» (G640). */
    val cover: CoverUi,
    val series: SeriesLabel?,
    /** Los capítulos con título, para «18 capítulos»; 0 no se escribe. */
    val chapterCount: Int,
) {
    val finished: Boolean get() = chunkCount > 0 && chunksRead >= chunkCount
}

/** La serie de un libro y su número en ella, si lo tiene: «Episodios nacionales · 1», «· 2,5». */
data class SeriesLabel(
    val name: String,
    val index: Double?,
)

/** Una fila de «Capítulos» (G654): [label] vacía es «Antes del primer título»; [bodyStart] es su `charStart`. */
data class ChapterRow(
    val id: String,
    val label: String,
    val bodyStart: Int,
    val state: ChapterState,
)

/** «Leído» (todos sus trozos), «Estás aquí» (el del marcador) o nada. */
enum class ChapterState { READ, HERE, NONE }

/** La línea con barra bajo la cabecera. Sin ninguna lectura no sale. */
sealed interface DetailProgress {
    /** A la izquierda el capítulo (o la página del PDF si no hay capítulo), a la derecha el porcentaje. */
    data class At(val place: BookPlaceLabel) : DetailProgress

    /** «Terminado», al 100 %, con la barra llena. */
    data object Finished : DetailProgress

    /** Con trozos leídos detrás del marcador (`readPastSuggestion`): «9 de 10 trozos leídos», sin barra (G643). */
    data class Chunks(
        val read: Int,
        val of: Int,
    ) : DetailProgress

    /**
     * Leído entero antes de que existieran los trozos y sin ninguno leído después: lo dice con esas palabras, sin
     * barra. El marcador está en la palabra 0 y su «0 %» se leería como lo leído (P1).
     */
    data object ReadBeforeChunks : DetailProgress
}

/** Un trozo al que lleva un botón: el que se mide o el que se repite. */
data class ChunkTarget(
    val segmentId: String,
    /** Su número entre todos los trozos del texto, desde 1. */
    val number: Int,
    val total: Int,
    /** La etiqueta de su capítulo; vacía si el texto no tiene títulos o es el tramo anterior al primero. */
    val chapterLabel: String,
    /** Su número dentro de su capítulo, desde 1, de [chunksInChapter]: «Capítulo VII · trozo 3 de 5». */
    val numberInChapter: Int,
    val chunksInChapter: Int,
)

sealed interface TextDetailIntent {
    /** Abrir un trozo con sus preguntas: el que «Medir» propone o el que se repite. */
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
     * «Entrenar» (G652): el RSVP de corrido, que elige el trozo y la palabra por el marcador, así que no lleva trozo.
     * Lo resuelve la navegación.
     */
    data object ReadContinuously : TextDetailIntent

    /**
     * «Seguir leyendo» (G652), o «Leer en páginas» con el libro terminado (G663): el lector cómodo, a gusto y fuera
     * de la medida, en el marcador del libro. Solo en un texto propio; un curado no se abre en páginas (G579). Lo
     * resuelve la navegación, sin offset.
     */
    data object ReadInPages : TextDetailIntent

    /** Abrir el cuestionario del libro desde su tarjeta. Lo resuelve la navegación. */
    data object OpenBookQuiz : TextDetailIntent

    /** La navegación ya abrió [TextDetailUiState.openSegmentId]: no hay que volver a abrirlo. */
    data object ChunkOpened : TextDetailIntent

    data object DismissError : TextDetailIntent

    /** Elegir una pestaña (G653). */
    data class SelectTab(val tab: DetailTab) : TextDetailIntent

    /**
     * Abrir las páginas en el comienzo de un capítulo (G654): un salto, que no cuenta nada y no mueve el marcador. Lo
     * resuelve la navegación, con [bodyStart] como offset.
     */
    data class OpenChapter(val bodyStart: Int) : TextDetailIntent

    /** Abrir las páginas en una marca (G655), con su offset del cuerpo. Lo resuelve la navegación. */
    data class OpenMark(val bodyOffset: Int) : TextDetailIntent

    /** Quitar una marca (G655); un subrayado con nota ya se confirmó en la pantalla. */
    data class DeleteMark(val key: MarkKey) : TextDetailIntent

    data object OpenGenrePicker : TextDetailIntent

    data object CloseGenrePicker : TextDetailIntent

    data class ChangeGenre(val genre: TextGenre) : TextDetailIntent

    data object OpenNotes : TextDetailIntent

    data object CloseNotes : TextDetailIntent

    data object OpenBibliography : TextDetailIntent

    data object CloseBibliography : TextDetailIntent

    /**
     * El enlace del autor en la cabecera (G661): la biblioteca en ese autor, con [author] tal como lo dice la ficha. Lo
     * resuelve la navegación; en la tableta, la pestaña de al lado.
     */
    data class ShowAuthor(val author: String) : TextDetailIntent

    /** El enlace de la serie en la cabecera (G661), como [ShowAuthor], con el nombre de la serie sin su número. */
    data class ShowSeries(val series: String) : TextDetailIntent

    data object AskRemove : TextDetailIntent

    data object CancelRemove : TextDetailIntent

    data object ConfirmRemove : TextDetailIntent

    data object Back : TextDetailIntent
}
