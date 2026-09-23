package app.lectio.feature.reader.conventional

import app.lectio.core.model.FixationLimits
import app.lectio.core.model.GuideLevel
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.domain.ConventionalReading
import app.lectio.domain.DeviceContext
import app.lectio.domain.PrepareReading
import app.lectio.domain.ReadingMaterial
import app.lectio.domain.RecordConventionalBlock
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SuggestedStart
import app.lectio.feature.reader.paged.asPaged
import kotlinx.coroutines.CancellationException

/**
 * Con qué sesión va una lectura del modo 1 (docs/07 §2.4): la costura entre la página cronometrada de
 * [ConventionalViewModel] —el cronómetro, las páginas, las marcas y el marcapasos, que no saben de
 * sesiones— y la sesión que la guarda. Como `SessionBinding` en el lector: lo que es propio de cada caso
 * lo decide el ViewModel con un `when`, y un caso nuevo no compila hasta que dice qué hace al terminar.
 *
 * Hoy hay un caso, [FreeConventional]: abre su propia sesión al maquetar y la cierra con «he terminado»
 * o al salir. La fase 6 añade el paso de una sesión con plan —la línea base lee sus dos textos en el
 * modo 1 (`docs/fase-6-diseno.md` §3.3)—: se engancha a la sesión ya abierta, lee el texto y el snapshot
 * congelados del paso y, al terminar, marca el paso sin cerrar la sesión.
 */
internal sealed interface ConventionalBinding {
    /** Qué se lee, con lo que el modo congela ya aplicado; falla si el texto no existe. */
    suspend fun prepare(): ReadingMaterial

    /** El texto ya está maquetado: la sesión de esta lectura, abierta. */
    suspend fun open(
        m: ReadingMaterial,
        device: DeviceContext,
    ): SessionRecord

    /**
     * Salir sin terminar: la sesión se cierra como incompleta y queda fuera del análisis. Dejarla
     * abierta hacía que Inicio la ofreciera para retomar, y el cronómetro de este modo no se retoma
     * (`SessionLifecycle.resumable`).
     */
    suspend fun abandon(open: SessionRecord)
}

/** Los casos de uso con los que el modo 1 abre y cierra sus sesiones, juntos. */
internal class ConventionalUseCases(
    val prepare: PrepareReading,
    val lifecycle: SessionLifecycle,
    val record: RecordConventionalBlock,
    /** La velocidad y el papel del marcapasos (docs/07 §2.4): del adaptativo cuando lo tiene. */
    val suggestedStart: SuggestedStart,
)

/**
 * La lectura del modo 1 que abre su propia sesión. [origin] dice por qué se lee: `FREE` cuando lo elige
 * quien lee, `BASELINE` cuando lo pide la línea base (docs/03 §2.3). Con marcapasos es **otro modo**,
 * `CONVENTIONAL_PACED` (docs/10 §54d): una sesión de control con marcapasos no es una sesión de control,
 * y la línea base no lo admite.
 */
internal class FreeConventional(
    private val use: ConventionalUseCases,
    private val textId: String,
    private val segmentId: String?,
    private val origin: SessionOrigin,
    paced: Boolean,
) : ConventionalBinding {
    /** La línea base lee el modo 1 puro, pida lo que pida la navegación: es la condición de control. */
    private val paced = paced && origin != SessionOrigin.BASELINE

    /** El papel de la sesión (docs/04 §6.5): solo con marcapasos puede ser un sondeo, que impone el ritmo. */
    private var role = SessionRole.STANDARD

    override suspend fun prepare(): ReadingMaterial = asConventional(use.prepare(textId, segmentId))

    override suspend fun open(
        m: ReadingMaterial,
        device: DeviceContext,
    ): SessionRecord = use.lifecycle.start(
        material = m,
        mode = if (paced) ReadingMode.CONVENTIONAL_PACED else ReadingMode.CONVENTIONAL,
        device = device,
        // sin marcapasos no hay velocidad pedida, la pone quien lee: 0, como su bloque; con él, la pedida
        // es la suya. Guardar el tope de los ajustes ponía todas las lecturas de control a 900 WPM
        // pedidos en la curva (revisión de E)
        initialWpm = m.snapshot.pacerWpm ?: NO_REQUESTED_SPEED,
        origin = origin,
        role = role,
    )

    override suspend fun abandon(open: SessionRecord) {
        use.lifecycle.finish(open, completed = false)
    }

    /**
     * «He terminado»: la lectura se guarda como un bloque con sus marcas de relectura
     * ([RecordConventionalBlock]) y la sesión se cierra completa, con lo que este modo mide.
     */
    suspend fun complete(
        open: SessionRecord,
        reading: ConventionalReading,
    ): SessionRecord = use.lifecycle.finish(use.record(open, reading, open.mode), completed = true)

    /**
     * El snapshot congela lo que el modo **aplica**, no lo que diga el ajuste: una fijación por
     * renglón y una palabra por fijación siempre; guía 0 sin marcapasos y el renglón resaltado con él
     * (docs/10 §55b); y el marcapasos activado y a su velocidad, o desactivado. Congelar el nivel de guía
     * del usuario diría «guía 3» de una sesión que no la tuvo, que es la misma columna con dos sentidos
     * que no se puede analizar después. Así el modo 1 es, en sus datos, lo que docs/07 §2.3 dice que es:
     * el modo 5 con una fijación por renglón y guía 0.
     *
     * La velocidad del marcapasos es «el WPM objetivo» (docs/07 §2.4): desde la fase 5, el del
     * adaptativo del bucket —página con ritmo, el género del texto— en cuanto tiene estado, con su
     * papel (un sondeo va por encima de la sostenible a propósito); hasta entonces, la del marcapasos
     * en los ajustes o, si no se guardó otra, la inicial. Si la consulta falla, se lee igual, con los
     * ajustes. Sin marcapasos no hay ritmo que sugerir ni papel que asignar: es la condición de control.
     */
    private suspend fun asConventional(m: ReadingMaterial): ReadingMaterial {
        val snapshot = m.snapshot
        val suggested = if (paced) suggestion(m) else null
        role = suggested?.role ?: SessionRole.STANDARD
        val fromSettings = m.preferences.pacerWpm ?: m.preferences.defaultWpm
        val wpm = (if (suggested?.fromAdaptive == true) suggested.wpm else fromSettings)
            .coerceIn(m.preferences.minWpm, snapshot.maxWpm)
        val frozen = snapshot.copy(
            wordsPerFixation = FixationLimits.MIN_WORDS_PER_FIXATION,
            fixationsPerLine = FixationLimits.MIN_FIXATIONS_PER_LINE,
            guideLevel = if (paced) GuideLevel.ZONE.level else GuideLevel.NONE.level,
            pacerEnabled = paced,
            pacerWpm = if (paced) wpm else null,
        )
        return m.withSnapshot(frozen.asPaged())
    }

    /** Tolera que la consulta al adaptativo falle; la cancelación no es un fallo y sigue su camino. */
    private suspend fun suggestion(m: ReadingMaterial) =
        runCatching { use.suggestedStart(m.text.genre, ReadingMode.CONVENTIONAL_PACED) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()

    private companion object {
        /** Sin marcapasos no hay velocidad pedida: la del bloque (RecordConventionalBlock) y la de la sesión. */
        const val NO_REQUESTED_SPEED = 0
    }
}
