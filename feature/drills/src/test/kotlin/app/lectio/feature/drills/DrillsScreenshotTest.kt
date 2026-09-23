package app.lectio.feature.drills

import androidx.compose.ui.test.junit4.createComposeRule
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
 * procesamiento, cada uno con su nivel y su último umbral —en ms, en ms por salto, en cifras, «≥ tope»—, uno
 * sin pasadas y uno con la progresión detenida. Y con la letra del sistema al 200 %.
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
    fun listaConLetraGrande() {
        compose.capture("drills_list_large_font", fontScale = Screenshots.LARGE_FONT_SCALE) {
            DrillsScreen(SAMPLE, onIntent = {})
        }
    }

    private companion object {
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
                item(DrillType.WORD_GROUP_FLASH, "1", 4),
            ),
        )
    }
}
