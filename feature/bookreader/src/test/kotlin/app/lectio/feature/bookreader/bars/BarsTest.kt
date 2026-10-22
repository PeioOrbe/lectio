package app.lectio.feature.bookreader.bars

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.printToString
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioReaderTheme
import app.lectio.core.model.ReaderTheme
import app.lectio.domain.BookChapter
import app.lectio.feature.bookreader.TABLET_QUALIFIERS
import app.lectio.feature.bookreader.page.PHONE_QUALIFIERS
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.string.shouldNotContain
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Las dos barras del lector cómodo (§5), por lo que dicen y lo que hacen, en el móvil y en español:
 *
 * - la de abajo dice «Quedan N páginas del capítulo» y «quedan aprox. N min del capítulo» **solo con su dato**
 *   (G607, G608), «Última página del capítulo» en la última, y **nunca un WPM** (CLAUDE.md, regla 2);
 * - su deslizador dice a TalkBack «Página X de Y del capítulo, N %» y, al soltarlo, salta a la palabra;
 * - la de arriba lleva la píldora «Entrenar desde aquí» solo cuando se puede entrenar, y cada botón llama a lo suyo,
 *   en dos filas en el móvil y en una en la tableta.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = PHONE_QUALIFIERS)
class BarsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun conSusDatosDiceLasPaginasYLosMinutosQueQuedanDelCapitulo() {
        bottom(pagesLeft = 6, minutesLeft = 9, page = 3, pages = 9)
        compose.onNodeWithText("Quedan 6 páginas del capítulo").assertExists()
        compose.onNodeWithText("quedan aprox. 9 min del capítulo").assertExists()
        compose.onNodeWithText("Página 3 de 9").assertExists()
        compose.onNodeWithText("${BarsSamples.PERCENT} %").assertExists()
    }

    @Test
    fun conUnaPaginaDiceQuedaUna() {
        bottom(pagesLeft = 1, minutesLeft = null, page = 8, pages = 9)
        compose.onNodeWithText("Queda 1 página del capítulo").assertExists()
    }

    @Test
    fun enLaUltimaPaginaLoDice() {
        bottom(pagesLeft = 0, minutesLeft = null, page = 9, pages = 9)
        compose.onNodeWithText("Última página del capítulo").assertExists()
        compose.onNodeWithText("Quedan", substring = true).assertDoesNotExist()
    }

    /** G607 y G608: sin el capítulo cortado entero ni ritmo de este libro, no dice ni páginas ni minutos. */
    @Test
    fun sinDatosNoDiceNiPaginasNiMinutosNiPagina() {
        bottom(pagesLeft = null, minutesLeft = null, page = null, pages = null)
        val tree = compose.onRoot(useUnmergedTree = true).printToString()
        tree shouldNotContain "Quedan"
        tree shouldNotContain "aprox."
        tree shouldNotContain "Página"
        compose.onNodeWithText("${BarsSamples.PERCENT} %").assertExists()
    }

    @Test
    fun sinElTotalDePaginasDiceSoloLaPagina() {
        bottom(pagesLeft = null, minutesLeft = 4, page = 3, pages = null)
        compose.onNodeWithText("Página 3").assertExists()
        compose.onNodeWithText("quedan aprox. 4 min del capítulo").assertExists()
    }

    /** CLAUDE.md, regla 2: con todos sus datos, ninguna de las dos barras enseña una velocidad. */
    @Test
    fun ningunaBarraEnsenaUnaVelocidad() {
        compose.setContent {
            Themed {
                Column {
                    TopBar(
                        title = BarsSamples.TITLE,
                        chapter = "Capítulo primero",
                        bookmarked = true,
                        tablet = false,
                        canTrain = true,
                        canBookmark = true,
                        onBack = {},
                        onBookmark = {},
                        onToc = {},
                        onMarks = {},
                        onSearch = {},
                        onAa = {},
                        onTrain = {},
                    )
                    BottomBarOf(pagesLeft = 6, minutesLeft = 9, page = 3, pages = 9)
                }
            }
        }
        val tree = compose.onRoot(useUnmergedTree = true).printToString().lowercase()
        listOf("palabras por minuto", "palabras/min", "ppm", "wpm").forEach { speed ->
            withClue(speed) { tree shouldNotContain speed }
        }
    }

    @Test
    fun elDeslizadorDiceLaPaginaDelCapituloYElPorcentaje() {
        bottom(pagesLeft = 6, minutesLeft = null, page = 3, pages = 9)
        slider().assert(state("Página 3 de 9 del capítulo, ${BarsSamples.PERCENT} %"))
    }

    @Test
    fun sinElCapituloCortadoElDeslizadorDiceSoloElPorcentajeDelLibro() {
        bottom(pagesLeft = null, minutesLeft = null, page = null, pages = null)
        slider().assert(state("${BarsSamples.PERCENT} % del libro"))
    }

    /** Soltar el deslizador es un salto a la palabra (G581); con TalkBack, cada movimiento lo es. */
    @Test
    fun moverElDeslizadorSaltaALaPalabra() {
        val seeks = bottom(pagesLeft = 6, minutesLeft = 9, page = 3, pages = 9)
        slider().performSemanticsAction(SemanticsActions.SetProgress) { it(SEEK_TO.toFloat()) }
        compose.waitForIdle()
        seeks shouldContainExactly listOf(SEEK_TO)
    }

    @Test
    fun cadaBotonDeLaBarraDelMovilLlamaALoSuyo() {
        everyButtonCallsItsOwn(tablet = false)
    }

    @Test
    @Config(qualifiers = TABLET_QUALIFIERS)
    fun cadaBotonDeLaBarraDeLaTabletaLlamaALoSuyo() {
        everyButtonCallsItsOwn(tablet = true)
    }

    /** En las páginas de fin no hay primera palabra que presentar: sin `canTrain`, sin píldora. */
    @Test
    fun sinPoderEntrenarNoHayPildoraEnElMovil() {
        top(tablet = false, bookmarked = false, canTrain = false)
        compose.onNodeWithText("Entrenar desde aquí").assertDoesNotExist()
        compose.onNodeWithContentDescription("Índice").assertExists()
    }

    @Test
    @Config(qualifiers = TABLET_QUALIFIERS)
    fun sinPoderEntrenarNoHayPildoraEnLaTableta() {
        top(tablet = true, bookmarked = false, canTrain = false)
        compose.onNodeWithText("Entrenar desde aquí").assertDoesNotExist()
        compose.onNodeWithContentDescription("Índice").assertExists()
    }

    /** En las páginas de fin no hay página que marcar: sin `canBookmark`, sin marcador, que no pondría nada. */
    @Test
    fun sinPoderMarcarNoHayMarcadorEnElMovil() {
        top(tablet = false, bookmarked = false, canTrain = false, canBookmark = false)
        compose.onNodeWithContentDescription("Poner un marcador en esta página").assertDoesNotExist()
        compose.onNodeWithContentDescription("Quitar el marcador de esta página").assertDoesNotExist()
        compose.onNodeWithContentDescription("Volver").assertExists()
    }

    @Test
    @Config(qualifiers = TABLET_QUALIFIERS)
    fun sinPoderMarcarNoHayMarcadorEnLaTableta() {
        top(tablet = true, bookmarked = false, canTrain = false, canBookmark = false)
        compose.onNodeWithContentDescription("Poner un marcador en esta página").assertDoesNotExist()
        compose.onNodeWithContentDescription("Índice").assertExists()
    }

    /** El marcador dice lo que hará el toque: ponerlo o quitarlo. */
    @Test
    fun elMarcadorDiceLoQueHara() {
        top(tablet = false, bookmarked = true, canTrain = true)
        compose.onNodeWithContentDescription("Quitar el marcador de esta página").assertExists()
        compose.onNodeWithContentDescription("Poner un marcador en esta página").assertDoesNotExist()
    }

    /** Un capítulo sin título no deja un renglón vacío debajo del título del libro. */
    @Test
    fun sinCapituloSoloElTitulo() {
        top(tablet = false, bookmarked = false, canTrain = true, chapter = "")
        compose.onNodeWithText(BarsSamples.TITLE).assertExists()
        compose.onNodeWithText("Capítulo primero").assertDoesNotExist()
    }

    /** Toca los siete botones de la barra de arriba, en orden: cada uno llama a lo suyo y a nada más. */
    private fun everyButtonCallsItsOwn(tablet: Boolean) {
        val calls = top(tablet = tablet, bookmarked = false, canTrain = true)
        listOf(
            "Volver",
            "Poner un marcador en esta página",
            "Índice",
            "Marcadores y subrayados",
            "Buscar en el libro",
            "Letra y página",
        ).forEach { compose.onNodeWithContentDescription(it).performClick() }
        compose.onNodeWithText("Entrenar desde aquí").performClick()
        calls shouldContainExactly listOf("back", "bookmark", "toc", "marks", "search", "aa", "train")
    }

    /** La barra de abajo con [pagesLeft], [minutesLeft], «Página [page] de [pages]»; devuelve los saltos pedidos. */
    private fun bottom(
        pagesLeft: Int?,
        minutesLeft: Int?,
        page: Int?,
        pages: Int?,
    ): List<Int> {
        val seeks = mutableListOf<Int>()
        compose.setContent {
            Themed { BottomBarOf(pagesLeft, minutesLeft, page, pages, onSeek = { seeks += it }) }
        }
        compose.waitForIdle()
        return seeks
    }

    /** La barra de arriba; devuelve, en orden, el nombre de cada botón que se toque. */
    private fun top(
        tablet: Boolean,
        bookmarked: Boolean,
        canTrain: Boolean,
        chapter: String = "Capítulo primero",
        canBookmark: Boolean = true,
    ): List<String> {
        val calls = mutableListOf<String>()
        compose.setContent {
            Themed {
                TopBar(
                    title = BarsSamples.TITLE,
                    chapter = chapter,
                    bookmarked = bookmarked,
                    tablet = tablet,
                    canTrain = canTrain,
                    canBookmark = canBookmark,
                    onBack = { calls += "back" },
                    onBookmark = { calls += "bookmark" },
                    onToc = { calls += "toc" },
                    onMarks = { calls += "marks" },
                    onSearch = { calls += "search" },
                    onAa = { calls += "aa" },
                    onTrain = { calls += "train" },
                )
            }
        }
        compose.waitForIdle()
        return calls
    }

    private fun slider() = compose.onNodeWithContentDescription("Posición en el libro")

    private fun state(expected: String): SemanticsMatcher =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expected)

    private companion object {
        /** Una palabra del «Capítulo III». */
        const val SEEK_TO = 5_000
    }
}

/** La barra de abajo con los datos del libro de [BarsSamples], en la palabra [BarsSamples.WORD]. */
@Composable
internal fun BottomBarOf(
    pagesLeft: Int?,
    minutesLeft: Int?,
    page: Int?,
    pages: Int?,
    chapters: List<BookChapter> = BarsSamples.chapters,
    onSeek: (Int) -> Unit = {},
) {
    BottomBar(
        pagesLeft = pagesLeft,
        minutesLeft = minutesLeft,
        pageInChapter = page,
        pagesInChapter = pages,
        percent = BarsSamples.PERCENT,
        word = BarsSamples.WORD,
        total = BarsSamples.TOTAL,
        ticks = BarsSamples.ticks,
        chapters = chapters,
        onSeek = onSeek,
    )
}

/** El tema sepia de fábrica del lector cómodo, alrededor de [content]. */
@Composable
internal fun Themed(
    theme: ReaderTheme = ReaderTheme.SEPIA,
    content: @Composable () -> Unit,
) {
    LectioReaderTheme(theme) { content() }
}
