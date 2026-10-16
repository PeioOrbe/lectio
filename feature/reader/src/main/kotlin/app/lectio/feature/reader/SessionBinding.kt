package app.lectio.feature.reader

import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.domain.BlockOutcome
import app.lectio.domain.BlockSpec
import app.lectio.domain.DeviceContext
import app.lectio.domain.EnsureSegments
import app.lectio.domain.ObserveBookProgress
import app.lectio.domain.ObserveBookQuizOffer
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.PrepareReading
import app.lectio.domain.ReadingMaterial
import app.lectio.domain.RecordBlock
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SessionRepository
import app.lectio.domain.SuggestedStart
import app.lectio.domain.TextBodyMissingException
import app.lectio.engine.adaptive.LevelTable
import app.lectio.feature.reader.block.Presented
import kotlinx.coroutines.CancellationException

/**
 * Con qué sesión va una lectura (docs/03 §2.3): la costura entre la pasada por el texto
 * ([ReadingPass]), que no sabe de sesiones, y la sesión que guarda lo leído. `ReaderViewModel` le
 * pregunta qué texto se lee, en qué palabra y a qué velocidad empieza, dónde va cada fragmento y qué
 * no se puede cambiar. Lo que es propio de cada caso —qué pasa al terminar el texto, un ajuste
 * congelado al volver de Ajustes (hueco G12), repetir, el trozo siguiente— lo decide con un `when`
 * sobre el binding: un caso nuevo no compila hasta que dice qué hace en cada uno.
 *
 * Hay dos casos:
 * - [FreeSession], la lectura que abre su propia sesión, libre o del programa, y la cierra al terminar
 *   el texto: la de las fases 1 a 5. Desde la fase 9 también la de corrido, que encadena una sesión por
 *   trozo sin salir del lector.
 * - [StepSession], el **paso de una sesión con plan** (`docs/02` §4): se engancha a la
 *   sesión ya abierta, lee el texto y el snapshot congelados del paso, guarda sus fragmentos con su
 *   `stepIndex`, no deja cambiar nada congelado y al terminar marca el paso y lo dice a la navegación,
 *   sin cerrar la sesión.
 *
 * El bloque de calibración (docs/08 §7) no tiene binding: no abre sesión.
 */
internal sealed interface SessionBinding : FragmentSink {
    /** Si se lee sobre la página con zonas (modo 5, docs/07 §2.3). Vale después de [prepare]. */
    val guided: Boolean

    /**
     * El nivel del programa (docs/07 §6), para que el panel no ofrezca sus palancas; null en una
     * lectura libre y en un paso, cuyo panel no ofrece nada congelado.
     */
    val programLevel: Int?

    /**
     * Si los avisos previos (ahorro de batería, animaciones) salen al empezar esta lectura: en una
     * lectura de un texto, sí; en una sesión con plan, en su primera lectura y no en cada paso, y en el
     * paso en que el ahorro de batería la marca. Vale después de [open].
     */
    val warnsAtStart: Boolean

    /**
     * Si [prepare] devolvió null porque el texto tiene fila y no cuerpo ([TextBodyMissingException]): lo que
     * deja restaurar desde la nube sin reimportar (docs/03 §5.1). Vale después de [prepare]. La pantalla lo
     * dice así, y no «la sesión se cerró» ni «el texto ya no existe», que serían falsos (docs/00 P1).
     */
    val bodyMissing: Boolean get() = false

    /** El texto que se lee, con su snapshot ya congelado; null si no existe. Es trabajo de CPU. */
    suspend fun prepare(): ReadingMaterial?

    /**
     * El texto ya está medido: abre la sesión, o retoma la que se pidió, y dice en qué palabra y a qué
     * velocidad empieza la pasada. [carried] es lo que trae una pasada que un ajuste congelado
     * interrumpió (G12); null al empezar.
     */
    suspend fun open(
        m: ReadingMaterial,
        compiled: Presented,
        device: DeviceContext,
        carried: Carried?,
    ): Opening

    /** Salir sin terminar: la sesión se cierra como incompleta (docs/02 §4). */
    suspend fun abandon()

    /** Lo que esta sesión no deja cambiar: el panel no lo ofrece y, si llega, no se atiende. */
    fun locks(intent: ReaderIntent): Boolean
}

/** Dónde van los fragmentos de una pasada (G17): qué es cada uno y quién lo guarda. */
internal interface FragmentSink {
    /** El modo y el tipo del fragmento, según lo que congeló la lectura. */
    fun specOf(snapshot: SessionConfigSnapshot): BlockSpec

    /** Guarda el fragmento en la sesión abierta, con los agregados de la sesión al día. */
    suspend fun save(outcome: BlockOutcome)
}

/** En qué palabra y a qué velocidad empieza la pasada cuando se abre la sesión. */
internal data class Opening(
    val wpm: Int,
    val word: Int,
)

/**
 * Lo que una pasada interrumpida por un ajuste congelado (G12) lleva a la sesión siguiente: la misma
 * palabra y la misma velocidad.
 */
internal data class Carried(
    val word: Int,
    val wpm: Int,
)

/** Los casos de uso con los que el lector abre, guarda y cierra sus sesiones, juntos. */
@Suppress("LongParameterList") // uno por caso de uso: agruparlos más escondería cuáles son
internal class ReaderUseCases(
    val prepareReading: PrepareReading,
    val lifecycle: SessionLifecycle,
    val recordBlock: RecordBlock,
    val sessions: SessionRepository,
    /** Trocea al abrir un texto de la fase 1, que se guardó sin trozos (docs/05 §5). */
    val ensureSegments: EnsureSegments,
    /** Qué trozo toca después, para el resumen (docs/10 §70d). */
    val observeTextOverview: ObserveTextOverview,
    /** El WPM y el papel de partida de cada sesión (docs/07 §2.4): del adaptativo cuando lo tiene. */
    val suggestedStart: SuggestedStart,
    /** La tabla de niveles (docs/07 §6): la presentación del nivel de una sesión del programa. */
    val levelTable: LevelTable,
    /** Leer un paso de una sesión con plan (fase 6): [StepSession]. */
    val steps: StepUseCases,
    /**
     * Dónde sigue el libro —el trozo y la palabra del marcador— al empezar una tanda de corrido (fase 9):
     * lo mismo que dicen el inicio y la ficha, porque sale del mismo sitio.
     */
    val bookProgress: ObserveBookProgress,
    /**
     * Si el resumen de la tanda ofrece el cuestionario del libro (fase 9): con la misma regla que la tarjeta
     * de la ficha. Solo lee; el lector no despierta la cola del modelo ni escribe nada del cuestionario.
     */
    val bookQuizOffer: ObserveBookQuizOffer,
)

/**
 * Tolera que la consulta falle; ni la cancelación ni un error del sistema son un fallo de la
 * consulta. `runCatching` captura cualquier `Throwable`, incluida la `CancellationException` con la
 * que viaja la cancelación de la corrutina: seguir tras ella dejaría escribiendo estado a un lector ya
 * cerrado y confundiría «esto no se pudo trocear» con «la pantalla se fue».
 */
internal suspend fun <T> tolerantly(block: suspend () -> T): T? = runCatching { block() }
    .onFailure { if (it !is Exception || it is CancellationException) throw it }
    .getOrNull()

/**
 * Como [tolerantly], y además dice si el fallo fue que el texto no tiene cuerpo ([TextBodyMissingException],
 * directa o como causa de otro fallo): llama a [onBodyMissing] antes de tragárselo. Es lo único que la
 * pantalla distingue de un fallo cualquiera, porque tiene arreglo y el arreglo es de quien lee (reimportar).
 */
internal suspend fun <T> tolerantly(
    onBodyMissing: () -> Unit,
    block: suspend () -> T,
): T? = runCatching { block() }
    .onFailure {
        if (it !is Exception || it is CancellationException) throw it
        if (it.isBodyMissing()) onBodyMissing()
    }
    .getOrNull()

/** Si este fallo, o alguna de sus causas, es que el texto no tiene cuerpo. Acotado por si las causas dan la vuelta. */
internal fun Throwable.isBodyMissing(): Boolean =
    generateSequence(this) { it.cause }.take(MAX_CAUSES).any { it is TextBodyMissingException }

/** Cuántas causas se miran como mucho: una cadena que vuelve sobre sí misma no se recorre sin fin. */
private const val MAX_CAUSES = 16
