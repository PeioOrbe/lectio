package app.lectio.core.model

import java.time.Instant

/*
 * Una sesión y sus bloques, segmentos, muestras y eventos, en Kotlin puro (docs/03 §2.3 y §2.4).
 * Son el espejo de las entidades de `:core:database`; `:data:sessions` traduce entre los dos. Los
 * campos significan lo mismo que en las entidades, que es donde está la documentación larga.
 */

data class SessionRecord(
    val id: String,
    val profileId: String,
    val startedAt: Instant,
    val endedAt: Instant?,
    val mode: ReadingMode,
    val textId: String?,
    val segmentId: String?,
    val levelId: Int?,
    val plannedBy: SessionOrigin,
    val experimentRunId: String?,
    val experimentArm: String?,
    val wordsPresented: Int,
    val charsPresented: Int,
    val syllablesPresented: Int,
    val activeMillis: Long,
    val nominalWpm: Int,
    val achievedWpm: Double,
    /** null = sin medir: es lo que se muestra (CLAUDE.md, regla 2). */
    val comprehension: Double?,
    val comprehensionCorrected: Double?,
    val effectiveWpm: Double?,
    val scoreFormulaId: String,
    val retentionImmediate: Double?,
    val backtrackCount: Int,
    val pauseCount: Int,
    val speedAdjustCount: Int,
    val completed: Boolean,
    val timingValid: Boolean,
    val extractionQualityLow: Boolean,
    val powerSaveActive: Boolean,
    val excludedFromAnalysis: Boolean,
    val timingJitterP95Nanos: Long,
    val displayRefreshHz: Float,
    val deviceModel: String,
    val appVersionCode: Int,
    val config: SessionConfigSnapshot,
) {
    /** Sin cerrar: ni terminada ni abandonada. Es la que se puede retomar (docs/10 §103). */
    val isOpen: Boolean get() = endedAt == null
}

data class BlockRecord(
    val id: String,
    val sessionId: String,
    val orderIndex: Int,
    val kind: BlockKind,
    val mode: ReadingMode,
    /** Palabras entre tiempo nominal de todo lo mostrado: con varios segmentos, la media ponderada. */
    val nominalWpm: Int,
    val achievedWpm: Double,
    val wordsPresented: Int,
    val itemsPresented: Int,
    val activeMillis: Long,
    val backtrackCount: Int,
    val timingErrorMeanNanos: Long,
    val timingJitterP95Nanos: Long,
    val comprehension: Double?,
    val comprehensionCorrected: Double?,
    val accuracy: Double?,
    val startWordIndex: Int,
    val endWordIndex: Int,
)

/** Un tramo de un bloque a una velocidad (G1 revisado): cambiar el WPM abre otro. */
data class BlockSegmentRecord(
    val blockId: String,
    val segmentIndex: Int,
    val nominalWpm: Int,
    /** Ítem del texto con el que empezó. */
    val startItem: Int,
    val activeMillis: Long,
    val timingErrorMeanNanos: Long,
    val timingJitterP95Nanos: Long,
)

data class PresentationSampleRecord(
    val blockId: String,
    val segmentIndex: Int,
    val itemIndex: Int,
    val wordIndex: Int,
    val itemChars: Int,
    val itemWords: Int,
    val nominalDurationNanos: Long,
    val actualDurationNanos: Long,
    /** Desde el inicio del segmento. */
    val nominalOnsetNanos: Long,
    val onsetOffsetNanos: Long,
    val orpIndex: Int?,
    /** La estrategia con que se ancló este ítem; con A/B, la de su frase. null si se centró. */
    val orpStrategyId: String?,
    val anchorRelaxed: Boolean,
)

data class InteractionRecord(
    val blockId: String,
    val segmentIndex: Int,
    /** Desde el inicio del segmento. */
    val atOffsetNanos: Long,
    val type: InteractionType,
    val wordIndex: Int,
    /** WPM resultante en SPEED_UP/DOWN; palabra de destino en BACK, FORWARD y RESTART; null en pausa y reanudación. */
    val valueAfter: Int?,
)
