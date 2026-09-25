package app.lectio.data.sessions

import android.database.sqlite.SQLiteConstraintException
import app.lectio.core.database.dao.RetentionDao
import app.lectio.core.database.entity.RetentionProbeEntity
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.domain.ElapsedProbe
import app.lectio.domain.ProbeWriteOutcome
import app.lectio.domain.RetentionCurvePoint
import app.lectio.domain.RetentionRepository
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * [RetentionRepository] sobre Room (docs/03 §2.5): una traducción, sin criterio propio salvo tres.
 *
 * **El primero**: [save] se traga el choque del índice único. `(originSessionId, delayBucket)` admite
 * una sola sonda, y quien programa mira antes e inserta después —dos pasos que **no son atómicos**—. Si
 * dos cierres de la misma sesión se cruzan, el segundo `INSERT` falla aquí con
 * `SQLiteConstraintException`, y eso **no es un error**: significa «ya estaba», que es exactamente lo
 * que se quería. Dejarlo subir convertiría la garantía del índice en un fallo de la app, y pisar la fila
 * con un `REPLACE` borraría el `completedAt` y el `score` de una sonda que quizá ya se respondió. El
 * KDoc del puerto decía lo contrario —«falla si ya hay una»— hasta que se corrigió en la fase 7: el que
 * mentía era el KDoc, no esta implementación.
 *
 * **El segundo**: [elapsedProbes] exige un límite positivo. En SQLite `LIMIT -1` no es «ninguna fila»,
 * es **todas**, así que un límite mal calculado no daría un historial corto sino la tabla entera, y
 * quien cuenta tres omisiones seguidas las contaría sobre meses de sondas sin notarlo.
 *
 * **El tercero**: las dos consultas que devuelven algo más que la fila pelada la clasifican con las
 * fábricas del puerto ([RetentionCurvePoint.of] y [ElapsedProbe.of]) y no con un `if` escrito aquí. No
 * es criterio propio, es lo contrario: así Room y los dobles de los tests no pueden repartir los casos
 * de distinta manera, y los dos nombran lo que P1 obliga a no perder —una sonda respondida que no midió
 * nada, y una cita que nadie avisó—.
 *
 * Lo que **no** se traga es ningún otro fallo de SQLite: solo el de restricción, y solo en [save].
 */
class RoomRetentionRepository(private val probes: RetentionDao) : RetentionRepository {

    override suspend fun save(probe: RetentionProbeRecord) {
        try {
            probes.insert(probe.toEntity())
        } catch (_: SQLiteConstraintException) {
            // Ya había una sonda de esta sesión y esta ventana: el índice acaba de hacer su trabajo.
            // No se reescribe la que hay: podría estar respondida, y pisarla perdería un punto medido.
        }
    }

    override suspend fun get(id: String): RetentionProbeRecord? = probes.get(id)?.toRecord()

    override suspend fun probesOf(sessionId: String): List<RetentionProbeRecord> =
        probes.probesOf(sessionId).map { it.toRecord() }

    override suspend fun due(now: Instant): List<RetentionProbeRecord> = probes.due(now).map { it.toRecord() }

    override suspend fun pending(): List<RetentionProbeRecord> = probes.pending().map { it.toRecord() }

    override fun observePending(): Flow<List<RetentionProbeRecord>> =
        probes.observePending().map { list -> list.map { it.toRecord() } }

    /**
     * La consulta ya deja fuera las sesiones excluidas del análisis y trae las respondidas **con y sin
     * puntuación**; el reparto en medidas y «sin medir» lo hace [RetentionCurvePoint.of], que se niega a
     * clasificar una fila sin `completedAt`.
     */
    override fun observeCurvePoints(): Flow<List<RetentionCurvePoint>> =
        probes.observeCurvePoints().map { list -> list.map { RetentionCurvePoint.of(it.toRecord()) } }

    /**
     * Dos guardas antes de contar omisiones, y ninguna es de adorno: el límite positivo por lo que dice
     * el KDoc de la clase, y [ElapsedProbe.of], que vuelve a comprobar contra [asOf] lo que la consulta
     * ya filtró. La segunda parece redundante y no lo es: es la que hace imposible que una cita pendiente
     * se cuente como omisión si alguien escribe mañana otra consulta sin filtro de tiempo.
     */
    override suspend fun elapsedProbes(
        asOf: Instant,
        since: Instant?,
        limit: Int,
    ): List<ElapsedProbe> {
        require(limit > 0) { "un historial de $limit sondas no está acotado: en SQLite LIMIT -1 son todas" }
        return probes.elapsedProbes(asOf, since, limit).map { ElapsedProbe.of(it.toRecord(), asOf) }
    }

    /**
     * El recuento de filas **no se descarta**: 0 quiere decir que ya se había avisado, y quien avisa
     * tiene que saberlo para no notificar dos veces una prueba que la app pide una vez y no insiste
     * (docs/06 §7). La consulta tampoco pisa el `notifiedAt` que hubiera, que es la otra mitad.
     */
    override suspend fun markNotified(
        id: String,
        at: Instant,
    ): ProbeWriteOutcome = ProbeWriteOutcome.ofChangedRows(probes.markNotified(id, at))

    /**
     * Igual que [markNotified]: 0 filas es «alguien se adelantó y ya la respondió», y la consulta no
     * pisa la respuesta anterior, porque una segunda no mediría retención sino la prueba de antes.
     *
     * Este recuento se tiraba hasta la fase 7, y con él la única diferencia entre «la he cerrado yo» y
     * «ya estaba cerrada»: la pantalla podía enseñar como recién medido algo que no se había guardado.
     */
    override suspend fun markCompleted(
        id: String,
        at: Instant,
        score: Double?,
    ): ProbeWriteOutcome = ProbeWriteOutcome.ofChangedRows(probes.markCompleted(id, at, score))
}

internal fun RetentionProbeRecord.toEntity() = RetentionProbeEntity(
    id = id,
    originSessionId = originSessionId,
    originBlockId = originBlockId,
    scheduledFor = scheduledFor,
    completedAt = completedAt,
    delayBucket = delayBucket,
    score = score,
    questionSetId = questionSetId,
    notifiedAt = notifiedAt,
)

internal fun RetentionProbeEntity.toRecord() = RetentionProbeRecord(
    id = id,
    originSessionId = originSessionId,
    originBlockId = originBlockId,
    scheduledFor = scheduledFor,
    completedAt = completedAt,
    delayBucket = delayBucket,
    score = score,
    questionSetId = questionSetId,
    notifiedAt = notifiedAt,
)
