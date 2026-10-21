package app.lectio.feature.drills.run

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import app.lectio.core.designsystem.theme.RsvpTextStyle
import app.lectio.engine.drills.DrillTrial
import app.lectio.engine.drills.stimulus.AgreementStimulus
import app.lectio.engine.drills.stimulus.ColumnStimulus
import app.lectio.engine.drills.stimulus.FieldStimulus
import app.lectio.engine.drills.stimulus.ScatteredSeriesStimulus
import app.lectio.engine.drills.stimulus.SymbolStimulus
import app.lectio.engine.drills.stimulus.WordGroupStimulus
import app.lectio.engine.drills.stimulus.WordRowStimulus
import app.lectio.engine.drills.stimulus.WordSeriesStimulus

/**
 * 🟦 La letra de los estímulos: la de la app, a 20 sp que no siguen la escala del sistema (docs/07 §10).
 * Es fija y no un ajuste: el tamaño cambia lo que se percibe en una exposición breve, y los umbrales solo
 * se comparan si es siempre el mismo (en el campo visual, además, va en la geometría congelada, como el
 * ancho de la «m»).
 */
val DrillStimulusStyle: TextStyle = RsvpTextStyle.copy(fontSize = 20.sp, lineHeight = 26.sp)

/** Un texto medido y colocado: se dibuja con `drawText` sobre su [layout], sin medir nada en el fotograma. */
class PlacedText(
    val layout: TextLayoutResult,
    val topLeft: Offset,
) {
    val bounds: Rect get() = Rect(topLeft, Size(layout.size.width.toFloat(), layout.size.height.toFloat()))
}

/**
 * La superficie en que se coloca un ensayo, en píxeles: su tamaño, el margen a cada lado, el hueco entre
 * dos palabras de una fila y entre dos renglones, lo que la máscara desborda el sitio de cada palabra, y el
 * tamaño de la guía de las columnas y su hueco hasta la casilla.
 */
data class TrialLayout(
    val widthPx: Float,
    val heightPx: Float,
    val marginPx: Float,
    val wordGapPx: Float,
    val lineGapPx: Float,
    val maskPaddingPx: Float,
    val guideSizePx: Float,
    val guideGapPx: Float,
)

/**
 * Lo que se ve durante el estímulo *i* de la serie: sus textos, las áreas rayadas que lo rodean —ya con su
 * margen— y la guía ya trazada, para que el fotograma no cree nada.
 */
class StimulusFrame(
    val texts: List<PlacedText>,
    val masks: List<Rect> = emptyList(),
    /** Las columnas: el triángulo a la izquierda de la casilla guiada y lo opaco que es (docs/07 §4.1). */
    val guide: Path? = null,
    val guideAlpha: Float = 1f,
)

/**
 * Un ensayo medido y colocado **antes** de presentarse (docs/02 §5): la fijación, cada estímulo de la
 * serie y la máscara. Durante la presentación solo se dibuja lo que hay aquí.
 *
 * @property trial el ensayo del que es, por identidad: la ruta no presenta un ensayo con lo compilado de
 *   otro, tampoco con el del mismo índice de una pasada anterior.
 * @property mask las áreas que raya la máscara, ya con su margen.
 * @property rowSizes cuántas palabras hay en cada renglón de una fila partida, para que las posiciones de
 *   la respuesta se lean igual que se vieron.
 */
class CompiledTrial(
    val trial: DrillTrial,
    val fixation: Offset,
    val stimuli: List<StimulusFrame>,
    val mask: List<Rect>,
    val rowSizes: List<Int>,
)

/**
 * Mide y coloca un ensayo con la geometría de la superficie (docs/04 §8.1, docs/07 §4–§5). Corre en
 * `Dispatchers.Default`, como el `BlockCompiler` del lector: medir texto en el fotograma del estímulo
 * provocaría un fotograma perdido, y el ensayo saldría marcado. Por lo mismo deja hechas las áreas de la
 * máscara y la guía: crear objetos al dibujar un estímulo es basura en el fotograma que se mide.
 *
 * Todo va centrado en la vertical de la superficie, salvo la serie dispersa, que la ocupa entera. En el
 * campo visual, cada palabra se coloca por su centro a los píxeles que dio el motor desde el punto de
 * fijación ([FieldStimulus.fixationXPx]); en los
 * demás, el punto de fijación está en el centro y las filas se parten en renglones si no caben.
 */
class TrialCompiler(
    private val measurer: TextMeasurer,
    private val style: TextStyle,
    layout: TrialLayout,
) {
    private val widthPx = layout.widthPx
    private val marginPx = layout.marginPx
    private val wordGapPx = layout.wordGapPx
    private val lineGapPx = layout.lineGapPx
    private val maskPaddingPx = layout.maskPaddingPx
    private val guideSizePx = layout.guideSizePx
    private val guideGapPx = layout.guideGapPx
    private val heightPx = layout.heightPx
    private val centerY = layout.heightPx / 2

    fun compile(trial: DrillTrial): CompiledTrial = when (val stimulus = trial.stimulus) {
        is WordRowStimulus -> rows(trial, stimulus.words)
        is WordGroupStimulus -> rows(trial, stimulus.words)
        is SymbolStimulus -> single(trial, listOf(stimulus.spaced))
        is WordSeriesStimulus -> single(trial, stimulus.words)
        is FieldStimulus -> field(trial, stimulus)
        is ColumnStimulus -> columns(trial, stimulus)
        // la frase de la concordancia, como una fila: en un renglón, o en dos si no cabe (docs/04 §8.2)
        is AgreementStimulus -> rows(trial, stimulus.words)
        is ScatteredSeriesStimulus -> scattered(trial, stimulus)
    }

    private fun measure(text: String): TextLayoutResult =
        measurer.measure(AnnotatedString(text), style, softWrap = false, maxLines = 1)

    private fun centered(
        layout: TextLayoutResult,
        centerX: Float,
        centerY: Float,
    ) = PlacedText(layout, Offset(centerX - layout.size.width / 2f, centerY - layout.size.height / 2f))

    /** Una fila de palabras a la vez, partida en renglones que caben entre los márgenes. */
    private fun rows(
        trial: DrillTrial,
        words: List<String>,
    ): CompiledTrial {
        val layouts = words.map(::measure)
        val available = widthPx - 2 * marginPx
        val lines = ArrayList<MutableList<TextLayoutResult>>()
        var width = 0f
        for (layout in layouts) {
            val w = layout.size.width.toFloat()
            val current = lines.lastOrNull()
            if (current != null && width + wordGapPx + w <= available) {
                current += layout
                width += wordGapPx + w
            } else {
                lines += mutableListOf(layout)
                width = w
            }
        }
        val lineHeight = layouts.maxOf { it.size.height }.toFloat()
        val total = lines.size * lineHeight + (lines.size - 1) * lineGapPx
        val placed = ArrayList<PlacedText>()
        lines.forEachIndexed { row, line ->
            val lineWidth = line.sumOf { it.size.width.toDouble() }.toFloat() + (line.size - 1) * wordGapPx
            var x = (widthPx - lineWidth) / 2
            val top = centerY - total / 2 + row * (lineHeight + lineGapPx)
            for (layout in line) {
                placed += PlacedText(layout, Offset(x, top + (lineHeight - layout.size.height) / 2))
                x += layout.size.width + wordGapPx
            }
        }
        return CompiledTrial(
            trial = trial,
            fixation = Offset(widthPx / 2, centerY),
            stimuli = listOf(StimulusFrame(placed)),
            mask = placed.map { maskOver(it.bounds) },
            rowSizes = lines.map { it.size },
        )
    }

    /** El área que raya la máscara sobre [bounds]: un poco más, para que no asome ningún trazo. */
    private fun maskOver(bounds: Rect): Rect = bounds.inflate(maskPaddingPx)

    /** La guía de ritmo de las columnas (docs/07 §4.1, «▸ libro»): un triángulo a la izquierda de [slot]. */
    private fun guideBefore(slot: Rect): Path {
        val right = slot.left - guideGapPx
        return Path().apply {
            moveTo(right - guideSizePx, slot.center.y - guideSizePx / 2)
            lineTo(right, slot.center.y)
            lineTo(right - guideSizePx, slot.center.y + guideSizePx / 2)
            close()
        }
    }

    /** Un texto por estímulo, en el centro: las cifras o letras, o cada palabra de la serie del recuento. */
    private fun single(
        trial: DrillTrial,
        texts: List<String>,
    ): CompiledTrial {
        val frames = texts.map { StimulusFrame(listOf(centered(measure(it), widthPx / 2, centerY))) }
        // la máscara tapa el sitio de la más ancha: cualquiera de la serie queda debajo
        val widest = frames.map { it.texts.single().bounds }.maxBy { it.width }
        return CompiledTrial(trial, Offset(widthPx / 2, centerY), frames, listOf(maskOver(widest)), emptyList())
    }

    /** El campo visual: cada palabra por su centro, a los píxeles que dio el motor desde el punto. */
    private fun field(
        trial: DrillTrial,
        stimulus: FieldStimulus,
    ): CompiledTrial {
        val fixationX = stimulus.fixationXPx.toFloat()
        val placed = stimulus.words.map { centered(measure(it.text), fixationX + it.offsetPx.toFloat(), centerY) }
        return CompiledTrial(
            trial = trial,
            fixation = Offset(fixationX, centerY),
            stimuli = listOf(StimulusFrame(placed)),
            mask = placed.map { maskOver(it.bounds) },
            rowSizes = emptyList(),
        )
    }

    /**
     * Las columnas: dos columnas de casillas separadas por su fracción del ancho útil. El estímulo *i*
     * enseña la palabra de la casilla *i* con la guía a su izquierda, y las demás casillas tapadas
     * (docs/04 §8.1); la máscara las tapa todas.
     */
    private fun columns(
        trial: DrillTrial,
        stimulus: ColumnStimulus,
    ): CompiledTrial {
        val layouts = stimulus.words.map(::measure)
        val slotWidth = layouts.maxOf { it.size.width }.toFloat()
        val slotHeight = layouts.maxOf { it.size.height }.toFloat()
        val separation = (stimulus.separationFraction * (widthPx - 2 * marginPx)).toFloat()
        val centers = listOf(widthPx / 2 - separation / 2, widthPx / 2 + separation / 2)
        val rowStep = slotHeight + lineGapPx * 2
        val top = centerY - (stimulus.rows - 1) * rowStep / 2
        val slots = stimulus.words.indices.map { slot ->
            val cx = centers[slot % 2]
            val cy = top + (slot / 2) * rowStep
            Rect(Offset(cx - slotWidth / 2, cy - slotHeight / 2), Size(slotWidth, slotHeight))
        }
        val areas = slots.map(::maskOver)
        val frames = stimulus.words.indices.map { slot ->
            val rect = slots[slot]
            StimulusFrame(
                texts = listOf(centered(layouts[slot], rect.center.x, rect.center.y)),
                masks = areas.filterIndexed { other, _ -> other != slot },
                guide = guideBefore(rect),
                guideAlpha = stimulus.guideAlpha.toFloat(),
            )
        }
        return CompiledTrial(trial, Offset(widthPx / 2, centerY), frames, areas, emptyList())
    }

    /**
     * La serie dispersa (docs/04 §8.3): la superficie entre los márgenes partida en la rejilla del estímulo,
     * y cada elemento en el centro de su casilla. Se mira el punto del centro antes de que empiece la serie;
     * la máscara tapa todas las casillas con el tamaño del elemento más ancho, para que ninguno asome.
     */
    private fun scattered(
        trial: DrillTrial,
        stimulus: ScatteredSeriesStimulus,
    ): CompiledTrial {
        val layouts = stimulus.items.map(::measure)
        val cellWidth = (widthPx - 2 * marginPx) / stimulus.columns
        val cellHeight = (heightPx - 2 * marginPx) / stimulus.rows
        fun center(cell: Int) = Offset(
            marginPx + (cell % stimulus.columns + HALF) * cellWidth,
            marginPx + (cell / stimulus.columns + HALF) * cellHeight,
        )
        val frames = stimulus.items.indices.map { i ->
            val at = center(stimulus.cells[i])
            StimulusFrame(listOf(centered(layouts[i], at.x, at.y)))
        }
        val widest = Size(layouts.maxOf { it.size.width }.toFloat(), layouts.maxOf { it.size.height }.toFloat())
        val mask = (0 until stimulus.columns * stimulus.rows).map { cell ->
            val at = center(cell)
            maskOver(Rect(Offset(at.x - widest.width / 2, at.y - widest.height / 2), widest))
        }
        return CompiledTrial(trial, Offset(widthPx / 2, centerY), frames, mask, emptyList())
    }
}

/** El centro de una casilla, a media casilla de su borde. */
private const val HALF = 0.5f
