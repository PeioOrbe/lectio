package app.lectio.feature.reader.block

import androidx.compose.ui.text.TextLayoutResult
import app.lectio.domain.AnchorTrace
import app.lectio.engine.rsvp.ItemKind
import app.lectio.engine.rsvp.RsvpItems

/**
 * Un texto ya medido y listo para presentarse (docs/02 §5): estructuras planas, nada que
 * calcular ni asignar en el bucle de fotograma. Cada ítem lleva su `TextLayoutResult` cacheado
 * —se dibuja con `drawText`, no con un `Text()` recompuesto—, el desplazamiento horizontal que
 * pone su letra ancla sobre el píxel del ancla y, si hubo que relajar el ancla porque la palabra
 * no cabía, la marca para `presentation_sample`.
 *
 * No depende del WPM: la misma compilación sirve para todos los bloques de la sesión. Cambia
 * solo si cambian la fuente, el tamaño o el ancho, y eso abre sesión nueva (hueco G12).
 */
@Suppress("LongParameterList") // una estructura plana a propósito (docs/02 §5): un array por dato, sin objetos por ítem
class CompiledBlock(
    override val items: RsvpItems,
    /** Lo que se dibuja: signos de apertura, núcleo (o trozo con guion) y signos de cierre. */
    val display: Array<String>,
    val layouts: Array<TextLayoutResult>,
    /** Índice de la letra ancla dentro de [display]; -1 si el ítem se centra. */
    val anchorDisplayIndex: IntArray,
    /** Índice de la letra ancla dentro del núcleo del token, para `presentation_sample.orpIndex`; -1 si se centra. */
    val anchorCoreIndex: IntArray,
    /** Estrategia con que se resolvió cada ítem (docs/04 §3.1); null si se centró. Con A/B, la de su frase. */
    val anchorStrategyId: Array<String?>,
    /** Desplazamiento horizontal, en px, del borde izquierdo de cada ítem. */
    val offsetPx: FloatArray,
    val anchorRelaxed: BooleanArray,
    /** Borde izquierdo del glifo ancla, en px desde el borde izquierdo del texto; -1 si se centra. */
    val anchorGlyphLeftPx: FloatArray,
    val anchorGlyphRightPx: FloatArray,
) : Presented {
    override fun anchorTrace(): AnchorTrace = AnchorTrace(anchorCoreIndex, anchorStrategyId, anchorRelaxed)

    fun isPause(i: Int): Boolean =
        items.kinds[i] == ItemKind.SENTENCE_PAUSE || items.kinds[i] == ItemKind.PARAGRAPH_PAUSE

    fun isParagraphPause(i: Int): Boolean = items.kinds[i] == ItemKind.PARAGRAPH_PAUSE
}
