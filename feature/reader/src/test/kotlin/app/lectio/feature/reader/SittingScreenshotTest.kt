package app.lectio.feature.reader

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioReaderTheme
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.core.testing.LectioScreenshots
import app.lectio.core.ui.presentation.screenReaderActive
import app.lectio.core.ui.reading.WindowFocusEffect
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.domain.BookContext
import app.lectio.domain.ReadingMaterial
import app.lectio.engine.ingest.PageMap
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.feature.reader.block.BlockCompiler
import app.lectio.feature.reader.block.BlockRunner
import app.lectio.feature.reader.components.ControlSheetContent
import app.lectio.feature.reader.components.SittingSummaryScreen
import app.lectio.feature.reader.components.readerGeometry
import app.lectio.feature.reader.components.readerTextStyle
import app.lectio.feature.reader.components.textBounds
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Lo que la lectura de corrido (fase 9) añade a la pantalla del lector, en un móvil de 411 dp y en español:
 *
 * - **El resumen de la tanda** al parar y al final del libro, con el lugar en el libro arriba y el WPM real
 *   con «Comprensión: sin medir» justo debajo (CLAUDE.md, regla 2); también con la letra al 200 % (docs/07
 *   §10). La ruta lo pinta dentro de `ReaderDensity`, que deja la letra a escala 1 en todo el lector; esta
 *   captura lo pinta fuera a propósito, para que el resumen —que no es presentación— siga rodando en vez de
 *   cortarse el día que siga la escala del sistema.
 * - **La cuenta atrás de un trozo que abre capítulo**: el título en grande encima del ancla y, arriba, la
 *   línea del lugar en el libro en el sitio de la del trozo. Con el reloj de Compose a mano: la cuenta atrás
 *   corre por fotogramas y así se queda en su «3».
 * - **El diálogo de parar**, que vive en su propia ventana y se captura con `captureScreenRoboImage`.
 * - **Las preguntas del último capítulo terminado** (fase 11, G609), debajo de los botones de siempre; y,
 *   sin captura, que sin ellas no se dice nada del capítulo y que su nota no se repite junto a la del libro.
 *
 * Y, sin captura, lo que las capturas no pueden vigilar solas: que el WPM no sale nunca sin su «sin medir»,
 * qué acciones salen al parar y al acabar el libro, que **con trozos sin terminar no dice «Terminado»**
 * (H13), la línea de la función apagada, que trozo a trozo la cuenta atrás y el diálogo de salir siguen
 * como estaban —las capturas de `ChunkScreenshotTest` no cambian— y que de corrido el panel dice el lugar.
 *
 * Al final, dos cosas del lector que solo sabe la ventana y que un test del ViewModel no alcanza: que con
 * solo un lector de pantalla el diálogo de avisos lo dice (y no sale vacío) y que la escucha del foco de la
 * ventana avisa al perderlo y al recuperarlo (docs/10 §104b), con una ventana falsa.
 * Roborazzi compara las capturas con `src/test/screenshots`; las graba quien integra.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SittingScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    // ---- capturas ----

    @Test
    fun resumenDeUnaTandaParada() {
        captureSummary("sitting_stopped", stopped())
    }

    @Test
    fun resumenAlFinalDelLibroConLasPreguntasDelLibro() {
        captureSummary("sitting_book_end", bookEnd(offer = true))
    }

    /** Parada en la cuenta atrás del primer trozo: sin palabras, en el sitio del WPM se dice que no lo hay. */
    @Test
    fun resumenDeUnaTandaQueNoPresentoNada() {
        captureSummary("sitting_nothing_read", nothingRead())
    }

    @Test
    fun resumenDeUnaTandaParadaConLetraGrande() {
        captureSummary("sitting_stopped_large_font", stopped(), fontScale = LARGE_FONT_SCALE)
    }

    /**
     * Parada a mitad del capítulo 4 con el 3 leído entero y sus preguntas listas (fase 11, G609): el bloque del
     * capítulo debajo de «Seguir leyendo» y «Terminar», con su nombre, el tamaño del cuestionario y la nota.
     */
    @Test
    fun resumenConLasPreguntasDelUltimoCapituloTerminado() {
        captureSummary("sitting_chapter_quiz", stopped(chapterQuiz = chapterQuiz()))
    }

    @Test
    fun laCuentaAtrasDeUnTrozoQueAbreCapituloConLaLineaDelLibro() {
        // el reloj de Compose a mano: un fotograma, y la cuenta atrás se queda en su «3»
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LectioReaderTheme(ReaderTheme.DARK) {
                ReaderScreen(
                    readingState(Phase.COUNTDOWN, continuous = true, chapterCard = CHAPTER),
                    onIntent = {},
                    onOpenSettings = {},
                )
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/continuous_countdown_chapter.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    fun elDialogoDeParar() {
        compose.setContent {
            LectioReaderTheme(ReaderTheme.DARK) {
                ReaderScreen(
                    readingState(Phase.PAUSED, continuous = true, confirmExit = true),
                    onIntent = {},
                    onOpenSettings = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.reader_continuous_stop_title)).assertExists()
        captureScreenRoboImage(
            "src/test/screenshots/continuous_stop_dialog.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    // ---- la regla 2 y las acciones del resumen ----

    /**
     * Regla 2: en las tres caras del resumen —parada, final del libro y final con trozos sin terminar— el
     * WPM real sale, y «sin medir» sale **justo debajo**, antes que las palabras y el tiempo.
     */
    @Test
    fun elWpmRealSaleSiempreConSinMedirJustoDebajo() {
        // una sola composición por test: las tres caras pasan por un estado que se cambia
        var shown by mutableStateOf(stopped())
        compose.setContent {
            LectioReaderTheme(ReaderTheme.DARK) { SittingSummaryScreen(shown, onIntent = {}) }
        }
        for (summary in listOf(stopped(), bookEnd(offer = true), endWithGaps())) {
            shown = summary
            compose.waitForIdle()
            val wpm = boundsOf(context.getString(I18nR.string.reader_summary_wpm_real))
            val unmeasured = boundsOf(context.getString(I18nR.string.reader_summary_comprehension_unmeasured))
            val words = boundsOf(context.getString(I18nR.string.reader_summary_words))
            withClue("«sin medir» justo debajo del WPM en $summary") {
                (unmeasured.top >= wpm.bottom) shouldBe true
                (unmeasured.bottom <= words.top) shouldBe true
            }
        }
    }

    /**
     * Una tanda que no presentó ninguna palabra no tiene WPM (docs/00 P1): ni «WPM real 0» ni otra cifra, sino
     * la frase que lo dice, y «Comprensión: sin medir» sigue saliendo (regla 2).
     */
    @Test
    fun sinPalabrasNoHayFilaDeWpmSinoLaFraseQueLoDice() {
        showSummary(nothingRead())
        compose.onNodeWithText(context.getString(I18nR.string.reader_summary_wpm_real)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.reader_sitting_nothing_read)).assertExists()
        compose.onNodeWithText(context.getString(I18nR.string.reader_summary_comprehension_unmeasured)).assertExists()
    }

    @Test
    fun alPararSeOfreceSeguirLeyendoYNoLasPreguntasDelLibro() {
        val sent = mutableListOf<ReaderIntent>()
        showSummary(stopped(), sent::add)
        compose.onNodeWithText(context.getString(R.string.reader_sitting_title_stopped)).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_sitting_book_questions)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.reader_sitting_continue)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(I18nR.string.reader_summary_finish)).performScrollTo().performClick()
        sent shouldContainExactly listOf(ReaderIntent.ContinueReading, ReaderIntent.Leave)
    }

    @Test
    fun alTerminarElLibroSeOfrecenLasPreguntasDelLibroYNoSeguirLeyendo() {
        val sent = mutableListOf<ReaderIntent>()
        showSummary(bookEnd(offer = true), sent::add)
        compose.onNodeWithText(context.getString(R.string.reader_sitting_title_book_end)).assertExists()
        compose.onNodeWithText(context.getString(I18nR.string.book_place_finished)).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_sitting_continue)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.reader_sitting_book_questions_note)).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_sitting_book_questions)).performScrollTo()
            .performClick()
        sent shouldContainExactly listOf(ReaderIntent.OpenBookQuiz)
    }

    /**
     * H13: al llegar al último trozo con otros sin terminar, el libro **no** está terminado. Ni «Terminado»
     * ni 100 %, aunque lo que llegue lo diga; se dice cuántos trozos faltan y se ofrece seguir, no el
     * cuestionario del libro entero.
     */
    @Test
    fun conTrozosSinTerminarNoDiceTerminadoYDiceCuantosFaltan() {
        // el lugar del final del último trozo tal como lo da `BookContext.placeAt`: terminado y al 100 %
        showSummary(endWithGaps(place = BookPlaceLabel("Epílogo", 300, 300, 100, finished = true)))
        compose.onNodeWithText(context.getString(I18nR.string.book_place_finished)).assertDoesNotExist()
        compose.onNodeWithText("Epílogo", substring = true).assertExists()
        compose.onNodeWithText("100$NBSP%", substring = true).assertDoesNotExist()
        compose.onNodeWithText(
            context.resources.getQuantityString(R.plurals.reader_sitting_chunks_left, GAPS, GAPS),
        ).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_sitting_continue)).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_sitting_book_questions)).assertDoesNotExist()
    }

    // ---- las preguntas del capítulo (fase 11, G609) ----

    /**
     * Con las preguntas del último capítulo terminado listas: dice qué capítulo es y de cuántas sería el
     * cuestionario, que no son una medida (regla 8), y su botón pide ese cuestionario; va **debajo** de los
     * botones de siempre, que no se mueven al llegar.
     */
    @Test
    fun lasPreguntasDelCapituloSeOfrecenDebajoConSuNombreYSuBotonLasPide() {
        val sent = mutableListOf<ReaderIntent>()
        showSummary(stopped(chapterQuiz = chapterQuiz()), sent::add)
        compose.onNodeWithText(context.getString(R.string.reader_sitting_chapter_read, CHAPTER)).assertExists()
        compose.onNodeWithText(
            context.resources.getQuantityString(R.plurals.reader_sitting_chapter_quiz_size, QUIZ_SIZE, QUIZ_SIZE),
        ).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_sitting_book_questions_note)).assertExists()
        val finish = boundsOf(context.getString(I18nR.string.reader_summary_finish))
        val chapter = boundsOf(context.getString(R.string.reader_sitting_chapter_read, CHAPTER))
        withClue("el bloque del capítulo llega tarde: debajo de «Terminar», para no moverlo") {
            (chapter.top >= finish.bottom) shouldBe true
        }
        compose.onNodeWithText(context.getString(R.string.reader_sitting_chapter_questions)).performScrollTo()
            .performClick()
        sent shouldContainExactly listOf(ReaderIntent.OpenChapterQuiz)
    }

    /** Sin las preguntas del capítulo listas (G632) no se dice nada del capítulo: ni botón ni nota. */
    @Test
    fun sinLasPreguntasDelCapituloNoSeDiceNadaDelCapitulo() {
        showSummary(stopped())
        compose.onNodeWithText(context.getString(R.string.reader_sitting_chapter_questions)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.reader_sitting_book_questions_note)).assertDoesNotExist()
    }

    /** Al final del libro con las dos ofertas, los dos botones y la nota de que no son una medida una sola vez. */
    @Test
    fun conLasPreguntasDelLibroYLasDelCapituloLaNotaNoSeRepite() {
        val sent = mutableListOf<ReaderIntent>()
        showSummary(bookEnd(offer = true).copy(chapterQuiz = chapterQuiz()), sent::add)
        compose.onAllNodesWithText(context.getString(R.string.reader_sitting_book_questions_note)).assertCountEquals(1)
        compose.onNodeWithText(context.getString(R.string.reader_sitting_book_questions)).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_sitting_chapter_questions)).performScrollTo()
            .performClick()
        sent shouldContainExactly listOf(ReaderIntent.OpenChapterQuiz)
    }

    /**
     * Un capítulo sin título se nombra como lo que va antes del primer título, como en el cuestionario, y no
     * con unas comillas vacías; y con uno empezado que retomar no se promete ningún número.
     */
    @Test
    fun unCapituloSinTituloSeNombraPorLoQueVaAntesYUnoEmpezadoNoDiceNumero() {
        showSummary(stopped(chapterQuiz = SittingChapterQuiz("c0", label = "", questions = 0)))
        compose.onNodeWithText(context.getString(R.string.reader_sitting_chapter_read_untitled)).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_sitting_chapter_read, "")).assertDoesNotExist()
        compose.onNodeWithText(
            context.resources.getQuantityString(R.plurals.reader_sitting_chapter_quiz_size, 0, 0),
        ).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.reader_sitting_chapter_questions)).assertExists()
    }

    /** La función apagada en un texto que podría ir al PC: se dice dónde se enciende, sin botón (P1). */
    @Test
    fun conLaFuncionApagadaDiceDondeSeEnciendeSinBoton() {
        showSummary(bookEnd(offer = false, turnedOff = true))
        compose.onNodeWithText(context.getString(R.string.reader_sitting_book_questions_off)).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_sitting_book_questions)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.reader_sitting_book_questions_note)).assertDoesNotExist()
    }

    /** Un texto que no va al PC (curado o reservado): ni botón ni línea, porque encenderla no cambiaría nada. */
    @Test
    fun enUnTextoQueNoVaAlPcNoSeDiceNadaDelCuestionario() {
        showSummary(bookEnd(offer = false, turnedOff = false))
        compose.onNodeWithText(context.getString(R.string.reader_sitting_book_questions_off)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.reader_sitting_book_questions)).assertDoesNotExist()
    }

    // ---- la cuenta atrás y el diálogo ----

    /** Trozo a trozo, la cuenta atrás del principio sigue diciendo qué trozo es, y nada del libro. */
    @Test
    fun trozoATrozoLaCuentaAtrasSigueDiciendoQueTrozoEs() {
        showReading { readingState(Phase.COUNTDOWN, continuous = false) }
        compose.onNodeWithText(context.getString(R.string.reader_chunk_position_chapter, "Capítulo 3", 2, 5))
            .assertExists()
        compose.onNodeWithText(PLACE_LINE).assertDoesNotExist()
        compose.onNodeWithText(CHAPTER).assertDoesNotExist()
    }

    /** De corrido, el lugar en el libro ocupa el sitio de la línea del trozo, con el título del capítulo. */
    @Test
    fun deCorridoLaCuentaAtrasDiceElLugarEnElLibroYElCapitulo() {
        showReading { readingState(Phase.COUNTDOWN, continuous = true, chapterCard = CHAPTER) }
        compose.onNodeWithText(PLACE_LINE).assertExists()
        compose.onNodeWithText(CHAPTER).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_chunk_position_chapter, "Capítulo 3", 2, 5))
            .assertDoesNotExist()
    }

    /** Un trozo a mitad de capítulo no trae tarjeta: solo la línea. */
    @Test
    fun deCorridoATrozoAMitadDeCapituloSoloLaLinea() {
        showReading { readingState(Phase.COUNTDOWN, continuous = true, chapterCard = null) }
        compose.onNodeWithText(PLACE_LINE).assertExists()
        compose.onNodeWithText(CHAPTER).assertDoesNotExist()
    }

    /** De corrido, el panel empieza por el lugar en el libro en la palabra en que se pausó; trozo a trozo, no. */
    @Test
    fun deCorridoElPanelEmpiezaPorElLugarEnElLibro() {
        var continuous by mutableStateOf(true)
        compose.setContent {
            LectioReaderTheme(ReaderTheme.DARK) {
                ControlSheetContent(readingState(Phase.PANEL, continuous), onIntent = {}, onOpenSettings = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(PLACE_LINE).assertExists()
        continuous = false
        compose.waitForIdle()
        compose.onNodeWithText(PLACE_LINE).assertDoesNotExist()
    }

    @Test
    fun trozoATrozoSalirSigueSiendoSalir() {
        showReading { readingState(Phase.PAUSED, continuous = false, confirmExit = true) }
        compose.onNodeWithText(context.getString(I18nR.string.reader_exit_title)).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_continuous_stop_title)).assertDoesNotExist()
    }

    @Test
    fun deCorridoSalirEsPararConSuTexto() {
        showReading { readingState(Phase.PAUSED, continuous = true, confirmExit = true) }
        compose.onNodeWithText(context.getString(R.string.reader_continuous_stop_body)).assertExists()
        compose.onNodeWithText(context.getString(R.string.reader_continuous_stop_confirm)).assertExists()
        compose.onNodeWithText(context.getString(I18nR.string.reader_exit_cancel)).assertExists()
        compose.onNodeWithText(context.getString(I18nR.string.reader_exit_title)).assertDoesNotExist()
    }

    // ---- lo que solo sabe la ventana: el lector de pantalla y el foco ----

    /**
     * Con un lector de pantalla y nada más, el diálogo de avisos dice por qué sale (docs/07 §10): sin su línea
     * saldría «Antes de empezar» con el cuerpo vacío.
     */
    @Test
    fun conSoloUnLectorDePantallaElDialogoDeAvisosLoDice() {
        compose.setContent {
            LectioReaderTheme(ReaderTheme.DARK) {
                ReaderScreen(
                    ReaderUiState.Warnings(
                        powerSaveActive = false,
                        animationsDisabled = false,
                        screenReaderActive = true,
                    ),
                    onIntent = {},
                    onOpenSettings = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(I18nR.string.reader_warning_screen_reader)).assertExists()
        compose.onNodeWithText(context.getString(I18nR.string.reader_warning_power_save)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(I18nR.string.reader_warning_animations)).assertDoesNotExist()
    }

    /**
     * La señal del aviso es la exploración táctil y no «hay accesibilidad activa»: un servicio que no lee la
     * pantalla enciende `isEnabled` y no debe hacer salir el aviso (docs/07 §10).
     */
    @Test
    fun elLectorDePantallaSeReconocePorLaExploracionTactilYNoPorLaAccesibilidad() {
        val manager = shadowOf(context.getSystemService(AccessibilityManager::class.java))
        screenReaderActive(context) shouldBe false
        manager.setEnabled(true)
        screenReaderActive(context) shouldBe false
        manager.setTouchExplorationEnabled(true)
        screenReaderActive(context) shouldBe true
    }

    /**
     * La escucha del foco que usa el lector avisa del foco que tiene al empezar y de cada cambio: sin ella, con
     * la cortina bajada —que no da `ON_PAUSE`— el lector seguiría presentando (docs/10 §104b).
     */
    @Test
    fun laEscuchaDelFocoAvisaAlPerderloYAlRecuperarlo() {
        val window = FocusWindow()
        val seen = mutableListOf<Boolean>()
        compose.setContent {
            CompositionLocalProvider(LocalWindowInfo provides window) { WindowFocusEffect(seen::add) }
        }
        compose.waitForIdle()
        compose.runOnIdle { window.isWindowFocused = false }
        compose.waitForIdle()
        compose.runOnIdle { window.isWindowFocused = true }
        compose.waitForIdle()
        seen shouldContainExactly listOf(true, false, true)
    }

    /** Una ventana cuyo foco se cambia a mano, como lo cambia la cortina de notificaciones. */
    private class FocusWindow : WindowInfo {
        override var isWindowFocused: Boolean by mutableStateOf(true)
    }

    // ---- ayudas ----

    private fun captureSummary(
        name: String,
        summary: SittingSummary,
        fontScale: Float = 1f,
    ) {
        compose.setContent {
            val base = LocalDensity.current
            // la escala de letra no es un cualificador de recursos: se emula con la densidad (docs/07 §10)
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale * base.fontScale)) {
                LectioReaderTheme(ReaderTheme.DARK) { SittingSummaryScreen(summary, onIntent = {}) }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    private fun showSummary(
        summary: SittingSummary,
        onIntent: (ReaderIntent) -> Unit = {},
    ) {
        compose.setContent {
            LectioReaderTheme(ReaderTheme.DARK) { SittingSummaryScreen(summary, onIntent) }
        }
        compose.waitForIdle()
    }

    private fun boundsOf(text: String) = compose.onNodeWithText(text).getUnclippedBoundsInRoot()

    /**
     * La pantalla de lectura con [state], hasta que se queda quieta: la cuenta atrás llega a su final y avisa
     * a un `onIntent` que no hace nada, así que el estado —y con él lo que se dice antes de empezar— no cambia.
     */
    private fun showReading(state: @Composable () -> ReaderUiState.Reading) {
        compose.setContent {
            LectioReaderTheme(ReaderTheme.DARK) { ReaderScreen(state(), onIntent = {}, onOpenSettings = {}) }
        }
        compose.waitForIdle()
    }

    /** Un bloque del modo 2 compilado con la geometría de esta pantalla, al empezar un trozo del capítulo 3. */
    @Composable
    private fun readingState(
        phase: Phase,
        continuous: Boolean,
        chapterCard: String? = null,
        confirmExit: Boolean = false,
    ): ReaderUiState.Reading {
        val measurer = rememberTextMeasurer(cacheSize = 0)
        val density = LocalDensity.current
        return remember(phase, continuous, chapterCard, confirmExit) {
            val widthPx = WIDTH_DP * density.density
            val heightPx = HEIGHT_DP * density.density
            val margin = prefs.horizontalMarginDp
            val geometry = readerGeometry(widthPx, heightPx, density, orpEnabled = true, horizontalMarginDp = margin)
            val (left, right) = textBounds(widthPx, density, margin)
            val compiled = BlockCompiler(measurer, readerTextStyle(material.snapshot), left, right, geometry.anchorX)
                .compile(material)
            val runner = BlockRunner(compiled.items, material.tokens, WPM, FRAME_NANOS, firstItem = 0, Instant.EPOCH)
            ReaderUiState.Reading(
                compiled = compiled,
                runner = runner,
                phase = phase,
                wpm = WPM,
                snapshot = material.snapshot,
                minWpm = prefs.minWpm,
                maxWpm = material.snapshot.maxWpm,
                wpmStep = material.snapshot.wpmStep,
                confirmExit = confirmExit,
                chunk = ChunkLabel(chapter = "Capítulo 3", number = 2, of = 5),
                started = false,
                continuous = continuous,
                book = if (continuous) book else null,
                chapterCard = chapterCard,
            )
        }
    }

    /**
     * Parada a mitad del capítulo 4: once trozos terminados en algo más de veinte minutos. Con [chapterQuiz], las
     * preguntas del capítulo 3, el último que la tanda dejó leído entero (fase 11).
     */
    private fun stopped(chapterQuiz: SittingChapterQuiz? = null) = SittingSummary(
        textId = TEXT_ID,
        wordsPresented = 5_712,
        activeMillis = 1_284_000,
        achievedWpm = 266.9,
        chunksFinished = 11,
        place = BookPlaceLabel("Capítulo 4. El olvido", 158, 300, 52, finished = false),
        bookFinished = false,
        reachedBookEnd = false,
        // al parar no se cuentan (`SittingSummary.chunksLeft`)
        chunksLeft = 0,
        offerBookQuiz = false,
        bookQuizTurnedOff = false,
        chapterQuiz = chapterQuiz,
    )

    /** Las preguntas del capítulo 3, listas: un cuestionario de [QUIZ_SIZE]. */
    private fun chapterQuiz() = SittingChapterQuiz(chapterSegmentId = "c3", label = CHAPTER, questions = QUIZ_SIZE)

    /** Parada en la cuenta atrás del primer trozo, al principio del libro: nada presentado, ningún WPM. */
    private fun nothingRead() = SittingSummary(
        textId = TEXT_ID,
        wordsPresented = 0,
        activeMillis = 0,
        achievedWpm = null,
        chunksFinished = 0,
        place = BookPlaceLabel("Capítulo 1. El recuerdo", 3, 300, 0, finished = false),
        bookFinished = false,
        reachedBookEnd = false,
        chunksLeft = 0,
        offerBookQuiz = false,
        bookQuizTurnedOff = false,
    )

    /**
     * El libro leído entero. [offer] es `BookQuizOffer.visible`, y [turnedOff], la función apagada en un texto
     * que podría ir al PC.
     */
    private fun bookEnd(
        offer: Boolean,
        turnedOff: Boolean = false,
    ) = SittingSummary(
        textId = TEXT_ID,
        wordsPresented = 3_140,
        activeMillis = 702_000,
        achievedWpm = 268.4,
        chunksFinished = 6,
        place = BookPlaceLabel("", null, null, 100, finished = true),
        bookFinished = true,
        reachedBookEnd = true,
        chunksLeft = 0,
        offerBookQuiz = offer,
        bookQuizTurnedOff = turnedOff,
    )

    /** El final del último trozo con [GAPS] trozos anteriores sin terminar (H13). */
    private fun endWithGaps(place: BookPlaceLabel = BookPlaceLabel("Epílogo", 300, 300, 99, finished = false)) =
        SittingSummary(
            textId = TEXT_ID,
            wordsPresented = 2_310,
            activeMillis = 530_000,
            achievedWpm = 261.5,
            chunksFinished = 5,
            place = place,
            bookFinished = false,
            reachedBookEnd = true,
            chunksLeft = GAPS,
            offerBookQuiz = false,
            bookQuizTurnedOff = false,
        )

    private companion object {
        const val WIDTH_DP = 411f
        const val HEIGHT_DP = 891f
        const val WPM = 300
        const val FRAME_NANOS = 16_666_667L
        const val GAPS = 3
        const val QUIZ_SIZE = 5
        const val TEXT_ID = "t"
        const val LARGE_FONT_SCALE = 2f

        /** El espacio duro que el «%» español lleva delante (`&#160;` en el XML). */
        val NBSP = Char(0x00A0)

        /** El título del capítulo tal como lo guardó el libro: no es una cadena de la app. */
        const val CHAPTER = "Capítulo 3. La memoria"

        /**
         * El trozo empieza en la palabra 41.200 de 93.600 y en la página 132 del PDF: el 44 % por palabras,
         * hacia abajo (`BookContext.placeAt`).
         */
        val book = BookContext(
            chapterId = "c3",
            chapterLabel = CHAPTER,
            firstChunkOfChapter = true,
            wordsBefore = 41_200,
            chunkWords = 480,
            totalWords = 93_600,
            pageMap = PageMap(intArrayOf(130, 131), intArrayOf(40_800, 41_150)),
            pageCount = 300,
        )
        val PLACE_LINE = "$CHAPTER · página 132 de 300 · 44$NBSP%"

        val prefs = UserPreferences(orpEnabled = true).coherent()

        const val CONTENT = "La memoria no guarda copias. Cada vez que recordamos, volvemos a construir el recuerdo."
        val material = ReadingMaterial(
            text = TextRecord(
                id = TEXT_ID, title = "La memoria", author = null, source = TextSource.PDF, originalUri = null,
                contentPath = "", contentHash = "h", language = "es", genre = TextGenre.DIVULGACION,
                genreAssignedBy = AssignedBy.USER, wordCount = 14, charCount = 0, syllableCount = 0,
                sentenceCount = 2, paragraphCount = 1, inflesz = null, fernandezHuerta = null, meanWordLength = 0.0,
                meanSentenceLength = 0.0, rareWordRatio = null, lexiconId = "NONE", difficultyScore = 0.0,
                ocrUsed = false, extractionQuality = 1.0, importedAt = Instant.EPOCH, lastOpenedAt = null,
                isCurated = false,
            ),
            content = CONTENT,
            tokens = Tokenizer().tokenize(CONTENT),
            snapshot = SessionConfigSnapshot.of(prefs, "NONE", null),
            preferences = prefs,
        )
    }
}
