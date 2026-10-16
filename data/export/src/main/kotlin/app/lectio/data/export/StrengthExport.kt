package app.lectio.data.export

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import java.time.Instant

/**
 * Todo lo de la fuerza que va a una exportación (fase 12): las cinco tablas de `strength.db` (docs/03 §7), ya
 * leídas. Va en [ExportData.strength] y no como cinco listas sueltas porque es **otra base**, con su propia versión
 * de esquema, y el volcado la lleva en su propia sección (docs/09 G710).
 *
 * Al escribir, la sección va **siempre**, también vacía: una sección vacía dice «no hubo ningún entrenamiento de
 * fuerza», que es verdad cuando no lo hubo. Lo que distingue un volcado de antes de la fase —que no la traía— es
 * [ParsedBackup.strengthSchemaVersion], que entonces es null.
 */
data class StrengthExport(
    val sessions: List<StrengthSessionRecord> = emptyList(),
    val sets: List<StrengthSetRecord> = emptyList(),
    val reps: List<StrengthRepRecord> = emptyList(),
    val doubts: List<StrengthDoubtRecord> = emptyList(),
    val bodyWeights: List<BodyWeightRecord> = emptyList(),
)

/**
 * Los nombres de las cinco tablas de la fuerza, **los mismos en todas partes**: dentro de la sección del volcado, en
 * los recuentos de la restauración (`written`, `skipped`, `Orphans`, `AlreadyPresent`) y, en `snake_case`, en los
 * ficheros del paquete. Ajustes imprime la clave tal cual (`tableCounts`), así que una clave escrita de dos maneras
 * saldría en pantalla de dos maneras.
 */
object StrengthTables {
    const val SESSIONS = "strengthSessions"
    const val SETS = "strengthSets"
    const val REPS = "strengthReps"
    const val DOUBTS = "strengthDoubts"
    const val BODY_WEIGHTS = "bodyWeights"

    /** En el orden en que se escriben al restaurar: cada una detrás de aquella de la que cuelga. */
    val ALL: List<String> = listOf(SESSIONS, SETS, REPS, DOUBTS, BODY_WEIGHTS)
}

/**
 * Lo que la exportación y la restauración le piden a `strength.db`, que es de `:data:strength` (docs/09 G718): el
 * único que abre esa base. Va en este módulo y no en `:domain` porque habla en [StrengthExport], que es una forma de
 * la exportación; y en este sentido —`:data:strength` depende de aquí, no al revés— para que no haya ciclo.
 *
 * El importador lo usa así (G711): [withinTransaction] envuelve la escritura de la fuerza **y** la transacción de
 * `lectio.db`, con la fuerza primero y la lectura la última. Si la de la lectura lanza, la de la fuerza se deshace;
 * si la de la fuerza lanza, la de la lectura no llega a empezar.
 */
interface StrengthBackup {
    /** Las cinco tablas enteras, en un orden estable. */
    suspend fun read(): StrengthExport

    /** Las sesiones que ya hay: con ellas el plan decide qué entra (todo lo de una sesión entra con ella). */
    suspend fun sessionIds(): Set<String>

    /**
     * El último instante en que el entrenamiento de fuerza escribió algo, o null si nunca. Es lo que hace que un día
     * solo de gimnasio también tenga su copia diaria (G712).
     */
    suspend fun latestActivityAt(): Instant?

    /** Ejecuta [block] dentro de una transacción de `strength.db`: o se queda todo, o nada. */
    suspend fun <R> withinTransaction(block: suspend () -> R): R

    /**
     * Escribe lo que el plan decidió que entra, con `IGNORE` (lo que ya está se queda) y en el orden de
     * [StrengthTables.ALL]. Devuelve las filas **escritas** por tabla, con las claves de [StrengthTables]; una fila
     * que ya estaba no cuenta.
     */
    suspend fun write(plan: StrengthExport): Map<String, Int>
}
