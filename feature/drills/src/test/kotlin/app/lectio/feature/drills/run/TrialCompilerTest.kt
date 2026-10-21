package app.lectio.feature.drills.run

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.DrillType
import app.lectio.engine.drills.stimulus.AgreementStimulus
import app.lectio.engine.drills.stimulus.ColumnStimulus
import app.lectio.engine.drills.stimulus.ScatteredSeriesStimulus
import app.lectio.engine.drills.stimulus.WordGroupStimulus
import app.lectio.engine.drills.stimulus.WordRowStimulus
import app.lectio.feature.drills.Screenshots
import io.kotest.assertions.withClue
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import io.kotest.matchers.floats.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Cómo se coloca un ensayo antes de presentarlo (docs/07 §4–§5), en la pantalla de las capturas:
 * - una fila que no cabe se parte en renglones que caben entre los márgenes, y `rowSizes` los cuenta todos,
 *   que es lo que la respuesta usa para poner sus botones como se vio la fila;
 * - la máscara y la guía de las columnas salen ya trazadas: el área rayada cubre cada palabra con su margen, y
 *   la guía es un triángulo a la izquierda de la casilla guiada, a su altura. Dibujar no crea nada.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = Screenshots.QUALIFIERS)
class TrialCompilerTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun lasFilasSePartenEnRenglonesQueCabenYLaRespuestaLosConoce() {
        val (compiler, layout, density) = compiler()
        ROW_CASES.forEach { (type, level) ->
            val trial = Screenshots.firstTrial(type, level, density.density)
            val compiled = compiler.compile(trial)
            val words = when (val stimulus = trial.stimulus) {
                is WordRowStimulus -> stimulus.words
                is WordGroupStimulus -> stimulus.words
                else -> error("$type no es una fila")
            }
            withClue("$type, nivel $level: renglones ${compiled.rowSizes}") {
                compiled.rowSizes.sum() shouldBe words.size
                val texts = compiled.stimuli.single().texts
                texts shouldHaveSize words.size
                var first = 0
                compiled.rowSizes.forEach { size ->
                    val row = texts.subList(first, first + size)
                    first += size
                    // un renglón cabe entre los márgenes y va a una sola altura
                    row.first().bounds.left shouldBeGreaterThanOrEqual layout.marginPx
                    row.last().bounds.right shouldBeLessThanOrEqual layout.widthPx - layout.marginPx
                    row.map { it.bounds.center.y }.distinct() shouldHaveSize 1
                }
                // la máscara cubre cada palabra, con su margen
                texts.map { it.bounds.inflate(layout.maskPaddingPx) } shouldBe compiled.mask
            }
        }
    }

    @Test
    fun lasColumnasLlevanLaGuiaYLaMascaraYaTrazadas() {
        val (compiler, layout, density) = compiler()
        val trial = Screenshots.firstTrial(DrillType.COLUMN_SWITCH, level = 1, density = density.density)
        val compiled = compiler.compile(trial)
        val slots = (trial.stimulus as ColumnStimulus).words.size
        compiled.mask shouldHaveSize slots
        compiled.stimuli shouldHaveSize slots
        compiled.stimuli.forEachIndexed { slot, frame ->
            val text = frame.texts.single().bounds
            val area = compiled.mask[slot]
            // las demás casillas, tapadas; la suya, no, y su palabra queda dentro del área que raya la máscara
            frame.masks shouldBe compiled.mask.filterIndexed { other, _ -> other != slot }
            (area.contains(text.topLeft) && area.contains(text.bottomRight)).shouldBeTrue()
            val guide = frame.guide.shouldNotBeNull().getBounds()
            withClue("casilla $slot: la guía $guide y la palabra $text") {
                guide.right shouldBeLessThanOrEqual text.left
                guide.width shouldBe (layout.guideSizePx plusOrMinus TOLERANCE)
                guide.center.y shouldBe (area.center.y plusOrMinus TOLERANCE)
            }
        }
    }

    /**
     * La serie dispersa (docs/04 §8.3): cada elemento en el centro de su casilla, entre los márgenes, y la
     * máscara sobre todas las casillas con el tamaño del más ancho.
     */
    @Test
    fun laSerieDispersaPoneCadaElementoEnSuCasilla() {
        val (compiler, layout, density) = compiler()
        (1..4).forEach { level ->
            val trial = Screenshots.firstTrial(DrillType.SCATTERED_SERIES, level, density.density)
            val stimulus = trial.stimulus as ScatteredSeriesStimulus
            val compiled = compiler.compile(trial)
            val cellWidth = (layout.widthPx - 2 * layout.marginPx) / stimulus.columns
            val cellHeight = (layout.heightPx - 2 * layout.marginPx) / stimulus.rows
            compiled.stimuli shouldHaveSize stimulus.items.size
            compiled.mask shouldHaveSize stimulus.columns * stimulus.rows
            compiled.stimuli.forEachIndexed { i, frame ->
                val text = frame.texts.single().bounds
                val cell = stimulus.cells[i]
                withClue("nivel $level, elemento $i en la casilla $cell: $text") {
                    text.center.x shouldBe
                        (layout.marginPx + (cell % stimulus.columns + 0.5f) * cellWidth plusOrMinus TOLERANCE)
                    text.center.y shouldBe
                        (layout.marginPx + (cell / stimulus.columns + 0.5f) * cellHeight plusOrMinus TOLERANCE)
                    text.left shouldBeGreaterThanOrEqual layout.marginPx
                    text.right shouldBeLessThanOrEqual layout.widthPx - layout.marginPx
                    val area = compiled.mask[cell]
                    (area.contains(text.topLeft) && area.contains(text.bottomRight)).shouldBeTrue()
                }
            }
        }
    }

    /** La frase de la concordancia se coloca como una fila, en un renglón (docs/04 §8.2). */
    @Test
    fun laFraseDeLaConcordanciaVaEnUnRenglon() {
        val (compiler, _, density) = compiler()
        (1..4).forEach { level ->
            val trial = Screenshots.firstTrial(DrillType.AGREEMENT, level, density.density)
            val compiled = compiler.compile(trial)
            withClue("nivel $level: renglones ${compiled.rowSizes}") {
                compiled.rowSizes shouldBe listOf((trial.stimulus as AgreementStimulus).words.size)
            }
        }
    }

    /** El compilador de la ruta en la pantalla de las capturas, con la letra y la densidad de la composición. */
    private fun compiler(): Triple<TrialCompiler, TrialLayout, Density> {
        lateinit var measurer: TextMeasurer
        lateinit var density: Density
        compose.setContent {
            measurer = rememberTextMeasurer(cacheSize = 0)
            density = LocalDensity.current
        }
        compose.waitForIdle()
        val layout = Screenshots.layout(density)
        return Triple(TrialCompiler(measurer, DrillStimulusStyle, layout), layout, density)
    }

    private companion object {
        /** Filas de uno y de varios renglones, con palabras cortas y largas, y el flash de grupo. */
        val ROW_CASES = listOf(
            DrillType.TARGET_DETECTION to 2,
            DrillType.TARGET_DETECTION to 4,
            DrillType.ODD_ONE_OUT to 4,
            DrillType.WORD_GROUP_FLASH to 1,
        )
        const val TOLERANCE = 0.01f
    }
}
