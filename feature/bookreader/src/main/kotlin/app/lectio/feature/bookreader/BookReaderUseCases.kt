package app.lectio.feature.bookreader

import app.lectio.core.model.BookmarkRecord
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.HighlightRecord
import app.lectio.core.ui.cover.CoverArt
import app.lectio.core.ui.cover.CoverUi
import app.lectio.domain.ComfortBook
import app.lectio.domain.ComfortHistory
import app.lectio.domain.ComfortSessions
import app.lectio.domain.CoverLookup
import app.lectio.domain.FindFirstUnread
import app.lectio.domain.MarkActions
import app.lectio.domain.ObserveBookProgress
import app.lectio.domain.ObserveBookQuizOffer
import app.lectio.domain.ObserveTextMarks
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.OpenComfortBook
import app.lectio.engine.tokenizer.LanguageProfile
import app.lectio.feature.bookreader.page.LaidOutPage
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Los casos de uso del lector cómodo (fase 11, capas-cd §2.3), juntos para que el constructor interno del
 * ViewModel —el de los tests— reciba uno solo. **Ninguno es una medida** (G578): no hay aquí ni la sugerencia de
 * partida del adaptativo, ni su cierre, ni los fragmentos del RSVP, ni las sondas de retención, ni las sesiones de
 * entrenamiento, y las sesiones que se abren son las del lector cómodo, por [comfort].
 *
 * - [openBook]: el libro, o por qué no se abre (un curado, uno quitado…), antes de leer nada (G579).
 * - [comfort]: la tanda de sesiones cómodas, que ejecuta lo que pide la máquina (G580–G586).
 * - [progress]: el marcador del libro, donde se abre (G582) y donde se vuelve del RSVP sin resultado.
 * - [overview]: la ficha del texto: qué trozos y capítulos están leídos, «Fin» (G583) y la última sesión.
 * - [offers]: la oferta del cuestionario del libro y la de cada capítulo (G609, G632).
 * - [marks] y [markActions]: los marcadores y subrayados (G594, G612).
 * - [firstUnread]: «Ir al primero sin leer» (G583).
 * - [history]: lo leído en páginas, para «quedan aprox. N min del capítulo» (G608).
 * - [profile]: el idioma con que se cuentan las palabras, el mismo que el del libro abierto: con él se hace el mapa
 *   de palabras propio del porcentaje de las marcas ([MarkPercents]), para no tocar el de la página.
 * - [covers]: dónde está la portada real del libro, para la cabecera del índice (G671, [coverOf]).
 */
@Suppress("LongParameterList") // un caso de uso por dependencia, como los inyecta Hilt
internal class BookReaderUseCases(
    val openBook: OpenComfortBook,
    val comfort: ComfortSessions,
    val progress: ObserveBookProgress,
    val overview: ObserveTextOverview,
    val offers: ObserveBookQuizOffer,
    val marks: ObserveTextMarks,
    val markActions: MarkActions,
    val firstUnread: FindFirstUnread,
    val history: ComfortHistory,
    val profile: LanguageProfile,
    val covers: CoverLookup,
) {
    /**
     * La portada de [book] para la cabecera del índice (G671): la real si [covers] la encuentra —solo la trae un EPUB
     * propio (G666)— y si no la generada, con el autor corto en el pie ([readerCoverOf]). El ViewModel la pide **una
     * vez**, al abrir el libro.
     *
     * Buscarla no es motivo para no abrir el libro: si la búsqueda falla, se dice a [failed] y sale la generada, que
     * es lo mismo que se pinta cuando el fichero de la portada no se deja leer. La cancelación y los `Error` siguen
     * su camino.
     */
    suspend fun coverOf(
        book: ComfortBook,
        failed: (Exception) -> Unit,
    ): CoverUi {
        val text = book.text
        val found = runCatching { covers.pathOf(text) }
        found.exceptionOrNull()?.let { error ->
            if (error is CancellationException || error !is Exception) throw error
            failed(error)
        }
        return readerCoverOf(text.title, text.author, found.getOrNull())
    }
}

/**
 * La portada de un libro en el lector cómodo (G671): [title], el autor corto de [author] en el pie (G640:
 * «M. de Cervantes»), sin pie si no tiene autor, y la portada real de [imagePath] si la hay. La misma regla para
 * el libro abierto ([BookReaderUseCases.coverOf]) y para las muestras de las capturas.
 */
internal fun readerCoverOf(
    title: String,
    author: String?,
    imagePath: String?,
): CoverUi = CoverUi(title, author?.takeIf { it.isNotBlank() }?.let(CoverArt::shortAuthor), imagePath)

/**
 * Las preguntas listas de cada capítulo de [textId] (ajuste 8 y G632), por su segmento CHAPTER: las de los
 * capítulos con algún trozo leído cuya oferta se puede empezar ya (`unavailable == null`), con cuántas tendría el
 * cuestionario (`quizSize`). Un capítulo sin nada leído no puede tenerlas, y no se le pregunta. Una oferta null es
 * «el texto no existe», no «se puede empezar» (D1-d): nunca `offer?.unavailable == null`.
 *
 * Es lo que enseña el índice («Preguntas (N)») y lo que decide si sale «Fin del capítulo».
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun BookReaderUseCases.chapterQuizzes(textId: String): Flow<Map<String, Int>> = overview(textId)
    .map { view -> view?.chapters.orEmpty().filter { e -> e.chunks.any { it.read } }.mapNotNull { it.chapter?.id } }
    .distinctUntilChanged()
    .flatMapLatest { ids ->
        if (ids.isEmpty()) {
            flowOf(emptyMap())
        } else {
            combine(ids.map { id -> offers(textId, id).map { id to it } }) { all ->
                all.mapNotNull { (id, offer) -> offer?.takeIf { it.unavailable == null }?.let { id to it.quizSize } }
                    .toMap()
            }
        }
    }

/**
 * Las marcas que se escriben desde el lector cómodo en [book] (G594 y G612). No son una medida: no tocan ninguna
 * sesión. El ViewModel decide **qué** —la página, lo seleccionado, el subrayado tocado—; aquí solo se escribe.
 */
internal class ReaderMarks(
    private val use: BookReaderUseCases,
    private val book: ComfortBook,
) {
    /** Pone o quita el marcador de [page]; [existing] son los marcadores que el lector tiene a la vista. */
    suspend fun toggleBookmark(
        page: LaidOutPage,
        existing: List<BookmarkRecord>,
    ) = use.markActions.toggleBookmark(book.text.id, book.body, page.startOffset, page.endOffset, existing)

    /** Subraya [selection] en [color] o, si es el subrayado [existing], le cambia el color. */
    suspend fun highlight(
        selection: TextSelection,
        existing: HighlightRecord?,
        color: HighlightColor,
    ) {
        if (existing != null) {
            use.markActions.recolor(existing, color)
        } else {
            use.markActions.highlight(book.text.id, book.body, selection.start, selection.end, color)
        }
    }

    /**
     * La nota [text] —null o en blanco, sin nota— del subrayado [highlightId] o, sin él, de [selection], que se
     * subraya antes en [NOTE_COLOR].
     */
    suspend fun note(
        highlightId: String?,
        selection: TextSelection?,
        text: String?,
    ) {
        val id = highlightId
            ?: selection?.let { use.markActions.highlight(book.text.id, book.body, it.start, it.end, NOTE_COLOR) }
        val h = id?.let { wanted -> use.marks(book.text.id).first().highlights.firstOrNull { it.id == wanted } }
        if (h != null) use.markActions.setNote(h, text?.takeIf { it.isNotBlank() })
    }

    suspend fun remove(highlightId: String) = use.markActions.removeHighlight(highlightId)

    companion object {
        /** El color de lo que se subraya al ponerle una nota sin haberlo subrayado antes. */
        val NOTE_COLOR: HighlightColor = HighlightColor.YELLOW
    }
}
