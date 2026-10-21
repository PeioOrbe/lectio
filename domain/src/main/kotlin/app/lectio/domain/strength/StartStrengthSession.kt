package app.lectio.domain.strength

import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthPreferences
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.DeviceContext
import app.lectio.domain.IdSource
import java.io.IOException
import java.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * «Grabar» (fase 12, contrato de la capa B, §8.2, y de la capa D, §4.3): de los ajustes a una sesión que ya escribe su
 * fichero y, si el PC responde, lo transmite y cuenta en vivo lo que el PC detecta.
 *
 * 1. Lee los ajustes **coherentes** y le pide a la cámara lo que dicen (`camera.prepare`), que devuelve lo que dio de
 *    verdad, sin escribir nada.
 * 2. Si había una sesión parada que todavía preguntaba sus dudas del final ([StrengthRecorder.lastStopped]), ya no hay
 *    quien las pregunte: pasan a `UNANSWERED` (capa D, §4.3).
 * 3. Abre el directo si hay un PC emparejado en la red local que saluda como el servicio de Lectio de esta versión con
 *    el token bueno (L4-4), y espera como mucho [StrengthRecorder.OPEN_WAIT_MILLIS], el saludo incluido, a que se
 *    abra: `linkMode` es `LIVE` si estaba abierto al empezar y `OFFLINE` si no (§4.3), aunque la grabación lo siga
 *    intentando y llegue a abrirlo a mitad.
 * 4. Escribe la fila: id nuevo, `startedAt`, el móvil y la versión del [DeviceContext] que pasa la pantalla,
 *    `PROVISIONAL` —lo hace definitivo, si puede, la parada—, `PENDING` hasta saber si hace falta subir, el nombre del
 *    fichero y **el congelado con lo que dio la cámara** y no con lo pedido (G778, regla 6).
 * 5. `camera.begin`, con la grabación como oyente, y su cabecera sale la primera por el directo.
 *
 * **La fila va antes que el fichero**: si el proceso muere entre los dos, queda una sesión sin fichero, que se cierra
 * al volver como perdida (`LOST`), y no un fichero sin sesión que nadie nombra. Si `begin` falla, la sesión se cierra
 * en el acto como interrumpida —por el almacenamiento si fue al escribir, por la cámara si no—, sin nada que subir si
 * no llegó a escribir ningún fotograma (`NOT_NEEDED`), y el fallo sube.
 *
 * Una a la vez: con una grabación en curso devuelve esa (un doble toque en «Grabar» no abre dos). Desde que la cámara
 * está lista, no se cancela: abrir a medias dejaría una fila sin cerrar o un canal colgando, y lo que tarda está
 * acotado por la espera del directo.
 */
class StartStrengthSession(
    private val settings: StrengthSettingsRepository,
    private val files: RecordingFiles,
    private val recorder: StrengthRecorder,
    private val clock: Clock,
    private val ids: IdSource,
) {
    private val starting = Mutex()

    /**
     * Empieza a grabar y devuelve la grabación, que ya es la [StrengthRecorder.active]. Sus corrutinas —los reintentos
     * del directo y los huecos que se guardan— corren en [scope], que tiene que vivir lo que la grabación: el del
     * proceso, no el de una pantalla. Lanza [CameraUnavailableException] si la cámara no se deja preparar.
     */
    suspend operator fun invoke(
        device: DeviceContext,
        scope: CoroutineScope,
    ): LiveRecording = starting.withLock { recorder.active.value ?: start(device, scope) }

    private suspend fun start(
        device: DeviceContext,
        scope: CoroutineScope,
    ): LiveRecording {
        val preferences = settings.preferences.first().coherent()
        val capture = recorder.camera.prepare(requestOf(preferences))
        val sessionId = ids.newId()
        recorder.reserve(sessionId)
        try {
            return withContext(NonCancellable) {
                // Si no se pueden cerrar, se quedan pendientes y se cierran después —al parar esta, que deja de
                // guardar aquella, o con las interrumpidas—: las preguntas de otra sesión no impiden grabar esta.
                attempt { recorder.lastStopped.value?.endQuestions() }
                val connection = recorder.connect(sessionId)
                val session = sessionOf(sessionId, preferences, capture, device, live = connection?.channel != null)
                open(session, connection, scope)
            }
        } finally {
            recorder.unreserve(sessionId)
        }
    }

    /** Escribe la fila, empieza a grabar y deja la grabación como la activa; si algo falla, no deja nada colgando. */
    private suspend fun open(
        session: StrengthSessionRecord,
        connection: LiveConnection?,
        scope: CoroutineScope,
    ): LiveRecording {
        val recording = recorder.recording(session, connection, scope)
        val created = runCatching { recorder.sessions.create(session) }
        val header = created.mapCatching {
            recorder.camera.begin(
                sessionId = session.id,
                fileName = files.fileNameFor(session.id),
                startedAt = session.startedAt,
                rig = BarRig.of(session.config),
                listener = recording,
            )
        }
        header.onFailure { abandon(recording, session, rowCreated = created.isSuccess, failure = it) }
        recording.attach(header.getOrThrow())
        recorder.publish(recording)
        return recording
    }

    /**
     * La grabación no llegó a empezar: se cierra todo —también su sesión en vivo, que no llegó a contar nada— y, si la
     * fila ya estaba, la sesión, como interrumpida.
     */
    private suspend fun abandon(
        recording: LiveRecording,
        session: StrengthSessionRecord,
        rowCreated: Boolean,
        failure: Throwable,
    ) {
        recording.dispose()
        recording.live.cancel()
        // Lo preparado se suelta siempre: si `begin` falló ya lo soltó la cámara, y si no se pudo escribir la fila,
        // `begin` no llegó a correr y el encuadre se quedaría en negro hasta el próximo intento.
        recorder.camera.abandonPrepared()
        if (rowCreated) {
            val scan = session.videoFileName?.let { name -> runCatching { files.scan(name) }.getOrNull() }
            val reason = if (failure is IOException) {
                StrengthEndReason.INTERRUPTED_STORAGE
            } else {
                StrengthEndReason.INTERRUPTED_CAMERA
            }
            recorder.sessions.finish(
                id = session.id,
                endedAt = clock.instant(),
                endReason = reason,
                recordedDurationMicros = scan?.lastPtsMicros,
                uploadState = failedStartUploadState(scan),
            )
        }
    }

    private fun sessionOf(
        id: String,
        preferences: StrengthPreferences,
        capture: CaptureFormat,
        device: DeviceContext,
        live: Boolean,
    ): StrengthSessionRecord = StrengthSessionRecord(
        id = id,
        // Al empezar a grabar de verdad, tras preparar la cámara y abrir el directo: es el instante que va también a
        // la cabecera del fichero, y el más cercano al primer fotograma.
        startedAt = clock.instant(),
        endedAt = null,
        endReason = null,
        recordedDurationMicros = null,
        linkMode = if (live) StrengthLinkMode.LIVE else StrengthLinkMode.OFFLINE,
        liveGapCount = 0,
        registryState = StrengthRegistryState.PROVISIONAL,
        definitiveAt = null,
        analyzerId = null,
        analyzerThresholdsHash = null,
        unreliable = false,
        uploadState = StrengthUploadState.PENDING,
        uploadAttempts = 0,
        uploadLastError = null,
        uploadLastAttemptAt = null,
        videoFileName = files.fileNameFor(id),
        videoDeletedAt = null,
        deviceModel = device.deviceModel,
        appVersionCode = device.appVersionCode,
        config = preferences.snapshot(capture),
    )

    private fun requestOf(preferences: StrengthPreferences): VideoRequest = VideoRequest(
        longSidePx = preferences.videoLongSidePx,
        shortSidePx = preferences.videoShortSidePx,
        fps = preferences.videoFps,
        bitrateBps = preferences.videoBitrateBps,
    )
}
