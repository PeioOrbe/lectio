package app.lectio.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import java.time.Instant

/**
 * Lo que el lector dijo al terminar una sesión (docs/03 §2.6, docs/07 §7.3). Nace en la v6 (fase 5):
 * el controlador adaptativo la lee como variable de control (docs/04 §6.4), y sin ella una fatiga
 * visual alta tres sesiones seguidas no se vería en ninguna parte.
 *
 * Una por sesión: la clave es `sessionId`, que no es clave ajena, como en el resto de tablas que
 * apuntan a `session`.
 *
 * La sesión corta pregunta solo dos escalas, la visual y la mental (docs/07 §7.2, docs/10 §135d);
 * las otras dos quedan a null, que es «no se preguntó». Con los deslizadores vacíos hasta que se
 * tocan (docs/10 §136b) no hay ningún número honesto que escribir ahí, por el mismo criterio que
 * deja [subvocalization] a null fuera del RSVP. Se decidió mientras la tabla nace vacía: pasar una
 * columna de NOT NULL a nula con filas encima obliga a recrear la tabla en otra versión.
 */
@Entity(tableName = "fatigue_report")
data class FatigueReportEntity(
    @PrimaryKey val sessionId: String,
    /** 0..10; los deslizadores empiezan vacíos y hay que tocarlos (docs/10 §136b). */
    val visualFatigue: Int,
    val mentalFatigue: Int,
    /** 0..10; null = no se preguntó (sesión corta, docs/07 §7.2). */
    val perceivedDifficulty: Int?,
    /** 0..10; null = no se preguntó (sesión corta, docs/07 §7.2). */
    val concentration: Int?,
    /**
     * 0..10, en las familias palabra a palabra y grupos (docs/01 §2.8, docs/10 §135d; docs/09 G67,
     * G128); null en las demás, «no se preguntó».
     */
    val subvocalization: Int?,
    val note: String?,
    val recordedAt: Instant,
    /** Si se rellena tres horas después, el dato vale menos. */
    val secondsSinceSessionEnd: Long,
)

/**
 * El estado del controlador adaptativo en un bucket (docs/03 §2.7): lo que sobrevive entre
 * sesiones. Nace en la v6 (fase 5).
 *
 * La clave es el bucket entero, perfil × familia de modo × familia de género (docs/10 §92b), y no
 * el modo y el género de docs/03 §2.7: con diez modos y diez géneros casi ningún bucket llegaría a
 * las 8 observaciones que pide la curva (docs/04 §6.3). Frente a docs/03 §2.7, además:
 * [sustainableWpmError] es el «±» de docs/07 §7.4; [lastComprehension] es **bruta**, porque los
 * umbrales se comparan en bruta (docs/10 §175a); y [sessionsSinceProbe] sustituye a `lastProbeAt`,
 * porque el sondeo es «una de cada cinco sesiones» (docs/04 §6.5), un contador y no una fecha.
 *
 * Lleva el **prior** desde el que se ajusta la curva ([priorAsymptote], [priorW50] y
 * [priorSlope]): el motor reajusta desde él en cada actualización, sobre las últimas *K*
 * observaciones, y sin él el estado no es reproducible, porque el prior de un bucket con línea
 * base no es el de la configuración (docs/04 §6.2). Se completó en la v6 antes de publicarla, así
 * que no hay v7 ni centinela: la tabla nace vacía.
 *
 * La racha de sesiones con la fatiga visual por encima de 7 (docs/10 §137) **no** está aquí a
 * propósito: la fatiga se declara por sesión y es una sola serie sin bucket, así que la racha es de
 * la persona y va en `user_profile.fatigueStreak`. Guardada por bucket sería un hecho global
 * replicado en dieciséis filas que nadie mantiene coherentes. [fatigueCap] sí es del bucket: el
 * tope se aplica a un objetivo que lo es.
 */
@Entity(tableName = "adaptive_state", primaryKeys = ["profileId", "modeFamily", "genreFamily"])
data class AdaptiveStateEntity(
    val profileId: String,
    val modeFamily: ModeFamily,
    val genreFamily: GenreFamily,

    // --- el prior desde el que se ajusta la curva en cada actualización (docs/04 §6.2) ---
    val priorAsymptote: Double,
    val priorW50: Double,
    val priorSlope: Double,

    // --- la curva psicométrica ajustada, comprensión ≈ f(wpm) (docs/04 §6.2) ---
    val w50: Double,
    val slope: Double,
    val asymptote: Double,
    /** 0..1, sube con el número de observaciones. */
    val fitConfidence: Double,
    val observationCount: Int,

    val currentTargetWpm: Int,
    /** Máximo WPM con comprensión predicha ≥ objetivo. */
    val sustainableWpm: Int,
    val sustainableWpmError: Int,
    val plateauDetected: Boolean,
    val plateauWpm: Int?,
    /** Bruta, de la última sesión válida del bucket; la lee `fallbackAdjust` (docs/04 §6.3). */
    val lastComprehension: Double?,
    val consecutiveHighComprehension: Int,
    val consecutiveLowComprehension: Int,
    val sessionsSinceProbe: Int,
    /** Tope impuesto por fatiga alta reiterada (docs/04 §6.4); null sin tope. */
    val fatigueCap: Int?,
    val updatedAt: Instant,
)

/**
 * Un ajuste del controlador, una fila por sesión y bucket: el registro que hace reconstruible cada
 * decisión y del que sale la serie de la velocidad sostenible (docs/03 §6, primera fila). Nace en la
 * v6 (fase 5).
 *
 * Es lo que docs/03 §6 llama «serie temporal desde `Session`», pero guardada y no recalculada: el
 * controlador cambia de fórmula con las fases, y sin esta tabla la serie de hace seis meses saldría
 * con la fórmula de hoy. El índice sobre el bucket y la fecha es el de esa consulta.
 *
 * «Una fila por sesión y bucket» lo garantiza el índice único sobre los cuatro, no solo el KDoc:
 * la clave es un id nuevo en cada llamada y no protegería de nada. Si el controlador vuelve a
 * cerrar la misma sesión —la app muere entre guardar y volver, el caso que `FatigueDao.save`
 * contempla—, la segunda inserción falla en vez de duplicar un punto de la serie y encadenar dos
 * `targetBefore → targetAfter` que no ocurrieron. Ese índice empieza por `sessionId`, así que
 * sirve también para buscar por sesión y no hace falta otro.
 */
@Entity(
    tableName = "adaptive_update",
    indices = [
        Index(value = ["sessionId", "profileId", "modeFamily", "genreFamily"], unique = true),
        Index("profileId", "modeFamily", "genreFamily", "recordedAt"),
    ],
)
data class AdaptiveUpdateEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val profileId: String,
    val modeFamily: ModeFamily,
    val genreFamily: GenreFamily,

    // --- lo observado en la sesión; nulo cuando no aportó observación (sin comprensión medida) ---
    /**
     * En el eje de su familia de modo, que va en la fila (docs/03 §6): el WPM **nominal** de la
     * sesión en `WORD_BY_WORD`, `CHUNKED` y `PACED_PAGE`, y el **real** (`achievedWpm`) en
     * `FREE_PAGE`, donde nadie impone ritmo y el nominal es 0. La regla entera está en
     * `AdaptiveUpdateRecord.observedWpm`.
     */
    val observedWpm: Double?,
    val observedComprehensionRaw: Double?,
    val observedComprehensionCorrected: Double?,
    val observationWeight: Double,

    // --- la decisión ---
    /** Por qué se movió el objetivo: el nombre del enum del motor, como `scoreFormulaId` guarda un id. */
    val reason: String,
    val targetBefore: Int,
    val targetAfter: Int,
    val sustainableWpm: Int?,
    val sustainableWpmError: Int?,
    val fitConfidence: Double,
    val observationCount: Int,
    /** Si mandó la curva o todavía las reglas de docs/04 §6.3. */
    val curveActive: Boolean,
    val plateauDetected: Boolean,
    val probeNext: Boolean,
    /** A qué WPM va el sondeo que [probeNext] anuncia (docs/04 §6.5); null si no toca. La sesión siguiente lo lee. */
    val probeWpm: Int?,
    /**
     * Consejos de fatiga (docs/04 §6.4), nombres de enum separados por coma y `""` si ninguno, como
     * `text.cleanersDisabled`: un nombre de enum no lleva comas y una lista corta no necesita JSON.
     */
    val fatigueAdvice: String,
    /** Lo propuesto contra la meseta (docs/04 §6.5), en la misma forma que [fatigueAdvice]. */
    val plateauAdvice: String,
    val recordedAt: Instant,
)
