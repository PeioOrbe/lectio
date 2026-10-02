package app.lectio.domain

import app.lectio.core.model.TextSummaryRecord
import java.time.Instant

/**
 * **Qué fila de la cola puede salir hacia el PC** según el aviso confirmado (docs/10 §147 y docs/09 G467):
 * encender la función —o volver a encenderla— no envía los libros leídos antes y no tocados después.
 *
 * Apagar la función deja las filas donde estaban (no se borran, y el esquema no cambia), y una restauración
 * puede traer filas PENDING de otro móvil. Sin esta regla, al confirmar el aviso esas filas saldrían al PC
 * aunque el libro no se haya vuelto a abrir, que es justo lo que el aviso promete no hacer. Quedarse en la
 * cola está bien; salir, no.
 *
 * La usan la pasada (`ProcessSummaryQueue`), que no pide una fila retenida, y la ficha y el cuestionario
 * (`BookGenerationRules`), que no la cuentan como algo que espera al PC (P1): espera a que vuelvas a leer el
 * libro.
 *
 * Limitación que se deja escrita: si se restauran sesiones de otro móvil cuya última lectura es posterior al
 * instante confirmado en este, sus filas salen, porque el libro cuenta como leído desde entonces.
 */
object SummaryConsent {
    /**
     * Si [row] puede enviarse al PC:
     *  - sin [acceptedAt] (ajustes de una versión que no guardaba el instante), sí: lo que ya estaba en la
     *    cola sigue su curso, como dice `SummaryQueueGate`;
     *  - si se encoló en el instante de la confirmación o después, sí: lo encolado con la función encendida
     *    —también los capítulos y el libro que la puerta promueve al volver a encenderla, que solo llevan
     *    resúmenes (R3)— sale;
     *  - si se encoló antes, solo si el libro se ha leído desde ese instante ([lastReadAt], la última lectura
     *    que empezó, `TextReadingSummary.lastReadAt`).
     *
     * Los dos bordes con igualdad cuentan como «desde», igual que `EnqueueBookSummaries.enqueueTouchedSince`
     * (`lastReadAt >= since`).
     */
    fun sendable(
        row: TextSummaryRecord,
        lastReadAt: Instant?,
        acceptedAt: Instant?,
    ): Boolean = acceptedAt == null ||
        !row.enqueuedAt.isBefore(acceptedAt) ||
        (lastReadAt != null && !lastReadAt.isBefore(acceptedAt))
}
