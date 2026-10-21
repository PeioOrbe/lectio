@file:UseSerializers(InstantSerializer::class)

package app.lectio.core.model

import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/*
 * La fatiga, los niveles y el perfil, en Kotlin puro (docs/03 §2.6 y §2.8). Son el espejo de las
 * entidades de `:core:database`; `:data:sessions` traduce entre los dos.
 */

/**
 * Lo que el lector dijo al terminar una sesión (docs/03 §2.6, docs/07 §7.3). No es un adorno del
 * cuestionario: es una variable de control del adaptativo (docs/04 §6.4). Una por sesión.
 *
 * La sesión corta pregunta solo la visual y la mental (docs/07 §7.2, docs/10 §135d), que son las
 * dos que lee la modulación por fatiga; las otras dos quedan a null, «no se preguntó». Con los
 * deslizadores vacíos hasta que se tocan no hay número honesto que poner ahí, como no lo hay en
 * [subvocalization] fuera de palabra a palabra y grupos.
 */
@Serializable
data class FatigueReportRecord(
    val sessionId: String,
    /** 0..10. Los deslizadores empiezan vacíos y hay que tocarlos (docs/10 §136b). */
    val visualFatigue: Int,
    val mentalFatigue: Int,
    /** 0..10; null = no se preguntó (sesión corta, docs/07 §7.2). */
    val perceivedDifficulty: Int?,
    /** 0..10; null = no se preguntó (sesión corta, docs/07 §7.2). */
    val concentration: Int?,
    /**
     * 0..10, solo en los modos de una palabra o un grupo cada vez —las familias `WORD_BY_WORD` y
     * `CHUNKED`— (docs/01 §2.8, docs/10 §135d); null en las demás, «no se preguntó». docs/03 §2.6
     * dice «solo en sesiones RSVP»: el modo 4 entra porque presenta un grupo cada vez en la misma
     * línea temporal que el RSVP (docs/09 G67).
     */
    val subvocalization: Int?,
    val note: String?,
    val recordedAt: Instant,
    /** Si se rellena tres horas después, el dato vale menos. */
    val secondsSinceSessionEnd: Long,
)

/** Un nivel de los nueve (docs/07 §6): cuándo se abrió, cuándo se superó y lo mejor que se hizo en él. */
@Serializable
data class LevelProgressRecord(
    /** 1..9. */
    val levelId: Int,
    /** null = todavía cerrado. El 1 se abre al instalar. */
    val unlockedAt: Instant?,
    val completedAt: Instant?,
    val sessionsCompleted: Int,
    val bestComprehension: Double?,
    val bestSustainableWpm: Int?,
)

/**
 * El perfil (docs/03 §2.8). Hasta la fase 5 solo existe `"local"`, el `LOCAL_PROFILE` de
 * `SessionLifecycle` (hueco G7).
 */
@Serializable
data class UserProfileRecord(
    val id: String,
    val createdAt: Instant,
    val displayName: String?,
    /** Medido en lectura convencional, en la sesión de línea base (docs/10 §83b); null hasta entonces. */
    val baselineWpm: Int?,
    val baselineComprehension: Double?,
    val baselineMeasuredAt: Instant?,
    val currentLevel: Int,
    /**
     * El mayor WPM real de una sesión **con comprensión medida** y dentro del análisis; 0 si no hay
     * ninguna. Un WPM sin su comprensión no es un resultado (CLAUDE.md, regla 2), así que una sesión
     * sin preguntas no lo sube por rápida que fuera.
     */
    val maxWpmEverRecorded: Int,
    /** La mejor comprensión de esas mismas sesiones; null si no hay ninguna. */
    val bestComprehension: Double?,
    /**
     * Sesiones cerradas que entrenan, completas o no: todas menos las del lector cómodo
     * ([ReadingMode.COMFORT], G578), que se cierran sin sumar a ninguno de los tres totales
     * (`SessionLifecycle.addsToTotals`). Por eso, con lecturas en páginas, no cuenta todas las sesiones
     * cerradas de `sessions.csv`.
     */
    val totalSessions: Int,
    /** El tiempo activo de esas mismas sesiones; el leído en páginas no suma (G578). */
    val totalActiveMillis: Long,
    /** Las palabras presentadas en esas mismas sesiones; las leídas en páginas no suman (G578). */
    val totalWordsProcessed: Long,
    /**
     * La palanca que el adaptativo mueve contra una meseta (docs/04 §6.5, punto 2). Nace con
     * [WORDS_PER_FIXATION_NOT_ASKED]: la fila no sabe lo que el usuario tenía, que está en
     * `UserSettings.wordsPerFixation`, y quien la lea por primera vez para el controlador la
     * rellena desde ahí.
     */
    val preferredWordsPerFixation: Int,
    /**
     * Sesiones seguidas con la fatiga visual por encima de 7 (docs/10 §137, docs/04 §6.4). Es de la
     * persona y no del bucket —la fatiga se declara por sesión, sin modo ni género—, así que vive
     * aquí y no en `AdaptiveStateRecord`: el dominio la pone en el estado del motor antes de cada
     * actualización y la vuelve a guardar después. Nace a 0, que es un hecho y no un centinela:
     * antes de la v6 no había informes de fatiga, así que no había racha.
     */
    val fatigueStreak: Int,
) {
    companion object {
        /**
         * Centinela de [preferredWordsPerFixation] (docs/03 §4): la migración a la v6 y
         * `LectioDatabase.seed` escriben la fila sin preguntar. Sembrar el 1 por defecto de los
         * ajustes afirmaría «prefiere una palabra por fijación» de alguien que puede entrenar con
         * tres desde la fase 4, y haría retroceder la palanca sin que nadie lo decidiera.
         */
        const val WORDS_PER_FIXATION_NOT_ASKED = -1
    }
}
