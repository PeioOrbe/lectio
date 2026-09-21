package app.lectio.domain

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.engine.ingest.QualityConfig
import java.time.Clock
import java.time.Duration

/**
 * Abrir, cerrar y retomar sesiones (docs/03 §2.3, docs/10 §103): una sesión interrumpida se
 * puede retomar durante [RESUME_WINDOW]; pasado ese tiempo se cierra como incompleta y no cuenta
 * para las estadísticas. Una sesión abandonada a propósito se cierra en el momento.
 *
 * Por [finish] pasa cada cierre, y por eso es aquí donde el perfil suma sus totales (docs/03 §2.8,
 * fase 5): sesiones cerradas, completas o no, su tiempo activo y sus palabras.
 */
class SessionLifecycle(
    private val sessions: SessionRepository,
    private val profiles: ProfileRepository,
    private val clock: Clock,
    private val ids: IdSource,
) {
    /**
     * Crea una sesión sobre [material] y la guarda abierta, con los agregados a cero.
     *
     * [origin] dice **por qué** existe (docs/03 §2.3) y separa lo que cuenta de lo que no: una
     * sesión libre sirve para entrenar y para probar la app, y una de línea base o de experimento
     * entra en las series que se analizan y solo admite preguntas del corpus curado.
     *
     * [role] dice qué papel tiene para el adaptativo (docs/04 §6.5): corriente, o un sondeo por
     * encima de la velocidad sostenible. Se guarda por su nombre, que es lo que `session.role`
     * admite junto al centinela de las filas anteriores a la v6.
     *
     * [levelId] es el nivel del programa que la planificó (docs/07 §6) y va con [origin]
     * `LEVEL_PROGRAM`: una sesión del programa sin nivel contaría para los totales del perfil y
     * ningún `ofLevel` la devolvería, así que no puede nacer. Hoy ningún lector lo pasa —cablear el
     * programa en el lector es de la oleada siguiente—, y hasta entonces `level_progress` no se
     * mueve desde la app.
     */
    @Suppress("LongParameterList") // siete hechos de la sesión, cada uno con su nombre; un objeto los escondería
    suspend fun start(
        material: ReadingMaterial,
        mode: ReadingMode,
        device: DeviceContext,
        initialWpm: Int,
        origin: SessionOrigin = SessionOrigin.FREE,
        role: SessionRole = SessionRole.STANDARD,
        levelId: Int? = null,
    ): SessionRecord {
        require(origin != SessionOrigin.LEVEL_PROGRAM || levelId != null) {
            "una sesión del programa de niveles nace con su nivel (docs/07 §6)"
        }
        val session = SessionRecord(
            id = ids.newId(),
            profileId = LOCAL_PROFILE,
            startedAt = clock.instant(),
            endedAt = null,
            mode = mode,
            textId = material.text.id,
            segmentId = material.segment?.id, // el trozo que se lee; null en el texto entero (fase 1)
            levelId = levelId,
            plannedBy = origin,
            role = role.name,
            experimentRunId = null,
            experimentArm = null,
            // el texto puede cambiar de género o de dificultad después: la sesión recuerda los de ahora
            textGenre = material.text.genre,
            textDifficultyScore = material.text.difficultyScore,
            difficultyFormulaId = material.text.difficultyFormulaId,
            wordsPresented = 0,
            charsPresented = 0,
            syllablesPresented = 0,
            activeMillis = 0L,
            nominalWpm = initialWpm,
            nominalMillis = 0L,
            achievedWpm = 0.0,
            comprehension = null,
            comprehensionCorrected = null,
            effectiveWpm = null,
            scoreFormulaId = NO_SCORE,
            retentionImmediate = null,
            backtrackCount = 0,
            pauseCount = 0,
            speedAdjustCount = 0,
            completed = false,
            timingValid = true,
            extractionQualityLow = material.text.extractionQuality < LOW_EXTRACTION_QUALITY,
            powerSaveActive = device.powerSaveActive,
            excludedFromAnalysis = true, // hasta que se cierre completa y válida
            timingJitterP95Nanos = 0L,
            displayRefreshHz = device.displayRefreshHz,
            deviceModel = device.deviceModel,
            appVersionCode = device.appVersionCode,
            config = material.snapshot,
        )
        sessions.create(session)
        return session
    }

    /**
     * Cierra la sesión. [completed] es que el texto se leyó entero; si no, es abandono o interrupción.
     *
     * Suma la sesión a los totales del perfil (docs/03 §2.8), solo si estaba abierta: cerrar dos
     * veces la misma no la cuenta dos veces. Sin fila del perfil —una base sin sembrar— falla en
     * vez de callar: los totales son lo que el inicio enseña, y un silencio aquí los dejaría a cero
     * para siempre.
     */
    suspend fun finish(
        session: SessionRecord,
        completed: Boolean,
    ): SessionRecord {
        val closed = session.copy(
            endedAt = clock.instant(),
            completed = completed,
            excludedFromAnalysis = !completed ||
                !session.timingValid ||
                session.extractionQualityLow ||
                session.powerSaveActive,
        )
        sessions.update(closed)
        if (session.isOpen) {
            val profile = profiles.get(session.profileId)
                ?: error("el perfil ${session.profileId} no tiene fila: la base no se sembró (docs/03 §2.8)")
            profiles.update(
                profile.copy(
                    totalSessions = profile.totalSessions + 1,
                    totalActiveMillis = profile.totalActiveMillis + closed.activeMillis,
                    totalWordsProcessed = profile.totalWordsProcessed + closed.wordsPresented,
                ),
            )
        }
        return closed
    }

    /**
     * Retoma una sesión abierta con el dispositivo de ahora (docs/10 §103d). Si la tasa de refresco
     * cambió, la fila de docs/03 §2.3 ya no la describe: se cierra como incompleta y devuelve null
     * para que el lector abra otra en la misma palabra, como con G12. Si no, el ahorro de batería
     * activo ahora la marca igual que la habría marcado al empezar.
     */
    suspend fun resume(
        session: SessionRecord,
        device: DeviceContext,
    ): SessionRecord? {
        if (device.displayRefreshHz != session.displayRefreshHz) {
            finish(session, completed = false)
            return null
        }
        val updated = session.copy(powerSaveActive = session.powerSaveActive || device.powerSaveActive)
        if (updated != session) sessions.update(updated)
        return updated
    }

    /**
     * La sesión que se ofrece retomar, si la hay: abierta y empezada hace menos de
     * [RESUME_WINDOW]. Las más antiguas se cierran aquí como incompletas (§103b+d).
     *
     * Una del modo 1 no se ofrece nunca, con o sin marcapasos: lo que mide es el tiempo de un tirón
     * hasta «he terminado», y ese cronómetro no se puede retomar. Si quedó abierta —la app murió a
     * media lectura—, se cierra como incompleta. Ofrecerla la abría en el lector RSVP, que guardaba
     * bloques RSVP bajo el modo de control (revisión de la fase 4).
     */
    suspend fun resumable(): SessionRecord? {
        val limit = clock.instant().minus(RESUME_WINDOW)
        sessions.openBefore(limit).forEach { finish(it, completed = false) }
        var open = sessions.latestOpenSince(limit)
        while (open != null && !open.mode.canResume) {
            finish(open, completed = false)
            open = sessions.latestOpenSince(limit)
        }
        return open
    }

    companion object {
        /** Los modos cuyo lector sabe retomar una sesión: el del RSVP, que lleva los modos 2 a 5. */
        val ReadingMode.canResume: Boolean
            get() = this == ReadingMode.RSVP ||
                this == ReadingMode.RSVP_ORP ||
                this == ReadingMode.CHUNKED ||
                this == ReadingMode.GUIDED_FIXATIONS

        /** Hasta la fase 5 no hay perfil de usuario (hueco G7). */
        const val LOCAL_PROFILE = "local"

        /** Sin comprensión medida no hay fórmula de puntuación (CLAUDE.md, regla 2). */
        const val NO_SCORE = "NONE"

        val RESUME_WINDOW: Duration = Duration.ofMinutes(30)

        /**
         * docs/05 §7: por debajo, el texto importado es de calidad dudosa. Un texto pegado vale 1.
         *
         * No es un número de aquí: es el mismo umbral con el que `ExtractionQuality` decide
         * `ExtractionQualityReport.isLow` y con el que la revisión avisa. Estaba escrito tres veces
         * —aquí, en `QualityConfig` y en la biblioteca— y bastaba recalibrar la fórmula (su KDoc dice
         * que hay que hacerlo) para que la sesión marcara una cosa y la pantalla dijera otra. El sitio
         * es `QualityConfig`, que es la data class de los parámetros de la fórmula.
         */
        val LOW_EXTRACTION_QUALITY: Double = QualityConfig.DEFAULT_LOW_THRESHOLD
    }
}
