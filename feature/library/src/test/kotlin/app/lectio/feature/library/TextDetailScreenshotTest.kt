package app.lectio.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.testing.LectioScreenshots
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.domain.RemoteModelAccess
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Capturas de la ficha de un texto (docs/10 §156b): con capítulos, sin capítulos, terminada, con el
 * aviso de calidad de la extracción, con notas al pie, con bibliografía, leída entera antes de que
 * existieran los trozos, el diálogo de quitar y las hojas de notas y de bibliografía. Desde la fase 9,
 * también de corrido, con y sin páginas, y con la tarjeta de las preguntas del libro, las dos con la
 * letra al 200 %.
 *
 * Son también las que enseñan las etiquetas de P2 (docs/00 §3): la ficha lleva la 🟦 en la
 * dificultad compuesta, en el género propuesto y en la calidad de la extracción.
 *
 * El diálogo y la hoja viven en su propia ventana, así que esas dos se capturan con
 * `captureScreenRoboImage`, que compone todas las ventanas de la pantalla.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextDetailScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun fichaConCapitulos() {
        capture("detail_chapters", scrollTo = "Capítulos") {
            TextDetailScreen(LibrarySamples.detailWithChapters(), onIntent = {})
        }
    }

    @Test
    fun fichaSinCapitulos() {
        capture("detail_no_chapters") { TextDetailScreen(LibrarySamples.detailWithoutChapters(), onIntent = {}) }
    }

    @Test
    fun fichaTerminada() {
        capture("detail_finished") { TextDetailScreen(LibrarySamples.detailFinished(), onIntent = {}) }
    }

    @Test
    fun fichaConCalidadBaja() {
        capture("detail_low_quality") { TextDetailScreen(LibrarySamples.detailLowQuality(), onIntent = {}) }
    }

    @Test
    fun fichaConNotas() {
        capture("detail_notes", scrollTo = "Notas al pie") {
            TextDetailScreen(LibrarySamples.detailWithNotes(), onIntent = {})
        }
    }

    @Test
    fun fichaConBibliografia() {
        capture("detail_bibliography", scrollTo = "Bibliografía (") {
            TextDetailScreen(LibrarySamples.detailWithBibliography(), onIntent = {})
        }
    }

    /** Leída entera antes de los trozos: lo dice con esas palabras, no «0 de 5 trozos». */
    @Test
    fun fichaLeidaAntesDeLosTrozos() {
        capture("detail_read_before_chunks") {
            TextDetailScreen(LibrarySamples.detailReadBeforeChunks(), onIntent = {})
        }
    }

    /**
     * Con prólogo: el capítulo anterior al primer título no tiene cabecera que desplegar, así que
     * sus trozos tienen que verse. El título, largo, se lee entero en la cabecera y recortado en la
     * barra.
     */
    @Test
    fun fichaConPrologo() {
        capture("detail_prologue") { TextDetailScreen(LibrarySamples.detailWithPrologue(), onIntent = {}) }
    }

    /**
     * Sus lecturas (fase 6): las libres y los pasos de las sesiones con plan que lo leyeron, cada uno con
     * su comprensión —en porcentaje, en recuento con pocos ítems, o «sin medir»— y ningún WPM.
     */
    @Test
    fun fichaConSusLecturas() {
        capture("detail_readings", scrollTo = "sin terminar") {
            TextDetailScreen(LibrarySamples.detailWithReadings(), onIntent = {})
        }
    }

    /** Las lecturas con la letra del sistema al 200 % (docs/07 §10): cada una crece y la ficha rueda. */
    @Test
    fun fichaConSusLecturasConLetraGrande() {
        capture("detail_readings_large_font", scrollTo = "sin terminar", fontScale = LARGE_FONT_SCALE) {
            TextDetailScreen(LibrarySamples.detailWithReadings(), onIntent = {})
        }
    }

    @Test
    fun fichaConUnFallo() {
        capture("detail_error") { TextDetailScreen(LibrarySamples.detailWithError(), onIntent = {}) }
    }

    @Test
    fun dialogoDeQuitar() {
        captureWholeScreen("detail_remove_dialog") {
            TextDetailScreen(LibrarySamples.detailRemoveAsked(), onIntent = {})
        }
    }

    @Test
    fun hojaDeNotas() {
        captureWholeScreen("detail_notes_sheet") {
            TextDetailScreen(LibrarySamples.detailNotes(), onIntent = {})
        }
    }

    @Test
    fun hojaDeBibliografia() {
        captureWholeScreen("detail_bibliography_sheet") {
            TextDetailScreen(LibrarySamples.detailBibliography(), onIntent = {})
        }
    }

    /**
     * La hoja con treinta notas: si dejara de rodar, esta captura lo enseñaría —las últimas notas y
     * el botón de cerrar caerían fuera del borde inferior—.
     */
    @Test
    fun hojaDeNotasLarga() {
        captureWholeScreen("detail_notes_sheet_long") {
            TextDetailScreen(LibrarySamples.detailManyNotes(), onIntent = {})
        }
    }

    /**
     * Un libro propio de un PDF a medias (fase 9): «Seguir leyendo» va de corrido, sin nombrar trozo, y
     * debajo el lugar en el libro —capítulo, página del PDF y porcentaje— y qué quiere decir leer así.
     * Repetir y los demás modos siguen trozo a trozo.
     */
    @Test
    fun fichaDeCorridoDeUnPdf() {
        capture("detail_continuous_pdf") {
            TextDetailScreen(DetailStates.continuous(DetailStates.PDF_PLACE), onIntent = {})
        }
    }

    /** El mismo libro sin mapa de páginas —pegado, o un PDF de antes de la v11—: capítulo y porcentaje. */
    @Test
    fun fichaDeCorridoSinPaginas() {
        capture("detail_continuous_no_pages") {
            TextDetailScreen(DetailStates.continuous(DetailStates.NO_PAGES_PLACE), onIntent = {})
        }
    }

    /** De corrido con la letra al 200 % (docs/07 §10): el lugar y la nota crecen sin cortarse. */
    @Test
    fun fichaDeCorridoConLetraGrande() {
        capture("detail_continuous_large_font", scrollTo = "Seguir leyendo", fontScale = LARGE_FONT_SCALE) {
            TextDetailScreen(DetailStates.continuous(DetailStates.PDF_PLACE), onIntent = {})
        }
    }

    /**
     * La tarjeta «Preguntas del libro» con preguntas listas —más de las que caben en un cuestionario, con
     * la nota de los topes—, lo que falta procesar en el PC, que la última vez no se pudo conectar y el
     * último resultado en recuento. Ningún porcentaje ni ningún WPM.
     */
    @Test
    fun tarjetaDeLasPreguntasDelLibro() {
        capture("detail_book_quiz", scrollTo = "Responder las preguntas") {
            TextDetailScreen(DetailStates.bookQuiz(DetailStates.WAITING_CARD), onIntent = {})
        }
    }

    /**
     * Encendida y sin poder enviar: lo que falta no espera al PC sino a Ajustes, y la tarjeta lo dice en
     * lugar de contar trozos pendientes. Sin preguntas, el botón no lleva a ninguna parte.
     */
    @Test
    fun tarjetaDeLasPreguntasDelLibroSinConfirmarElAviso() {
        capture("detail_book_quiz_settings", scrollTo = "Responder las preguntas") {
            TextDetailScreen(DetailStates.bookQuiz(DetailStates.SETTINGS_CARD), onIntent = {})
        }
    }

    /** La tarjeta con la letra al 200 % (docs/07 §10). */
    @Test
    fun tarjetaDeLasPreguntasDelLibroConLetraGrande() {
        capture("detail_book_quiz_large_font", scrollTo = "Preguntas del libro", fontScale = LARGE_FONT_SCALE) {
            TextDetailScreen(DetailStates.bookQuiz(DetailStates.WAITING_CARD), onIntent = {})
        }
    }

    /**
     * [scrollTo] lleva a la vista la sección que la captura tiene que enseñar. Los botones de la fase 4
     * empujaron las notas y la bibliografía fuera de los 891 dp, y esas dos capturas dejaron de vigilar
     * lo que dicen sus nombres (revisión de la fase 4).
     */
    private fun capture(
        name: String,
        scrollTo: String? = null,
        fontScale: Float = 1f,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            val base = LocalDensity.current
            // la escala de fuente no es un cualificador de recursos: se emula con la densidad (docs/07 §10)
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale * base.fontScale)) {
                LectioTheme(dynamicColor = false) { content() }
            }
        }
        compose.waitForIdle()
        scrollTo?.let { compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(it, substring = true)) }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureWholeScreen(
        name: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent { LectioTheme(dynamicColor = false) { content() } }
        compose.waitForIdle()
        captureScreenRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }
}

/**
 * La ficha pintada por su ruta, con el ViewModel de verdad sobre puertos de mentira: a dónde lleva cada
 * botón nuevo de la fase 9. En un texto propio, «Seguir leyendo» —o «Empezar a leer»— va de corrido y no
 * nombra trozo; en uno curado, «Seguir» abre su trozo, como siempre; y el botón de la tarjeta del libro
 * abre el cuestionario. Y el de la fase 11: «Leer en páginas» abre el lector cómodo en un texto propio, y en
 * uno curado no sale.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp")
class TextDetailRouteTest {
    @get:Rule
    val compose = createComposeRule()

    private val chunks = mutableListOf<Pair<String, String>>()
    private val continuous = mutableListOf<String>()
    private val quizzes = mutableListOf<String>()
    private val pages = mutableListOf<String>()

    @Test
    fun enUnTextoPropioSeSigueDeCorridoSinTrozo() {
        show(
            Fixtures.text(isCurated = false),
            FakeSessionRepository(listOf(readingOfK1(completed = false)), listOf(Fixtures.session("s1"))),
        )

        compose.onNodeWithText("Seguir leyendo").performClick()
        compose.waitForIdle()

        continuous shouldContainExactly listOf("t1")
        chunks.shouldBeEmpty()
    }

    @Test
    fun enUnTextoPropioSinLecturasSeEmpiezaDeCorrido() {
        show(Fixtures.text(isCurated = false), FakeSessionRepository(emptyList()))

        compose.onNodeWithText("Empezar a leer").performClick()
        compose.waitForIdle()

        continuous shouldContainExactly listOf("t1")
        chunks.shouldBeEmpty()
    }

    @Test
    fun enUnTextoCuradoSeguirAbreSuTrozo() {
        show(Fixtures.text(isCurated = true), FakeSessionRepository(emptyList()))

        compose.onNodeWithText("Seguir: trozo 1 de 1").performClick()
        compose.waitForIdle()

        chunks shouldContainExactly listOf("t1" to "k1")
        continuous.shouldBeEmpty()
    }

    @Test
    fun enUnTextoPropioLeerEnPaginasAbreElLectorComodo() {
        show(
            Fixtures.text(isCurated = false),
            FakeSessionRepository(listOf(readingOfK1(completed = false)), listOf(Fixtures.session("s1"))),
        )

        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(READ_IN_PAGES))
        compose.onNodeWithText(READ_IN_PAGES).performClick()
        compose.waitForIdle()

        pages shouldContainExactly listOf("t1")
        continuous.shouldBeEmpty()
        chunks.shouldBeEmpty()
    }

    /** Un libro propio terminado también se abre en páginas: aterriza en «Fin» (G630). */
    @Test
    fun enUnTextoPropioTerminadoTambienSeLeeEnPaginas() {
        show(
            Fixtures.text(isCurated = false),
            FakeSessionRepository(listOf(readingOfK1(completed = true)), listOf(Fixtures.session("s1"))),
        )

        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(READ_IN_PAGES))
        compose.onNodeWithText(READ_IN_PAGES).performClick()
        compose.waitForIdle()

        pages shouldContainExactly listOf("t1")
    }

    /** Un curado no se abre en páginas por ningún camino (G579), y la ficha no lo ofrece. */
    @Test
    fun enUnTextoCuradoNoSeOfreceLeerEnPaginas() {
        show(Fixtures.text(isCurated = true), FakeSessionRepository(emptyList()))

        compose.onAllNodesWithText(READ_IN_PAGES).assertCountEquals(0)
        pages.shouldBeEmpty()
    }

    @Test
    fun elBotonDeLaTarjetaAbreElCuestionarioDelLibro() {
        show(
            Fixtures.text(isCurated = false),
            FakeSessionRepository(listOf(readingOfK1(completed = true)), listOf(Fixtures.session("s1"))),
            FakeBookQuizRepository(stored = listOf(chunkQuestion("q1", "k1"))),
        )

        val answer = "Responder las preguntas del libro"
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(answer))
        compose.onNodeWithText(answer).performClick()
        compose.waitForIdle()

        quizzes shouldContainExactly listOf("t1")
        chunks.shouldBeEmpty()
    }

    /** La ficha de [text], de un solo trozo `k1`, con la función del modelo del PC encendida y lista. */
    private fun show(
        text: TextRecord,
        sessions: FakeSessionRepository,
        bookQuizzes: FakeBookQuizRepository = FakeBookQuizRepository(),
    ) {
        val viewModel = textDetailViewModel(
            texts = FakeTextRepository(record = text, segments = listOf(Fixtures.segment("k1"))),
            sessions = sessions,
            quizzes = bookQuizzes,
            generation = generationOf(RemoteModelAccess.READY),
        )
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                TextDetailRoute(
                    textId = "t1",
                    onRead = { textId, segmentId -> chunks += textId to segmentId },
                    onReadConventional = { _, _ -> },
                    onReadGuided = { _, _ -> },
                    onReadPaced = { _, _ -> },
                    onReadContinuously = { continuous += it },
                    onReadInPages = { pages += it },
                    onOpenBookQuiz = { quizzes += it },
                    onBack = {},
                    viewModel = viewModel,
                )
            }
        }
        compose.waitForIdle()
    }

    /**
     * Una lectura libre del trozo `k1`: entero de una vez si [completed] —el libro, de un trozo, queda
     * terminado— o a medias, que es por donde sigue el marcador.
     */
    private fun readingOfK1(completed: Boolean) = SessionStepRecord(
        sessionId = "s1",
        stepIndex = 0,
        kind = SessionStepRecord.kindFor(ReadingMode.RSVP),
        mode = ReadingMode.RSVP,
        textId = "t1",
        segmentId = "k1",
        config = SessionConfigSnapshot.of(UserPreferences(), "NONE", null),
        startedAt = Instant.parse("2026-09-20T08:00:00Z"),
        completed = completed,
    )
}

/**
 * Los estados de la fase 9 para las capturas, sobre la ficha de ejemplo con capítulos: el mismo libro
 * de un PDF, con tres de sus cinco trozos leídos, leído ahora de corrido.
 */
private object DetailStates {
    /** A mitad del trozo 4, en la página 201 de las 300 del PDF. */
    val PDF_PLACE = BookPlaceLabel(
        chapter = "2. Lo que se sabe de la velocidad",
        page = 201,
        pageCount = 300,
        percent = 67,
        finished = false,
    )

    /** El mismo sitio sin mapa de páginas. */
    val NO_PAGES_PLACE = PDF_PLACE.copy(page = null, pageCount = null)

    /**
     * Encendida y lista: dieciocho preguntas —un cuestionario tendría quince—, tres trozos y un capítulo
     * esperando al PC, que la última vez no contestó, y el último cuestionario, 11 de 15.
     */
    val WAITING_CARD = BookQuizCardUi(
        ready = 18,
        quizSize = 15,
        chunksPending = 3,
        chaptersPending = 1,
        bookPending = false,
        lastAttempt = R.string.library_book_quiz_unreachable,
        serverIncompatible = false,
        missingModel = null,
        bodyMissing = false,
        enabled = true,
        settingsProblem = null,
        emptyReason = null,
        bookFinished = false,
        resume = false,
        last = BookQuizTallyUi(correct = 11, asked = 15),
    )

    /** Encendida con el aviso sin confirmar para la dirección del PC, y ninguna pregunta todavía. */
    val SETTINGS_CARD = BookQuizCardUi(
        ready = 0,
        quizSize = 0,
        chunksPending = 0,
        chaptersPending = 0,
        bookPending = false,
        lastAttempt = null,
        serverIncompatible = false,
        missingModel = null,
        bodyMissing = false,
        enabled = true,
        settingsProblem = R.string.library_book_quiz_not_confirmed,
        emptyReason = null,
        bookFinished = false,
        resume = false,
        last = null,
    )

    fun continuous(place: BookPlaceLabel): TextDetailUiState = LibrarySamples.detailWithChapters().let { state ->
        val content = requireNotNull(state.content)
        state.copy(content = content.copy(continuous = true, place = place, anyReading = true))
    }

    fun bookQuiz(card: BookQuizCardUi): TextDetailUiState = continuous(PDF_PLACE).copy(bookQuiz = card)
}

/** El tamaño de letra grande de Android (200 %), el mayor que ofrece el sistema sin accesibilidad. */
private const val LARGE_FONT_SCALE = 2f

/** El botón del lector en páginas (fase 11): el texto de `library_read_in_pages`. */
private const val READ_IN_PAGES = "Leer en páginas"
