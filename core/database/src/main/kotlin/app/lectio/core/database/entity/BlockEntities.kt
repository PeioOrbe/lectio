package app.lectio.core.database.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import app.lectio.core.model.BlockKind
import app.lectio.core.model.InteractionType
import app.lectio.core.model.ReadingMode
import java.time.Instant

/**
 * Un bloque de una sesión (docs/03 §2.4), con su propio modo y resultado. Es la unidad del plan
 * (docs/02 §2.2, docs/07 §7.1); cambiar la velocidad no abre otro bloque sino un segmento dentro
 * de él ([BlockSegmentEntity], G1 revisado). [nominalWpm] es entonces palabras entre tiempo
 * nominal de todo lo mostrado: la media ponderada de sus segmentos.
 *
 * Añadido de la fase 1 (hueco G13): [startWordIndex] y [endWordIndex], el tramo de texto que
 * cubrió el bloque. Dicen qué pasaje se leyó y permiten retomar una sesión interrumpida donde se
 * quedó (docs/10 §103d). Del auditor de datos (19-09-2026): [charsPresented] y
 * [syllablesPresented], [startedAt] y [endedAt], [nominalMillis], y el timing por bloque que
 * docs/02 §2.3 pide y el agregado de sesión no conserva: [timingValid], [timingErrorSignedNanos]
 * y [timingEventCount].
 *
 * Desde la v7 es un **fragmento** de un paso (docs/fase-6-diseno.md §1): lo leído en un paso de
 * `session_step` entre dos puntos de guardado (G17), con el paso en [stepIndex]. El texto, el trozo y
 * la configuración son los de su paso: el fragmento no los repite.
 */
@Entity(
    tableName = "session_block",
    foreignKeys = [
        ForeignKey(SessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("sessionId"), Index("sessionId", "stepIndex")],
)
data class SessionBlockEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val orderIndex: Int,
    val kind: BlockKind,
    val mode: ReadingMode,
    /** Reloj de pared: cuándo empezó el bloque y cuándo se cerró. */
    val startedAt: Instant,
    val endedAt: Instant,
    val nominalWpm: Int,
    val achievedWpm: Double,
    val wordsPresented: Int,
    /** De las palabras distintas del bloque (docs/04 §7.3). */
    val charsPresented: Int,
    val syllablesPresented: Int,
    /** Ítems = palabras en RSVP, grupos en modo agrupado; aquí también pausas y trozos de palabra. */
    val itemsPresented: Int,
    val activeMillis: Long,
    /** Tiempo nominal de todo lo mostrado, repeticiones incluidas: lo que respalda [nominalWpm]. */
    val nominalMillis: Long,
    val backtrackCount: Int,
    /** Sobre instantes absolutos, no duraciones (docs/02 §2.3): la media del error absoluto. */
    val timingErrorMeanNanos: Long,
    /** p95 de |instante real − instante nominal|, sobre todos los segmentos. */
    val timingJitterP95Nanos: Long,
    /** El jitter p95 no pasó de 1,5 fotogramas (docs/02 §2.3, punto 4). */
    val timingValid: Boolean,
    /** Media de real − nominal, con signo: un sesgo constante que el absoluto esconde. */
    val timingErrorSignedNanos: Long,
    /** Apariciones medidas: todas menos la primera de cada tramo. */
    val timingEventCount: Int,
    /**
     * El periodo de fotograma **medido** mientras se presentaba (la mediana de los intervalos entre
     * fotogramas, sin los que cruzan una pausa), para compararlo con el declarado de la sesión: si el
     * refresco real no era el que se creía, todos los milisegundos están mal en la misma proporción y
     * [timingValid] no lo ve, porque compara instantes contra una línea temporal cuantizada con ese
     * mismo periodo. null = no se midió: las filas anteriores a la v7, el modo 1 sin marcapasos —que no
     * presenta nada— y lo que no dio bastantes intervalos. **No entra en [timingValid]**: es su propia
     * marca, y no cambia la validez de nada que ya esté guardado.
     */
    val framePeriodNanos: Long?,
    val comprehension: Double?,
    val comprehensionCorrected: Double?,
    val accuracy: Double?,
    /** Primera palabra del texto que cubrió el bloque (índice de palabra, no de token). */
    val startWordIndex: Int,
    /** Última palabra a la que llegó el bloque. */
    val endWordIndex: Int,
    /**
     * El paso de `session_step` del que es fragmento (v7). 0 en las filas anteriores, y no es un
     * centinela: hasta la v7 toda sesión tenía un solo paso, el que la migración escribe como 0.
     */
    val stepIndex: Int,
)

/**
 * Un segmento de un bloque: un tramo a una velocidad (G1 revisado). Cada cambio de WPM abre uno
 * nuevo desde el ítem en curso; los instantes de sus muestras y eventos son relativos a su
 * comienzo, y el bloque agrega el jitter de todos.
 */
@Entity(
    tableName = "block_segment",
    primaryKeys = ["blockId", "segmentIndex"],
    foreignKeys = [
        ForeignKey(SessionBlockEntity::class, ["id"], ["blockId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("blockId")],
)
data class BlockSegmentEntity(
    val blockId: String,
    val segmentIndex: Int,
    val nominalWpm: Int,
    /** Ítem del texto con el que empezó. */
    val startItem: Int,
    /** Palabras distintas cuyo ítem inicial se mostró en el segmento. */
    val wordsPresented: Int,
    val activeMillis: Long,
    /** Tiempo nominal de lo mostrado en el segmento: el peso de [nominalWpm] en la media del bloque. */
    val nominalMillis: Long,
    val timingErrorMeanNanos: Long,
    val timingJitterP95Nanos: Long,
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
    val segmentIndex: Int,
    /** Desde el inicio del segmento. */
    val atOffsetNanos: Long,
    val type: InteractionType,
    val wordIndex: Int,
    /** WPM resultante en SPEED_UP/DOWN; palabra de destino en BACK, FORWARD y RESTART; null en pausa y reanudación. */
    val valueAfter: Int?,
)
