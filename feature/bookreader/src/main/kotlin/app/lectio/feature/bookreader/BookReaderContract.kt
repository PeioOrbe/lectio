package app.lectio.feature.bookreader

import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.HighlightColor
import app.lectio.core.ui.cover.CoverUi
import app.lectio.core.ui.marks.MarkKey
import app.lectio.domain.BookChapter
import app.lectio.domain.ComfortUnavailable
import app.lectio.domain.DeviceContext
import app.lectio.domain.PageSpan
import app.lectio.domain.SearchHit
import app.lectio.domain.TextMarks
import app.lectio.feature.bookreader.page.LaidOutPage
import app.lectio.feature.bookreader.page.LayoutSpec

// El contrato del lector cómodo (fase 11, capa D; capas-cd §2.3): lo que la pantalla enseña, lo que le pide
// al ViewModel y lo que el ViewModel le pide a la navegación. **No es una medida**: nada de aquí lleva un WPM
// (CLAUDE.md, regla 2; G608), y lo que se escribe lo decide la máquina de la sesión cómoda (`ComfortTracker`).

/**
 * Dónde se paró el RSVP al que se mandó «Entrenar desde aquí» (G628): el trozo y la palabra siguiente a la
 * última vista, contada desde 0 dentro del trozo, como `FreeSession.stoppedAt`. Lo escribe la navegación en
 * la entrada del lector cómodo y la ruta lo pasa como [BookReaderIntent.Returned]; el lector aterriza ahí con
 * el ancla **exacta**.
 */
data class ReturnedPlace(
    val segmentId: String,
    val word: Int,
)

/** La página a la vista: una del cuerpo o una de las dos de fin, cada una con sus palabras ([span]). */
sealed interface ShownPage {
    /** Sus palabras globales, `[first, end)`; las de fin no tienen ninguna (`first == end`). */
    val span: PageSpan

    /** Una página del cuerpo, maquetada. [chapter] es el `BookChapter.index` de su capítulo. */
    data class Text(
        val page: LaidOutPage,
        override val span: PageSpan,
        val chapter: Int,
    ) : ShownPage

    /**
     * «Fin del capítulo» (G609): solo existe con las preguntas del capítulo listas (G632). [chapter] es el
     * `BookChapter.index`; [chapterSegmentId], su segmento CHAPTER, el que lleva el cuestionario.
     */
    data class ChapterEnd(
        val chapter: Int,
        val chapterSegmentId: String,
        override val span: PageSpan,
    ) : ShownPage

    /**
     * «Fin» (G583): [finished] si el libro está leído entero («Has leído el libro entero») y, si no, los
     * [chunksLeft] trozos que quedan sin leer («Has llegado al final», con «Ir al primero sin leer»).
     */
    data class BookEnd(
        val finished: Boolean,
        val chunksLeft: Int,
        override val span: PageSpan,
    ) : ShownPage
}

/** Los paneles propios del lector cómodo. Mientras uno está abierto el cronómetro no cuenta (G585). */
sealed interface ReaderSheet {
    /** El panel «Aa»: aplica en vivo y, al cerrarse, decide si la sesión abierta sigue valiendo (G586). */
    data object Aa : ReaderSheet

    /** El índice. */
    data object Toc : ReaderSheet

    /** «Marcadores y subrayados» (G612). */
    data object Marks : ReaderSheet

    /** La búsqueda en el libro (G611), con lo que se busca. */
    data class Search(val query: String) : ReaderSheet

    /** Las apps de diccionario para [word] (G610). */
    data class Dictionary(val word: String) : ReaderSheet

    /**
     * La nota del subrayado [highlightId]; null, la de lo seleccionado, que se subraya al guardarla.
     *
     * Lo seleccionado lo lleva **el panel** ([selected], con su cita [quote]) y no la página: mientras se escribe,
     * la página puede cambiar sola —una provisional por la de verdad (ajuste 13), otras medidas— y cambiar de página
     * quita la selección. Sin esto, «Guardar» no tenía nada que subrayar y la nota se perdía sin decir nada.
     */
    data class Note(
        val highlightId: String?,
        val draft: String,
        val selected: TextSelection? = null,
        val quote: String = "",
    ) : ReaderSheet
}

/**
 * Lo seleccionado en la página a la vista, `[start, end)` en offsets del cuerpo (G626: no sale de la página).
 * [highlightId] es el del subrayado que se tocó, o null si es una selección nueva.
 */
data class TextSelection(
    val start: Int,
    val end: Int,
    val highlightId: String?,
)

/** Lo que enseña el lector cómodo. */
sealed interface BookReaderUiState {
    /** Abriendo el libro o esperando a la primera página. */
    data object Loading : BookReaderUiState

    /** El libro no se abre en páginas, por [reason]: se dice por qué y se vuelve, sin escribir nada. */
    data class Unavailable(val reason: ComfortUnavailable) : BookReaderUiState

    /**
     * Abrir el libro o aterrizar en su primera página falló: unos trozos que no caben en el cuerpo, un fallo al leer
     * del móvil o al cortar las páginas. Se dice y se ofrece «Volver», en vez de dejar la pantalla en blanco para
     * siempre, como pide docs/07 de lo que no puede seguir. No se dice por qué, que no se sabe, ni se promete que la
     * próxima vez saldrá bien. El fallo queda registrado.
     */
    data object Failed : BookReaderUiState

    /**
     * Leyendo. Lo que no es obvio:
     *
     * - [pageInChapter] y [pagesInChapter]: «Página X de Y» **del capítulo** (G607), desde 1. X es null en una
     *   página provisional y en las de fin; Y, hasta que el capítulo está cortado entero.
     * - [minutesLeft]: «quedan aprox. N min del capítulo» (G608), del ritmo de este libro en páginas; null sin datos.
     *   **Nunca** un WPM.
     * - [bookPercent] y [sliderWord]: el porcentaje del libro y la palabra del deslizador, en el ancla si cae en
     *   la página (dice lo mismo que la ficha) y si no en su primera palabra. [chapterTicks], dónde empieza cada
     *   capítulo a partir del segundo, en fracción del libro.
     * - [chapterIndex]: el `BookChapter.index` del capítulo de la página (el del índice).
     * - [screenHeld]: la pantalla se mantiene encendida; se suelta a los 10 min 🟦 sin tocar nada (G620).
     * - [chapterQuiz]: las preguntas listas del capítulo de la página (G632), o null; [chapterQuizzes], las de
     *   cada capítulo que las tiene, por su segmento (ajuste 8: el índice ofrece «Preguntas (N)»).
     * - [readChapters]: los `BookChapter.index` de los capítulos con todos sus trozos leídos (la marca del índice).
     * - [bookQuizVisible]: «Fin» ofrece el cuestionario del libro, con la regla de la ficha (`visible`).
     * - [searchHits] son los aciertos de la búsqueda [searchedFor], que es la consulta que ya se buscó: mientras lo
     *   que se escribe no es esa, la búsqueda no ha dicho nada de ello todavía. null antes de la primera.
     * - [pageVersion]: cambia con la página, las marcas o la selección: el lienzo la lee al dibujar.
     * - [percentAt]: el porcentaje del libro en el offset de una marca, con la regla de la ficha
     *   (`BodyWordMap.percentAt` de `wordAt`): el de cada marca en «Marcadores y subrayados». Es un **sitio** y no
     *   lo leído. Ya está calculado cuando llega la marca —fuera del hilo principal y sin tocar las palabras de la
     *   página, `MarkPercents`—: pedirlo no tokeniza nada. Es siempre la misma función mientras el libro está
     *   abierto, así que no cambia la igualdad del estado de una pasada a otra.
     * - [author] y [cover]: la cabecera del índice (G671), con [title]. [cover] es la portada que se buscó una vez
     *   al abrir el libro —la real de un EPUB que la trae o la generada, con el autor corto en el pie—; null, sin
     *   cabecera. [author] es el autor entero, como lo guardó la importación; null si no lo tiene.
     * - [before] y [after]: con el desplazamiento continuo, la página de antes y la de después de [page], para
     *   pintarlas encima y debajo mientras se desliza; null si no hay o todavía no se sabe. Pasando página, null.
     */
    data class Reading(
        val title: String,
        val chapterLabel: String,
        val page: ShownPage,
        val pageInChapter: Int?,
        val pagesInChapter: Int?,
        val minutesLeft: Int?,
        val bookPercent: Int,
        val sliderWord: Int,
        val totalWords: Int,
        val chapterTicks: List<Float>,
        val comfort: ComfortPreferences,
        val tablet: Boolean,
        val bars: Boolean,
        val sheet: ReaderSheet?,
        val selection: TextSelection?,
        val bookmarked: Boolean,
        val canTrain: Boolean,
        val screenHeld: Boolean,
        val marks: TextMarks,
        val searchHits: List<SearchHit>,
        val searchedFor: String?,
        val chapters: List<BookChapter>,
        val chapterIndex: Int,
        val chapterQuiz: Int?,
        val chapterQuizzes: Map<String, Int>,
        val readChapters: Set<Int>,
        val bookQuizVisible: Boolean,
        val pageVersion: Int,
        val percentAt: (bodyOffset: Int) -> Int,
        val author: String? = null,
        val cover: CoverUi? = null,
        val before: ShownPage? = null,
        val after: ShownPage? = null,
    ) : BookReaderUiState {
        /** «Quedan N páginas del capítulo»: solo con X e Y conocidos; 0 es «Última página del capítulo». */
        val pagesLeftInChapter: Int?
            get() = if (pageInChapter != null && pagesInChapter != null) pagesInChapter - pageInChapter else null

        /**
         * Si las teclas de volumen pasan página ahora (G636): con la opción activada y sin panel ni selección
         * abiertos. Si no, la pantalla no las consume y cambian el volumen como siempre.
         */
        val volumeKeysTurnPages: Boolean
            get() = comfort.volumeKeys && sheet == null && selection == null

        /**
         * Si la barra ofrece el marcador de la página: solo en una página del cuerpo con texto, que es donde poner o
         * quitar un marcador hace algo. En «Fin del capítulo» y «Fin» no sale, como la píldora de entrenar: un botón
         * que dice «Poner un marcador en esta página» y no pone nada sería mentir.
         */
        val canBookmark: Boolean
            get() = (page as? ShownPage.Text)?.page?.let { it.startOffset < it.endOffset } == true
    }
}

/** Lo que la pantalla le pide al lector cómodo. */
sealed interface BookReaderIntent {
    /** La página siguiente (toque a la derecha, deslizar, bajar el volumen). */
    data object Next : BookReaderIntent

    /** La página anterior. */
    data object Previous : BookReaderIntent

    /** Sacar o esconder las barras. */
    data object ToggleBars : BookReaderIntent

    /** El deslizador, al soltarlo: aterriza en la página de la palabra global [word] (un salto, G581). */
    data class Seek(val word: Int) : BookReaderIntent

    /**
     * Ir al offset [bodyOffset] del cuerpo: un acierto de la búsqueda, un marcador, un subrayado o un capítulo
     * del índice (su `bodyStart`). Aterriza en la página de la palabra de ese offset; es un salto (G581).
     */
    data class JumpToOffset(val bodyOffset: Int) : BookReaderIntent

    /**
     * Un resultado de la búsqueda (G611): aterriza en su página como [JumpToOffset], esconde las barras —la de
     * abajo tapaba los últimos renglones— y deja seleccionadas las palabras encontradas, para que se vean.
     */
    data class JumpToHit(
        val start: Int,
        val end: Int,
    ) : BookReaderIntent

    /** «Ir al primero sin leer» de «Fin» (G583), con el ancla exacta. */
    data object FirstUnread : BookReaderIntent

    /** «Entrenar desde aquí» (G605, G627): el RSVP de corrido desde la primera palabra de la página. */
    data object TrainFromHere : BookReaderIntent

    /** Las preguntas del capítulo [chapterSegmentId]: desde «Fin del capítulo» o desde el índice (ajuste 8). */
    data class OpenChapterQuiz(val chapterSegmentId: String) : BookReaderIntent

    /** Las preguntas del libro, desde «Fin». */
    data object OpenBookQuiz : BookReaderIntent

    /** Poner o quitar el marcador de la página. */
    data object ToggleBookmark : BookReaderIntent

    /** Seleccionar `[start, end)` del cuerpo, dentro de la página a la vista. */
    data class Select(
        val start: Int,
        val end: Int,
    ) : BookReaderIntent

    data object ClearSelection : BookReaderIntent

    /** Subrayar lo seleccionado en [color], o cambiar el color del subrayado seleccionado. */
    data class Highlight(val color: HighlightColor) : BookReaderIntent

    /** Borrar el subrayado seleccionado, con su nota. */
    data object DeleteHighlight : BookReaderIntent

    /**
     * Quitar una marca desde «Marcadores y subrayados» (G612): el marcador o el subrayado [key], con su nota. Si es
     * el subrayado seleccionado, la selección se va con él. La lista ya pidió confirmación si tenía nota.
     */
    data class DeleteMark(val key: MarkKey) : BookReaderIntent

    /** Guardar la nota del panel [ReaderSheet.Note]; null o en blanco, sin nota. */
    data class SaveNote(val text: String?) : BookReaderIntent

    data class OpenSheet(val sheet: ReaderSheet) : BookReaderIntent

    data object CloseSheet : BookReaderIntent

    /** Lo que se busca, según se escribe. */
    data class Query(val text: String) : BookReaderIntent

    /**
     * Un cambio del panel «Aa», que se guarda en los ajustes y se aplica en vivo. Es un **cambio** ([change]) y no
     * unos ajustes enteros: se aplica a los últimos pedidos, no a los que pintaba el panel al tocarlo. Hasta que la
     * página nueva está cortada el panel puede seguir enseñando los de antes, y con ajustes enteros dos toques
     * seguidos de «A+» subían un solo paso, y «A+» y enseguida «Anchos» deshacía el tamaño.
     */
    data class ChangeComfort(val change: (ComfortPreferences) -> ComfortPreferences) : BookReaderIntent

    /**
     * Las medidas de la pantalla. [LayoutSpec.comfort] no cuenta: el lector pone el de los ajustes, así que la
     * ruta puede mandar cualquiera.
     */
    data class Layout(val spec: LayoutSpec) : BookReaderIntent

    /** El dispositivo con que se abren las sesiones; llega antes de la primera página. */
    data class Device(val device: DeviceContext) : BookReaderIntent

    /** El regreso del RSVP (G628): la ruta lo manda en cuanto lo ve y lo da por atendido. */
    data class Returned(val place: ReturnedPlace) : BookReaderIntent

    /** `ON_PAUSE` o `ON_STOP`: se guarda lo leído y el cronómetro se para. */
    data object Background : BookReaderIntent

    /** De vuelta a primer plano. */
    data object Foreground : BookReaderIntent

    /** La ventana gana o pierde el foco (la cortina de notificaciones): el cronómetro se para sin foco. */
    data class Focus(val focused: Boolean) : BookReaderIntent

    /** Cualquier toque o paso de página: reinicia el plazo de la pantalla encendida (G620). */
    data object Touched : BookReaderIntent

    /** «Atrás»: cierra la selección, el panel, las barras y, si no queda nada, sale. */
    data object Back : BookReaderIntent

    /**
     * Salir ya, **sin** recorrer el orden de [Back]: la flecha de la barra de arriba, «Cerrar el libro» de «Fin» y
     * «Volver» de «No disponible». Sale como [Back] cuando no queda nada que cerrar: guarda y cierra la sesión,
     * espera a que esté escrito y pide [BookReaderEvent.Exit]. Con las barras a la vista, [Back] solo las escondería.
     */
    data object Leave : BookReaderIntent
}

/** Lo que el lector cómodo le pide a la navegación. */
sealed interface BookReaderEvent {
    /** Salir, con la sesión ya guardada y cerrada. */
    data object Exit : BookReaderEvent

    /**
     * El RSVP de corrido desde la palabra [startWord] del trozo [segmentId], contada desde 0 dentro del trozo
     * (G605), con la sesión cómoda ya guardada y cerrada.
     */
    data class Train(
        val textId: String,
        val segmentId: String,
        val startWord: Int,
    ) : BookReaderEvent

    /** El cuestionario del capítulo [chapterSegmentId], o el del libro con null, encima de las páginas. */
    data class OpenQuiz(
        val textId: String,
        val chapterSegmentId: String?,
    ) : BookReaderEvent
}

/** Lo encontrado [hit], seleccionado, si cae entero en esta página del cuerpo; si no, null. */
internal fun ShownPage?.selectionOf(hit: BookReaderIntent.JumpToHit): TextSelection? {
    val page = (this as? ShownPage.Text)?.page ?: return null
    val inside = hit.start < hit.end && hit.start >= page.startOffset && hit.end <= page.endOffset
    return if (inside) TextSelection(hit.start, hit.end, null) else null
}

/**
 * Las páginas de al lado de la que se ve, para el desplazamiento continuo: [before] la de antes y [after] la de
 * después; null si no hay o no se ha buscado todavía.
 */
internal data class PageNeighbours(
    val before: ShownPage?,
    val after: ShownPage?,
) {
    companion object {
        val NONE = PageNeighbours(null, null)

        /** Al pasar página desde [from], esa es ya una de las de al lado: la de antes si se avanzó ([forward]). */
        fun cameFrom(
            from: ShownPage?,
            forward: Boolean,
        ): PageNeighbours = if (forward) PageNeighbours(from, null) else PageNeighbours(null, from)
    }
}
