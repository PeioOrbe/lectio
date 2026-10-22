package app.lectio.feature.bookreader

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.colors
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.FontFamilyId
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.StyleKind
import app.lectio.core.testing.LectioScreenshots
import app.lectio.feature.bookreader.page.BookLayoutInput
import app.lectio.feature.bookreader.page.BookPaginator
import app.lectio.feature.bookreader.page.HighlightPaths
import app.lectio.feature.bookreader.page.LaidOutPage
import app.lectio.feature.bookreader.page.PHONE_QUALIFIERS
import app.lectio.feature.bookreader.page.PagePaint
import app.lectio.feature.bookreader.page.PaginatorFactory
import app.lectio.feature.bookreader.page.decorationColor
import app.lectio.feature.bookreader.page.drawComfortPage
import app.lectio.feature.bookreader.page.highlightColor
import com.github.takahirom.roborazzi.captureRoboImage
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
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
 * La página rica dibujada de verdad (capa C, G602): los libros de ejemplo ([BookSamples]) cortados por el
 * paginador de verdad ([PaginatorFactory]) en la pantalla de Robolectric y dibujados con [drawComfortPage] sobre
 * el fondo de su tema, a pantalla completa y sin barras —la pantalla del lector cómodo, con sus barras, es de la
 * capa D—. Cada página se elige por un sitio del cuerpo que lleva, nunca por su número.
 *
 * Las capturas, en `src/test/screenshots/rich_*.png`, una por caso y pantalla ([RichPagePhoneScreenshotTest] y
 * [RichPageTabletScreenshotTest]):
 *
 * - `title_sepia`: la página de título del capítulo I del Quijote, con su subtítulo y la negrita del arranque.
 * - `italics`: la de la cursiva del latín y de «Rocinante».
 * - `epigraph`: la primera de Bécquer, con el título, el epígrafe de Garcilaso y el título de dentro «I» si cabe.
 * - `scene`: la del cambio de escena de Bécquer, con sus tres puntos.
 * - `quote`: la de la cita en bloque del capítulo II del Quijote.
 * - `unjustified`: una página de cuerpo del Quijote sin justificar.
 * - `dark`, `light` y `high_contrast`: esa página de cuerpo en los otros tres temas, con un subrayado amarillo
 *   —el primero de `HighlightColor`— para fijar cómo se ve detrás del texto en cada fondo.
 * - `atkinson`: esa página de cuerpo con Atkinson Hyperlegible Next, cuya cursiva es sintética (G590).
 *
 * Todo con los ajustes de fábrica de [ComfortPreferences] salvo lo que cambia el caso.
 */
@RunWith(AndroidJUnit4::class)
abstract class RichPageScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    /** Lo que se añade al nombre de cada PNG: nada en el móvil y `_tablet` en la tableta. */
    protected abstract val suffix: String

    private val scope = CoroutineScope(SupervisorJob())
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val factory by lazy { PaginatorFactory(context) }
    private val sources = ArrayList<BookPaginator>()

    @After
    fun tearDown() {
        sources.forEach { it.close() }
        scope.cancel()
    }

    @Test
    fun paginaDeTituloEnSepia() {
        val book = BookSamples.quijote()
        val chapter = book.chapters.first()
        val page = settled(book, chapter.bodyStart, ComfortPreferences(theme = ReaderTheme.SEPIA))
        page.section.chapter shouldBe 0
        page.index shouldBe 0
        RichPages.textsOf(page) shouldContain chapter.label
        capture("title_sepia", page, ReaderTheme.SEPIA)
    }

    @Test
    fun cursivas() {
        val book = BookSamples.quijote()
        val italic = RichPages.firstSpan(book, StyleKind.ITALIC)
        book.body.substring(italic.start, italic.end) shouldBe "tantum pellis et ossa fuit"
        capture("italics", settled(book, italic.start), DEFAULTS.theme)
    }

    @Test
    fun epigrafe() {
        val book = BookSamples.becquer()
        val page = settled(book, book.chapters.first().bodyStart)
        page.index shouldBe 0
        val epigraph = RichPages.firstSpan(book, StyleKind.QUOTE)
        val firstVerse = book.body.substring(epigraph.start, book.body.indexOf('\n', epigraph.start))
        RichPages.textsOf(page) shouldContain firstVerse
        capture("epigraph", page, DEFAULTS.theme)
    }

    @Test
    fun cambioDeEscena() {
        val book = BookSamples.becquer()
        val scene = RichPages.firstSpan(book, StyleKind.SCENE_BREAK)
        scene.start shouldBe book.chunks[1].bodyStart
        val source = source(book, DEFAULTS)
        val page = runBlocking { RichPages.sceneBreakPage(source, book, scene.start) }
        capture("scene", page, DEFAULTS.theme)
    }

    @Test
    fun citaEnBloque() {
        val book = BookSamples.quijote()
        val quote = RichPages.firstSpan(book, StyleKind.QUOTE)
        val page = settled(book, quote.start)
        page.section.chapter shouldBe 1
        RichPages.textsOf(page).any { it.startsWith("Apenas había el rubicundo Apolo") } shouldBe true
        capture("quote", page, DEFAULTS.theme)
    }

    @Test
    fun sinJustificar() {
        val comfort = DEFAULTS.copy(justified = false)
        capture("unjustified", bodyPage(comfort), comfort.theme)
    }

    @Test
    fun temaOscuroConUnSubrayado() {
        themed("dark", ReaderTheme.DARK)
    }

    @Test
    fun temaClaroConUnSubrayado() {
        themed("light", ReaderTheme.LIGHT)
    }

    @Test
    fun temaDeAltoContrasteConUnSubrayado() {
        themed("high_contrast", ReaderTheme.HIGH_CONTRAST)
    }

    @Test
    fun conAtkinson() {
        val comfort = DEFAULTS.copy(font = FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT)
        capture("atkinson", bodyPage(comfort), comfort.theme)
    }

    /** La página de cuerpo en el tema [theme], con un subrayado amarillo sobre [HIGHLIGHTED]. */
    private fun themed(
        name: String,
        theme: ReaderTheme,
    ) {
        val book = BookSamples.quijote()
        val page = bodyPage(DEFAULTS.copy(theme = theme), book)
        val range = RichPages.rangeOf(book, HIGHLIGHTED)
        val paints = HighlightPaths.of(page, listOf(range to highlightColor(HighlightColor.YELLOW, theme)))
        paints shouldHaveSize 1
        capture(name, page, theme, paints)
    }

    /**
     * La página de cuerpo de los casos de los temas, el justificado y la letra: la del Quijote que lleva
     * [BODY_PHRASE], a mitad del capítulo I y lejos de su título.
     */
    private fun bodyPage(
        comfort: ComfortPreferences,
        book: BookLayoutInput = BookSamples.quijote(),
    ): LaidOutPage {
        val page = settled(book, RichPages.offsetOf(book, BODY_PHRASE), comfort)
        page.section.chapter shouldBe 0
        checkNotNull(page.index) shouldBeGreaterThan 0
        RichPages.textsOf(page) shouldNotContain book.chapters.first().label
        return page
    }

    /** La página de verdad de [book] que lleva [anchor], cortada con [comfort] en esta pantalla. */
    private fun settled(
        book: BookLayoutInput,
        anchor: Int,
        comfort: ComfortPreferences = DEFAULTS,
    ): LaidOutPage = runBlocking { RichPages.settledPage(source(book, comfort), book, anchor) }

    private fun source(
        book: BookLayoutInput,
        comfort: ComfortPreferences,
    ): BookPaginator {
        val source = factory.create(book, RichPages.screenSpec(context, comfort), scope) as BookPaginator
        sources += source
        return source
    }

    /**
     * Dibuja [page] a pantalla completa sobre el fondo de [theme], con el texto y el adorno en sus colores y
     * los subrayados [paints] debajo, y la compara con `rich_<name><suffix>.png`.
     */
    private fun capture(
        name: String,
        page: LaidOutPage,
        theme: ReaderTheme,
        paints: List<PagePaint> = emptyList(),
    ) {
        val colors = theme.colors()
        compose.setContent {
            Canvas(Modifier.fillMaxSize().background(colors.background)) {
                drawComfortPage(page, colors.onBackground, decorationColor(colors.onBackground), paints, null)
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/rich_$name$suffix.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    private companion object {
        /** Los ajustes de fábrica: sepia, Literata a 19 sp, interlineado 1,6, márgenes medios, justificado. */
        val DEFAULTS = ComfortPreferences()

        /** Lo que lleva la página de cuerpo: el párrafo cuarto del capítulo I, que no abre página. */
        const val BODY_PHRASE = "estraño pensamiento"

        /** Lo que se subraya en los casos de los temas, dentro de la página de cuerpo. */
        const val HIGHLIGHTED = "el más estraño pensamiento que jamás dio loco en el mundo"
    }
}

/** La página rica en el móvil de las capturas: 411 × 891 dp a 420 dpi. */
@Config(sdk = [34], qualifiers = PHONE_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RichPagePhoneScreenshotTest : RichPageScreenshotTest() {
    override val suffix: String = ""
}

/** La página rica en la tableta de las capturas 🟦, hasta medir la de verdad con `wm size`: 900 × 1440 dp. */
@Config(sdk = [34], qualifiers = TABLET_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RichPageTabletScreenshotTest : RichPageScreenshotTest() {
    override val suffix: String = "_tablet"
}

/** La tableta de las capturas 🟦 (`capas-cd.md`, «Capturas de Roborazzi»): 900 × 1440 dp a 320 dpi. */
internal const val TABLET_QUALIFIERS = "es-rES-w900dp-h1440dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
