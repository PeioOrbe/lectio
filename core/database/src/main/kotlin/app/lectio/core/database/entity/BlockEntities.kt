package app.lectio.core.database.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import app.lectio.core.model.BlockKind
import app.lectio.core.model.InteractionType
import app.lectio.core.model.ReadingMode

/**
 * Un bloque de una sesión (docs/03 §2.4), con su propia velocidad, modo y resultado. En la fase
 * 1 una sesión libre tiene un bloque por cada WPM que se usó: cambiar la velocidad abre bloque
 * nuevo, así cada uno tiene un solo [nominalWpm] (hueco G1).
 *
 * Añadido de la fase 1 (hueco G13): [startWordIndex] y [endWordIndex], el tramo de texto que
 * cubrió el bloque. Dicen qué pasaje se leyó a qué velocidad y permiten retomar una sesión
 * interrumpida donde se quedó (docs/10 §103d).
 */
@Entity(
    tableName = "session_block",
    foreignKeys = [
        ForeignKey(SessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("sessionId")],
)
data class SessionBlockEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val orderIndex: Int,
    val kind: BlockKind,
    val mode: ReadingMode,
    val nominalWpm: Int,
    val achievedWpm: Double,
    val wordsPresented: Int,
    /** Ítems = palabras en RSVP, grupos en modo agrupado; aquí también pausas y trozos de palabra. */
    val itemsPresented: Int,
    val activeMillis: Long,
    val backtrackCount: Int,
    /** Sobre instantes absolutos, no duraciones (docs/02 §2.3): la media del error absoluto. */
    val timingErrorMeanNanos: Long,
    /** p95 de |instante real − instante nominal|. */
    val timingJitterP95Nanos: Long,
    val comprehension: Double?,
    val comprehensionCorrected: Double?,
    val accuracy: Double?,
    /** Primera palabra del texto que cubrió el bloque (índice de palabra, no de token). */
    val startWordIndex: Int,
    /** Última palabra a la que llegó el bloque. */
    val endWordIndex: Int,
)

/**
 * Muestreo del timing real (docs/03 §2.4). No se guarda una fila por palabra: 1 de cada N
 * (`timingSampleRate`, 20 por defecto) más el 100 % de los ítems cuyo instante real se desvió del
 * nominal más de un fotograma. Se poda a los 6 meses (docs/10 §29b).
 */
@Entity(
    tableName = "presentation_sample",
    foreignKeys = [
        ForeignKey(SessionBlockEntity::class, ["id"], ["blockId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("blockId")],
)
data class PresentationSampleEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val blockId: String,
    val itemIndex: Int,
    val wordIndex: Int,
    val itemChars: Int,
    val itemWords: Int,
    val nominalDurationNanos: Long,
    /** -1 si no se conoce: la aparición la cortó un salto. */
    val actualDurationNanos: Long,
    /** Instante nominal sin cuantizar, desde el inicio del tramo. */
    val nominalOnsetNanos: Long,
    /** Instante real, desde el inicio del bloque y sin pausas. */
    val onsetOffsetNanos: Long,
    /** Qué letra se ancló, para auditar el algoritmo; null si la unidad se centró. */
    val orpIndex: Int?,
    /** El ancla se desplazó porque la palabra no cabía (docs/04 §3.2). */
    val anchorRelaxed: Boolean,
)

/**
 * Lo que hizo el lector (docs/03 §2.4). Los retrocesos son el dato caro de este proyecto: se
 * registran con el índice de palabra exacto para saber qué pasaje se releyó.
 */
@Entity(
    tableName = "interaction_event",
    foreignKeys = [
        ForeignKey(SessionBlockEntity::class, ["id"], ["blockId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("blockId")],
)
data class InteractionEventEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val blockId: String,
    val atOffsetNanos: Long,
    val type: InteractionType,
    val wordIndex: Int,
    /** P. ej. el WPM resultante. */
    val valueAfter: Int?,
)
