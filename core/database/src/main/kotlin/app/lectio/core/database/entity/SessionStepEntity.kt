package app.lectio.core.database.entity

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.StepSkipReason
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import java.time.Instant

/**
 * Un paso del plan de una sesión (v7, docs/03 §2.4): el calentamiento, una
 * lectura, un ejercicio, unas preguntas. Doc. 07 lo llama «bloque»; en esta base «bloque» sigue
 * siendo el fragmento ([SessionBlockEntity]), que ahora dice de qué paso es.
 *
 * **Toda sesión tiene pasos.** La migración 6 → 7 escribe el paso 0 de cada sesión que ya había
 * copiándolo de ella; en una sesión `READING` el repositorio lo mantiene como espejo de la sesión, en
 * la misma transacción que la escribe; en las demás, los escribe el dominio al planificar, todos a la
 * vez y `PENDING`. Cada paso lleva su texto, su trozo y su configuración congelada (CLAUDE.md, regla
 * 6): nada congelado cambia a mitad de una sesión de varios pasos.
 *
 * El texto y el trozo **no son claves ajenas**, como en `session`: las guardas de `TextDao` los miran
 * también aquí, y un texto o un trozo que nombra un paso que empezó, o uno de una sesión que sigue
 * abierta, no se borra ni se vuelve a trocear (el que no empezó de una sesión cerrada no se leerá
 * nunca y no protege nada). Por eso llevan índice.
 */
@Entity(
    tableName = "session_step",
    primaryKeys = ["sessionId", "stepIndex"],
    foreignKeys = [
        ForeignKey(SessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("textId"), Index("segmentId"), Index("sessionId", "status")],
)
data class SessionStepEntity(
    val sessionId: String,
    val stepIndex: Int,

    // --- identidad y plan ---
    val kind: BlockKind,
    val mode: ReadingMode,
    val status: StepStatus,
    /** Por qué un paso `SKIPPED` no se hizo; null en los demás y en los migrados (docs/06 §7). */
    val skipReason: StepSkipReason?,
    /** Los minutos orientativos de docs/07 §7.1–7.2, en milisegundos; 0 en los pasos migrados. */
    val plannedMillis: Long,
    /** Su comprensión es la que cuenta para el nivel; en los migrados, `plannedBy = LEVEL_PROGRAM`. */
    val forLevel: Boolean,
    /** El nombre de un `SessionRole`, o `"UNKNOWN"` como la sesión de la que sale. */
    val role: String,

    // --- lectura: nulos en los pasos que no leen ---
    val textId: String?,
    val segmentId: String?,
    val textGenre: TextGenre?,
    /** La del **texto entero**, como en `session`; la del trozo que lee es [segmentDifficultyScore]. */
    val textDifficultyScore: Double?,
    /**
     * La del **trozo** que lee el paso (`text_segment.difficultyScore`), que es con la que se equiparan
     * dos lecturas: un libro no es homogéneo (docs/03 §2.1). null = no se congeló y lo que hay es la del
     * texto: los pasos migrados y el paso 0 espejo de una sesión de un texto.
     */
    val segmentDifficultyScore: Double?,
    /** La fórmula de las dos dificultades: el texto y su trozo se miden con la misma. */
    val difficultyFormulaId: String?,
    /** El WPM que fijó el plan; null en los pasos sin ritmo impuesto y en los migrados. */
    val targetWpm: Int?,

    // --- ejercicio ---
    val drillType: DrillType?,

    // --- preguntas ---
    /** El paso de lectura del que pregunta. */
    val aboutStepIndex: Int?,
    val delayBucket: DelayBucket?,
    /** Cuántas enseña. */
    val questionCount: Int?,
    /** El de la primera de [questionIds], que es la referencia: la línea base junta dos variantes. */
    val questionSetId: String?,
    /** JSON con el conversor de las opciones; vacío hasta que se preparan (docs/06 §7). */
    val questionIds: List<String>,

    // --- resultado: se escribe al terminar; en los migrados, copia de la sesión ---
    /** Reloj de pared. null mientras no ha empezado. */
    val startedAt: Instant?,
    /** Reloj de pared. En los migrados, el `endedAt` de la sesión. Cuenta para retomar (docs/10 §103). */
    val completedAt: Instant?,
    /** La lectura llegó al final; el ejercicio terminó. */
    val completed: Boolean,
    val wordsPresented: Int,
    val charsPresented: Int,
    val syllablesPresented: Int,
    val activeMillis: Long,
    val nominalMillis: Long,
    val nominalWpm: Int,
    val achievedWpm: Double,
    val backtrackCount: Int,
    val timingValid: Boolean,
    val timingJitterP95Nanos: Long,
    val extractionQualityLow: Boolean,
    val excludedFromAnalysis: Boolean,
    /**
     * El refresco declarado con que se presentó **este** paso; null si no se anotó (los migrados y los
     * que no presentan). La fila de la sesión guarda el de su primera lectura, y una pantalla de refresco
     * adaptativo puede cambiar de tasa entre dos pasos de la misma sesión.
     */
    val displayRefreshHz: Float?,
    /** El ahorro de batería estaba activo al presentar este paso (docs/10 §106d); null si no se anotó. */
    val powerSaveActive: Boolean?,
    /** 0..1 bruta; null = sin medir (CLAUDE.md, regla 2). En un paso de lectura, la de sus preguntas. */
    val comprehension: Double?,
    val comprehensionCorrected: Double?,
    val effectiveWpm: Double?,
    val scoreFormulaId: String,
    /** Aciertos de un ejercicio, 0..1. */
    val accuracy: Double?,

    // --- configuración congelada: en los pasos que no leen, copia de la de la sesión ---
    @Embedded(prefix = "cfg_") val config: SessionConfigSnapshot,

    // --- lectura de corrido (v11, fase 9): en el paso 0 de una sesión de un texto, espejo de la sesión ---
    /**
     * La lectura empezó a mitad de su trozo y llegó al final con todo visto (`SessionEntity.continuedToEnd`).
     * Las consultas del progreso del libro leen aquí `completed = 1 OR continuedToEnd = 1`. 0 en las filas
     * de la v10, que es la regla de la v10 y no un centinela.
     */
    val continuedToEnd: Boolean = false,
    /** La tanda de lectura de corrido (`SessionEntity.sittingId`); null si no se leyó encadenado. */
    val sittingId: String? = null,
)
