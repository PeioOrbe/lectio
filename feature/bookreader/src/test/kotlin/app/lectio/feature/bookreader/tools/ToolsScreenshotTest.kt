package app.lectio.feature.bookreader.tools

import android.content.Context
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.OvalShape
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioReaderTheme
import app.lectio.core.designsystem.theme.colors
import app.lectio.core.model.BookmarkRecord
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.HighlightRecord
import app.lectio.core.model.ReaderTheme
import app.lectio.core.testing.LectioScreenshots
import app.lectio.domain.BookChapter
import app.lectio.domain.BookSearch
import app.lectio.domain.TextMarks
import app.lectio.feature.bookreader.BookSamples
import app.lectio.feature.bookreader.RichPages
import app.lectio.feature.bookreader.page.BookLayoutInput
import app.lectio.feature.bookreader.page.BookPaginator
import app.lectio.feature.bookreader.page.HighlightPaths
import app.lectio.feature.bookreader.page.LaidOutPage
import app.lectio.feature.bookreader.page.PHONE_QUALIFIERS
import app.lectio.feature.bookreader.page.PageHitTester
import app.lectio.feature.bookreader.page.PaginatorFactory
import app.lectio.feature.bookreader.page.decorationColor
import app.lectio.feature.bookreader.page.drawComfortPage
import app.lectio.feature.bookreader.page.highlightColor
import com.github.takahirom.roborazzi.captureRoboImage
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import java.time.Instant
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
 * Las herramientas del lector cómodo (§5 «Herramientas») en el móvil de las capturas, en sepia —el tema de fábrica—
 * y sobre el Quijote de [BookSamples], como las maquetas «Subrayar, nota y diccionario» y «Nueva · Marcadores y
 * subrayados». Las capturas, en `src/test/screenshots/tools_*.png`:
 *
 * - `selection`: la página de verdad del capítulo I (cortada por el paginador de verdad) con «vellorí» seleccionado
 *   —que ya es un subrayado azul, así que sale su anillo y «Quitar»— y un subrayado amarillo en «lanza en
 *   astillero…»; la barra, colocada por [ToolbarPlacement] sobre el rectángulo de la selección
 *   ([PageHitTester.boundsOf]).
 * - `dictionary` y `dictionary_empty`: la hoja del diccionario con tres apps inventadas, y sin ninguna.
 * - `search`: la búsqueda de «rocin» —sin tilde, que encuentra «rocín», «Rocinante» y «rocines»— con los
 *   aciertos que da [BookSearch] de verdad.
 * - `marks`: «Marcadores y subrayados» con dos marcadores y tres subrayados, uno con nota, como la maqueta. Es
 *   también la captura de `MarksList`, que vive en `:core:ui` y allí no tiene capturas.
 * - `note`: la nota del subrayado de «lanza en astillero…», ya escrita.
 *
 * Las hojas se capturan por su contenido, dentro de un marco que imita la hoja de Material (fondo, velo, asa): una
 * hoja modal de verdad Robolectric la dibuja fuera de la raíz.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = PHONE_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToolsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob())
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val sources = ArrayList<BookPaginator>()

    @After
    fun tearDown() {
        sources.forEach { it.close() }
        scope.cancel()
    }

    @Test
    fun seleccion() {
        val book = BookSamples.quijote()
        val selected = RichPages.rangeOf(book, SELECTED)
        val page = settled(book, selected.first)
        val anchor = checkNotNull(PageHitTester.boundsOf(page, selected.first, selected.last + 1))
        val selection = checkNotNull(HighlightPaths.pathOf(page, selected))
        val yellow = RichPages.rangeOf(book, HIGHLIGHTED) to highlightColor(HighlightColor.YELLOW, THEME)
        // lo seleccionado ya es un subrayado azul: el lector lo pasa como los demás, y la página lo deja bajo la
        // selección, que no pinta ninguna letra sobre dos capas (drawComfortPage)
        val blue = selected to highlightColor(HighlightColor.BLUE, THEME)
        val paints = HighlightPaths.of(page, listOf(yellow, blue))
        paints.shouldNotBeEmpty()
        val existing = highlight("h-vellori", book, SELECTED, HighlightColor.BLUE, note = null)
        val colors = THEME.colors()
        capture("selection") {
            Box(Modifier.fillMaxSize()) {
                Canvas(Modifier.fillMaxSize().background(colors.background)) {
                    drawComfortPage(page, colors.onBackground, decorationColor(colors.onBackground), paints, selection)
                }
                SelectionToolbar(
                    anchor = anchor,
                    existing = existing,
                    theme = THEME,
                    onColor = {},
                    onDelete = {},
                    onNote = {},
                    onDictionary = {},
                    onCopy = {},
                    onSearch = {},
                    onWebMeaning = {},
                )
            }
        }
    }

    @Test
    fun diccionarioConApps() {
        val apps = listOf(
            app("org.example.dictionary", "Diccionario", 0xFF7A4B2A.toInt()),
            app("org.example.translator", "Traductor", 0xFF4C7EC2.toInt()),
            app("org.example.encyclopedia", "Enciclopedia", 0xFF5CA36B.toInt()),
        )
        capture("dictionary") { SheetOverPage { DictionarySheetContent(SELECTED, apps, onPick = {}, onWeb = {}) } }
    }

    @Test
    fun diccionarioSinApps() {
        capture("dictionary_empty") {
            SheetOverPage { DictionarySheetContent(SELECTED, emptyList(), onPick = {}, onWeb = {}) }
        }
    }

    @Test
    fun busqueda() {
        val book = BookSamples.quijote()
        val chapters = chaptersOf(book)
        val hits = BookSearch(book.body).find(QUERY, chapters)
        hits.shouldNotBeEmpty()
        // «rocín», «Rocinante» y «rocines»: sin mayúsculas ni tildes, todos son «rocin»
        hits.map { book.body.substring(it.start, it.end).lowercase().replace('í', 'i') }.distinct() shouldBe
            listOf(QUERY)
        capture("search") {
            SheetOverPage {
                SearchSheetContent(QUERY, hits, searchedFor = QUERY, chapters, onQuery = {}, onPick = {})
            }
        }
    }

    @Test
    fun marcas() {
        val book = BookSamples.quijote()
        val chapters = chaptersOf(book)
        val marks = TextMarks(
            bookmarks = listOf(
                bookmark("b-1", book, chapters[0].bodyStart),
                bookmark("b-2", book, chapters[1].bodyStart),
            ),
            highlights = listOf(
                highlight("h-1", book, HIGHLIGHTED, HighlightColor.YELLOW, note = NOTE),
                highlight("h-2", book, SELECTED, HighlightColor.BLUE, note = null),
                highlight("h-3", book, BOOKS, HighlightColor.GREEN, note = null),
            ),
        )
        capture("marks") {
            SheetOverPage {
                MarksSheetContent(
                    marks = marks,
                    chapters = chapters,
                    percentAt = { it * PERCENT / book.body.length },
                    theme = THEME,
                    onOpen = {},
                    onDelete = {},
                    onEditNote = {},
                    onClose = {},
                    bookTitle = TITLE,
                )
            }
        }
    }

    @Test
    fun nota() {
        capture("note") {
            SheetOverPage { NoteEditorSheetContent(HIGHLIGHTED, NOTE, onSave = {}, onCancel = {}) }
        }
    }

    /** La página de verdad de [book] que lleva [anchor], cortada con los ajustes de fábrica en esta pantalla. */
    private fun settled(
        book: BookLayoutInput,
        anchor: Int,
    ): LaidOutPage {
        val spec = RichPages.screenSpec(context, ComfortPreferences(theme = THEME))
        val source = PaginatorFactory(context).create(book, spec, scope) as BookPaginator
        sources += source
        return runBlocking { RichPages.settledPage(source, book, anchor) }
    }

    /** Pinta [content] en el tema del lector y la compara con `tools_<name>.png`. */
    private fun capture(
        name: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent { LectioReaderTheme(THEME) { content() } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/tools_$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    private companion object {
        /** El de fábrica del lector cómodo (G589). */
        val THEME = ReaderTheme.SEPIA

        const val TITLE = "El ingenioso hidalgo don Quijote de la Mancha"
        const val SELECTED = "vellorí"
        const val HIGHLIGHTED = "lanza en astillero, adarga antigua, rocín flaco y galgo corredor"
        const val BOOKS = "se daba a leer libros de caballerías con tanta afición y gusto"
        const val NOTE = "Los cuatro atributos del hidalgo pobre: buscar qué es «adarga»."
        const val QUERY = "rocin"
        const val PERCENT = 100
        const val BOOKMARK_QUOTE_CHARS = 80
        val CREATED: Instant = Instant.parse("2026-10-17T10:00:00Z")

        /** Los capítulos de [book] como los da el lector: sus palabras, sumando las de sus trozos. */
        fun chaptersOf(book: BookLayoutInput): List<BookChapter> {
            var words = 0
            return book.chapters.map { chapter ->
                val inChapter = book.chunks
                    .filter { it.bodyStart in chapter.bodyStart until chapter.bodyEnd }
                    .sumOf { it.words }
                BookChapter(
                    index = chapter.index,
                    segmentId = chapter.segmentId,
                    label = chapter.label,
                    bodyStart = chapter.bodyStart,
                    bodyEnd = chapter.bodyEnd,
                    firstWord = words,
                    endWord = words + inChapter,
                ).also { words += inChapter }
            }
        }

        /** Un marcador en [at] con los primeros caracteres de su sitio como cita, como los pone `MarkActions`. */
        fun bookmark(
            id: String,
            book: BookLayoutInput,
            at: Int,
        ) = BookmarkRecord(
            id = id,
            textId = "quijote",
            bodyOffset = at,
            quote = book.body.substring(at, minOf(book.body.length, at + BOOKMARK_QUOTE_CHARS)),
            createdAt = CREATED,
        )

        /** El subrayado de [phrase], que sale una sola vez en [book], con su cita exacta. */
        fun highlight(
            id: String,
            book: BookLayoutInput,
            phrase: String,
            color: HighlightColor,
            note: String?,
        ): HighlightRecord {
            val range = RichPages.rangeOf(book, phrase)
            return HighlightRecord(
                id = id,
                textId = "quijote",
                startOffset = range.first,
                endOffset = range.last + 1,
                quote = phrase,
                color = color,
                note = note,
                createdAt = CREATED,
                updatedAt = CREATED,
            )
        }

        /** Una app inventada con un icono redondo de un color. */
        fun app(
            packageName: String,
            label: String,
            argb: Int,
        ) = ProcessTextApp(
            packageName = packageName,
            activityName = "$packageName.ProcessText",
            label = label,
            icon = ShapeDrawable(OvalShape()).apply { paint.color = argb },
        )
    }
}

/**
 * Una hoja de Material pintada en su sitio, sin ventana: la página vacía del tema, el velo de la hoja modal y, abajo,
 * la superficie con su asa y [content]. Es lo que se ve con la hoja abierta.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SheetOverPage(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.fillMaxSize().background(BottomSheetDefaults.ScrimColor))
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            shape = BottomSheetDefaults.ExpandedShape,
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Column {
                BottomSheetDefaults.DragHandle(Modifier.align(Alignment.CenterHorizontally))
                content()
            }
        }
    }
}
