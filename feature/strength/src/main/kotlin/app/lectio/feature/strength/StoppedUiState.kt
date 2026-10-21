package app.lectio.feature.strength

import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.StrengthDefinitions
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.strength.LivePhase
import app.lectio.domain.strength.LiveView
import app.lectio.domain.strength.PcState
import app.lectio.domain.strength.UploadProgress
import app.lectio.engine.strength.StrengthTotals

/*
 * «Sesión terminada» (fase 12, G807 y G817; contratos de la capa B §4.3 y §6.1 y de la capa D §6; maqueta «Al parar»):
 * lo que duró la grabación y lo que se contó en vivo —cuántas series y de qué—, por qué paró si no fue a mano, si el
 * registro quedó definitivo o es provisional y por qué, las preguntas que quedan, con «Contestarlas ahora», y si el PC
 * tiene la grabación entera o falta subirla, con su barra. Sin análisis en vivo, «sin analizar», como en la capa B.
 * Y, desde la capa C2a, «Las cargas de hoy»: las de cada serie de barra, para confirmarlas o corregir una
 * ([LoadReview]).
 */

/** Lo que se sabe de la sesión. */
sealed interface StoppedContent {
    data object Loading : StoppedContent

    /** No se pudo leer, o no está: se llega aquí con su id, así que no debería pasar. */
    data object Missing : StoppedContent

    /**
     * @property durationMicros el `ptsMicros` del último fotograma escrito: la duración del vídeo; null sin ninguno.
     * @property lastError el código del último intento de subida que no acabó (`UploadErrors`); nunca un texto de la
     * red.
     * @property fileBytes lo que ocupa la grabación, si está pendiente y se pudo mirar.
     * @property live lo que se contó en vivo y cómo quedó el registro.
     * @property videoDeleted la grabación ya se borró de la tableta (`videoDeletedAt`, capa E): solo con el registro
     *   definitivo y el clip de cada serie en el PC (`TidyDefinitiveSessions`), que puede pasar con esta pantalla
     *   abierta si la parada volvió definitiva.
     */
    data class Ready(
        val durationMicros: Long?,
        val endReason: StrengthEndReason?,
        val linkMode: StrengthLinkMode,
        val liveGapCount: Int,
        val uploadState: StrengthUploadState,
        val lastError: String?,
        val fileBytes: Long?,
        val live: LiveSummary,
        val videoDeleted: Boolean = false,
    ) : StoppedContent {
        /**
         * No se grabó ningún fotograma (L2-8): `NOT_NEEDED` sin duración. `NOT_NEEDED` dice dos cosas —que el PC tiene
         * una copia exacta, o que no había nada que subir (`uploadStateAfterStop`, `failedStartUploadState`)—, y la
         * segunda no es que el PC la tenga: no hay grabación, ni en la tableta ni en el PC, aunque no hubiera PC.
         */
        val nothingRecorded: Boolean
            get() = uploadState == StrengthUploadState.NOT_NEEDED && durationMicros == null
    }
}

/**
 * Lo que se contó en vivo de una sesión, como lo dice «Sesión terminada» (contrato de la capa D, §4.3 y §6).
 *
 * @property analyzed hubo análisis en vivo: sin él, «sin analizar», y nada más de aquí se dice.
 * @property sets las series que salieron, sin las que el usuario dijo que no lo eran.
 * @property allSets todas las filas de serie que salieron, **también** las que el usuario dijo que no lo eran: «no era
 *   una serie» se puede deshacer, y esas tienen su clip como las demás. Una definitiva sin ninguna no se ordena
 *   (`TidyDefinitiveSessions`, L1-3): no hay clips que guardar, y su grabación se queda.
 * @property exercises sus ejercicios, sin repetir y en el orden en que salieron; sin los que están «sin confirmar».
 * @property definitive el registro quedó definitivo al parar; si no, es provisional.
 * @property replay lo contó el modo de prueba del PC, que reproduce un guion
 *   (`StrengthDefinitions.REPLAY_ANALYZER_PREFIX`): no es una medida. Se sabe por el analizador de la fila, que se
 *   escribe **en cuanto llega** (L2-9), haya o no alguna serie: antes solo con la primera serie (G779), y una sesión
 *   del modo de prueba sin ninguna salía con el motivo y la promesa de borrado de una de verdad.
 * @property detectorChanged el PC cambió de análisis a mitad: desde ahí no se contó nada.
 * @property unreliable las dudas del detector pasaron del tope: «poco fiable».
 * @property maxRestDoubts el tope congelado de dudas en los descansos: el de «más de N dudas».
 * @property pending las preguntas del final que quedan y se pueden contestar aquí, con la sesión en vivo todavía
 *   preguntando.
 * @property uncalibrated la analizó un detector todavía sin calibrar
 *   (`StrengthDefinitions.UNCALIBRATED_ANALYZER_PREFIX`, capa C1): sus series cuentan como las de cualquier
 *   provisional, pero el registro no se hace definitivo nunca y la grabación no se borra. Se sabe, como [replay], por
 *   el analizador de la fila.
 */
data class LiveSummary(
    val analyzed: Boolean,
    val sets: Int,
    val allSets: Int,
    val exercises: List<StrengthExercise>,
    val definitive: Boolean,
    val replay: Boolean,
    val detectorChanged: Boolean,
    val unreliable: Boolean,
    val maxRestDoubts: Int,
    val pending: Int,
    val uncalibrated: Boolean = false,
)

/** Por qué una sesión parada sigue pendiente de subir, en el orden en que se comprueba (§4.3). */
enum class PendingReason {
    /** Se grabó sin directo. */
    OFFLINE,

    /** El directo se cortó: el PC tiene trozos, no la grabación entera. */
    GAPS,

    /** No se cerró en orden (`INTERRUPTED_PROCESS`): el PC no pudo confirmar lo que tenía. */
    UNCLOSED,

    /** Directo limpio, pero el `ack` final no llegó a tiempo o su SHA-256 no era el del fichero. */
    UNCONFIRMED,
}

/** La subida de esta sesión vista desde aquí. */
sealed interface UploadLine {
    /** Nada en marcha. */
    data object Idle : UploadLine

    data object CheckingPc : UploadLine

    /** Se pidió subir y todavía no hay progreso: preguntando al PC cuánto tiene. */
    data object Preparing : UploadLine

    /** Subiéndose: lo que el PC dice tener de [totalBytes]. */
    data class Uploading(
        val sentBytes: Long,
        val totalBytes: Long,
    ) : UploadLine

    /** En espera: el PC está recibiendo otra grabación, y las subidas van de una en una. */
    data object Queued : UploadLine

    /** No se puede subir ahora: [pc] dice por qué. */
    data class NoPc(val pc: PcState) : UploadLine
}

/**
 * @property question la pregunta del final que se contesta ahora, una a una tras «Contestarlas ahora»; null en el
 *   resumen.
 * @property remaining las que quedan, contando esa.
 * @property saving se está guardando una respuesta: los botones de la pregunta no responden hasta que acabe (L6-1).
 * @property answerFailed la última respuesta no se pudo guardar: la pregunta sigue ahí.
 * @property review «Las cargas de hoy» (capa C2a): una fila por serie de barra, del registro escrito (`SessionLog`);
 *   null sin ninguna.
 * @property correction «Corregir» o «Poner la carga» de una fila: el selector de cargas de «Corregir esta serie», ya en
 *   la carga; null cerrado.
 * @property reviewSaving «Están bien» se está guardando; [reviewFailed], la última vez no se pudo.
 */
data class StoppedUiState(
    val content: StoppedContent = StoppedContent.Loading,
    val upload: UploadLine = UploadLine.Idle,
    val question: Question.Doubt? = null,
    val remaining: Int = 0,
    val saving: Boolean = false,
    val answerFailed: Boolean = false,
    val review: LoadReview? = null,
    val correction: Question.Correction? = null,
    val reviewSaving: Boolean = false,
    val reviewFailed: Boolean = false,
)

sealed interface StoppedIntent {
    /** «Volver a probar» la subida. */
    data object RetryUpload : StoppedIntent

    /** «Volver a Fuerza»: navegación; lo que no se contestó pasa a «sin confirmar». */
    data object BackToStrength : StoppedIntent

    /** «Contestarlas ahora»: las preguntas del final, una a una. */
    data object AnswerNow : StoppedIntent

    /** «Volver al resumen», o atrás mientras se contesta: las que quedan siguen ahí. */
    data object StopAnswering : StoppedIntent

    /** Lo que se hace con la pregunta en pantalla: la del final, o el selector de cargas de «Las cargas de hoy». */
    data class Ask(val intent: QuestionIntent) : StoppedIntent

    /** «Están bien» de «Las cargas de hoy»: confirma las de [LoadReview.confirmable]. */
    data object ConfirmLoads : StoppedIntent

    /** «Corregir» o «Poner la carga» de una fila de «Las cargas de hoy»: el selector de cargas de [setId]. */
    data class FixLoad(val setId: String) : StoppedIntent
}

/** En qué va la subida que pidió esta pantalla, sin el progreso, que es de `UploadPendingRecording`. */
internal sealed interface UploadPhase {
    data object Idle : UploadPhase

    data object Checking : UploadPhase

    /** Se llamó a la subida: subiendo, o esperando a la que hay en curso. */
    data object Requested : UploadPhase

    data class NoPc(val pc: PcState) : UploadPhase
}

internal object StoppedMapping {
    /** La sesión tal como se enseña, con lo que se contó en vivo ([live]); null es que no se pudo leer o no está. */
    fun content(
        session: RecordedSession?,
        live: (StrengthSessionRecord) -> LiveSummary,
    ): StoppedContent {
        val record = session?.record ?: return StoppedContent.Missing
        return StoppedContent.Ready(
            durationMicros = record.recordedDurationMicros,
            endReason = record.endReason,
            linkMode = record.linkMode,
            liveGapCount = record.liveGapCount,
            uploadState = record.uploadState,
            lastError = record.uploadLastError,
            fileBytes = session.fileBytes,
            live = live(record),
            videoDeleted = record.videoDeletedAt != null,
        )
    }

    /**
     * Lo que se contó en vivo de [record], con sus [sets] tal como están: cuántas series —sin las que no lo eran, y
     * aparte todas las filas— y de qué ejercicios —sin los que están «sin confirmar»—. Si es definitivo y si lo contó
     * el modo de prueba, de la fila; lo demás, de quien lo sabe: la sesión en vivo, lo que devolvió la parada o la
     * fila.
     */
    @Suppress("LongParameterList") // cada parte de lo contado con su nombre, de una de tres fuentes
    fun summary(
        record: StrengthSessionRecord,
        sets: List<StrengthSetRecord>,
        analyzed: Boolean,
        unreliable: Boolean,
        detectorChanged: Boolean,
        pending: Int,
    ): LiveSummary {
        val real = sets.filterNot(StrengthTotals::isNotASet)
        val known = real.filter { it.exerciseOrigin != FieldOrigin.UNCONFIRMED }
        return LiveSummary(
            analyzed = analyzed,
            sets = real.size,
            allSets = sets.size,
            exercises = known.mapNotNull { it.exercise }.distinct(),
            definitive = record.registryState == StrengthRegistryState.DEFINITIVE,
            replay = record.analyzerId?.startsWith(StrengthDefinitions.REPLAY_ANALYZER_PREFIX) == true,
            uncalibrated = record.analyzerId?.startsWith(StrengthDefinitions.UNCALIBRATED_ANALYZER_PREFIX) == true,
            detectorChanged = detectorChanged,
            unreliable = unreliable,
            maxRestDoubts = record.config.maxRestDoubts,
            pending = pending,
        )
    }

    /**
     * La primera de las preguntas que quedan al terminar ([ended]), como se pregunta, con «Otra» abierto si [other] es
     * suyo; null si no queda ninguna. Las de la serie que se encuentra entre las de [ended] llevan su rótulo.
     */
    fun question(
        ended: LivePhase.Ended,
        view: LiveView,
        other: Overlay.Other?,
    ): Question.Doubt? {
        val first = ended.pending.firstOrNull() ?: return null
        val set = ended.sets.firstOrNull { it.set.id == first.doubt.setId }?.set
        return LivePanels.doubt(first, set, view.config, view.unreliable, other)
    }

    /**
     * Por qué falta subirla, en el orden de G803 al revés: sin directo no hubo copia; con cortes, la copia tiene
     * huecos; sin cerrar en orden no hubo `ack` final; y si no, fue el `ack` el que no llegó o no cuadró.
     */
    fun pendingReason(ready: StoppedContent.Ready): PendingReason = when {
        ready.linkMode == StrengthLinkMode.OFFLINE -> PendingReason.OFFLINE
        ready.liveGapCount > 0 -> PendingReason.GAPS
        ready.endReason == StrengthEndReason.INTERRUPTED_PROCESS -> PendingReason.UNCLOSED
        else -> PendingReason.UNCONFIRMED
    }

    /**
     * La línea de la subida. **El progreso de esta sesión manda siempre**: la puede estar subiendo la pasada de Fuerza
     * y no esta pantalla, y entonces se ve igual. Si no, lo que pidió esta pantalla: comprobando el PC, sin PC, o
     * pedida —preparándose si todavía no hay progreso de nadie, y en espera si el progreso es de otra sesión—.
     */
    fun uploadLine(
        sessionId: String,
        phase: UploadPhase,
        progress: UploadProgress?,
    ): UploadLine {
        val own = progress?.takeIf { it.sessionId == sessionId }
        return if (own != null) {
            UploadLine.Uploading(own.sentBytes, own.totalBytes)
        } else {
            when (phase) {
                UploadPhase.Idle -> UploadLine.Idle
                UploadPhase.Checking -> UploadLine.CheckingPc
                is UploadPhase.NoPc -> UploadLine.NoPc(phase.pc)
                UploadPhase.Requested -> if (progress == null) UploadLine.Preparing else UploadLine.Queued
            }
        }
    }
}
