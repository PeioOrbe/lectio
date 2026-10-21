package app.lectio.data.strength

import app.lectio.core.database.dao.StrengthDao
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.domain.strength.FilePassWrite
import app.lectio.domain.strength.StrengthLiveStore
import java.time.Instant

/**
 * Lo que la sesión en vivo escribe en `strength.db` (fase 12, capa D, G816; docs/03 §7): el analizador en cuanto llega;
 * cada serie al cerrarse, con sus reps y sus dudas en una transacción (`StrengthDao.closeSet`); las respuestas, fila a
 * fila; el final —las dudas que ya nadie va a contestar, «poco fiable», el registro definitivo—; y, desde la capa C,
 * la pasada del fichero entera en una transacción (`StrengthDao.applyFilePass`). Con los traductores
 * de `StrengthMappers`, que son los únicos (G775).
 *
 * **De la sesión, escrituras puntuales**, como [RoomStrengthSessions]: la subida escribe la misma fila a la vez, así
 * que aquí solo se tocan sus columnas —el analizador, `unreliable`, el registro— y nunca la fila entera. El analizador,
 * en los tres sitios del directo, solo si la sesión no tiene ninguno: el primero que llegó (L2-9, G779); la pasada del
 * fichero pone el suyo aunque hubiera otro, porque es el de las series que deja.
 *
 * **De una serie, también**: una respuesta escribe solo lo que puede cambiar ([updateSet], L1-1), porque sus clips los
 * escribe a la vez la pasada de las definitivas, y la serie que trae la respuesta es la copia en memoria de la sesión
 * en vivo, que nació sin clip.
 *
 * Una escritura sobre una fila que no está no cambia nada y no lanza, como el `UPDATE` que la hace. Una inserción que
 * choca, sí: **ABORT**, y en [closeSet] con ella la serie entera, que no deja nada a medias.
 */
@Suppress("TooManyFunctions") // implementa StrengthLiveStore entero: un repositorio por agregado
class RoomStrengthLiveStore(private val dao: StrengthDao) : StrengthLiveStore {
    override suspend fun closeSet(
        set: StrengthSetRecord,
        reps: List<StrengthRepRecord>,
        doubts: List<StrengthDoubtRecord>,
        analyzerId: String,
        analyzerThresholdsHash: String,
    ) = dao.closeSet(
        set = set.toEntity(),
        reps = reps.map { it.toEntity() },
        doubts = doubts.map { it.toEntity() },
        analyzerId = analyzerId,
        analyzerThresholdsHash = analyzerThresholdsHash,
    )

    override suspend fun setAnalyzerIfNone(
        sessionId: String,
        analyzerId: String,
        analyzerThresholdsHash: String,
    ) {
        dao.setAnalyzerIfNone(sessionId, analyzerId, analyzerThresholdsHash)
    }

    /**
     * Las nueve columnas que una respuesta puede cambiar (`StrengthDao.answerSet`), y ninguna más: ni el clip, ni los
     * instantes, ni lo que detectó el PC de las reps, ni las confianzas, aunque [set] los traiga distintos.
     */
    override suspend fun updateSet(set: StrengthSetRecord) {
        dao.answerSet(
            id = set.id,
            exercise = set.exercise,
            exerciseOrigin = set.exerciseOrigin,
            repCount = set.repCount,
            repCountOrigin = set.repCountOrigin,
            loadKg = set.loadKg,
            loadOrigin = set.loadOrigin,
            detectedLoadKg = set.detectedLoadKg,
            loadConfidence = set.loadConfidence,
            discsRead = set.discsRead,
        )
    }

    /**
     * Una respuesta y su tramo arrastrado (capa C2a), cada una como [updateSet] y **todas en una transacción**
     * (`StrengthDao.answerSets`).
     */
    override suspend fun updateSets(sets: List<StrengthSetRecord>) {
        dao.answerSets(sets.map { it.toEntity() })
    }

    /** **ABORT**: una duda con ese id ya escrita se queda, y esto lanza. */
    override suspend fun insertDoubt(doubt: StrengthDoubtRecord) = dao.insertDoubt(doubt.toEntity())

    override suspend fun updateDoubt(doubt: StrengthDoubtRecord) {
        dao.updateDoubt(doubt.toEntity())
    }

    override suspend fun setsOf(sessionId: String): List<StrengthSetRecord> =
        dao.setsOf(sessionId).map { it.toRecord() }

    override suspend fun repsOf(setId: String): List<StrengthRepRecord> = dao.repsOf(setId).map { it.toRecord() }

    /** Por el inicio de su serie y luego por id: un orden estable, no el de preguntar, que es de `:domain`. */
    override suspend fun pendingDoubts(sessionId: String): List<StrengthDoubtRecord> =
        dao.pendingDoubtsOf(sessionId).map { it.toRecord() }

    /** Todas, en el orden en que se enseñaron, y delante las que todavía no se enseñaron (`StrengthDao.doubtsOf`). */
    override suspend fun doubtsOf(sessionId: String): List<StrengthDoubtRecord> =
        dao.doubtsOf(sessionId).map { it.toRecord() }

    override suspend fun closePendingDoubts(sessionId: String): Int = dao.closePendingDoubts(sessionId)

    /** De la sesión más antigua a la más reciente, como `openSessions`. */
    override suspend fun sessionsWithPendingDoubts(): List<String> = dao.sessionsWithPendingDoubts()

    override suspend fun setUnreliable(sessionId: String) {
        dao.setUnreliable(sessionId)
    }

    override suspend fun markDefinitive(
        sessionId: String,
        at: Instant,
        analyzerId: String,
        analyzerThresholdsHash: String,
    ) {
        dao.markDefinitive(sessionId, at, analyzerId, analyzerThresholdsHash)
    }

    /** La pasada del fichero en una transacción (`StrengthDao.applyFilePass`): entera o nada. */
    override suspend fun applyFilePass(pass: FilePassWrite) = dao.applyFilePass(
        sessionId = pass.sessionId,
        sets = pass.sets.map { it.toEntity() },
        reps = pass.reps.map { it.toEntity() },
        supersededDoubtIds = pass.supersededDoubtIds,
        newDoubts = pass.newDoubts.map { it.toEntity() },
        analyzerId = pass.analyzerId,
        analyzerThresholdsHash = pass.analyzerThresholdsHash,
        unreliable = pass.unreliable,
        definitiveAt = pass.definitiveAt,
    )
}
