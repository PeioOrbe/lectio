package app.lectio.data.strength

import androidx.room.withTransaction
import app.lectio.core.database.StrengthDatabase
import app.lectio.data.export.StrengthBackup
import app.lectio.data.export.StrengthExport
import app.lectio.data.export.StrengthTables
import java.time.Instant

/**
 * Lo que la exportación, la restauración y la copia diaria le piden a `strength.db` (fase 12, docs/03 §7), sobre Room.
 * `:data:strength` es el único que abre esa base (docs/09 G718): `:data:sessions` la lee por este puerto.
 *
 * **Escribir es con `IGNORE`**, como toda la restauración: una fila que vuelve de una copia no es más reciente que la
 * que hay, es más vieja (docs/03 §5). Cada inserción devuelve un `rowId` por fila y -1 por cada una que ya estaba, así
 * que las escritas se cuentan sin leer la tabla antes. **Qué** se escribe lo decidió el plan (`StrengthRestorePlan`):
 * todo lo de una sesión entra con ella y solo con ella, y por eso aquí ninguna serie ni ninguna rep puede quedar
 * colgando de un padre que no está —una clave ajena rota haría lanzar la transacción entera—.
 *
 * El orden de las inserciones es el de [StrengthTables.ALL]: cada tabla detrás de aquella de la que cuelga.
 */
class RoomStrengthBackup(private val db: StrengthDatabase) : StrengthBackup {
    private val dao get() = db.strengthDao()

    override suspend fun read(): StrengthExport = StrengthExport(
        sessions = dao.allSessionsForExport().map { it.toRecord() },
        sets = dao.allSetsForExport().map { it.toRecord() },
        reps = dao.allRepsForExport().map { it.toRecord() },
        doubts = dao.allDoubtsForExport().map { it.toRecord() },
        bodyWeights = dao.allBodyWeightsForExport().map { it.toRecord() },
    )

    override suspend fun sessionIds(): Set<String> = dao.sessionIds().toSet()

    override suspend fun latestActivityAt(): Instant? = dao.latestActivityAt()

    /**
     * Una transacción de `strength.db`. El importador mete dentro la de `lectio.db` (G711): Room, en el modo que usa el
     * proyecto, ejecuta la de dentro en el mismo hilo de transacción, y cada base abre la suya, así que si la de dentro
     * lanza, esta se deshace.
     */
    override suspend fun <R> withinTransaction(block: suspend () -> R): R = db.withTransaction { block() }

    override suspend fun write(plan: StrengthExport): Map<String, Int> = mapOf(
        StrengthTables.SESSIONS to dao.restoreSessions(plan.sessions.map { it.toEntity() }).inserted(),
        StrengthTables.SETS to dao.restoreSets(plan.sets.map { it.toEntity() }).inserted(),
        StrengthTables.REPS to dao.restoreReps(plan.reps.map { it.toEntity() }).inserted(),
        StrengthTables.DOUBTS to dao.restoreDoubts(plan.doubts.map { it.toEntity() }).inserted(),
        StrengthTables.BODY_WEIGHTS to dao.restoreBodyWeights(plan.bodyWeights.map { it.toEntity() }).inserted(),
    )
}

/** Las filas que de verdad se escribieron: `IGNORE` devuelve -1 por cada una que ya estaba. */
private fun List<Long>.inserted(): Int = count { it != -1L }
