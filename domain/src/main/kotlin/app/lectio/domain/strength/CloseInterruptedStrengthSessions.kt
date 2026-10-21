package app.lectio.domain.strength

import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthUploadState
import java.time.Clock
import java.time.Instant

/**
 * Cerrar las sesiones que el proceso dejó abiertas al morir, y las dudas que ya no tienen quien las pregunte (fase 12,
 * contrato de la capa B, §4.1, §4.3 y §8.2, y de la capa D, §4.3). Una sesión **nunca se cierra sola**: si el sistema
 * mata el proceso a mitad, la fila se queda con `endedAt` nulo, y es esto, al volver a la sección, lo que la cierra con
 * lo que diga su fichero.
 *
 * Cada abierta **que no es la activa** —la que se graba ahora o se está abriendo, [StrengthRecorder.activeSessionId]—
 * se cierra como `INTERRUPTED_PROCESS`, con `endedAt` ahora —es cuándo se descubrió, no cuándo dejó de grabarse—, la
 * duración del último fotograma entero del fichero (null si no tiene ninguno) y la subida:
 *
 * - `PENDING` si el fichero tiene algún fotograma entero: lo grabado se lee hasta el último registro bueno (G741), y el
 *   PC no tiene una copia que se sepa exacta.
 * - `LOST` si no hay fichero o el que hay no se puede leer —su cabecera está rota—: lo que se grabara, si se grabó
 *   algo, ya no se puede subir.
 * - `NOT_NEEDED` si el fichero se lee y no tiene ningún fotograma —una cabecera sola—: no se grabó nada, así que no
 *   hay nada que subir ni nada perdido. Es lo mismo que al parar en orden sin ningún fotograma (`StopStrengthSession`,
 *   G746).
 *
 * **Las dudas pendientes** de las sesiones que cierra, y de cualquier otra ya terminada que no sea la que todavía
 * pregunta —la sesión en vivo de la última parada, [StrengthRecorder.lastStopped]—, pasan a `UNANSWERED`: nadie las va
 * a preguntar, y lo que preguntaban se queda «sin confirmar». Las de la activa no se tocan: se preguntan en sus
 * descansos. **Tampoco las de una sesión ya subida** (`DONE`, capa C): son de la pasada del fichero ([ApplyFilePass]),
 * que las abre al terminar y no en ningún descanso, y se contestan en el registro de la sesión cuando se quiera; o, si
 * todavía no ha pasado, la pasada las sustituirá por las suyas.
 *
 * **Las cerradas pendientes de subir cuyo fichero no está pasan a `LOST`** (L5-3), sin PC ni emparejamiento: desde
 * esta tableta no se podrán subir nunca, y saberlo solo pide mirar el disco. Es lo normal tras restaurar una copia en
 * otra tableta —la copia lleva la fila y no la grabación, ni el token (G748)—, y sin esto la sesión seguiría diciendo
 * «Pendiente de subir» hasta emparejar un PC, que es lo único que le hacía mirar ([UploadPendingRecording]). Igual que
 * allí: los intentos como estaban, `no_file` y la hora de ahora. Solo las cerradas: el fichero de una abierta es de la
 * grabación.
 *
 * **Lo que no hace**: no borra ningún fichero (eso es de la capa E) ni mira el directo, que murió con el proceso. Un
 * fallo de lectura de verdad sube y deja las siguientes para la próxima vez.
 */
class CloseInterruptedStrengthSessions(
    private val recorder: StrengthRecorder,
    private val files: RecordingFiles,
    private val clock: Clock,
) {
    /**
     * Las cierra y devuelve sus ids, en el orden de [StrengthSessionRepository.openSessions]; las que da por perdidas
     * no van en la lista, que es la de las cerradas. [activeSessionId] es la que no se toca, la de
     * [StrengthRecorder.activeSessionId]: quien llama la lee bajo el mismo cerrojo con que empieza las grabaciones,
     * para que una que se está abriendo no se le escape (`StrengthRecordingHost`).
     */
    suspend operator fun invoke(activeSessionId: String? = recorder.activeSessionId): List<String> {
        // La activa antes que la que pregunta: una grabación que se para empieza a preguntar antes de dejar de ser la
        // activa (`StrengthRecorder.park`), así que leídas en este orden ninguna se escapa entre las dos.
        val askingSessionId = recorder.lastStopped.value?.sessionId
        val now = clock.instant()
        val closed = recorder.sessions.openSessions()
            .filter { it.id != activeSessionId }
            .map { session ->
                val scan = session.videoFileName?.let { files.scan(it) }
                recorder.sessions.finish(
                    id = session.id,
                    endedAt = now,
                    endReason = StrengthEndReason.INTERRUPTED_PROCESS,
                    recordedDurationMicros = scan?.lastPtsMicros,
                    uploadState = interruptedUploadState(scan),
                )
                session.id
            }
        recorder.liveStore.sessionsWithPendingDoubts()
            .filter { it != activeSessionId && it != askingSessionId }
            .filterNot { recorder.sessions.session(it)?.uploadState == StrengthUploadState.DONE }
            .forEach { recorder.liveStore.closePendingDoubts(it) }
        loseMissingRecordings(activeSessionId, now)
        return closed
    }

    /**
     * Las cerradas en `PENDING` cuyo fichero no está —o cuyo nombre no es el de una grabación—, a `LOST` (L5-3): como
     * [UploadPendingRecording] sin fichero, con los intentos como estaban, `no_file` y [now]. La activa, aunque ya esté
     * cerrándose, no se toca.
     */
    private suspend fun loseMissingRecordings(
        activeSessionId: String?,
        now: Instant,
    ) {
        recorder.sessions.closedPendingUploads()
            .filter { it.id != activeSessionId && it.endedAt != null }
            .filter { session -> session.videoFileName?.let(files::sizeOf) == null }
            .forEach { session ->
                recorder.sessions.setUpload(
                    id = session.id,
                    state = StrengthUploadState.LOST,
                    attempts = session.uploadAttempts,
                    lastError = UploadErrors.NO_FILE,
                    lastAttemptAt = now,
                )
            }
    }
}

/**
 * La subida de una sesión que no se paró en orden: `PENDING` si su fichero tiene algún fotograma entero;
 * `NOT_NEEDED` si se lee y no tiene ninguno; `LOST` si no hay fichero o su cabecera no se lee.
 */
internal fun interruptedUploadState(scan: LfzScan?): StrengthUploadState = when {
    scan == null -> StrengthUploadState.LOST
    scan.frames > 0 -> StrengthUploadState.PENDING
    scan.header == null -> StrengthUploadState.LOST
    else -> StrengthUploadState.NOT_NEEDED
}

/**
 * La subida de una grabación que no llegó a empezar (`begin` falló): `PENDING` solo si llegó a escribir algún
 * fotograma; si no, `NOT_NEEDED`, porque se sabe que no se grabó nada —no hay nada perdido, aunque no haya fichero—.
 */
internal fun failedStartUploadState(scan: LfzScan?): StrengthUploadState =
    if (scan != null && scan.frames > 0) StrengthUploadState.PENDING else StrengthUploadState.NOT_NEEDED
