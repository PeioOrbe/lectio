package app.lectio.feature.library

import androidx.compose.foundation.lazy.rememberLazyListState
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
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.core.testing.LectioScreenshots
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
 * Capturas de la ficha de un texto (docs/10 §156b), las de las maquetas aprobadas de la capa E: la pestaña
 * «Capítulos» con el tiempo leído en páginas al pie, la pestaña «Medir» rodada hasta las pestañas con la barra
 * compacta arriba (G657), «Marcas» con sus filtros, la ficha con la letra al 200 % —los dos botones uno encima del
 * otro y las pestañas desplazables (G672)— y la hoja con treinta notas, que guarda un defecto ya arreglado.
 *
 * Son también las que enseñan las etiquetas de P2 (docs/00 §3): la ficha lleva la 🟦 en la dificultad compuesta y
 * en el marcapasos, y la del método en las fijaciones guiadas. Las portadas son las generadas: una real se
 * descodifica en otro hilo y la captura podría salir antes o después de que llegue.
 *
 * La hoja vive en su propia ventana, así que se captura con `captureScreenRoboImage`, que compone todas las ventanas
 * de la pantalla.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextDetailScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    /** La maqueta «Ficha del libro»: cabecera, lugar, los dos botones y «Capítulos». */
    @Test
    fun fichaConCapitulos() {
        capture("detail_chapters") { TextDetailScreen(DetailSamples.chapters(), onIntent = {}) }
    }

    /** La maqueta «Ficha pestaña Medir»: rodada hasta las pestañas, con la miniatura y el lugar en la barra. */
    @Test
    fun fichaEnMedir() {
        capture("detail_measure") {
            TextDetailScreen(DetailSamples.measure(), onIntent = {}, listState = rememberTabsState())
        }
    }

    /** Los marcadores y los subrayados dentro de la ficha (G655): las filas del lector, sin editar la nota. */
    @Test
    fun fichaEnMarcas() {
        capture("detail_marks") {
            TextDetailScreen(DetailSamples.marks(), onIntent = {}, listState = rememberTabsState())
        }
    }

    /** Con la letra al 200 % (docs/07 §10, G672): los botones bajan de renglón y las pestañas se desplazan. */
    @Test
    fun fichaConLetraGrande() {
        capture("detail_large_font", scrollTo = "Seguir leyendo", fontScale = LARGE_FONT_SCALE) {
            TextDetailScreen(DetailSamples.chapters(), onIntent = {})
        }
    }

    /**
     * La hoja con treinta notas: si dejara de rodar, esta captura lo enseñaría —las últimas notas y el botón de
     * cerrar caerían fuera del borde inferior—.
     */
    @Test
    fun hojaDeNotasLarga() {
        captureWholeScreen("detail_notes_sheet_long") {
            TextDetailScreen(DetailSamples.manyNotes(), onIntent = {})
        }
    }

    /** La lista ya rodada hasta la barra de pestañas, como la maqueta «Medir». */
    @Composable
    private fun rememberTabsState() = rememberLazyListState(initialFirstVisibleItemIndex = detailTabsIndex(false))

    /** [scrollTo] lleva a la vista lo que la captura tiene que enseñar. */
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
 * La ficha pintada por su ruta, con el ViewModel de verdad sobre puertos de mentira: a dónde lleva cada botón de la
 * capa E (G652–G655, G663, G668). En un texto propio, «Seguir leyendo» abre las páginas en el marcador y
 * «Entrenar», el RSVP de corrido; un capítulo abre las páginas en su comienzo; un curado no tiene ninguno de los
 * dos y mide su trozo; y un reservado no lleva a ninguna lectura.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp")
class TextDetailRouteTest {
    @get:Rule
    val compose = createComposeRule()

    private val chunks = mutableListOf<Pair<String, String>>()
    private val modes = mutableListOf<String>()
    private val continuous = mutableListOf<String>()
    private val quizzes = mutableListOf<String>()
    private val pages = mutableListOf<Pair<String, Int?>>()
    private val links = mutableListOf<String>()

    @Test
    fun enUnTextoPropioSeguirLeyendoAbreLasPaginasYEntrenarElRsvpDeCorrido() {
        show(Fixtures.text(isCurated = false), sessionsWithK1(completed = false))

        compose.onNodeWithText(CONTINUE).performClick()
        compose.onNodeWithText(TRAIN).performClick()
        compose.waitForIdle()

        pages shouldContainExactly listOf("t1" to null)
        continuous shouldContainExactly listOf("t1")
        chunks.shouldBeEmpty()
    }

    /** G654: un salto a su comienzo, en offsets del cuerpo, sin pasar por ningún trozo. */
    @Test
    fun unCapituloAbreLasPaginasEnSuComienzo() {
        show(
            Fixtures.text(isCurated = false),
            FakeSessionRepository(emptyList()),
            segments = listOf(
                Fixtures.segment("c1", SegmentKind.CHAPTER, label = "Capítulo I", orderIndex = 0),
                Fixtures.segment("c2", SegmentKind.CHAPTER, label = "Capítulo II", orderIndex = 1),
                Fixtures.segment("k1", orderIndex = 0),
                Fixtures.segment("k2", orderIndex = 1),
            ),
        )

        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Capítulo II"))
        compose.onNodeWithText("Capítulo II").performClick()
        compose.waitForIdle()

        // el capítulo II empieza donde empieza su segmento: 2.500 caracteres en `Fixtures.segment`
        pages shouldContainExactly listOf("t1" to 2_500)
        chunks.shouldBeEmpty()
    }

    /** G655: una marca abre las páginas en su sitio; la ruta lo resuelve igual que un capítulo. */
    @Test
    fun unaMarcaAbreLasPaginasEnSuSitio() {
        actions().dispatch("t1", TextDetailIntent.OpenMark(bodyOffset = 4_321))

        pages shouldContainExactly listOf("t1" to 4_321)
    }

    /** G663: terminado, «Leer en páginas» (aterriza en «Fin», G630) y no «Entrenar»: de corrido no queda nada. */
    @Test
    fun enUnTextoPropioTerminadoSoloSeLeeEnPaginas() {
        show(Fixtures.text(isCurated = false), sessionsWithK1(completed = true))

        compose.onAllNodesWithText(TRAIN).assertCountEquals(0)
        compose.onNodeWithText(READ_IN_PAGES).performClick()
        compose.waitForIdle()

        pages shouldContainExactly listOf("t1" to null)
    }

    /** Un curado no se abre en páginas por ningún camino (G579): mide su trozo, con sus preguntas. */
    @Test
    fun enUnTextoCuradoSeMideSuTrozoYNoHayPaginasNiEntrenar() {
        show(curated(ImportProvenance.NO_RESERVATION), FakeSessionRepository(emptyList()))

        listOf(CONTINUE, START, TRAIN, READ_IN_PAGES).forEach { compose.onAllNodesWithText(it).assertCountEquals(0) }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(MEASURE))
        compose.onNodeWithText(MEASURE).performClick()
        compose.waitForIdle()

        chunks shouldContainExactly listOf("t1" to "k1")
        pages.shouldBeEmpty()
        continuous.shouldBeEmpty()
    }

    /** G668: leer un reservado lo gastaría para su medida; la ficha lo dice y no lleva a ninguna lectura. */
    @Test
    fun unTextoReservadoNoOfreceNingunaLectura() {
        show(curated(CorpusReservation.BASELINE.name), FakeSessionRepository(emptyList()))

        compose.onNodeWithText(BASELINE_NOTICE, substring = true).assertExists()
        listOf(CONTINUE, START, TRAIN, READ_IN_PAGES, MEASURE, CONVENTIONAL, PACED, GUIDED, "Repetir el trozo 1")
            .forEach { compose.onAllNodesWithText(it).assertCountEquals(0) }

        chunks.shouldBeEmpty()
        modes.shouldBeEmpty()
        continuous.shouldBeEmpty()
        pages.shouldBeEmpty()
    }

    /** G661: el autor y la serie de un texto propio llevan a la biblioteca en ese autor y en esa serie. */
    @Test
    fun elAutorYLaSerieAbrenLaBibliotecaEnEllos() {
        val text = Fixtures.text(isCurated = false).copy(author = GALDOS, series = "Episodios nacionales")
        show(text, FakeSessionRepository(emptyList()))

        compose.onNodeWithText(GALDOS).performClick()
        compose.onNodeWithText("Episodios nacionales").performClick()
        compose.waitForIdle()

        links shouldContainExactly listOf("author:$GALDOS", "series:Episodios nacionales")
    }

    @Test
    fun elBotonDeLaTarjetaAbreElCuestionarioDelLibro() {
        show(
            Fixtures.text(isCurated = false),
            sessionsWithK1(completed = true),
            FakeBookQuizRepository(stored = listOf(chunkQuestion("q1", "k1"))),
        )

        compose.onNodeWithText("Preguntas").performClick()
        val answer = "Responder las preguntas del libro"
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(answer))
        compose.onNodeWithText(answer).performClick()
        compose.waitForIdle()

        quizzes shouldContainExactly listOf("t1")
        chunks.shouldBeEmpty()
    }

    /**
     * La ficha de [text], de un solo trozo `k1` salvo que [segments] diga otra cosa, con la función del modelo del
     * PC encendida y lista.
     */
    private fun show(
        text: TextRecord,
        sessions: FakeSessionRepository,
        bookQuizzes: FakeBookQuizRepository = FakeBookQuizRepository(),
        segments: List<TextSegmentRecord> = listOf(Fixtures.segment("k1")),
    ) {
        val viewModel = textDetailViewModel(
            texts = FakeTextRepository(record = text, segments = segments),
            sessions = sessions,
            quizzes = bookQuizzes,
            generation = generationOf(RemoteModelAccess.READY),
        )
        val actions = actions()
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                TextDetailRoute(
                    textId = "t1",
                    onRead = actions.onRead,
                    onReadConventional = actions.onReadConventional,
                    onReadGuided = actions.onReadGuided,
                    onReadPaced = actions.onReadPaced,
                    onReadContinuously = actions.onReadContinuously,
                    onReadInPages = actions.onReadInPages,
                    onOpenBookQuiz = actions.onOpenBookQuiz,
                    onShowAuthor = actions.onShowAuthor,
                    onShowSeries = actions.onShowSeries,
                    onBack = actions.onBack,
                    viewModel = viewModel,
                )
            }
        }
        compose.waitForIdle()
    }

    /** A dónde lleva cada botón, apuntado en las listas de la prueba. */
    private fun actions() = TextDetailActions(
        onRead = { textId, segmentId -> chunks += textId to segmentId },
        onReadConventional = { _, segmentId -> modes += "conventional:$segmentId" },
        onReadGuided = { _, segmentId -> modes += "guided:$segmentId" },
        onReadPaced = { _, segmentId -> modes += "paced:$segmentId" },
        onReadContinuously = { continuous += it },
        onReadInPages = { textId, bodyOffset -> pages += textId to bodyOffset },
        onOpenBookQuiz = { quizzes += it },
        onShowAuthor = { links += "author:$it" },
        onShowSeries = { links += "series:$it" },
        onRemoving = {},
        onBack = {},
    )
}

/** Un curado de un solo trozo `k1`, con su reserva [reservedFor]. */
private fun curated(reservedFor: String) = Fixtures.text(isCurated = true).copy(reservedFor = reservedFor)

/** Las sesiones de un texto con una sola lectura, la de [readingOfK1], y su sesión. */
private fun sessionsWithK1(completed: Boolean) =
    FakeSessionRepository(listOf(readingOfK1(completed)), listOf(Fixtures.session("s1")))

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

/** El tamaño de letra grande de Android (200 %), el mayor que ofrece el sistema sin accesibilidad. */
private const val LARGE_FONT_SCALE = 2f

/** Los textos de los botones de la ficha, tal como los dice `strings.xml` en español. */
private const val CONTINUE = "Seguir leyendo"
private const val START = "Empezar a leer"
private const val TRAIN = "Entrenar en RSVP"
private const val READ_IN_PAGES = "Leer en páginas"
private const val MEASURE = "Leer el trozo con preguntas"
private const val CONVENTIONAL = "Leer sin ritmo impuesto"
private const val PACED = "Leer con marcapasos"
private const val GUIDED = "Fijaciones guiadas"
private const val BASELINE_NOTICE = "Reservado para la línea base"
private const val GALDOS = "Benito Pérez Galdós"
