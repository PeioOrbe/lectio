package app.lectio.feature.bookreader.end

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.feature.bookreader.bars.BarsSamples
import app.lectio.feature.bookreader.bars.Themed
import app.lectio.feature.bookreader.page.PHONE_QUALIFIERS
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Las dos páginas de fin del lector cómodo (§3 y §5) por lo que dicen y lo que devuelven, en el móvil y en español:
 *
 * - «Fin» dice «Has leído el libro entero» o «Has llegado al final» (G583) —y, con el libro leído, que leer en
 *   páginas no es una medida sin negar que salga en las estadísticas (G596)—, cuántos trozos quedan sin leer con su
 *   plural, «Ir al primero sin leer» solo si queda alguno, «Responder las preguntas del libro» solo si procede y
 *   siempre «Cerrar el libro»;
 * - «Fin del capítulo» dice cuántas preguntas hay, que no son una medida, y ofrece responderlas o seguir; sin
 *   preguntas, solo seguir (G609).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = PHONE_QUALIFIERS)
class EndPagesTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun conElLibroLeidoEnteroLoDiceYOfreceLasPreguntasDelLibro() {
        val calls = bookEnd(finished = true, chunksLeft = 0, bookQuiz = true)
        compose.onNodeWithText("Has leído el libro entero").assertExists()
        compose.onNodeWithText("Leer en páginas no es una medida", substring = true).assertExists()
        // G596: releer en páginas un trozo con una sonda pendiente la saca de la curva de retención, y la tarjeta lo
        // cuenta: leer en páginas sí puede salir en las estadísticas, y la nota no puede negarlo
        compose.onNodeWithText("estadísticas", substring = true).assertDoesNotExist()
        compose.onNodeWithText("no cuenta como entrenamiento ni mueve tu nivel", substring = true).assertExists()
        compose.onNodeWithText("Ir al primero sin leer").assertDoesNotExist()
        compose.onNodeWithText("Responder las preguntas del libro").performScrollTo().performClick()
        compose.onNodeWithText("Cerrar el libro").performScrollTo().performClick()
        calls shouldContainExactly listOf("quiz", "close")
    }

    @Test
    fun conTrozosSinLeerDiceCuantosYLlevaAlPrimero() {
        val calls = bookEnd(finished = false, chunksLeft = 3, bookQuiz = false)
        compose.onNodeWithText("Has llegado al final").assertExists()
        compose.onNodeWithText("Quedan 3 trozos sin leer. El libro no está terminado hasta leerlos.").assertExists()
        compose.onNodeWithText("Responder las preguntas del libro").assertDoesNotExist()
        compose.onNodeWithText("Ir al primero sin leer").performScrollTo().performClick()
        calls shouldContainExactly listOf("firstUnread")
    }

    @Test
    fun conUnTrozoSinLeerLoDiceEnSingular() {
        bookEnd(finished = false, chunksLeft = 1, bookQuiz = true)
        compose.onNodeWithText("Queda 1 trozo sin leer. El libro no está terminado hasta leerlo.").assertExists()
        compose.onNodeWithText("Responder las preguntas del libro").assertExists()
    }

    /** Sin trozos por leer ni libro terminado (no debería llegar), no promete un «primero sin leer» que no existe. */
    @Test
    fun sinTrozosPorLeerNoHayPrimeroSinLeer() {
        bookEnd(finished = false, chunksLeft = 0, bookQuiz = false)
        compose.onNodeWithText("Has llegado al final").assertExists()
        compose.onNodeWithText("Ir al primero sin leer").assertDoesNotExist()
        compose.onNodeWithText("sin leer", substring = true).assertDoesNotExist()
    }

    @Test
    fun elFinDelCapituloDiceCuantasPreguntasHayYQueNoSonUnaMedida() {
        val calls = chapterEnd(questions = 6)
        compose.onNodeWithContentDescription("Fin del capítulo").assertExists()
        compose.onNodeWithText("Capítulo primero").assertExists()
        compose.onNodeWithText("6 preguntas de este capítulo").assertExists()
        compose.onNodeWithText("No son una medida de comprensión", substring = true).assertExists()
        compose.onNodeWithText("Responder las preguntas del capítulo").performScrollTo().performClick()
        compose.onNodeWithText("Seguir leyendo").performScrollTo().performClick()
        calls shouldContainExactly listOf("quiz", "continue")
    }

    @Test
    fun conUnaPreguntaLoDiceEnSingular() {
        chapterEnd(questions = 1)
        compose.onNodeWithText("1 pregunta de este capítulo").assertExists()
    }

    /** G609: sin preguntas listas esta página no debería salir; si sale, no promete ninguna. */
    @Test
    fun sinPreguntasSoloOfreceSeguir() {
        chapterEnd(questions = 0)
        compose.onNodeWithText("Responder las preguntas del capítulo").assertDoesNotExist()
        compose.onNodeWithText("preguntas de este capítulo", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Seguir leyendo").assertExists()
    }

    /** «Fin» del libro de [BarsSamples]; devuelve, en orden, lo que pide cada botón tocado. */
    private fun bookEnd(
        finished: Boolean,
        chunksLeft: Int,
        bookQuiz: Boolean,
    ): List<String> {
        val calls = mutableListOf<String>()
        compose.setContent {
            Themed {
                BookEndPage(
                    title = BarsSamples.TITLE,
                    finished = finished,
                    chunksLeft = chunksLeft,
                    bookQuiz = bookQuiz,
                    onFirstUnread = { calls += "firstUnread" },
                    onBookQuiz = { calls += "quiz" },
                    onClose = { calls += "close" },
                )
            }
        }
        compose.waitForIdle()
        return calls
    }

    /** «Fin del capítulo» del «Capítulo primero» con [questions] preguntas; devuelve lo que pide cada botón. */
    private fun chapterEnd(questions: Int): List<String> {
        val calls = mutableListOf<String>()
        compose.setContent {
            Themed {
                ChapterEndPage(
                    label = "Capítulo primero",
                    questions = questions,
                    onQuiz = { calls += "quiz" },
                    onContinue = { calls += "continue" },
                )
            }
        }
        compose.waitForIdle()
        return calls
    }
}
