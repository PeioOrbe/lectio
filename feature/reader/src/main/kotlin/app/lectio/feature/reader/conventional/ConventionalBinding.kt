package app.lectio.feature.reader.conventional

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.StepStatus
import app.lectio.domain.AbandonTrainingSession
import app.lectio.domain.ConventionalColumns
import app.lectio.domain.ConventionalReading
import app.lectio.domain.DeviceContext
import app.lectio.domain.PrepareReading
import app.lectio.domain.PrepareStepReading
import app.lectio.domain.ReadingMaterial
import app.lectio.domain.RecordConventionalBlock
import app.lectio.domain.RecordConventionalStep
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SessionRepository
import app.lectio.domain.SuggestedStart
import app.lectio.domain.conventionalPage
import app.lectio.domain.markStepStarted
import app.lectio.domain.noteStepDevice
import app.lectio.feature.reader.tolerantly
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.CancellationException

/**
 * Con qué sesión va una lectura del modo 1 (docs/07 §2.4): la costura entre la página cronometrada de
 * [ConventionalViewModel] —el cronómetro, las páginas, las marcas y el marcapasos, que no saben de
 * sesiones— y la sesión que la guarda. Como `SessionBinding` en el lector: lo que es propio de cada caso
 * lo decide el ViewModel con un `when`, y un caso nuevo no compila hasta que dice qué hace al terminar.
 *
 * Hay dos casos:
 * - [FreeConventional] abre su propia sesión al maquetar y la cierra con «he terminado» o al salir.
 * - [StepConventional] es el paso de una sesión con plan —la línea base lee sus dos textos en el modo 1
 *   (`docs/07` §6.2)—: se engancha a la sesión ya abierta, lee el texto y el snapshot
 *   congelados del paso y, al terminar, cierra el paso sin cerrar la sesión.
 */
internal sealed interface ConventionalBinding {
    /** Qué se lee, con lo que el modo congela ya aplicado; falla si el texto o el paso no están. */
    suspend fun prepare(): ReadingMaterial

    /**
     * El texto ya está maquetado: la sesión de esta lectura abierta, o el paso listo. Devuelve cuándo
     * empieza la lectura, en reloj de pared: el `startedAt` de su bloque.
     */
    suspend fun open(
        m: ReadingMaterial,
        device: DeviceContext,
    ): Instant

    /**
     * Salir sin terminar. Una lectura libre cierra su sesión como incompleta, fuera del análisis: dejarla
     * abierta hacía que Inicio la ofreciera para retomar, y el cronómetro de este modo no se retoma
     * (`SessionLifecycle.resumable`). Un paso cierra la sesión con plan entera (docs/02 §4).
     */
    suspend fun abandon()
}

/** Los casos de uso con los que el modo 1 abre y cierra sus sesiones, juntos. */
internal class ConventionalUseCases(
    val prepare: PrepareReading,
    val lifecycle: SessionLifecycle,
    val record: RecordConventionalBlock,
    /** La velocidad y el papel del marcapasos (docs/07 §2.4): del adaptativo cuando lo tiene. */
    val suggestedStart: SuggestedStart,
    /** Leer un paso del modo 1 de una sesión con plan (fase 6): [StepConventional]. */
    val steps: ConventionalStepUseCases,
)

/** Los casos de uso de un paso del modo 1, juntos. */
internal class ConventionalStepUseCases(
    /** La fila de la sesión, que toma el dispositivo del paso (`noteStepDevice`), como en el lector. */
    val sessions: SessionRepository,
    val prepare: PrepareStepReading,
    /** Guarda la lectura del paso y lo cierra, en una escritura. */
    val record: RecordConventionalStep,
    /** Salir de un paso cierra la sesión entera (docs/02 §4). */
    val abandon: AbandonTrainingSession,
)

/**
 * La lectura del modo 1 que abre su propia sesión. [origin] dice por qué se lee: `FREE` cuando lo elige
 * quien lee, `BASELINE` cuando lo pide la línea base (docs/03 §2.3). Con marcapasos es **otro modo**,
 * `CONVENTIONAL_PACED` (docs/10 §54d): una sesión de control con marcapasos no es una sesión de control,
 * y la línea base no lo admite.
 *
 * [columns] pide la página en dos columnas estrechas (docs/10 §119c): el texto continuo en columnas, la
 * variante cronometrada que se abre desde Ejercicios. Mide lo mismo que el modo 1 de una columna —el
 * tiempo hasta «he terminado» y las marcas de relectura por página— y lo que la separa es su
 * configuración congelada, `columnCount = 2` (`readsInColumns`): con ella no alimenta la curva del
 * adaptativo (`feedsCurve`). **Sin marcapasos**, pida lo que pida la navegación: con él sería
 * `CONVENTIONAL_PACED`, que comparte bucket con el modo 5 del programa, y un sondeo en dos columnas
 * estrechas movería el objetivo con que se presentan los pasos del nivel. La línea base lee una columna,
 * también pida lo que pida la navegación: es la condición de control.
 */
internal class FreeConventional(
    private val use: ConventionalUseCases,
    private val textId: String,
    private val segmentId: String?,
    private val origin: SessionOrigin,
    paced: Boolean,
    columns: Int = ConventionalColumns.ONE,
) : ConventionalBinding {
    /** La línea base lee una columna, pida lo que pida la navegación: es la condición de control. */
    private val columns =
        if (origin == SessionOrigin.BASELINE) ConventionalColumns.ONE else ConventionalColumns.of(columns)

    /**
     * La línea base lee el modo 1 puro, pida lo que pida la navegación: es la condición de control. Y las
     * dos columnas, sin marcapasos: con él serían del bucket del modo 5 del programa.
     */
    private val paced = paced && origin != SessionOrigin.BASELINE && this.columns == ConventionalColumns.ONE

    /** El papel de la sesión (docs/04 §6.5): solo con marcapasos puede ser un sondeo, que impone el ritmo. */
    private var role = SessionRole.STANDARD

    /** La sesión abierta al maquetar; null antes, y después de cerrarla. */
    private var session: SessionRecord? = null

    override suspend fun prepare(): ReadingMaterial = asConventional(use.prepare(textId, segmentId))

    override suspend fun open(
        m: ReadingMaterial,
        device: DeviceContext,
    ): Instant = use.lifecycle.start(
        material = m,
        mode = if (paced) ReadingMode.CONVENTIONAL_PACED else ReadingMode.CONVENTIONAL,
        device = device,
        // sin marcapasos no hay velocidad pedida, la pone quien lee: 0, como su bloque; con él, la pedida
        // es la suya. Guardar el tope de los ajustes ponía todas las lecturas de control a 900 WPM
        // pedidos en la curva (revisión de E)
        initialWpm = m.snapshot.pacerWpm ?: NO_REQUESTED_SPEED,
        origin = origin,
        role = role,
    ).also { session = it }.startedAt

    override suspend fun abandon() {
        session?.let { use.lifecycle.finish(it, completed = false) }
        session = null
    }

    /**
     * «He terminado»: la lectura se guarda como un bloque con sus marcas de relectura
     * ([RecordConventionalBlock]) y la sesión se cierra completa, con lo que este modo mide.
     */
    suspend fun complete(reading: ConventionalReading): SessionRecord {
        val open = checkNotNull(session) { "«he terminado» sin sesión abierta" }
        session = null
        return use.lifecycle.finish(use.record(open, reading, open.mode), completed = true)
    }

    /**
     * El snapshot congela lo que el modo **aplica**, no lo que diga el ajuste ([conventionalPage]): una
     * fijación por renglón, guía 0 sin marcapasos y el renglón resaltado con él, la página y sus columnas.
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
        return m.withSnapshot(snapshot.conventionalPage(pacerWpm = if (paced) wpm else null, columns = columns))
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

/**
 * La lectura del modo 1 de un **paso** de una sesión con plan (docs/07 §6.2 y docs/02 §4): la
 * línea base lee así sus dos textos. El texto, el trozo y la configuración son los que el plan congeló en
 * el paso —el plan los congela con `conventionalPage`, y aquí se presentan tal cual: con marcapasos solo
 * si el paso es `CONVENTIONAL_PACED`—.
 *
 * - **Preparar** cierra antes las sesiones caducadas ([SessionLifecycle.closeExpired]): pasados los 30
 *   minutos sin actividad una sesión no se retoma por ningún camino (docs/10 §103), tampoco por una pantalla
 *   restaurada encima del inicio. Un paso que ya no está pendiente, o de una sesión cerrada —también por
 *   caducidad—, no se lee: [prepare] falla y [gone] lo dice, y la pantalla sigue con la sesión, que es lo que
 *   dice la base (docs/02 §4), sin escribir nada. Uno que no existe o que no es de este modo sí es un error.
 * - **Abrir** no abre nada: la lectura empieza cuando la página está maquetada. El dispositivo va a la
 *   fila de la sesión como en el lector (`noteStepDevice`): el ahorro de batería activo ahora la marca, y
 *   el paso queda fuera del análisis al cerrarse; en la primera lectura de la sesión, la fila toma además
 *   el refresco de esta pantalla, que con marcapasos es el de su resalte. Y el paso queda **empezado**
 *   (`markStepStarted`, después de `noteStepDevice`): el texto ya se vio, y sin esa marca una lectura
 *   abandonada a medias no dejaba ningún rastro —ni en la biblioteca, ni para la línea base, que así
 *   volvía a ofrecer un texto reservado ya leído en parte—.
 * - **«He terminado»** ([complete]) guarda la lectura como el fragmento del paso y cierra el paso, en una
 *   transacción (`RecordConventionalStep`); la sesión sigue abierta y el lector dice «paso hecho».
 * - **Salir** cierra la sesión entera como incompleta (`AbandonTrainingSession`). El paso se queda como
 *   estaba: el modo 1 no guarda nada hasta «he terminado», y lo que no se guardó no se puede cerrar.
 *
 * El cronómetro del modo 1 no se retoma: si el proceso muere a media lectura, o entre «he terminado» y
 * la escritura, el paso sigue pendiente y sin nada guardado más que su `startedAt`, y volver a él lo lee
 * otra vez desde el principio, como un ejercicio interrumpido. Pero esa **relectura no es una medida**
 * ([reread]): el texto ya se vio, y media lectura lo contamina (docs/10 §84b). Se guarda igual y el paso se
 * cierra incompleto y fuera del análisis, y sus preguntas se saltan (decidido en la auditoría, C6a). Un paso
 * pendiente con su lectura guardada no existe.
 */
internal class StepConventional(
    private val use: ConventionalStepUseCases,
    /** Para cerrar las sesiones caducadas antes de leer el paso (docs/10 §103). */
    private val lifecycle: SessionLifecycle,
    val sessionId: String,
    val stepIndex: Int,
    /** Reloj de pared para el comienzo de la lectura; el tiempo de lectura no lo usa (regla 4). */
    private val clock: Clock,
) : ConventionalBinding {
    /**
     * Si el paso ya no es para leer: existe y no está pendiente —lo cerró una pasada anterior, o el proceso
     * murió entre «he terminado» y volver al anfitrión—, o su sesión ya no está abierta, también porque
     * [prepare] la acaba de cerrar por caducidad. Vale después de un [prepare] que falló. No es un error: la
     * pantalla sigue con la sesión y no escribe nada.
     */
    var gone = false
        private set

    /**
     * Si esta pasada es una **relectura**: el paso ya estaba empezado al abrirla (`markStepStarted` no
     * escribió nada), así que su texto ya se vio en una pasada anterior que no llegó a «he terminado». Vale
     * después de [open]. Si la marca no se pudo escribir no se sabe, y se prefiere perder la medida a darla
     * por limpia, que es lo que la línea base no puede permitirse (docs/10 §84b).
     */
    var reread = false
        private set

    override suspend fun prepare(): ReadingMaterial {
        gone = false
        // antes de leer la sesión: una caducada se cierra aquí, y entonces el paso ya no se lee
        tolerantly { lifecycle.closeExpired() }
        val r = runCatching { use.prepare(sessionId, stepIndex) }
            .onFailure {
                if (it is CancellationException) throw it
                gone = isGone()
            }
            .getOrThrow()
        val mode = r.step.mode
        require(mode == ReadingMode.CONVENTIONAL || mode == ReadingMode.CONVENTIONAL_PACED) {
            "el paso $stepIndex de $sessionId no es del modo 1: $mode"
        }
        // una condición de control con marcapasos no es una condición de control (docs/10 §54d)
        require(r.material.snapshot.pacerEnabled == (mode == ReadingMode.CONVENTIONAL_PACED)) {
            "el paso $stepIndex de $sessionId congeló un marcapasos que su modo ($mode) no lleva"
        }
        return r.material
    }

    /**
     * Por qué no se pudo preparar, mirado en la base: la sesión existe y está cerrada, o el paso existe y no
     * está pendiente. Una sesión o un paso que no existen no cuentan: eso sí es un paso que no está.
     */
    @Suppress("ReturnCount") // cada salida temprana es una de las dos preguntas del KDoc, en su orden
    private suspend fun isGone(): Boolean {
        val session = tolerantly { use.sessions.get(sessionId) } ?: return false
        if (!session.isOpen) return true
        val step = tolerantly { use.sessions.step(sessionId, stepIndex) } ?: return false
        return step.status != StepStatus.PENDING
    }

    override suspend fun open(
        m: ReadingMaterial,
        device: DeviceContext,
    ): Instant {
        tolerantly { use.sessions.noteStepDevice(sessionId, stepIndex, device) }
        val startedAt = clock.instant()
        // después de noteStepDevice, que mira el startedAt de los pasos para saber si es la primera lectura
        val marked = tolerantly { use.sessions.markStepStarted(sessionId, stepIndex, startedAt) }
        reread = marked != true
        return startedAt
    }

    override suspend fun abandon() {
        use.abandon(sessionId)
    }

    /**
     * «He terminado»: el fragmento del paso y el paso cerrado a la vez; la sesión sigue abierta. Completo
     * si es la primera lectura del texto; una relectura ([reread]) lo cierra incompleto y fuera del análisis.
     */
    suspend fun complete(reading: ConventionalReading) {
        use.record(sessionId, stepIndex, reading, completed = !reread)
    }
}
