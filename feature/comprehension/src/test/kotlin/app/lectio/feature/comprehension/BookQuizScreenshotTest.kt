package app.lectio.feature.comprehension

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.testing.LectioScreenshots
import app.lectio.domain.BookQuizUnavailable
import app.lectio.domain.RemoteModelAccess
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Las caras del cuestionario del libro (fase 9): la espera con lo pendiente al día —y la última vez sin
 * conexión—, respondiendo una que se retoma, la corrección entera por capítulos, también con la letra al 200 %
 * (docs/07 §10), y «no disponible» con la función apagada, que ofrece abrir Ajustes.
 *
 * **Ninguna captura enseña una medida**: arriba de todas, que no lo son; ningún porcentaje y ningún WPM
 * (CLAUDE.md, regla 2); los aciertos en recuento, en total y por capítulo, con el capítulo por su título. La
 * corrección rueda y la ventana es alta para que la captura la enseñe entera. Y desde la fase 11, el de un
 * capítulo, con su título.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BookQuizScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun laEsperaConLoPendienteYSinConexion() {
        capture("book_quiz_waiting", BookQuizStates.waiting())
    }

    @Test
    fun respondiendoUnoQueSeRetoma() {
        capture("book_quiz_answering", BookQuizStates.answering())
    }

    /** La misma en la tableta (G897): el contenido centrado, sin estirarse a lo ancho. */
    @Test
    @Config(qualifiers = TABLET)
    fun respondiendoUnoQueSeRetomaEnLaTableta() {
        capture("book_quiz_tablet", BookQuizStates.answering())
    }

    @Test
    fun respondiendoConLetraGrande() {
        capture("book_quiz_answering_large_font", BookQuizStates.answering(), fontScale = LARGE_FONT_SCALE)
    }

    @Test
    @Config(qualifiers = TALL)
    fun laCorreccionPorCapitulosEnRecuento() {
        capture("book_quiz_reviewed", BookQuizStates.reviewed())
    }

    @Test
    @Config(qualifiers = TALL)
    fun laCorreccionConLetraGrande() {
        capture("book_quiz_reviewed_large_font", BookQuizStates.reviewed(), fontScale = LARGE_FONT_SCALE)
    }

    @Test
    fun apagadoOfreceAbrirAjustes() {
        capture(
            "book_quiz_unavailable_disabled",
            BookQuizStates.unavailable(BookQuizUnavailable.DISABLED, RemoteModelAccess.OFF),
        )
    }

    /**
     * El cuestionario de un capítulo (fase 11, G595): titulado con su capítulo y diciendo el capítulo entero, no
     * lo leído del libro (G631). La misma pantalla y la misma etiqueta de que no son una medida.
     */
    @Test
    fun elDeUnCapituloSeTitulaConSuCapitulo() {
        capture("book_quiz_chapter", BookQuizStates.answeringChapter(), subject = BookQuizStates.CHAPTER_SUBJECT)
    }

    private fun capture(
        name: String,
        state: BookQuizUiState,
        fontScale: Float = 1f,
        subject: BookQuizSubject = BookQuizSubject.Book,
    ) {
        compose.setContent {
            WithFontScale(fontScale) {
                LectioTheme(dynamicColor = false) {
                    BookQuizScreen(state = state, onIntent = {}, onDone = {}, onOpenSettings = {}, subject = subject)
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    private companion object {
        /** Una ventana alta: la corrección entera, con sus ocho preguntas, en una sola captura. */
        const val TALL = "es-rES-w411dp-h3600dp-normal-long-notround-any-420dpi-keyshidden-nonav"
    }
}

/** La tableta en vertical: la de las capturas de la biblioteca. */
private const val TABLET = "es-rES-w900dp-h1440dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
