package app.lectio.core.database.entity

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.TextGenre
import java.time.Instant

/**
 * Una sesión (docs/03 §2.3). El principio rector del esquema: poder responder, dos años después,
 * a "¿cómo estaba configurada exactamente aquella sesión?". Por eso lleva su configuración
 * congelada en [config] y no una referencia a los ajustes actuales.
 *
 * Añadido de la fase 1 (hueco G5): [powerSaveActive]. Del auditor de datos (19-09-2026):
 * [textGenre] y [textDifficultyScore], congelados al empezar porque el texto puede cambiar
 * después, y [nominalMillis], el peso de [nominalWpm] al retomar.
 */
/*
 * El índice de `segmentId` (v3) es la guarda de los trozos: `TextDao.hasReadSegments` y
 * `deleteSegmentsOf` filtran por él con una subconsulta y son lo único que impide destruir los
 * trozos a los que apuntan las sesiones. Sin índice, cada borrado y cada troceado recorrían la
 * tabla de sesiones entera.
 */
@Entity(
    tableName = "session",
    indices = [Index("startedAt"), Index("mode"), Index("textId"), Index("segmentId"), Index("plannedBy")],
)
data class SessionEntity(
    @PrimaryKey val id: String,
    /** "local" hasta que exista el perfil, en la fase 5 (hueco G7). */
    val profileId: String,
    val startedAt: Instant,
    val endedAt: Instant?,
    val mode: ReadingMode,
    /** null en drills puros. */
    val textId: String?,
    val segmentId: String?,
    val levelId: Int?,
    val plannedBy: SessionOrigin,
    val experimentRunId: String?,
    val experimentArm: String?,
    /** El género del texto al empezar la sesión: el de `text` puede corregirse después. */
    val textGenre: TextGenre,
    /**
     * La dificultad del texto al empezar (docs/04 §5.3), medida con el léxico del texto
     * (`text.lexiconId`).
     *
     * **Sin decidir** (auditoría del modelo de datos, 20-09-2026): no se congela con qué fórmula se
     * midió. `text.difficultyFormulaId` describe la última medida del texto, no esta copia, y
     * [scoreFormulaId] es la de la comprensión y el WPM efectivo, no la de la dificultad. Para
     * analizar sesiones mandan los valores congelados de aquí y no los de `text` (docs/03 §6), así
     * que en cuanto exista `DIFFICULTY_2` el histórico de sesiones mezclará dos fórmulas en esta
     * columna, que es justo lo que `ImportProvenance` quiere evitar. Las dos salidas son congelar el
     * identificador aquí (columna nueva con su migración, su centinela y su test, como pide la regla
     * 6 de CLAUDE.md) o deducir la fórmula de la fecha de la sesión; es una decisión, no un arreglo,
     * y está sin responder (docs/10 §180c).
     */
    val textDifficultyScore: Double,

    // --- resultados agregados (desnormalizados a propósito: el dashboard los lee mil veces) ---
    /** Palabras distintas que llegaron a verse: releer cuesta tiempo, no suma palabras (hueco G1). */
    val wordsPresented: Int,
    val charsPresented: Int,
    /** Métrica estable entre lenguas (docs/04 §7.3). */
    val syllablesPresented: Int,
    /** Sin contar pausas. */
    val activeMillis: Long,
    /** El que se pidió: palabras entre tiempo nominal, sobre todos los bloques (hueco G1). */
    val nominalWpm: Int,
    /** Tiempo nominal de todo lo mostrado: el peso con que [nominalWpm] sigue en la media al retomar. */
    val nominalMillis: Long,
    /** Palabras / tiempo activo real. */
    val achievedWpm: Double,
    /** 0..1 bruta; null = sin medir (CLAUDE.md, regla 2). */
    val comprehension: Double?,
    /** Corregida por azar (docs/04 §7). */
    val comprehensionCorrected: Double?,
    val effectiveWpm: Double?,
    /** Qué fórmula se usó: permite recalcular el histórico. "NONE" sin comprensión medida. */
    val scoreFormulaId: String,
    val retentionImmediate: Double?,
    /** Veces que se usó ←: proxy de regresión. */
    val backtrackCount: Int,
    val pauseCount: Int,
    val speedAdjustCount: Int,
    val completed: Boolean,
    /** false si el jitter de algún bloque superó el umbral. */
    val timingValid: Boolean,
    /** Texto importado de calidad dudosa (docs/05 §7). */
    val extractionQualityLow: Boolean,
    /** El ahorro de batería estaba activo al empezar: limita el refresco (docs/10 §106d, hueco G5). */
    val powerSaveActive: Boolean,
    /**
     * Derivado: timing inválido, extracción mala, respuestas sospechosas, abandono o ahorro de
     * batería activo.
     */
    val excludedFromAnalysis: Boolean,
    val timingJitterP95Nanos: Long,
    val displayRefreshHz: Float,
    /** Los experimentos entre dispositivos no son comparables. */
    val deviceModel: String,
    val appVersionCode: Int,

    // --- configuración congelada ---
    @Embedded(prefix = "cfg_") val config: SessionConfigSnapshot,
)
