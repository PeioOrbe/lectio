package app.lectio.feature.drills

import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.DrillType
import app.lectio.feature.drills.Screenshots.capture
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La lista de ejercicios (docs/07 §4–§5): el calentamiento, el campo visual y las columnas, y los seis de
 * procesamiento, cada uno con su nivel y su último umbral —en ms, en ms por salto, en cifras, «≥ tope», «sin
 * umbral»—, uno sin pasadas, uno cuyas pasadas no midieron lo pedido y uno con la progresión detenida, y
 * las columnas con texto continuo sobre el trozo de «Seguir leyendo» (docs/10 §119c) o, sin texto a medias,
 * diciendo por qué no se abren. La lista rueda: la primera captura enseña el principio y la segunda el
 * final, donde están los de abajo. Y con la letra del sistema al 200 %.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = Screenshots.QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DrillsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun listaConPasadas() {
        compose.capture("drills_list") { DrillsScreen(SAMPLE, onIntent = {}) }
    }

    @Test
    fun listaAlFinal() {
        compose.capture("drills_list_end", before = {
            onNode(hasScrollToIndexAction()).performScrollToIndex(LAST_INDEX)
        }) { DrillsScreen(SAMPLE, onIntent = {}) }
    }

    @Test
    fun columnasSinTextoAMedias() {
        compose.capture("drills_list_no_columns_text") { DrillsScreen(SAMPLE.copy(columnsText = null), onIntent = {}) }
    }

    @Test
    fun listaConLetraGrande() {
        compose.capture("drills_list_large_font", fontScale = Screenshots.LARGE_FONT_SCALE) {
            DrillsScreen(SAMPLE, onIntent = {})
        }
    }

    private companion object {
        /** La nota, el calentamiento, los dos títulos, los diez ejercicios y las columnas con texto continuo. */
        const val LAST_INDEX = 14

        fun item(
            type: DrillType,
            level: String,
            count: Int,
            last: LastPass? = null,
            stalled: Boolean = false,
        ) = DrillItem(type, level, count, stalled, last)

        val SAMPLE = DrillsUiState.Ready(
            field = listOf(
                item(
                    DrillType.VISUAL_FIELD,
                    "B",
                    7,
                    LastPass("B", ThresholdView(ThresholdKind.DEGREES, 3.4)),
                ),
                item(
                    DrillType.COLUMN_SWITCH,
                    "1",
                    4,
                    LastPass("1", ThresholdView(ThresholdKind.JUMP_MS, 263.0)),
                ),
            ),
            processing = listOf(
                item(DrillType.ODD_ONE_OUT, "2", 4, LastPass("2", ThresholdView(ThresholdKind.EXPOSURE_MS, 83.3))),
                item(DrillType.TARGET_DETECTION, "1", 4),
                item(
                    DrillType.NUMBER_FLASH,
                    "2",
                    4,
                    LastPass("1", ThresholdView(ThresholdKind.DIGITS, 12.0, Bound.AT_LEAST, censoredAtHardEnd = true)),
                ),
                item(DrillType.LETTER_FLASH, "1", 4, LastPass("1", ThresholdView(ThresholdKind.LETTERS, null))),
                item(
                    DrillType.COUNTING,
                    "1",
                    4,
                    LastPass("1", ThresholdView(ThresholdKind.SERIES, 6.5)),
                    stalled = true,
                ),
                // sus pasadas no midieron lo pedido: no hay umbral que enseñar, y no es «sin pasadas»
                item(DrillType.WORD_GROUP_FLASH, "1", 4).copy(hasPasses = true),
                item(DrillType.AGREEMENT, "1", 4),
                item(DrillType.SCATTERED_SERIES, "1", 4),
            ),
            columnsText = ColumnsText("t1", "t1-k2", "Sobre la memoria", chunkNumber = 3, chunkCount = 12),
        )
    }
}
