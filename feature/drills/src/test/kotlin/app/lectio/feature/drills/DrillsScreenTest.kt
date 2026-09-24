package app.lectio.feature.drills

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La entrada «Columnas · texto continuo» abre su trozo (docs/10 §119c): tocarla pide leer **ese** trozo de
 * **ese** texto —con el texto y el trozo en su sitio, que son dos cadenas y se pueden cruzar—, y sin texto a
 * medias no pide nada. Las capturas enseñan la tarjeta; esto prueba lo que hace.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DrillsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun tocarLasColumnasAbreElTrozoDeSeguirLeyendo() {
        val intents = show(ColumnsText("t1", "t1-k2", "Sobre la memoria", chunkNumber = 3, chunkCount = 12))

        compose.onNodeWithText(context.getString(R.string.drills_columns_text_chunk, "Sobre la memoria", 3, 12))
            .performClick()
        compose.waitForIdle()

        intents shouldBe listOf(DrillsIntent.OpenColumnsText(textId = "t1", segmentId = "t1-k2"))
    }

    @Test
    fun sinTextoAMediasLaEntradaNoAbreNada() {
        val intents = show(columnsText = null)

        compose.onNodeWithText(context.getString(R.string.drills_columns_text_none)).performClick()
        compose.waitForIdle()

        intents shouldBe emptyList()
    }

    /** La lista sin ejercicios, con la entrada de las columnas; devuelve lo que pide. */
    private fun show(columnsText: ColumnsText?): List<DrillsIntent> {
        val intents = mutableListOf<DrillsIntent>()
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                DrillsScreen(
                    DrillsUiState.Ready(field = emptyList(), processing = emptyList(), columnsText = columnsText),
                    onIntent = { intents += it },
                )
            }
        }
        compose.waitForIdle()
        return intents
    }
}
