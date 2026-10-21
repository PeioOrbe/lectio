package app.lectio.domain.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.engine.strength.SessionRecords
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/*
 * Los puertos de lo que queda de una sesión de fuerza (fase 12, capa E, G824): su registro, sus clips, el panel, el
 * peso corporal y el color de los discos. Los implementa `:data:strength`. Los del enlace con el PC (los clips y el
 * borrado de su grabación) están en `StrengthPcLink`, y el borrado de la de la tableta en `RecordingFiles`.
 */

/**
 * Lo que queda de las sesiones (`strength.db`, sin cambio de esquema): lo leen el registro y el panel, y lo escriben,
 * puntualmente, los clips y el borrado del vídeo (`TidyDefinitiveSessions`).
 *
 * **Cada emisión de un flujo sale de una sola lectura** (una consulta en una transacción): `SessionRecords` exige que
 * las reps sean de sus series, y dos flujos combinados —las series por un lado y las reps por otro— podrían juntar las
 * series nuevas con las reps viejas tras sustituirlas (`replaceSets`). Los flujos se vuelven a emitir solos cuando
 * cambia lo que leen: así el registro enseña la corrección de una serie en cuanto se guarda.
 */
interface StrengthHistory {
    /** Las sesiones que empezaron en [from] o después, con sus series y sus reps, de la más vieja a la más nueva. */
    fun observeSince(from: Instant): Flow<List<SessionRecords>>

    /** Una sesión con sus series, sus reps y sus dudas, para su registro; null si no está. */
    fun observeSession(sessionId: String): Flow<SessionDetail?>

    /** Todas las sesiones, de la más nueva a la más vieja: la lista entera, para llegar al registro de cualquiera. */
    fun observeAll(): Flow<List<StrengthSessionRecord>>

    /** El clip de la serie [setId]: su nombre en el PC y su SHA-256, los que dio el corte. */
    suspend fun setClip(
        setId: String,
        name: String,
        sha256: String,
    )

    /**
     * La grabación de la tableta ya no está: `videoDeletedAt`. `videoFileName` se queda, como el nombre de lo que hubo.
     */
    suspend fun markVideoDeleted(
        sessionId: String,
        at: Instant,
    )

    /** Las sesiones `DEFINITIVE` con la grabación sin borrar (`videoDeletedAt` nulo), con sus series y sus reps. */
    suspend fun definitiveWithVideo(): List<SessionRecords>
}

/** Una sesión con lo suyo y con sus dudas, que es lo que necesita su registro (`SessionLog`). */
data class SessionDetail(
    val records: SessionRecords,
    val doubts: List<StrengthDoubtRecord>,
)

/**
 * El peso corporal apuntado a mano (`body_weight`): observarlo y apuntar uno nuevo, que nunca reescribe uno anterior.
 * Lo implementa la misma clase que [BodyWeightSource]: un solo lector de `body_weight`.
 */
interface BodyWeightLog {
    /** Todos, del más nuevo al más viejo. */
    fun observe(): Flow<List<BodyWeightRecord>>

    suspend fun record(entry: BodyWeightRecord)
}

/**
 * El color medio del recuadro central del encuadre de la cámara frontal, ahora: lo que «Leer el color» guarda como el
 * de un disco (`DiscSpec.colorArgb`). null si la cámara no da imagen. Solo mientras la pantalla de los discos lo pide.
 */
fun interface ColorSampler {
    suspend fun sample(): Int?
}
