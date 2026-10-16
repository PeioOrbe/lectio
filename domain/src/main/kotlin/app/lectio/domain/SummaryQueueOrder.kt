package app.lectio.domain

import app.lectio.core.model.SummaryLevel
import app.lectio.core.model.SummaryStatus
import app.lectio.core.model.TextSummaryRecord
import java.time.Instant

/**
 * **Cuál es la siguiente unidad** que se le pide al PC (fase 9, docs/10 §148b). La consulta del DAO da
 * las pendientes en un orden estable y nada más; el de la cola se decide aquí, en Kotlin puro y con test.
 *
 *  1. **Por texto**, primero los que no están relegados; un texto está **relegado** si su último intento
 *     acabó en `SERVER_ERROR` (el PC contestó con un 5xx o no terminó a tiempo, R1 de la revisión de la
 *     fase 9), y los relegados van detrás, el que falló hace más tiempo primero (`lastAttemptAt`). Una
 *     unidad que el PC no sabe atender no puede quedarse delante de todas las demás para siempre: como no
 *     gasta intentos, sin esto su texto tendría siempre la pendiente más antigua.
 *  2. Entre los de un mismo grupo, **el que tiene la pendiente más antigua** primero (`enqueuedAt`), y a
 *     igualdad por su id. Un libro no se come la cola de otro que esperaba antes, y lo que se leyó primero
 *     tiene antes sus preguntas.
 *  3. **Dentro de un texto**, trozos, luego capítulos y luego el libro, y en cada nivel por
 *     `orderIndex`. Es el orden de sus dependencias: el trozo 5 necesita el resumen del 4 como contexto,
 *     aunque el 4 se encolara después —un relleno lo encola tarde—, y un capítulo necesita los de sus
 *     trozos.
 *
 * Relegar no toca la fila: ni sus intentos ni su antigüedad. Deja de estar relegado en cuanto su último
 * intento acaba de otra forma.
 *
 * Este orden basta para respetar las dependencias porque un capítulo o el libro solo se encolan con
 * todas sus partes ya cerradas (`SummaryPlanner.missingRows`): cuando llegan, no tienen nada delante de
 * su mismo texto de lo que dependan.
 */
object SummaryQueueOrder {
    /**
     * La siguiente de [pending], o `null` si no queda ninguna. Se saltan los textos de [skipTextIds] —los
     * quitados de la biblioteca, o los que ya fallaron en esta pasada— y lo que no esté
     * [SummaryStatus.PENDING], por si quien llama pasa filas que se cerraron mientras tanto: una fila
     * cerrada no se vuelve a pedir nunca.
     *
     * El orden es total —(texto, nivel, `orderIndex`) es único en la tabla—, así que la misma cola da
     * siempre la misma siguiente.
     */
    fun next(
        pending: List<TextSummaryRecord>,
        skipTextIds: Set<String>,
    ): TextSummaryRecord? {
        val open = pending.filter { it.status == SummaryStatus.PENDING && it.textId !in skipTextIds }
        val byText = open.groupBy { it.textId }
        val oldest = byText.mapValues { (_, rows) -> rows.minOf { it.enqueuedAt } }
        val relegated = byText.mapValues { (_, rows) -> serverErrorAt(rows) }
        return open.minWithOrNull(
            compareBy<TextSummaryRecord>(
                { relegated[it.textId] != null },
                { relegated[it.textId] },
                { oldest.getValue(it.textId) },
                { it.textId },
                { rankOf(it.level) },
                { it.orderIndex },
            ),
        )
    }

    /**
     * El instante del último intento de [rows] —las pendientes de un texto— si acabó en `SERVER_ERROR`, o
     * null si el texto no está relegado: sin intentos, o con el último acabado de otra forma.
     */
    private fun serverErrorAt(rows: List<TextSummaryRecord>): Instant? = rows
        .filter { it.lastAttemptAt != null }
        .maxWithOrNull(compareBy<TextSummaryRecord>({ it.lastAttemptAt }, { it.id }))
        ?.takeIf { ProcessSummaryQueue.codeOf(it.lastError) == ProcessSummaryQueue.SERVER_ERROR }
        ?.lastAttemptAt

    /**
     * El rango de cada nivel dentro de un texto, escrito a mano y no con `ordinal`: el orden de la cola
     * no puede depender de cómo estén declaradas las constantes de [SummaryLevel]. El `when` sin `else`
     * obliga a un nivel nuevo a decir dónde va.
     */
    private fun rankOf(level: SummaryLevel): Int = when (level) {
        SummaryLevel.CHUNK -> 0
        SummaryLevel.CHAPTER -> 1
        SummaryLevel.BOOK -> 2
    }
}
