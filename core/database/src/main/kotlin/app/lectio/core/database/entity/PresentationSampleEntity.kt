package app.lectio.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.Instant

/**
 * Muestreo del timing real (docs/03 §2.4). No se guarda una fila por palabra: 1 de cada N
 * (`timingSampleRate`, 20 por defecto) más el 100 % de los ítems cuyo instante real se desvió del
 * nominal más de un fotograma. Se poda a los 6 meses (docs/10 §29b).
 *
 * Vive en `timing.db` ([app.lectio.core.database.TimingDatabase]) y no en `lectio.db`: es el
 * volumen del respaldo y no es irreemplazable, y Auto Backup excluye ficheros, no tablas
 * (docs/03 §5.1). Por eso [blockId] no es una clave ajena (el bloque está en la otra base) y la
 * fila lleva su propia fecha, [recordedAt], para podarse sin cruzar bases.
 */
@Entity(
    tableName = "presentation_sample",
    indices = [Index("blockId")],
)
data class PresentationSampleEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    /** El `session_block.id` de `lectio.db`. Sin clave ajena: borrar el bloque no borra la muestra. */
    val blockId: String,
    /** El `endedAt` del bloque: la fecha por la que se poda. */
    val recordedAt: Instant,
    /** Segmento (velocidad) al que pertenece; los instantes son relativos a su comienzo. */
    val segmentIndex: Int,
    val itemIndex: Int,
    val wordIndex: Int,
    val itemChars: Int,
    val itemWords: Int,
    val nominalDurationNanos: Long,
    /** null si no se midió: la aparición la cortó un salto o seguía en pantalla al cerrar. */
    val actualDurationNanos: Long?,
    /** Instante nominal sin cuantizar, desde el inicio del segmento. */
    val nominalOnsetNanos: Long,
    /** Instante real, desde el inicio del segmento y sin pausas. */
    val onsetOffsetNanos: Long,
    /** Qué letra se ancló, para auditar el algoritmo; null si la unidad se centró. */
    val orpIndex: Int?,
    /** Con qué estrategia (docs/04 §3.1); con A/B, la de la frase. null si se centró. */
    val orpStrategyId: String?,
    /** El ancla se desplazó porque la palabra no cabía (docs/04 §3.2). */
    val anchorRelaxed: Boolean,
)
