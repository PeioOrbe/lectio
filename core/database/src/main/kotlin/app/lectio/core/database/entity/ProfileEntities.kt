package app.lectio.core.database.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.time.Instant

/**
 * Un nivel de los nueve (docs/03 §2.8, docs/07 §6). Nace en la v6 (fase 5) **con sus nueve filas**:
 * la migración las escribe sobre una base que ya existía y `LectioDatabase.seed` sobre una nueva,
 * el 1 desbloqueado en ese instante y los demás cerrados. No se insertan después: un nivel que no
 * tuviera fila sería un nivel del que no se sabe nada, y los nueve existen desde el primer día.
 */
@Entity(tableName = "level_progress")
data class LevelProgressEntity(
    /** 1..9. */
    @PrimaryKey val levelId: Int,
    /** null = todavía cerrado. */
    val unlockedAt: Instant?,
    val completedAt: Instant?,
    val sessionsCompleted: Int,
    val bestComprehension: Double?,
    val bestSustainableWpm: Int?,
)

/**
 * El perfil (docs/03 §2.8). Nace en la v6 (fase 5) con la fila `"local"`, que es el `profileId` que
 * todas las sesiones llevan desde la v1 (hueco G7): la migración la crea con los totales calculados
 * de las sesiones que ya había, y `LectioDatabase.seed` con todo a cero en una base nueva.
 *
 * Los totales son desnormalizados a propósito, como los agregados de `session`: el inicio los lee
 * cada vez que se abre la app. Quien cierra una sesión los tiene que mantener.
 */
@Entity(tableName = "user_profile")
data class UserProfileEntity(
    @PrimaryKey val id: String,
    /** En la migración, cuándo empezó la primera sesión; sin sesiones, el instante de la migración. */
    val createdAt: Instant,
    val displayName: String?,
    /** Medido en lectura convencional, en la sesión de línea base (docs/10 §83b); null hasta entonces. */
    val baselineWpm: Int?,
    val baselineComprehension: Double?,
    val baselineMeasuredAt: Instant?,
    val currentLevel: Int,
    /**
     * El mayor WPM real de una sesión con comprensión medida y dentro del análisis, redondeado; 0 si
     * no hay ninguna. Un WPM sin su comprensión no es un resultado (CLAUDE.md, regla 2).
     */
    val maxWpmEverRecorded: Int,
    /** La mejor comprensión bruta de esas mismas sesiones; null si no hay ninguna. */
    val bestComprehension: Double?,
    /** Sesiones cerradas, completas o no, salvo las de lectura en páginas, que no son entrenamiento (G578). */
    val totalSessions: Int,
    val totalActiveMillis: Long,
    val totalWordsProcessed: Long,
    /**
     * -1 = no se preguntó (`UserProfileRecord.WORDS_PER_FIXATION_NOT_ASKED`): así nace la fila, en
     * la migración y en `seed`. Lo que el usuario tenía está en `UserSettings.wordsPerFixation`, y
     * un 1 aquí sería el valor por defecto de hoy y no un hecho (docs/03 §4).
     */
    val preferredWordsPerFixation: Int,
    /**
     * Sesiones seguidas con la fatiga visual por encima de 7 (docs/10 §137). Es de la persona, no
     * del bucket, por eso está aquí y no en `adaptive_state`. Nace a 0 en la migración y en `seed`,
     * y ese 0 es un hecho, no un centinela: antes de la v6 no había informes de fatiga.
     */
    val fatigueStreak: Int,
)
