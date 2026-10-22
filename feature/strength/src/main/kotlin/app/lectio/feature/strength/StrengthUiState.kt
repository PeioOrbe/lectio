package app.lectio.feature.strength

import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.strength.CameraUnavailableException
import app.lectio.domain.strength.PcState
import app.lectio.domain.strength.PreflightWarnings
import app.lectio.domain.strength.UploadProgress
import app.lectio.engine.strength.DiscWidthCheck
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId

/*
 * La sección de la fuerza antes de grabar (fase 12, G807; contrato de la capa B §6.1; maquetas «La sección» y «Sin
 * PC»): el encuadre, el PC, la batería, «Grabar» y las últimas sesiones, en valores de presentación. Lo que decide cada
 * cosa es de `:domain` —`PcStatus`, `StrengthPreflight`, `UploadPendingRecording`—; aquí solo se traduce.
 *
 * **Nada de lo que se enseña es un resultado**: de cada sesión se dicen su fecha, lo que duró el vídeo, cómo está su
 * registro —definitivo, provisional o «sin analizar» si no hubo análisis (capa D, G817)— y dónde está la grabación
 * (CLAUDE.md regla 2, docs/00 P1). Ni series, ni reps, ni cargas: eso es del registro de cada sesión, que se abre
 * tocando su fila (capa E, G825).
 */

/** El permiso de la cámara, como lo sabe la pantalla (lo pide al entrar, §6.1). */
enum class CameraAccess {
    /** Todavía no se ha mirado. */
    UNKNOWN,
    GRANTED,

    /** Sin conceder, y Android volvería a preguntar. */
    DENIED,

    /** Sin conceder, y Android ya no pregunta: solo queda la pantalla de ajustes de la app. */
    BLOCKED,
}

/** Lo que enseña la caja del encuadre. */
enum class ViewfinderState {
    /** Sin permiso de cámara: se dice, con el botón para pedirlo. */
    PERMISSION_NEEDED,

    /** Sin permiso y Android ya no pregunta: se dice dónde se da. */
    BLOCKED,

    OPENING,

    /** El encuadre de la cámara, pintado por `CameraXViewfinder`. */
    SHOWING,

    /** La cámara frontal no se dejó abrir. */
    UNAVAILABLE,
}

/**
 * La batería antes de grabar (§4.1): [percent] null si el sistema no lo dice; [low] por debajo del 40 % 🟦 sin cargar,
 * que es un aviso y **no impide nada**.
 */
data class BatteryView(
    val percent: Int?,
    val charging: Boolean,
    val low: Boolean,
)

/** Por qué no empezó una grabación. */
enum class StartFailure {
    /** La cámara frontal no se dejó preparar (`CameraUnavailableException`). */
    CAMERA,

    /** La grabación no se pudo escribir en la tableta (`IOException`). */
    STORAGE,

    OTHER,
}

/**
 * Por qué el PC no leerá la carga con los discos de los ajustes (`DiscWidths.check`, capa C2a), como lo dice Fuerza:
 * cada caso con su frase, porque se arreglan en sitios distintos de «Discos y peso corporal».
 */
enum class DiscsWarning {
    /** Falta el diámetro o el grosor de algún peso que se puede cargar: hay un campo vacío. */
    MISSING,

    /** Están todas las medidas, y los diámetros difieren más que `DiscWidths.DIAMETER_SPREAD_MM`. */
    DIAMETERS_DIFFER,
}

/** Dónde está la grabación de una sesión, en el orden en que lo dice la lista. */
sealed interface RowStatus {
    /** La que se graba ahora. */
    data object Recording : RowStatus

    /**
     * Sin cerrar y no es la que se graba: la dejó el proceso al morir. Casi nunca se ve, porque abrir la sección la
     * cierra como interrumpida; si se ve, es que esa pasada falló.
     */
    data object Open : RowStatus

    /** El PC la tiene entera: en directo y comprobada (`NOT_NEEDED`) o subida y confirmada (`DONE`). */
    data object Received : RowStatus

    /**
     * No se grabó ningún fotograma (L2-8): `NOT_NEEDED` sin duración, que no es que el PC la tenga, sino que no había
     * nada que subir —la cámara no llegó a dar imagen, o no se pudo empezar a escribir—, haya PC o no.
     */
    data object NothingRecorded : RowStatus

    /** Falta subirla; [totalBytes], lo que ocupa su fichero, null si no se pudo mirar. */
    data class Pending(val totalBytes: Long?) : RowStatus

    /** Subiéndose ahora: lo que el PC dice tener de [totalBytes]. */
    data class Uploading(
        val sentBytes: Long,
        val totalBytes: Long,
    ) : RowStatus

    /** No hay grabación en la tableta que subir. */
    data object Lost : RowStatus

    /**
     * La grabación entera ya se borró de la tableta (`videoDeletedAt`, capa E): solo se borra con el registro
     * definitivo, con el clip de cada serie en el PC y con la copia del PC ya borrada (`TidyDefinitiveSessions`).
     * Lo que queda de la sesión es su registro, aquí, y sus clips, en el PC.
     */
    data object VideoDeleted : RowStatus
}

/** El registro de una sesión, como lo dice la lista: «sin analizar» solo si no lo hubo (contrato de la capa D, §6). */
enum class RowRegistry {
    /**
     * Sin análisis: provisional y sin ningún analizador (`Tonnage.NotAnalyzed`), que no es lo mismo que «nada». El
     * analizador se apunta en cuanto llega (L2-9), así que una sesión analizada sin ninguna serie ya no cae aquí.
     */
    NOT_ANALYZED,

    /** Con las series del análisis en vivo, que todavía pueden cambiar. */
    PROVISIONAL,

    DEFINITIVE,
}

/**
 * Una de las últimas sesiones: cuándo empezó, lo que duró su vídeo —null sin ningún fotograma, «duración sin medir»—,
 * cómo está su registro, si se interrumpió y dónde está su grabación.
 */
data class SessionRow(
    val id: String,
    val startedAt: LocalDateTime,
    val durationMicros: Long?,
    val interrupted: Boolean,
    val status: RowStatus,
    val registry: RowRegistry = RowRegistry.NOT_ANALYZED,
)

/** La lista: cargando, lo que hay, o que no se pudo leer. */
sealed interface RecentSessions {
    data object Loading : RecentSessions

    data class Ready(val rows: List<SessionRow>) : RecentSessions

    data object Failed : RecentSessions
}

/**
 * @property pc lo que respondió el PC la última vez que se le preguntó; null mientras se pregunta.
 * @property starting «Grabar» está preparando la cámara y abriendo el directo: no se puede volver a tocar, y atrás
 *   espera (`StrengthRoute`).
 * @property discsWarning a los discos de los ajustes les falta lo que el PC necesita para leer la carga —el diámetro o
 *   el grosor de algún peso ([DiscsWarning.MISSING]), o un mismo diámetro para todos
 *   ([DiscsWarning.DIAMETERS_DIFFER])— (`DiscWidths.check`, capa C2a): un aviso, que no impide grabar; null si no
 *   falta nada.
 */
data class StrengthUiState(
    val viewfinder: ViewfinderState = ViewfinderState.PERMISSION_NEEDED,
    val pc: PcState? = null,
    val battery: BatteryView = BatteryView(percent = null, charging = false, low = false),
    val lowStorage: Boolean = false,
    val starting: Boolean = false,
    val startFailure: StartFailure? = null,
    val recent: RecentSessions = RecentSessions.Loading,
    val discsWarning: DiscsWarning? = null,
) {
    /** Sin permiso de cámara no se graba (§6.1); con la cámara sin abrir, sí se intenta: lo dirá `prepare`. */
    val canRecord: Boolean
        get() = viewfinder != ViewfinderState.PERMISSION_NEEDED && viewfinder != ViewfinderState.BLOCKED && !starting

    /**
     * «Grabar» si con lo que respondió el PC se grabará con directo ([recordsLive]: también el modo de prueba), o
     * mientras se le pregunta; «Grabar sin PC» si no (maqueta «Sin PC»).
     */
    val withoutPc: Boolean
        get() = pc != null && !pc.recordsLive()
}

/**
 * Si con el PC en este estado la grabación que empieza va con directo (L4-4): con el de verdad y con el modo de prueba,
 * que es para lo que existe ([PcState.Replay]); con cualquier otra respuesta, sin directo, como con el PC apagado. Un
 * `when` sin `else`: un estado nuevo no compila sin decir lo suyo.
 */
internal fun PcState.recordsLive(): Boolean = when (this) {
    PcState.Responds, PcState.Replay -> true
    PcState.NotPaired,
    PcState.WrongToken,
    PcState.NotLectio,
    PcState.OtherProtocol,
    PcState.Unreachable,
    PcState.NotLocal,
    PcState.NetworkRejected,
    -> false
}

/**
 * Si con el PC en este estado se le sube lo pendiente y se ordena lo de las definitivas (L4-2): **solo con el de
 * verdad**. Al modo de prueba ([PcState.Replay]) no se le sube ni se le ordena nada: las sesiones de verdad acabarían
 * en su carpeta, con la subida dada por hecha y la grabación borrada de la tableta, y el PC de verdad sin ellas. Lo
 * comprueban también, por dentro, `UploadPendingRecording` y `TidyDefinitiveSessions`; esto es lo que decide si las
 * pantallas lo piden.
 */
internal fun PcState.takesUploads(): Boolean = when (this) {
    PcState.Responds -> true
    PcState.Replay,
    PcState.NotPaired,
    PcState.WrongToken,
    PcState.NotLectio,
    PcState.OtherProtocol,
    PcState.Unreachable,
    PcState.NotLocal,
    PcState.NetworkRejected,
    -> false
}

sealed interface StrengthIntent {
    /**
     * Lo que sale de Fuerza: atrás y cada pantalla que se abre desde aquí. La ruta los trata juntos —ninguno sale
     * mientras se está empezando ([StrengthUiState.starting])—, así que un destino nuevo que sea [Exit] espera **por
     * construcción**, sin que nadie tenga que acordarse de la guarda.
     */
    sealed interface Exit : StrengthIntent

    data object Back : Exit

    /** «Grabar»: lo resuelve la ruta, que es quien puede leer el dispositivo del momento (`deviceContext`). */
    data object Record : StrengthIntent

    /** «Volver a probar» de la tarjeta del PC. */
    data object RetryPc : StrengthIntent

    /** «Volver a probar» del encuadre. */
    data object RetryViewfinder : StrengthIntent

    /** «Permitir la cámara»: lo resuelve la ruta, que tiene el lanzador del permiso. */
    data object AllowCamera : StrengthIntent

    /** «Abrir los ajustes de Lectio», cuando Android ya no pregunta: lo resuelve la ruta. */
    data object OpenAppSettings : StrengthIntent

    /** «El PC»: navegación. */
    data object OpenPairing : Exit

    /** «Panel», en la barra de arriba: navegación. */
    data object OpenPanel : Exit

    /** «Ver todas», junto a las últimas sesiones: navegación. */
    data object OpenSessions : Exit

    /** Una fila de las últimas sesiones: su registro. Navegación. */
    data class OpenSession(val sessionId: String) : Exit

    /** «Discos y peso corporal»: navegación. */
    data object OpenDiscs : Exit
}

/**
 * De los datos de `:domain` a lo que pinta la sección. Funciones puras: se prueban sin ViewModel ni Compose, y el
 * ViewModel solo les pasa lo que ya ha leído.
 */
internal object StrengthMapping {
    /** Lo que enseña la caja del encuadre, del permiso y de lo que dice la cámara. */
    fun viewfinder(
        access: CameraAccess,
        showing: Boolean,
        failed: Boolean,
    ): ViewfinderState = when {
        access == CameraAccess.BLOCKED -> ViewfinderState.BLOCKED
        access != CameraAccess.GRANTED -> ViewfinderState.PERMISSION_NEEDED
        failed -> ViewfinderState.UNAVAILABLE
        showing -> ViewfinderState.SHOWING
        else -> ViewfinderState.OPENING
    }

    /**
     * Qué les falta a los discos para que el PC lea la carga (`DiscWidths.check`): una medida —el diámetro o el grosor
     * de algún peso que se puede cargar—, o, con todas puestas, un mismo diámetro para todos. Con una medida vacía
     * se dice eso aunque los diámetros puestos difieran: es lo primero que hay que rellenar. Las parejas que el ancho
     * no separa no cuentan: con ellas el PC lee, y lo que no separe lo pregunta.
     */
    fun discsWarning(check: DiscWidthCheck): DiscsWarning? = when {
        check.diameterMissing || check.thicknessMissingKg.isNotEmpty() -> DiscsWarning.MISSING
        check.diametersDiffer -> DiscsWarning.DIAMETERS_DIFFER
        else -> null
    }

    /** La batería de [percent] con los avisos de `StrengthPreflight`, que deciden qué es «poca». */
    fun battery(
        percent: Int?,
        warnings: PreflightWarnings,
    ): BatteryView = BatteryView(percent = percent, charging = warnings.charging, low = warnings.lowBattery)

    /** Por qué no empezó, por lo que lanzó `StartStrengthSession`. */
    fun startFailure(failure: Throwable): StartFailure = when (failure) {
        is CameraUnavailableException -> StartFailure.CAMERA
        is IOException -> StartFailure.STORAGE
        else -> StartFailure.OTHER
    }

    /** Las últimas sesiones, cada una con [row]. */
    fun recent(
        sessions: List<RecordedSession>,
        progress: UploadProgress?,
        activeId: String?,
        zone: ZoneId,
    ): RecentSessions = RecentSessions.Ready(sessions.map { row(it, progress, activeId, zone) })

    /**
     * Una sesión de la lista. La hora de pared se pasa a la de [zone] aquí y no en la pantalla, para que las capturas
     * no dependan de la zona de la máquina que las graba.
     *
     * - Sin cerrar: la que se graba ahora ([activeId]) o una que dejó el proceso.
     * - Con la grabación ya borrada de la tableta (`videoDeletedAt`, capa E): su estado propio, por delante de la
     *   subida, que ya no tiene nada que contar.
     * - `NOT_NEEDED` y `DONE` son lo mismo para quien mira la lista: el PC la tiene entera, comprobada. Salvo
     *   `NOT_NEEDED` **sin duración**, que es que no se grabó nada (L2-8): no hay grabación, ni aquí ni en el PC.
     * - `PENDING`: subiéndose si [progress] es suyo; si no, pendiente con su tamaño.
     * - `LOST`: perdida.
     *
     * Interrumpida es cualquier final que no sea parar a mano: la batería, el espacio, la cámara o el proceso.
     *
     * El registro, de la fila: definitivo si lo es; provisional si tiene analizador, que se escribe en cuanto llega,
     * con series o sin ellas (L2-9); y si no, «sin analizar».
     */
    fun row(
        session: RecordedSession,
        progress: UploadProgress?,
        activeId: String?,
        zone: ZoneId,
    ): SessionRow {
        val record = session.record
        val status = when {
            record.endedAt == null -> if (record.id == activeId) RowStatus.Recording else RowStatus.Open
            record.videoDeletedAt != null -> RowStatus.VideoDeleted
            else -> uploadStatus(session, progress)
        }
        return SessionRow(
            id = record.id,
            startedAt = LocalDateTime.ofInstant(record.startedAt, zone),
            durationMicros = record.recordedDurationMicros,
            interrupted = record.endReason != null && record.endReason != StrengthEndReason.USER_STOPPED,
            status = status,
            registry = when {
                record.registryState == StrengthRegistryState.DEFINITIVE -> RowRegistry.DEFINITIVE
                record.analyzerId != null -> RowRegistry.PROVISIONAL
                else -> RowRegistry.NOT_ANALYZED
            },
        )
    }

    /** El estado de una sesión cerrada y con la grabación en la tableta, por su subida ([row]). */
    private fun uploadStatus(
        session: RecordedSession,
        progress: UploadProgress?,
    ): RowStatus {
        val record = session.record
        return when (record.uploadState) {
            StrengthUploadState.NOT_NEEDED ->
                if (record.recordedDurationMicros == null) RowStatus.NothingRecorded else RowStatus.Received
            StrengthUploadState.DONE -> RowStatus.Received
            StrengthUploadState.LOST -> RowStatus.Lost
            StrengthUploadState.PENDING ->
                progress
                    ?.takeIf { it.sessionId == record.id }
                    ?.let { RowStatus.Uploading(it.sentBytes, it.totalBytes) }
                    ?: RowStatus.Pending(session.fileBytes)
        }
    }
}
