package app.lectio.feature.bookreader

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.HighlightRecord
import app.lectio.core.testing.LectioScreenshots
import app.lectio.domain.BookChapter
import app.lectio.domain.ComfortUnavailable
import app.lectio.domain.PageSpan
import app.lectio.domain.TextMarks
import app.lectio.feature.bookreader.page.BookLayoutInput
import app.lectio.feature.bookreader.page.BookPaginator
import app.lectio.feature.bookreader.page.LaidOutPage
import app.lectio.feature.bookreader.page.PHONE_QUALIFIERS
import app.lectio.feature.bookreader.page.PaginatorFactory
import com.github.takahirom.roborazzi.captureRoboImage
import io.kotest.assertions.withClue
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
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
 * La pantalla entera del lector cómodo (§5 y §7, grupo `comfort_*`), en `src/test/screenshots/comfort_*.png`: la
 * [BookReaderScreen] de verdad con un estado de lectura montado sobre una página **de verdad** —la del Quijote de
 * [BookSamples] que lleva [HIGHLIGHTED], cortada por el paginador de verdad como en `RichPageScreenshotTest`— y un
 * subrayado amarillo sobre esa frase. Todo con los ajustes de fábrica (sepia, Literata a 19 sp, justificado).
 *
 * En el móvil ([BookReaderPhoneScreenshotTest]) y en la tableta ([BookReaderTabletScreenshotTest]):
 *
 * - `page`: la página sola, sin barras, como se lee.
 * - `bars`: la misma con las dos barras a la vista y todos sus datos: el marcador puesto, «Quedan N páginas del
 *   capítulo», «quedan aprox. 9 min del capítulo», «Página X de Y» y el deslizador con sus marcas de capítulo. En la
 *   tableta, la barra de arriba va en una fila.
 *
 * Solo en el móvil:
 *
 * - `selection`: una selección dentro del subrayado, con sus dos asas y la barra de la selección encima; lo
 *   seleccionado tapa el subrayado (una sola capa bajo cada letra) y el resto del subrayado se sigue viendo.
 * - `unavailable`: «No disponible» de un texto del corpus, con su frase y «Volver».
 *
 * Las palabras de la página, el porcentaje y las marcas del deslizador se cuentan aquí con una expresión regular
 * —letras y cifras seguidas—, que no es el tokenizador: para una captura basta con que sean verosímiles y fijas.
 */
@RunWith(AndroidJUnit4::class)
abstract class BookReaderScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    /** Lo que se añade al nombre de cada PNG: nada en el móvil y `_tablet` en la tableta. */
    protected abstract val suffix: String

    private val scope = CoroutineScope(SupervisorJob())
    protected val context: Context get() = ApplicationProvider.getApplicationContext()
    private val sources = ArrayList<BookPaginator>()

    @After
    fun tearDown() {
        sources.forEach { it.close() }
        scope.cancel()
    }

    @Test
    fun laPaginaSinBarras() {
        capture("page", readingOf(scene(HIGHLIGHTED), bars = false))
    }

    @Test
    fun laPaginaConLasBarras() {
        capture("bars", readingOf(scene(HIGHLIGHTED), bars = true))
    }

    /** La página de verdad del Quijote que lleva [phrase], cortada con los ajustes de fábrica en esta pantalla. */
    protected fun scene(phrase: String): Scene {
        val book = BookSamples.quijote()
        val spec = RichPages.screenSpec(context, ComfortPreferences())
        val source = PaginatorFactory(context).create(book, spec, scope) as BookPaginator
        sources += source
        val page = runBlocking { RichPages.settledPage(source, book, RichPages.offsetOf(book, phrase)) }
        val pages = checkNotNull(source.chapterPageCounts.value[page.section.chapter]) {
            "el capítulo de la página tiene que estar cortado entero"
        }
        return Scene(book, page, pages)
    }

    /**
     * El estado de lectura de [scene]: la página con el subrayado amarillo sobre [HIGHLIGHTED], [bars] y
     * [selection]. Con las barras, el marcador de la página va puesto.
     */
    protected fun readingOf(
        scene: Scene,
        bars: Boolean,
        selection: TextSelection? = null,
    ): BookReaderUiState.Reading {
        val book = scene.book
        val words = WordCount(book.body)
        val total = words.before(book.body.length)
        val chapters = book.chapters.map {
            BookChapter(
                index = it.index,
                segmentId = it.segmentId,
                label = it.label,
                bodyStart = it.bodyStart,
                bodyEnd = it.bodyEnd,
                firstWord = words.before(it.bodyStart),
                endWord = words.before(it.bodyEnd),
            )
        }
        val chapter = chapters.first { it.index == scene.page.section.chapter }
        val span = PageSpan(words.before(scene.page.startOffset), words.before(scene.page.endOffset))
        val pageInChapter = checkNotNull(scene.page.index) + 1
        return BookReaderUiState.Reading(
            title = TITLE,
            chapterLabel = chapter.label,
            page = ShownPage.Text(scene.page, span, chapter.index),
            pageInChapter = pageInChapter,
            pagesInChapter = scene.pages,
            minutesLeft = MINUTES_LEFT,
            bookPercent = percentOf(span.first, total),
            sliderWord = span.first,
            totalWords = total,
            chapterTicks = chapters.drop(1).map { it.firstWord.toFloat() / total },
            comfort = ComfortPreferences(),
            tablet = context.resources.configuration.screenWidthDp >= TABLET_MIN_WIDTH_DP,
            bars = bars,
            sheet = null,
            selection = selection,
            bookmarked = bars,
            canTrain = true,
            screenHeld = true,
            marks = TextMarks(bookmarks = emptyList(), highlights = listOf(highlightOf(book))),
            searchHits = emptyList(),
            searchedFor = null,
            chapters = chapters,
            chapterIndex = chapter.index,
            chapterQuiz = null,
            chapterQuizzes = emptyMap(),
            readChapters = emptySet(),
            bookQuizVisible = false,
            pageVersion = 0,
            percentAt = { offset -> percentOf(words.before(offset), total) },
        )
    }

    /** Pinta [state] con la pantalla del lector a pantalla completa y lo compara con `comfort_<name>.png`. */
    protected fun capture(
        name: String,
        state: BookReaderUiState,
    ) {
        compose.setContent { BookReaderScreen(state, onIntent = {}) }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/comfort_$name$suffix.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /** Una página de verdad, su libro y cuántas páginas tiene su capítulo. */
    protected class Scene(
        val book: BookLayoutInput,
        val page: LaidOutPage,
        val pages: Int,
    )

    /** Las palabras del cuerpo antes de un offset: rachas de letras y cifras. */
    private class WordCount(private val body: String) {
        fun before(offset: Int): Int = WORD.findAll(body.substring(0, offset.coerceIn(0, body.length))).count()
    }

    protected companion object {
        /** El título del libro, largo a propósito: en la barra del móvil se corta con puntos suspensivos. */
        const val TITLE = "El ingenioso hidalgo don Quijote de la Mancha"

        /** Lo que se subraya en amarillo, y la frase cuya página se captura: a mitad del capítulo I. */
        const val HIGHLIGHTED = "el más estraño pensamiento que jamás dio loco en el mundo"

        /** Lo que se selecciona en `selection`: dentro del subrayado. */
        const val SELECTED = "jamás dio loco"

        /** «quedan aprox. 9 min del capítulo». */
        const val MINUTES_LEFT = 9

        private val WORD = Regex("""[\p{L}\p{N}]+""")
        private val CREATED: Instant = Instant.parse("2026-10-17T09:00:00Z")

        /** El subrayado amarillo de [HIGHLIGHTED], sin nota. */
        fun highlightOf(book: BookLayoutInput): HighlightRecord {
            val range = RichPages.rangeOf(book, HIGHLIGHTED)
            return HighlightRecord(
                id = "h1",
                textId = "quijote",
                startOffset = range.first,
                endOffset = range.last + 1,
                quote = HIGHLIGHTED,
                color = HighlightColor.YELLOW,
                note = null,
                createdAt = CREATED,
                updatedAt = CREATED,
            )
        }

        /** El porcentaje del libro con la regla de `BodyWordMap.percentAt`: ⌊100 · palabra / total⌋. */
        fun percentOf(
            word: Int,
            total: Int,
        ): Int = if (total > 0) (PERCENT * word / total).toInt() else 0

        private const val PERCENT = 100L
    }
}

/** Las capturas `comfort_*` en el móvil de las capturas: 411 × 891 dp a 420 dpi. */
@Config(sdk = [34], qualifiers = PHONE_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BookReaderPhoneScreenshotTest : BookReaderScreenshotTest() {
    override val suffix: String = ""

    @Test
    fun unaSeleccionConSusAsasYSuBarra() {
        val scene = scene(SELECTED)
        val selected = RichPages.rangeOf(scene.book, SELECTED)
        withClue("lo seleccionado está entero en la página (G626)") {
            selected.first shouldBeGreaterThanOrEqual scene.page.startOffset
            selected.last + 1 shouldBeLessThanOrEqual scene.page.endOffset
        }
        val state = readingOf(scene, bars = false, selection = TextSelection(selected.first, selected.last + 1, null))
        capture("selection", state)
    }

    @Test
    fun noDisponible() {
        capture("unavailable", BookReaderUiState.Unavailable(ComfortUnavailable.CURATED))
    }
}

/** Las capturas `comfort_*` en la tableta de las capturas 🟦, hasta medir la de verdad con `wm size`: 900 × 1440 dp. */
@Config(sdk = [34], qualifiers = TABLET_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BookReaderTabletScreenshotTest : BookReaderScreenshotTest() {
    override val suffix: String = "_tablet"
}
