package app.lectio.domain.strength

import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthUploadState
import java.time.Clock

/**
 * Cerrar las sesiones que el proceso dejó abiertas al morir (fase 12, contrato de la capa B, §4.1, §4.3 y §8.2). Una
 * sesión **nunca se cierra sola**: si el sistema mata el proceso a mitad, la fila se queda con `endedAt` nulo, y es
 * esto, al volver a la sección, lo que la cierra con lo que diga su fichero.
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
 * **Lo que no hace**: no borra ningún fichero (eso es de la capa E) ni mira el directo, que murió con el proceso. Un
 * fallo de lectura de verdad sube y deja las siguientes para la próxima vez.
 */
class CloseInterruptedStrengthSessions(
    private val sessions: StrengthSessionRepository,
    private val files: RecordingFiles,
    private val clock: Clock,
) {
    /** Las cierra y devuelve sus ids, en el orden de [StrengthSessionRepository.openSessions]. */
    suspend operator fun invoke(activeSessionId: String?): List<String> {
        val now = clock.instant()
        return sessions.openSessions()
            .filter { it.id != activeSessionId }
            .map { session ->
                val scan = session.videoFileName?.let { files.scan(it) }
                sessions.finish(
                    id = session.id,
                    endedAt = now,
                    endReason = StrengthEndReason.INTERRUPTED_PROCESS,
                    recordedDurationMicros = scan?.lastPtsMicros,
                    uploadState = interruptedUploadState(scan),
                )
                session.id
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
