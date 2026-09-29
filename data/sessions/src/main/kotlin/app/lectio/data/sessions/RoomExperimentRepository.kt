package app.lectio.data.sessions

import app.lectio.core.database.dao.ExperimentDao
import app.lectio.core.database.entity.ExperimentRunEntity
import app.lectio.core.database.entity.ExperimentSlotEntity
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.domain.ExperimentRepository
import app.lectio.domain.ExperimentWriteOutcome
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * [ExperimentRepository] sobre Room (`experiment_run` y `experiment_slot`, v10): traducción entre
 * entidad y registro, con tres cosas que no lo son.
 *
 * **La primera**: [preregister] devuelve el `Boolean` del DAO **tal cual**, y hay que saber leerlo,
 * porque las dos negativas de esta llamada no significan lo mismo ni se arreglan igual.
 * - Un **false** es «ya hay otro en curso» y **no es un error**. La decisión se toma dentro de la
 *   transacción de [ExperimentDao.preregister] y no aquí: mirar antes e insertar después no es
 *   atómico, y dos experimentos abiertos a la vez intercalarían sus condiciones (docs/08 §3.1).
 *   Convertirlo en una excepción obligaría a quien llama a distinguir por el tipo de fallo algo que
 *   no es un fallo, y lo que tiene que hacer es cerrar el otro.
 * - Una `SQLiteConstraintException` por un `id` repetido **se deja subir**, y es lo contrario: la
 *   inserción es `ABORT` y esa excepción **es lo que protege la fila original**, con su hipótesis y
 *   su predicción, de un segundo preregistro (docs/10 §129a). [RoomRetentionRepository.save] sí se
 *   traga la suya porque allí el choque del índice significa «ya estaba», que era lo que se quería;
 *   aquí significaría un preregistro sustituido en silencio. **En esta clase no se traga ninguna.**
 *
 * **La segunda**: [linkSession] y [finish] traducen las filas tocadas con
 * [ExperimentWriteOutcome.ofChangedRows] y **no descartan el recuento**. `ALREADY_DONE` no es un
 * fallo y quien llama lo necesita: el cierre de una sesión se repite de verdad —la app puede morir
 * entre escribir la fila y volver—, y la diferencia entre «esta sesión ha cumplido la plaza» y «la
 * plaza ya estaba cumplida por otra» es la que le dice si su lectura cuenta en el experimento.
 *
 * **La tercera**: [setConclusion] es la única escritura de aquí que **sí reescribe** (docs/10 §132b),
 * así que su `ALREADY_DONE` no puede querer decir «ya estaba así»: quiere decir que el experimento no
 * existe. La sentencia del DAO no lleva ninguna condición que la frene, y SQLite cuenta las filas que
 * el `WHERE` alcanza, no las que cambian de valor.
 *
 * Y una comprobación que **no** hay, que conviene decir por qué: nada aquí exige que las plazas que
 * llegan sean de ese experimento. La clave ajena rechaza una plaza cuyo `runId` no exista, pero no
 * una que apunte a otro experimento ya escrito. Eso lo garantiza quien las arma —`ExperimentRunner`
 * las crea con el `runId` de su fila, y el preregistro no las toca—, y repetirlo aquí sería una
 * segunda casa de la misma garantía, de las que pueden contradecirse (docs/09 G309).
 */
class RoomExperimentRepository(private val experiments: ExperimentDao) : ExperimentRepository {

    /**
     * El false y la excepción, los dos del DAO y sin traducir; el detalle, en el KDoc de la clase.
     * Las plazas viajan enteras: la transacción escribe el reparto completo o ninguna fila, porque un
     * experimento con la mitad de sus plazas no es un experimento a medias, es otro contrapeso.
     */
    override suspend fun preregister(
        run: ExperimentRunRecord,
        slots: List<ExperimentSlotRecord>,
    ): Boolean = experiments.preregister(run.toEntity(), slots.map { it.toEntity() })

    override suspend fun run(id: String): ExperimentRunRecord? = experiments.run(id)?.toRecord()

    override suspend fun runInProgress(): ExperimentRunRecord? = experiments.runInProgress()?.toRecord()

    override fun observeRuns(): Flow<List<ExperimentRunRecord>> =
        experiments.observeRuns().map { list -> list.map { it.toRecord() } }

    override suspend fun slotsOf(runId: String): List<ExperimentSlotRecord> =
        experiments.slotsOf(runId).map { it.toRecord() }

    override suspend fun nextSlot(runId: String): ExperimentSlotRecord? = experiments.nextSlot(runId)?.toRecord()

    /**
     * `ALREADY_DONE` es «la plaza ya tenía sesión»: la consulta lleva `AND sessionId IS NULL` y **no
     * reasigna**, porque lo que se leyó se leyó y moverla correría el contrapeso. Lo simétrico —una
     * misma sesión cumpliendo dos plazas, y contando en los dos brazos— lo impide el índice único de
     * `sessionId`, y eso **no** devuelve 0: falla, y el fallo sube.
     */
    override suspend fun linkSession(
        slotId: String,
        sessionId: String,
    ): ExperimentWriteOutcome = ExperimentWriteOutcome.ofChangedRows(experiments.linkSession(slotId, sessionId))

    /** Tal cual: los dos filtros de la reserva están en la consulta, con su motivo (docs/06 §1). */
    override suspend fun reservedSegmentIds(): List<String> = experiments.reservedSegmentIds()

    /**
     * `ALREADY_DONE` es «ya estaba cerrado», y entonces la fecha del cierre **no se mueve**: es la del
     * cierre de verdad. Refechar un experimento para añadirle sesiones sería decidir dónde para
     * mirando los datos, que es lo que el preregistro existe para impedir (docs/08 §2).
     */
    override suspend fun finish(
        runId: String,
        endedAt: Instant,
    ): ExperimentWriteOutcome = ExperimentWriteOutcome.ofChangedRows(experiments.finish(runId, endedAt))

    /**
     * La única que reescribe, y por eso su `ALREADY_DONE` significa **que el experimento no existe** y
     * no «ya estaba así»; el motivo, en el KDoc de la clase. Escribir dos veces la misma conclusión
     * devuelve `APPLIED` las dos: la fila existía y la sentencia la alcanzó.
     */
    override suspend fun setConclusion(
        runId: String,
        text: String,
    ): ExperimentWriteOutcome = ExperimentWriteOutcome.ofChangedRows(experiments.setConclusion(runId, text))
}

/**
 * La predicción es un objeto aquí y **cuatro columnas** con prefijo `pred_` allí (`@Embedded`), como
 * la configuración congelada de una sesión: por eso este traductor no la desarma ni la vuelve a armar,
 * lo hace Room. Si alguna vez se guardara además en prosa, esto sería el sitio donde las dos
 * versiones empezarían a poder contradecirse.
 */
internal fun ExperimentRunRecord.toEntity() = ExperimentRunEntity(
    id = id,
    templateId = templateId,
    name = name,
    hypothesis = hypothesis,
    design = design,
    arms = arms,
    plannedSessionsPerArm = plannedSessionsPerArm,
    textAssignmentSeed = textAssignmentSeed,
    genre = genre,
    targetWpm = targetWpm,
    chunkWordsPerFixation = chunkWordsPerFixation,
    deviceModel = deviceModel,
    appVersionCode = appVersionCode,
    startedAt = startedAt,
    endedAt = endedAt,
    conclusion = conclusion,
    prediction = prediction,
)

internal fun ExperimentRunEntity.toRecord() = ExperimentRunRecord(
    id = id,
    templateId = templateId,
    name = name,
    hypothesis = hypothesis,
    prediction = prediction,
    design = design,
    arms = arms,
    plannedSessionsPerArm = plannedSessionsPerArm,
    textAssignmentSeed = textAssignmentSeed,
    genre = genre,
    targetWpm = targetWpm,
    chunkWordsPerFixation = chunkWordsPerFixation,
    deviceModel = deviceModel,
    appVersionCode = appVersionCode,
    startedAt = startedAt,
    endedAt = endedAt,
    conclusion = conclusion,
)

internal fun ExperimentSlotRecord.toEntity() = ExperimentSlotEntity(
    id = id,
    runId = runId,
    sessionIndex = sessionIndex,
    arm = arm,
    textId = textId,
    segmentId = segmentId,
    sessionId = sessionId,
)

internal fun ExperimentSlotEntity.toRecord() = ExperimentSlotRecord(
    id = id,
    runId = runId,
    sessionIndex = sessionIndex,
    arm = arm,
    textId = textId,
    segmentId = segmentId,
    sessionId = sessionId,
)
