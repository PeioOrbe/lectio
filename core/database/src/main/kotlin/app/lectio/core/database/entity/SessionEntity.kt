package app.lectio.core.database.entity

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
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
    /**
     * El papel de la sesión para el adaptativo (docs/04 §6.5), por el nombre de `SessionRole`:
     * `STANDARD` o `PROBE`. Desde la v6; en las filas anteriores, `"UNKNOWN"`, con el mismo criterio
     * que `text.reservedFor` (v5): se podría deducir que ninguna fue sondeo, porque el sondeo no
     * existía, pero escribirlo sería afirmar algo que aquella versión no guardó. Es `String` y no el
     * enum justamente para que ese centinela quepa sin que Room falle al leer la fila.
     */
    val role: String,
    /**
     * Qué clase de sesión es (v7, docs/03 §2.4): `READING`, una lectura de un texto cuyo
     * único paso, el 0, es espejo de la sesión; o `FULL`, `SHORT` y `BASELINE`, con el plan que
     * escribe el dominio. `READING` en las filas anteriores, y no es un centinela sino un hecho: hasta
     * la v7 toda sesión leía un texto con una configuración (G12).
     */
    val planKind: SessionPlanKind,
    val experimentRunId: String?,
    val experimentArm: String?,
    /** El género del texto al empezar la sesión: el de `text` puede corregirse después. */
    val textGenre: TextGenre,
    /**
     * La dificultad del texto al empezar (docs/04 §5.3), medida con el léxico del texto
     * (`text.lexiconId`).
     *
     * Con qué fórmula se midió lo dice [difficultyFormulaId], desde la v4: se congela aquí y no se
     * deduce de `text`, que describe la última medida del texto y no esta copia. La auditoría del
     * 20-09-2026 lo dejó sin decidir y la fase 3 lo cierra antes de que las sesiones cuenten.
     */
    val textDifficultyScore: Double,
    /**
     * Con qué fórmula se midió [textDifficultyScore]. `text.difficultyFormulaId` describe la última
     * medida **del texto**, no esta copia, y para analizar sesiones mandan los valores congelados
     * (docs/03 §6): sin esta columna, en cuanto exista `DIFFICULTY_2` el histórico mezclaría dos
     * fórmulas en la misma columna, que es justo lo que la procedencia quiere evitar. Centinela
     * `"DIFFICULTY_1"` en las filas anteriores a la v4: es la única fórmula que ha existido.
     */
    val difficultyFormulaId: String,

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
    /**
     * **Muerta desde la v7**: nadie la escribe, y todas las filas la tienen a null. La retención vive en
     * su paso (`session_step` con `delayBucket = MIN_10`) y en sus respuestas. Se conserva porque
     * quitarla obligaría a recrear `session` con sus claves ajenas colgando, que es justo lo que la
     * migración 6 → 7 evita.
     */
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
     * Derivado, al cerrar (`SessionLifecycle.isExcludedFromAnalysis`, docs/03 §2.3): timing inválido, extracción
     * mala, abandono, ahorro de batería activo, una lectura en páginas (modo COMFORT, G577) o una lectura medida de
     * un trozo del que ya se habían leído palabras en páginas antes de empezarla (G676). Las respuestas sospechosas
     * de docs/03 §2.3 siguen sin implementar.
     */
    val excludedFromAnalysis: Boolean,
    val timingJitterP95Nanos: Long,
    val displayRefreshHz: Float,
    /** Los experimentos entre dispositivos no son comparables. */
    val deviceModel: String,
    val appVersionCode: Int,

    // --- configuración congelada ---
    @Embedded(prefix = "cfg_") val config: SessionConfigSnapshot,

    // --- lectura de corrido (v11, fase 9) ---
    /**
     * Una continuación —empezó a mitad de su trozo, siguiendo otra lectura— que llegó al final con
     * todas las palabras vistas: deja el trozo leído sin ser [completed], que sigue diciendo «vio el
     * trozo entero en esta sesión» (G18). Las dos son excluyentes. 0 en las filas de la v10, y no es un
     * centinela: la regla de la v10 no dejaba que ninguna continuación terminara un trozo.
     */
    val continuedToEnd: Boolean = false,
    /**
     * La tanda de lectura de corrido de la que forma parte la sesión: el mismo valor en todas las
     * sesiones de trozo que abrió una tanda. null = no la abrió una tanda (una sesión retomada al
     * empezarla conserva el suyo), también en las filas de la v10, donde es el hecho («no hubo tanda»)
     * y no un valor por defecto. Sin índice: se cuenta
     * en memoria (`TransferSchedule`).
     */
    val sittingId: String? = null,
)
