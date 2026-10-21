package app.lectio.feature.bookreader

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.ComfortPreferences
import app.lectio.domain.BookChapter
import app.lectio.domain.ComfortUnavailable
import app.lectio.domain.PageKind
import app.lectio.domain.PageSpan
import app.lectio.domain.TextMarks
import app.lectio.feature.bookreader.page.LaidOutPage
import app.lectio.feature.bookreader.page.PAGE_TAG
import app.lectio.feature.bookreader.page.PHONE_QUALIFIERS
import app.lectio.feature.bookreader.page.SectionKey
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La ruta del lector cómodo (capas-cd §5 y §6) sin el ViewModel: [BookReaderHost] con un estado que pone el test y
 * los intents apuntados en una lista. Lo que se prueba es lo que solo hace la interfaz —el ciclo de vida, el foco, el
 * regreso del RSVP, «Atrás», las teclas de volumen (con el foco que la pantalla pide ella sola), los toques, las
 * acciones de TalkBack de las páginas de fin, el marcador que no sale en ellas, «No disponible» y «No se pudo abrir»—
 * y que cada evento del lector llegue a su destino. Lo que el lector hace con cada intent (el orden de «Atrás», la
 * sesión) lo prueba `BookReaderViewModelTest`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = PHONE_QUALIFIERS)
class BookReaderRouteTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val intents = mutableListOf<BookReaderIntent>()
    private val events = MutableSharedFlow<BookReaderEvent>(extraBufferCapacity = EVENTS)
    private var state by mutableStateOf<BookReaderUiState>(reading())
    private var returned by mutableStateOf<ReturnedPlace?>(null)
    private var handled = 0
    private var exits = 0
    private val trained = mutableListOf<Triple<String, String, Int>>()
    private val quizzes = mutableListOf<Pair<String, String?>>()

    /** Otra cosa que puede tener el foco, junto a la ruta, si [show] la pone. */
    private val elsewhere = FocusRequester()

    @Test
    fun alComponerseDiceElDispositivoYLaPantallaEntera() {
        show()
        intents.filterIsInstance<BookReaderIntent.Device>() shouldHaveSize 1
        val layout = intents.filterIsInstance<BookReaderIntent.Layout>().last().spec
        layout.widthPx shouldBeGreaterThan 0
        layout.heightPx shouldBeGreaterThan layout.widthPx
        withClue("411 dp de ancho no es una tableta (G618)") { layout.tablet shouldBe false }
    }

    @Test
    @Config(qualifiers = TABLET_QUALIFIERS)
    fun enLaTabletaLaPantallaLoDice() {
        show()
        withClue("900 dp de ancho es una tableta (G618)") {
            intents.filterIsInstance<BookReaderIntent.Layout>().last().spec.tablet shouldBe true
        }
    }

    @Test
    fun elCicloDeVidaMandaBackgroundYForeground() {
        // en STARTED, como al componerse: ON_RESUME llega al pasar a RESUMED y no antes
        val owner = TestLifecycleOwner(Lifecycle.State.STARTED)
        show(owner = owner)
        lifecycleIntents().shouldBeEmpty()

        compose.runOnIdle { owner.move(Lifecycle.State.RESUMED) }
        compose.runOnIdle { owner.move(Lifecycle.State.STARTED) }
        compose.runOnIdle { owner.move(Lifecycle.State.RESUMED) }
        compose.waitForIdle()
        lifecycleIntents() shouldContainExactly listOf(
            BookReaderIntent.Foreground,
            BookReaderIntent.Background,
            BookReaderIntent.Foreground,
        )
    }

    @Test
    fun elFocoDeLaVentanaMandaFocus() {
        val window = FocusWindow()
        show(window = window)
        compose.runOnIdle { window.isWindowFocused = false }
        compose.runOnIdle { window.isWindowFocused = true }
        compose.waitForIdle()
        intents.filterIsInstance<BookReaderIntent.Focus>().map { it.focused } shouldContainExactly
            listOf(true, false, true)
    }

    @Test
    fun elRegresoDelRsvpSeMandaUnaVezYSeDaPorAtendido() {
        show()
        val place = ReturnedPlace("k2", 7)
        compose.runOnIdle { returned = place }
        compose.waitForIdle()
        intents.filterIsInstance<BookReaderIntent.Returned>() shouldContainExactly
            listOf(BookReaderIntent.Returned(place))
        handled shouldBe 1

        // la navegación lo quita al darlo por atendido; volver a componer no lo vuelve a mandar
        compose.runOnIdle { returned = null }
        compose.runOnIdle { state = reading(bars = true) }
        compose.waitForIdle()
        intents.filterIsInstance<BookReaderIntent.Returned>() shouldHaveSize 1
        handled shouldBe 1
    }

    @Test
    fun atrasDelSistemaSeLoPideAlLectorYSoloSaleCuandoElLectorLoDice() {
        state = reading(bars = true, selection = TextSelection(0, 4, null))
        show()
        repeat(BACK_PRESSES) { pressBack() }
        compose.waitForIdle()
        withClue("cada atrás del sistema es un Back: el orden (selección, panel, barras) lo lleva el lector") {
            intents.filterIsInstance<BookReaderIntent.Back>() shouldHaveSize BACK_PRESSES
            intents.filterIsInstance<BookReaderIntent.Leave>().shouldBeEmpty()
            exits shouldBe 0
        }

        compose.runOnIdle { events.tryEmit(BookReaderEvent.Exit) }
        compose.waitForIdle()
        exits shouldBe 1
    }

    @Test
    fun laFlechaDeLaBarraSaleSinRecorrerElOrdenDeAtras() {
        state = reading(bars = true)
        show()
        compose.onNodeWithContentDescription(string(R.string.bookreader_bar_back)).performClick()
        compose.waitForIdle()
        actions() shouldContainExactly listOf(BookReaderIntent.Leave)
    }

    @Test
    fun cerrarElLibroDesdeFinSaleSinRecorrerElOrdenDeAtras() {
        state = reading(page = ShownPage.BookEnd(true, 0, PageSpan(WORDS, WORDS, PageKind.BOOK_END)))
        show()
        compose.onNodeWithText(string(R.string.bookreader_end_close)).performClick()
        compose.waitForIdle()
        actions() shouldContainExactly listOf(BookReaderIntent.Leave)
    }

    @Test
    fun losEventosDelLectorLleganASuDestino() {
        show()
        compose.runOnIdle {
            events.tryEmit(BookReaderEvent.Train("t1", "k3", 12))
            events.tryEmit(BookReaderEvent.OpenQuiz("t1", "cap-1"))
            events.tryEmit(BookReaderEvent.OpenQuiz("t1", null))
        }
        compose.waitForIdle()
        trained shouldContainExactly listOf(Triple("t1", "k3", 12))
        quizzes shouldContainExactly listOf("t1" to "cap-1", "t1" to null)
        exits shouldBe 0
    }

    @Test
    fun lasTeclasDeVolumenPasanPaginaSoloConLaOpcion() {
        show()
        pressVolume(Key.VolumeDown)
        withClue("sin la opción, el volumen es del sistema (G636)") { actions().shouldBeEmpty() }

        compose.runOnIdle { state = reading(comfort = ComfortPreferences(volumeKeys = true)) }
        pressVolume(Key.VolumeDown)
        pressVolume(Key.VolumeUp)
        withClue("bajar el volumen, la siguiente; subirlo, la anterior; una vez por pulsación") {
            actions() shouldContainExactly listOf(BookReaderIntent.Next, BookReaderIntent.Previous)
        }

        intents.clear()
        val selected = TextSelection(0, 4, null)
        compose.runOnIdle {
            state = reading(comfort = ComfortPreferences(volumeKeys = true), selection = selected)
        }
        pressVolume(Key.VolumeDown)
        withClue("con una selección abierta, las teclas no pasan página (G636)") { actions().shouldBeEmpty() }
    }

    /**
     * G636: la pantalla toma el foco ella sola al entrar, y lo vuelve a pedir cada vez que las teclas vuelven a pasar
     * página —al cerrar un panel o quitar la selección—, aunque algo se lo hubiera llevado mientras tanto.
     */
    @Test
    fun laPantallaTomaElFocoAlEntrarYLoRecuperaAlVolverAPasarPagina() {
        val volume = ComfortPreferences(volumeKeys = true)
        state = reading(comfort = volume)
        show(focusElsewhere = true)
        compose.onNodeWithTag(BookReaderTags.SCREEN).assertIsFocused()
        pressVolume(Key.VolumeDown)
        actions() shouldContainExactly listOf(BookReaderIntent.Next)

        // con una selección no pasan página; mientras, otra cosa se lleva el foco
        compose.runOnIdle { state = reading(comfort = volume, selection = TextSelection(0, 4, null)) }
        compose.runOnIdle { elsewhere.requestFocus() }
        compose.onNodeWithTag(BookReaderTags.SCREEN).assertIsNotFocused()
        compose.runOnIdle { state = reading(comfort = volume) }

        withClue("al quitar la selección, la pantalla vuelve a pedir el foco y la tecla pasa página") {
            compose.onNodeWithTag(BookReaderTags.SCREEN).assertIsFocused()
            intents.clear()
            pressVolume(Key.VolumeDown)
            actions() shouldContainExactly listOf(BookReaderIntent.Next)
        }
    }

    /**
     * §5: TalkBack llega a las tres acciones de la página también en «Fin» y en «Fin del capítulo». Las lleva su
     * rótulo, que habla y no tiene hijos —así lo enfoca TalkBack—; la superficie, que en esas páginas no tiene texto y
     * sí controles dentro, no la enfoca.
     */
    @Test
    fun enLasPaginasDeFinElRotuloLlevaLasTresAccionesDeLaPagina() {
        state = reading(page = ShownPage.BookEnd(true, 0, PageSpan(WORDS, WORDS, PageKind.BOOK_END)))
        show()
        endHeadingActs(string(R.string.bookreader_end_book))

        compose.runOnIdle {
            state = reading(page = ShownPage.ChapterEnd(0, "cap-0", PageSpan(WORDS, WORDS, PageKind.CHAPTER_END)))
        }
        endHeadingActs(string(R.string.bookreader_end_chapter))
    }

    /** En «Fin» no hay página que marcar: la barra no ofrece un marcador que no pondría nada (como la píldora). */
    @Test
    fun enLasPaginasDeFinLaBarraNoOfreceElMarcador() {
        state = reading(page = ShownPage.BookEnd(true, 0, PageSpan(WORDS, WORDS, PageKind.BOOK_END)), bars = true)
        show()
        compose.onNodeWithContentDescription(string(R.string.bookreader_bar_toc)).assertExists()
        compose.onNodeWithContentDescription(string(R.string.bookreader_bar_bookmark_add)).assertDoesNotExist()

        compose.runOnIdle { state = reading(bars = true) }
        compose.onNodeWithContentDescription(string(R.string.bookreader_bar_bookmark_add)).assertExists()
    }

    @Test
    fun unToqueEnCadaFranjaDeLaPagina() {
        show()
        tap(SIDE)
        tap(MIDDLE)
        tap(1f - SIDE)
        withClue("30 % · 40 % · 30 %: la anterior, las barras y la siguiente (§5)") {
            actions() shouldContainExactly listOf(
                BookReaderIntent.Previous,
                BookReaderIntent.ToggleBars,
                BookReaderIntent.Next,
            )
        }
        withClue("cada toque reinicia el plazo de la pantalla encendida (G620)") {
            intents.count { it == BookReaderIntent.Touched } shouldBe TAPS
        }
    }

    @Test
    fun conLasBarrasOConUnaSeleccionUnToqueLateralNoPasaPagina() {
        state = reading(bars = true)
        show()
        tap(1f - SIDE)
        compose.runOnIdle { state = reading(selection = TextSelection(0, 4, null)) }
        tap(SIDE)
        actions() shouldContainExactly listOf(BookReaderIntent.ToggleBars, BookReaderIntent.ClearSelection)
    }

    @Test
    fun noDisponibleDiceSuMotivoYVolverSale() {
        state = BookReaderUiState.Unavailable(ComfortUnavailable.CURATED)
        show()
        compose.onNodeWithText(string(R.string.bookreader_unavailable_title)).assertExists()
        compose.onNodeWithText(string(R.string.bookreader_unavailable_curated)).assertExists()

        ComfortUnavailable.entries.forEach { reason ->
            compose.runOnIdle { state = BookReaderUiState.Unavailable(reason) }
            withClue("$reason dice su frase") {
                compose.onNodeWithText(string(reasonOf(reason))).assertExists()
            }
        }

        compose.onNodeWithText(string(R.string.bookreader_unavailable_back)).performClick()
        compose.waitForIdle()
        actions() shouldContainExactly listOf(BookReaderIntent.Leave)
    }

    /** Si abrir el libro falló, no se queda en blanco: lo dice, sin decir por qué, y «Volver» sale. */
    @Test
    fun noSePudoAbrirLoDiceYVolverSale() {
        state = BookReaderUiState.Failed
        show()
        compose.onNodeWithText(string(R.string.bookreader_failed_title)).assertExists()
        compose.onNodeWithText(string(R.string.bookreader_failed_reason)).assertExists()

        compose.onNodeWithText(string(R.string.bookreader_unavailable_back)).performClick()
        compose.waitForIdle()
        actions() shouldContainExactly listOf(BookReaderIntent.Leave)
    }

    // ---- ayudas ----

    /**
     * Compone la ruta con [state], [returned] y los destinos de este test, en [owner] y [window] si se dan; con
     * [focusElsewhere], junto a otra cosa que puede tener el foco ([elsewhere]).
     */
    private fun show(
        owner: LifecycleOwner? = null,
        window: WindowInfo? = null,
        focusElsewhere: Boolean = false,
    ) {
        compose.setContent {
            val lifecycle = owner ?: LocalLifecycleOwner.current
            val windowInfo = window ?: LocalWindowInfo.current
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle, LocalWindowInfo provides windowInfo) {
                BookReaderHost(
                    state = state,
                    events = events,
                    onIntent = { intents += it },
                    returned = returned,
                    onReturnHandled = {
                        handled++
                        returned = null
                    },
                    onExit = { exits++ },
                    onTrainFromHere = { textId, segmentId, word -> trained += Triple(textId, segmentId, word) },
                    onOpenQuiz = { textId, chapter -> quizzes += textId to chapter },
                )
            }
            // otra cosa que puede llevarse el foco: quitárselo con `clearFocus` no basta, porque Android se lo
            // devuelve enseguida al único nodo que lo admite, que es la pantalla
            if (focusElsewhere) Box(Modifier.size(1.dp).focusRequester(elsewhere).focusable())
        }
        compose.waitForIdle()
    }

    /** Lo que el test pide a la pantalla, sin lo que la ruta manda por su cuenta (pantalla, ciclo de vida, foco). */
    private fun actions(): List<BookReaderIntent> = intents.filterNot { it.isRouteHousekeeping() }

    private fun lifecycleIntents(): List<BookReaderIntent> =
        intents.filter { it == BookReaderIntent.Background || it == BookReaderIntent.Foreground }

    private fun BookReaderIntent.isRouteHousekeeping(): Boolean = this is BookReaderIntent.Layout ||
        this is BookReaderIntent.Device ||
        this is BookReaderIntent.Focus ||
        this == BookReaderIntent.Foreground ||
        this == BookReaderIntent.Background ||
        this == BookReaderIntent.Touched

    private fun pressBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
    }

    /**
     * Pulsa [key] en la pantalla **sin pedirle el foco**: la tecla llega a lo que lo tenga, y quien se lo da a la
     * pantalla es ella misma al componerse y cada vez que vuelven a pasar página (G636). Si el test lo pidiera, pasaría
     * aunque la pantalla no lo hiciera, y en el móvil el volumen seguiría siendo del sistema.
     */
    private fun pressVolume(key: Key) {
        compose.waitForIdle()
        compose.onNodeWithTag(BookReaderTags.SCREEN).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    /**
     * El rótulo [label] de una página de fin: un encabezado que habla y no tiene hijos —lo que TalkBack enfoca— con las
     * tres acciones de la página, que mandan, por este orden, la siguiente, la anterior y sacar las barras.
     */
    private fun endHeadingActs(label: String) {
        intents.clear()
        val heading = compose.onNode(
            hasContentDescription(label) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading),
        )
        val node = heading.fetchSemanticsNode()
        withClue("«$label» habla y no tiene hijos: TalkBack lo enfoca") { node.children.shouldBeEmpty() }
        val actions = node.config[SemanticsActions.CustomActions]
        actions.map { it.label } shouldContainExactly listOf(
            string(R.string.bookreader_a11y_next_page),
            string(R.string.bookreader_a11y_previous_page),
            string(R.string.bookreader_a11y_show_controls),
        )
        compose.runOnIdle { actions.forEach { it.action() } }
        actions() shouldContainExactly listOf(
            BookReaderIntent.Next,
            BookReaderIntent.Previous,
            BookReaderIntent.ToggleBars,
        )
    }

    /** Un toque a [fraction] del ancho de la página, a media altura: lejos de las barras, si se ven. */
    private fun tap(fraction: Float) {
        compose.onNodeWithTag(PAGE_TAG).performTouchInput { click(Offset(width * fraction, height / 2f)) }
        compose.waitForIdle()
    }

    private fun string(id: Int): String = context.getString(id)

    /** Una ventana cuyo foco se cambia a mano, como lo cambia la cortina de notificaciones. */
    private class FocusWindow : WindowInfo {
        override var isWindowFocused: Boolean by mutableStateOf(true)
    }

    /** Un ciclo de vida movido a mano. */
    private class TestLifecycleOwner(initial: Lifecycle.State) : LifecycleOwner {
        private val registry = LifecycleRegistry(this).apply { currentState = initial }
        override val lifecycle: Lifecycle get() = registry

        fun move(target: Lifecycle.State) {
            registry.currentState = target
        }
    }

    private companion object {
        const val EVENTS = 8
        const val BACK_PRESSES = 3
        const val TAPS = 3
        const val WORDS = 20

        /** Dentro de la franja lateral de la izquierda (el 30 %), con margen. */
        const val SIDE = 0.1f

        /** El centro de la página. */
        const val MIDDLE = 0.5f

        /**
         * Una página del cuerpo sin maqueta (sin trozos que dibujar): para la ruta solo cuentan sus offsets. Un toque
         * en el centro no cae sobre ningún subrayado, y saca las barras.
         */
        fun textPage(): ShownPage.Text = ShownPage.Text(
            page = LaidOutPage(SectionKey(0, 0), index = 0, startOffset = 0, endOffset = 100, slices = emptyList()),
            span = PageSpan(0, WORDS),
            chapter = 0,
        )

        /** Un estado de lectura con lo justo, y lo que cambia cada test. */
        fun reading(
            page: ShownPage = textPage(),
            bars: Boolean = false,
            selection: TextSelection? = null,
            comfort: ComfortPreferences = ComfortPreferences(),
        ): BookReaderUiState.Reading = BookReaderUiState.Reading(
            title = "Libro",
            chapterLabel = "Capítulo primero",
            page = page,
            pageInChapter = 1,
            pagesInChapter = 3,
            minutesLeft = null,
            bookPercent = 0,
            sliderWord = 0,
            totalWords = WORDS,
            chapterTicks = emptyList(),
            comfort = comfort,
            tablet = false,
            bars = bars,
            sheet = null,
            selection = selection,
            bookmarked = false,
            canTrain = page is ShownPage.Text,
            screenHeld = true,
            marks = TextMarks.EMPTY,
            searchHits = emptyList(),
            searchedFor = null,
            chapters = listOf(BookChapter(0, "cap-0", "Capítulo primero", 0, 100, 0, WORDS)),
            chapterIndex = 0,
            chapterQuiz = null,
            chapterQuizzes = emptyMap(),
            readChapters = emptySet(),
            bookQuizVisible = false,
            pageVersion = 0,
            percentAt = { 0 },
        )
    }
}
