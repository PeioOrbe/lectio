package app.lectio.core.database.entity

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthConfigSnapshot
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthUploadState
import java.time.Instant

/*
 * Las cinco tablas de `strength.db` v1 (fase 12, docs/03 §7): el espejo en Room de los registros de
 * `StrengthRecords.kt`, con los mismos campos, los mismos nombres, los mismos tipos y los mismos nulos. **Lo que
 * significa cada campo está escrito una vez, en su registro**; aquí solo lo que es de la tabla —claves, índices y
 * su porqué—, para que dos descripciones de lo mismo no se separen (G309). Los traductores de un lado a otro son
 * los de `:data:strength`, los únicos del proyecto (G718).
 *
 * Los enums se guardan por su nombre, como todos (G433): un valor nuevo va al final y ninguno se renombra. Los
 * instantes de pared, en milisegundos (`Converters`). Los `…Micros`, tal cual: son tiempo del vídeo en
 * microsegundos —instantes desde su primer fotograma, PTS − PTS₀ (G719), o lo que dura—, no horas, y ninguna
 * consulta los mezcla con las de pared.
 *
 * Ninguna tabla de aquí nombra una de `lectio.db` (docs/09 G701): ni un texto, ni una sesión de lectura, ni un
 * trozo.
 */

/**
 * Una sesión de fuerza, de «Grabar» a «Parar» (`StrengthSessionRecord`, docs/07 §11).
 *
 * Lleva su configuración congelada **embebida tal cual**, con el prefijo `cfg_`, como `session` lleva la suya:
 * sin una segunda clase que copie [StrengthConfigSnapshot] campo a campo, que es como se separan dos copias sin
 * que nadie lo note (G309). Un ajuste nuevo del congelado es una columna nueva, y con ella su migración (regla
 * 3). El inventario de discos ocupa una sola columna, `cfg_discs`, con la lista en JSON (`StrengthConverters`).
 *
 * El índice de [startedAt] es el de sus dos lecturas en orden: la lista de sesiones y la exportación.
 *
 * **Lo que no está, a propósito** (G713): los descansos, el tempo, cuántas reps fueron completas y el tonelaje.
 * Se derivan de las series y de las reps; guardarlos sería guardar dos veces lo mismo.
 */
@Entity(tableName = "strength_session", indices = [Index("startedAt")])
data class StrengthSessionEntity(
    @PrimaryKey val id: String,
    val startedAt: Instant,
    val endedAt: Instant?,
    val endReason: StrengthEndReason?,
    val recordedDurationMicros: Long?,
    val linkMode: StrengthLinkMode,
    val liveGapCount: Int,
    val registryState: StrengthRegistryState,
    val definitiveAt: Instant?,
    val analyzerId: String?,
    val analyzerThresholdsHash: String?,
    val unreliable: Boolean,
    val uploadState: StrengthUploadState,
    val uploadAttempts: Int,
    val uploadLastError: String?,
    val uploadLastAttemptAt: Instant?,
    val videoFileName: String?,
    val videoDeletedAt: Instant?,
    val deviceModel: String,
    val appVersionCode: Int,
    @Embedded(prefix = "cfg_") val config: StrengthConfigSnapshot,
)

/**
 * Una serie (`StrengthSetRecord`, docs/04 §9). Cuelga de su sesión con `CASCADE`: una serie no significa nada
 * sin ella.
 *
 * **La pasada que da el registro la sustituye entera** —las series de la sesión con sus reps—, en una transacción
 * (`StrengthDao.replaceSets`, G714). Por eso nada de lo que el usuario contestó cuelga de aquí: las dudas nombran
 * su serie sin clave ajena ([StrengthDoubtEntity]).
 *
 * **Un solo índice, y único**, sobre (`sessionId`, `orderIndex`): hace verdad que una sesión no tiene dos series en
 * el mismo puesto —una sustitución que lo intente falla entera y deja las que había—, y como empieza por la sesión
 * sirve también a la clave ajena y a `StrengthDao.setsOf`, ya en su orden. Uno sobre [sessionId] a secas sería el
 * mismo prefijo pagando escrituras, como en `retention_probe` y `adaptive_update`.
 */
@Entity(
    tableName = "strength_set",
    foreignKeys = [
        ForeignKey(
            entity = StrengthSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["sessionId", "orderIndex"], unique = true)],
)
data class StrengthSetEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val orderIndex: Int,
    val exercise: StrengthExercise?,
    val exerciseOrigin: FieldOrigin,
    val exerciseConfidence: Double?,
    val startMicros: Long,
    val endMicros: Long,
    val detectedRepCount: Int,
    val repCount: Int,
    val repCountOrigin: FieldOrigin,
    val repCountConfidence: Double?,
    val loadKg: Double?,
    val loadOrigin: LoadOrigin,
    val detectedLoadKg: Double?,
    val loadConfidence: Double?,
    val discsRead: String?,
    val clipName: String?,
    val clipSha256: String?,
)

/**
 * Una rep (`StrengthRepRecord`, docs/04 §9): sus tres instantes del vídeo y lo que el plano frontal deja medir,
 * null cuando no.
 *
 * La clave es (`setId`, `repIndex`), y cuelga de su serie con `CASCADE`: sustituir las series se lleva sus reps
 * sin una consulta más. **Sin índice propio**: la clave primaria empieza por `setId`, y sirve igual a la clave
 * ajena y a `StrengthDao.repsOf`, como en `drill_trial` y `book_quiz_item`.
 */
@Entity(
    tableName = "strength_rep",
    primaryKeys = ["setId", "repIndex"],
    foreignKeys = [
        ForeignKey(
            entity = StrengthSetEntity::class,
            parentColumns = ["id"],
            childColumns = ["setId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class StrengthRepEntity(
    val setId: String,
    val repIndex: Int,
    val startMicros: Long,
    val turnMicros: Long,
    val endMicros: Long,
    val confidence: Double,
    val bottomReached: Boolean?,
    val topReached: Boolean?,
    val meanConcentricVelocityCmPerS: Double?,
    val rangeOfMotionCm: Double?,
)

/**
 * Una pregunta sobre una serie (`StrengthDoubtRecord`): la que hizo el detector en un descanso o al terminar, o la
 * que abrió el usuario. **Toda intervención del usuario deja su fila**, también confirmar lo que se le enseñó
 * (G714): es la materia del criterio de la fase (encargo §5).
 *
 * Cuelga de su **sesión** con `CASCADE`; el índice de [sessionId] es el de esa clave y el de
 * `StrengthDao.doubtsOf`.
 *
 * [setId] y [reaskOf] **no son claves ajenas, a propósito** (G714):
 * - La pasada que da el registro sustituye las series (`StrengthDao.replaceSets`). Con una clave ajena a la serie,
 *   `CASCADE` se llevaría lo que el usuario contestó, `SET NULL` borraría a qué serie se preguntó y `RESTRICT`
 *   impediría la sustitución. Sin ella, la duda se queda con el id de una serie que puede ya no existir, y se
 *   vuelve a casar con la nueva por [setStartMicros].
 * - [reaskOf] nombra otra duda de la misma sesión, y las dos viven y mueren con ella: una clave ajena no protegería
 *   nada que la de la sesión no proteja ya, y obligaría a restaurarlas en orden, porque `IGNORE` no se salta una
 *   clave ajena rota, la hace fallar.
 */
@Entity(
    tableName = "strength_doubt",
    foreignKeys = [
        ForeignKey(
            entity = StrengthSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("sessionId")],
)
data class StrengthDoubtEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val setId: String?,
    val setStartMicros: Long,
    val kind: DoubtKind,
    val raisedBy: DoubtRaisedBy,
    val moment: DoubtMoment,
    val confidence: Double?,
    val detected: String?,
    val answer: String?,
    val outcome: DoubtOutcome,
    val askedAt: Instant?,
    val answeredAt: Instant?,
    val reaskOf: String?,
)

/**
 * El peso corporal, apuntado a mano (`BodyWeightRecord`, encargo §2). No cuelga de ninguna sesión: vale para las
 * que empiezan a menos de `bodyWeightValidityDays` de él, antes o después (G716), así que se busca por fecha, y de
 * ahí el índice de [recordedAt].
 */
@Entity(tableName = "body_weight", indices = [Index("recordedAt")])
data class BodyWeightEntity(
    @PrimaryKey val id: String,
    val recordedAt: Instant,
    val kg: Double,
)
