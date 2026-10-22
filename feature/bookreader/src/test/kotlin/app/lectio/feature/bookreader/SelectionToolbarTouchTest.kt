package app.lectio.feature.bookreader

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.PageTurnMode
import app.lectio.domain.BookChapter
import app.lectio.domain.PageSpan
import app.lectio.domain.TextMarks
import app.lectio.feature.bookreader.page.BookLayoutInput
import app.lectio.feature.bookreader.page.BookPaginator
import app.lectio.feature.bookreader.page.LaidOutPage
import app.lectio.feature.bookreader.page.PAGE_TAG
import app.lectio.feature.bookreader.page.PHONE_QUALIFIERS
import app.lectio.feature.bookreader.page.PaginatorFactory
import app.lectio.feature.bookreader.tools.SELECTION_TOOLBAR_TAG
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La barra de la selección sobre una página **de verdad** —la del Quijote con «vellorí» seleccionado, cortada por el
 * paginador de verdad—, en la pantalla entera del lector y con sus gestos de verdad (§5 y §4 «Selección y toque»):
 *
 * - lo que cae en el fondo de la tarjeta, fuera de sus botones, se queda en ella: un toque no quita la selección y
 *   mantenerlo pulsado no selecciona la palabra que hay debajo, porque la página que la contiene escucha los mismos
 *   gestos y recibe todo lo que nadie consume;
 * - sus botones siguen funcionando, y «Nota» abre el panel con lo seleccionado y su cita, que así no dependen de la
 *   página (ajuste 13: una provisional puede cambiar por la de verdad con el panel abierto).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = PHONE_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SelectionToolbarTouchTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob())
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val sources = ArrayList<BookPaginator>()
    private val intents = mutableListOf<BookReaderIntent>()

    @After
    fun tearDown() {
        sources.forEach { it.close() }
        scope.cancel()
    }

    @Test
    fun tocarElHuecoDeLaTarjetaNoQuitaLaSeleccion() {
        show()
        compose.onNodeWithTag(SELECTION_TOOLBAR_TAG).performTouchInput { click(gap()) }
        compose.waitForIdle()
        withClue("el toque se queda en la tarjeta: ni quita la selección ni pasa página") { actions().shouldBeEmpty() }
    }

    @Test
    fun mantenerPulsadoElHuecoDeLaTarjetaNoSeleccionaLoDeDebajo() {
        show()
        compose.onNodeWithTag(SELECTION_TOOLBAR_TAG).performTouchInput { longClick(gap()) }
        compose.waitForIdle()
        withClue("la pulsación larga se queda en la tarjeta: no selecciona la palabra que tapa") {
            actions().shouldBeEmpty()
        }
    }

    @Test
    fun susBotonesSiguenFuncionandoYNotaSeLlevaLoSeleccionado() {
        val selection = show()
        compose.onNodeWithContentDescription("Subrayar en amarillo").performClick()
        compose.onNodeWithText("Nota").performClick()
        compose.waitForIdle()
        actions() shouldContainExactly listOf(
            BookReaderIntent.Highlight(HighlightColor.YELLOW),
            BookReaderIntent.OpenSheet(ReaderSheet.Note(null, "", selection, SELECTED)),
        )
    }

    /**
     * Un dedo de verdad casi siempre se mueve un píxel entre bajar y levantar. La tarjeta consumía ese movimiento y
     * sus botones cancelaban el toque: los colores, el diccionario y «Buscar» fallaban la mitad de las veces.
     */
    @Test
    fun unDedoQueSeMueveUnPixelTambienPulsaLosBotones() {
        show()
        val finger: TouchInjectionScope.() -> Unit = {
            down(center)
            moveBy(Offset(1f, 1f))
            up()
        }
        compose.onNodeWithContentDescription("Subrayar en amarillo").performTouchInput(finger)
        compose.onNodeWithText("Diccionario").performTouchInput(finger)
        compose.waitForIdle()
        actions() shouldContainExactly listOf(
            BookReaderIntent.Highlight(HighlightColor.YELLOW),
            BookReaderIntent.OpenSheet(ReaderSheet.Dictionary(SELECTED)),
        )
    }

    /**
     * Con el desplazamiento continuo (G896), subir el dedo más de media página pide la siguiente, una sola vez, como
     * un toque en el lado derecho: por dentro siguen las páginas.
     */
    @Test
    fun desplazandoMasDeMediaPaginaSePideLaSiguiente() {
        val book = BookSamples.quijote()
        val page = settled(book, RichPages.rangeOf(book, SELECTED).first)
        val text = ShownPage.Text(page, PageSpan(0, WORDS), page.section.chapter)
        val state = readingOf(book, page, selection = null).copy(
            comfort = ComfortPreferences(pageTurn = PageTurnMode.SCROLL),
            before = text,
            after = text,
        )
        compose.setContent { BookReaderScreen(state, onIntent = { intents += it }) }
        compose.waitForIdle()
        compose.onNodeWithTag(PAGE_TAG).performTouchInput { swipeUp(startY = height * 0.9f, endY = height * 0.2f) }
        compose.waitForIdle()
        actions() shouldContainExactly listOf(BookReaderIntent.Next)
    }

    /** Pinta la pantalla del lector con «vellorí» seleccionado en su página; devuelve la selección. */
    private fun show(): TextSelection {
        val book = BookSamples.quijote()
        val selected = RichPages.rangeOf(book, SELECTED)
        val page = settled(book, selected.first)
        val selection = TextSelection(selected.first, selected.last + 1, null)
        val state = readingOf(book, page, selection)
        compose.setContent { BookReaderScreen(state, onIntent = { intents += it }) }
        compose.waitForIdle()
        return selection
    }

    /**
     * Un punto del hueco de la fila de colores de la tarjeta, a la derecha de las cuatro muestras: sin «Quitar» —lo
     * seleccionado no es un subrayado—, ahí no hay ningún botón.
     */
    private fun TouchInjectionScope.gap(): Offset = Offset(width - GAP_FROM_RIGHT.toPx(), GAP_FROM_TOP.toPx())

    /** Lo que pidió la pantalla, sin el aviso de cada toque que reinicia la pantalla encendida (G620). */
    private fun actions(): List<BookReaderIntent> = intents.filterNot { it == BookReaderIntent.Touched }

    /** La página de verdad de [book] que lleva [anchor], cortada con los ajustes de fábrica en esta pantalla. */
    private fun settled(
        book: BookLayoutInput,
        anchor: Int,
    ): LaidOutPage {
        val spec = RichPages.screenSpec(context, ComfortPreferences())
        val source = PaginatorFactory(context).create(book, spec, scope) as BookPaginator
        sources += source
        return runBlocking { RichPages.settledPage(source, book, anchor) }
    }

    /** Un estado de lectura con [page] a la vista y [selection], sin barras ni panel; lo demás, lo justo. */
    private fun readingOf(
        book: BookLayoutInput,
        page: LaidOutPage,
        selection: TextSelection?,
    ): BookReaderUiState.Reading {
        val chapters = book.chapters.map {
            BookChapter(it.index, it.segmentId, it.label, it.bodyStart, it.bodyEnd, firstWord = 0, endWord = 0)
        }
        return BookReaderUiState.Reading(
            title = "El ingenioso hidalgo",
            chapterLabel = chapters.first { it.index == page.section.chapter }.label,
            page = ShownPage.Text(page, PageSpan(0, WORDS), page.section.chapter),
            pageInChapter = null,
            pagesInChapter = null,
            minutesLeft = null,
            bookPercent = 0,
            sliderWord = 0,
            totalWords = WORDS,
            chapterTicks = emptyList(),
            comfort = ComfortPreferences(),
            tablet = false,
            bars = false,
            sheet = null,
            selection = selection,
            bookmarked = false,
            canTrain = true,
            screenHeld = true,
            marks = TextMarks.EMPTY,
            searchHits = emptyList(),
            searchedFor = null,
            chapters = chapters,
            chapterIndex = page.section.chapter,
            chapterQuiz = null,
            chapterQuizzes = emptyMap(),
            readChapters = emptySet(),
            bookQuizVisible = false,
            pageVersion = 0,
            percentAt = { 0 },
        )
    }

    private companion object {
        /** Lo seleccionado: una palabra del capítulo I, que sale una sola vez. */
        const val SELECTED = "vellorí"

        /** Las palabras de la página, para el estado: aquí no cuentan. */
        const val WORDS = 100

        /** Dónde cae el toque en el hueco: junto al borde derecho de la tarjeta, en medio de la fila de arriba. */
        val GAP_FROM_RIGHT = 20.dp
        val GAP_FROM_TOP = 28.dp
    }
}
