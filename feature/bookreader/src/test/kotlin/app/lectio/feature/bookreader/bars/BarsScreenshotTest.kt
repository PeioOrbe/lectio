package app.lectio.feature.bookreader.bars

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.colors
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.ReaderTheme
import app.lectio.core.testing.LectioScreenshots
import app.lectio.feature.bookreader.BookSamples
import app.lectio.feature.bookreader.RichPages
import app.lectio.feature.bookreader.TABLET_QUALIFIERS
import app.lectio.feature.bookreader.end.BookEndPage
import app.lectio.feature.bookreader.end.ChapterEndPage
import app.lectio.feature.bookreader.page.BookPaginator
import app.lectio.feature.bookreader.page.LaidOutPage
import app.lectio.feature.bookreader.page.PHONE_QUALIFIERS
import app.lectio.feature.bookreader.page.PaginatorFactory
import app.lectio.feature.bookreader.page.decorationColor
import app.lectio.feature.bookreader.page.drawComfortPage
import app.lectio.feature.bookreader.sheets.AaSheet
import app.lectio.feature.bookreader.sheets.TocSheet
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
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
 * Las barras, los paneles y las páginas de fin del lector cómodo dibujados de verdad (§5 y §7, grupo `bars_*`),
 * en `src/test/screenshots/bars_*.png`. Las barras y los paneles van **encima de una página de verdad** —la del
 * título del capítulo I del Quijote ([BookSamples]), cortada por el paginador de verdad como en
 * `RichPageScreenshotTest`—, como en la maqueta «Lector cómodo con las barras»; las páginas de fin ocupan el sitio de
 * una página, sobre su fondo. Todo en sepia, el tema de fábrica, salvo `bars_dark`.
 *
 * En el móvil ([BarsPhoneScreenshotTest]):
 *
 * - `two_rows`: las barras en dos filas, con todos sus datos: el marcador puesto, «Quedan 6 páginas del capítulo»,
 *   «quedan aprox. 9 min del capítulo», «Página 3 de 9» y las marcas de capítulo del deslizador.
 * - `without_data`: las mismas sin el capítulo cortado entero ni ritmo de este libro: ni páginas ni minutos (G607 y
 *   G608), solo el porcentaje; sin marcador.
 * - `dark`: `two_rows` en el tema oscuro, para el cromo sacado de otro tema.
 * - `large_font`: `two_rows` con la letra del sistema al 130 %: las barras la siguen y la página no.
 * - `aa`: el panel «Aa» con los ajustes de fábrica, sin velo sobre la página.
 * - `toc`: el índice en el «Capítulo III», con los dos de antes leídos y preguntas listas en ellos, y el primero sin
 *   título; arriba, la cabecera con la portada generada del libro, su título y su autor (G671).
 * - `chapter_end`: «Fin del capítulo» del «Capítulo primero» con 6 preguntas.
 * - `book_end_finished` y `book_end_gaps`: «Fin» con el libro leído entero y con 3 trozos sin leer, los dos con las
 *   preguntas del libro.
 *
 * En la tableta ([BarsTabletScreenshotTest]), `one_row_tablet` —la barra de arriba en una fila— y `aa_tablet`, el
 * panel «Aa» con su ancho máximo de 560 dp.
 *
 * El panel y el índice viven en su propia ventana, así que se capturan con `captureScreenRoboImage`, que compone
 * todas las de la pantalla.
 */
@RunWith(AndroidJUnit4::class)
abstract class BarsScreenshotTest {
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

    /** La página de verdad del título del capítulo I del Quijote, cortada con [theme] en esta pantalla. */
    protected fun titlePage(theme: ReaderTheme = ReaderTheme.SEPIA): LaidOutPage {
        val book = BookSamples.quijote()
        val comfort = ComfortPreferences(theme = theme)
        val spec = RichPages.screenSpec(context, comfort)
        val source = PaginatorFactory(context).create(book, spec, scope) as BookPaginator
        sources += source
        return runBlocking { RichPages.settledPage(source, book, book.chapters.first().bodyStart) }
    }

    /**
     * Pinta la página del título ([titlePage]) a pantalla completa en [theme], con [overlay] encima y la letra del
     * sistema a [fontScale], y la compara con `bars_<name>.png`. Con [wholeScreen], todas las ventanas: la de una hoja
     * también.
     */
    protected fun captureOverPage(
        name: String,
        theme: ReaderTheme = ReaderTheme.SEPIA,
        fontScale: Float = 1f,
        wholeScreen: Boolean = false,
        overlay: @Composable BoxScope.() -> Unit,
    ) {
        val page = titlePage(theme)
        val colors = theme.colors()
        capture(name, theme, fontScale, wholeScreen) {
            Canvas(Modifier.fillMaxSize()) {
                drawComfortPage(page, colors.onBackground, decorationColor(colors.onBackground), emptyList(), null)
            }
            overlay()
        }
    }

    /** Pinta [content] a pantalla completa sobre el fondo de [theme], en su tema, y lo compara con su PNG. */
    @OptIn(ExperimentalRoborazziApi::class)
    protected fun capture(
        name: String,
        theme: ReaderTheme = ReaderTheme.SEPIA,
        fontScale: Float = 1f,
        wholeScreen: Boolean = false,
        content: @Composable BoxScope.() -> Unit,
    ) {
        compose.setContent {
            val base = LocalDensity.current
            // la escala de letra no es un cualificador de recursos: se emula con la densidad (docs/07 §10)
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale * base.fontScale)) {
                Themed(theme) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(theme.colors().background),
                        content = content,
                    )
                }
            }
        }
        compose.waitForIdle()
        val path = "src/test/screenshots/bars_$name.png"
        if (wholeScreen) {
            captureScreenRoboImage(path, roborazziOptions = LectioScreenshots.options)
        } else {
            compose.onRoot().captureRoboImage(path, roborazziOptions = LectioScreenshots.options)
        }
    }
}

/** Las capturas `bars_*` en el móvil de las capturas: 411 × 891 dp a 420 dpi. */
@Config(sdk = [34], qualifiers = PHONE_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BarsPhoneScreenshotTest : BarsScreenshotTest() {
    @Test
    fun barrasEnDosFilas() {
        captureOverPage("two_rows") { Bars(BarData.FULL, tablet = false) }
    }

    @Test
    fun barrasSinDatos() {
        captureOverPage("without_data") { Bars(BarData.EMPTY, tablet = false) }
    }

    @Test
    fun barrasEnOscuro() {
        captureOverPage("dark", ReaderTheme.DARK) { Bars(BarData.FULL, tablet = false) }
    }

    @Test
    fun barrasConLaLetraAl130() {
        captureOverPage("large_font", fontScale = LARGE_FONT_SCALE) { Bars(BarData.FULL, tablet = false) }
    }

    @Test
    fun panelAa() {
        captureOverPage("aa", wholeScreen = true) {
            AaSheet(ComfortPreferences(), onChange = {}, onDismiss = {})
        }
    }

    @Test
    fun indice() {
        captureOverPage("toc", wholeScreen = true) {
            TocSheet(
                chapters = BarsSamples.chapters,
                current = 3,
                read = setOf(0, 1, 2),
                quizzes = mapOf("cap-1" to 6, "cap-2" to 4),
                onPick = {},
                onQuiz = {},
                onDismiss = {},
                cover = BookSamples.quijoteCover(),
                title = BookSamples.QUIJOTE_TITLE,
                author = BookSamples.QUIJOTE_AUTHOR,
            )
        }
    }

    @Test
    fun finDelCapitulo() {
        capture("chapter_end") {
            ChapterEndPage(label = "Capítulo primero", questions = 6, onQuiz = {}, onContinue = {})
        }
    }

    @Test
    fun finConElLibroEntero() {
        capture("book_end_finished") { BookEnd(finished = true, chunksLeft = 0) }
    }

    @Test
    fun finConTrozosSinLeer() {
        capture("book_end_gaps") { BookEnd(finished = false, chunksLeft = 3) }
    }
}

/** Las capturas `bars_*` en la tableta de las capturas 🟦, hasta medir la de verdad con `wm size`: 900 × 1440 dp. */
@Config(sdk = [34], qualifiers = TABLET_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BarsTabletScreenshotTest : BarsScreenshotTest() {
    @Test
    fun barrasEnUnaFila() {
        captureOverPage("one_row_tablet") { Bars(BarData.FULL, tablet = true) }
    }

    @Test
    fun panelAaEnLaTableta() {
        captureOverPage("aa_tablet", wholeScreen = true) {
            AaSheet(ComfortPreferences(), onChange = {}, onDismiss = {})
        }
    }
}

/** Lo que enseñan las barras de una captura: con todos sus datos, o sin los que tardan en llegar. */
private class BarData(
    val bookmarked: Boolean,
    val pagesLeft: Int?,
    val minutesLeft: Int?,
    val page: Int?,
    val pages: Int?,
) {
    companion object {
        val FULL = BarData(bookmarked = true, pagesLeft = 6, minutesLeft = 9, page = 3, pages = 9)
        val EMPTY = BarData(bookmarked = false, pagesLeft = null, minutesLeft = null, page = null, pages = null)
    }
}

/** Las dos barras sobre la página, arriba y abajo, como las pondrá la pantalla del lector. */
@Composable
private fun BoxScope.Bars(
    data: BarData,
    tablet: Boolean,
) {
    TopBar(
        title = BarsSamples.TITLE,
        chapter = "Capítulo primero",
        bookmarked = data.bookmarked,
        tablet = tablet,
        canTrain = true,
        canBookmark = true,
        onBack = {},
        onBookmark = {},
        onToc = {},
        onMarks = {},
        onSearch = {},
        onAa = {},
        onTrain = {},
        modifier = Modifier.align(Alignment.TopCenter),
    )
    BottomBar(
        pagesLeft = data.pagesLeft,
        minutesLeft = data.minutesLeft,
        pageInChapter = data.page,
        pagesInChapter = data.pages,
        percent = BarsSamples.PERCENT,
        word = BarsSamples.WORD,
        total = BarsSamples.TOTAL,
        ticks = BarsSamples.ticks,
        chapters = BarsSamples.chapters,
        onSeek = {},
        modifier = Modifier.align(Alignment.BottomCenter),
    )
}

/** «Fin» del libro de [BarsSamples], con las preguntas del libro. */
@Composable
private fun BookEnd(
    finished: Boolean,
    chunksLeft: Int,
) {
    BookEndPage(
        title = BarsSamples.TITLE,
        finished = finished,
        chunksLeft = chunksLeft,
        bookQuiz = true,
        onFirstUnread = {},
        onBookQuiz = {},
        onClose = {},
    )
}

/** La letra del sistema al 130 % (§7, «barras con la letra al 130 %»). */
private const val LARGE_FONT_SCALE = 1.3f
