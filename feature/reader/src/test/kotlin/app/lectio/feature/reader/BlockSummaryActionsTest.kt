package app.lectio.feature.reader

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.feature.reader.components.BlockSummaryScreen
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Las acciones del resumen de un trozo (docs/10 §70d). «Siguiente trozo» no se sabe hasta que la
 * ficha del texto responde, después de pintar el resumen (`ReaderViewModel.offerNextChunk`), así que
 * lo que se comprueba aquí es que su llegada no mueva de sitio a las otras dos: el dedo ya va hacia
 * ellas, y un botón que aparece encima haría caer el toque en la acción equivocada.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
class BlockSummaryActionsTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun elSiguienteTrozoNoMueveALasDemasAccionesCuandoLlega() {
        var hasNextChunk by mutableStateOf(false)
        compose.setContent {
            LectioTheme(darkTheme = true, dynamicColor = false) {
                BlockSummaryScreen(summary(hasNextChunk), onIntent = {})
            }
        }
        val repeat = context.getString(R.string.reader_summary_repeat_chunk)
        compose.waitForIdle()
        val before = compose.onNodeWithText(repeat).getUnclippedBoundsInRoot()

        hasNextChunk = true
        compose.waitForIdle()
        // el botón está ahora (si no, no se habría recompuesto y el caso no probaría nada) y, aun así,
        // «Repetir este trozo» sigue exactamente donde estaba
        compose.onNodeWithText(context.getString(R.string.reader_summary_next_chunk)).assertExists()
        compose.onNodeWithText(repeat).getUnclippedBoundsInRoot() shouldBe before
    }

    /** Mientras el hueco esté vacío no hay nada que tocar ni que anunciar: solo el sitio reservado. */
    @Test
    fun elHuecoReservadoNoEsUnBotonQueSePuedaTocar() {
        compose.setContent {
            LectioTheme(darkTheme = true, dynamicColor = false) {
                BlockSummaryScreen(summary(hasNextChunk = false), onIntent = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.reader_summary_next_chunk)).assertDoesNotExist()
    }

    /** Un trozo leído entero, con la comprensión sin medir que manda la regla 2 de CLAUDE.md. */
    private fun summary(hasNextChunk: Boolean) = BlockSummary(
        wordsPresented = 468,
        activeMillis = 94_000,
        nominalWpm = 300,
        achievedWpm = 298.7,
        backtrackCount = 2,
        timingValid = true,
        timingJitterFrames = 0.4,
        completed = true,
        chunkRead = true,
        hasNextChunk = hasNextChunk,
    )
}
