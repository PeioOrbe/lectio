package app.lectio.domain

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextRecord
import app.lectio.engine.ingest.QualityConfig
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * Abrir, cerrar y retomar sesiones (docs/03 §2.3, docs/10 §103): una sesión interrumpida se
 * puede retomar durante [RESUME_WINDOW]; pasado ese tiempo se cierra como incompleta y no cuenta
 * para las estadísticas. Una sesión abandonada a propósito se cierra en el momento.
 *
 * Por [finish] pasa cada cierre, y por eso es aquí donde el perfil suma sus totales (docs/03 §2.8,
 * fase 5): sesiones cerradas, completas o no, su tiempo activo y sus palabras, en la misma
 * transacción que cierra la sesión ([SessionRepository.close]). **Menos las del lector cómodo**
 * ([ReadingMode.COMFORT], G578): leer en páginas no es entrenar, y lo decide [finish] y no la base.
 *
 * Desde la fase 6 también las sesiones con plan (`FULL`, `SHORT`): las abre [StartTrainingSession] con
 * todos sus pasos, y se cierran por aquí igual —al terminar ([FinishTrainingSession]), al abandonarlas
 * ([AbandonTrainingSession]) o al caducar ([closeExpired])—, con su fila sacada de sus pasos
 * ([closedWithSteps]).
 *
 * Una sesión abierta con **otra versión de la app** tampoco se retoma, aunque esté dentro de la ventana
 * ([closeExpired], 07-10-2026): su `appVersionCode` es el de cuando se abrió, y ni sus pasos ni sus
 * fragmentos guardan el suyo (docs/02 §7.2, docs/03 §2.3), así que lo leído al retomarla con el código nuevo
 * contaría como del viejo.
 *
 * @param installedVersionCode el `versionCode` de la app que corre ahora: el mismo que `deviceContext` da
 *   a cada sesión que se abre, y no puede cambiar sin matar el proceso, que es lo que hace Android al
 *   actualizarla.
 */
class SessionLifecycle(
    private val sessions: SessionRepository,
    private val clock: Clock,
    private val ids: IdSource,
    private val installedVersionCode: Int,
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
     * ningún `ofLevel` la devolvería, así que no puede nacer. Lo pasa el lector cuando la sesión
     * viene de «Entrenar» (`PlanProgramSession`, capa E de la fase 5).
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
        val session = SessionOpening(
            mode = mode,
            text = material.text,
            // el trozo que se lee; null en el texto entero (fase 1)
            segmentId = material.segment?.id,
            config = material.snapshot,
            initialWpm = initialWpm,
            origin = origin,
            role = role,
            levelId = levelId,
        ).record(ids.newId(), clock.instant(), device)
        sessions.create(session)
        // La dificultad del trozo es lo que la sesión no guarda y su paso 0 sí (docs/03 §2.4): con ella
        // se equiparan dos lecturas en «Comparación de modos» (docs/07 §8.2). Se congela aquí, en el
        // espejo recién escrito, y las escrituras siguientes de la sesión la conservan por `previous`
        // ([SessionStepRecord.mirrorOf]). Va en una segunda escritura y no en la transacción de `create`:
        // si el proceso muere entre las dos, el paso 0 se queda con null, que dice «no se congeló» y no
        // falsea nada. En el texto entero (fase 1) no hay trozo y se queda nula.
        material.segment?.let { segment ->
            sessions.updateStep(
                SessionStepRecord.mirrorOf(session).copy(segmentDifficultyScore = segment.difficultyScore),
            )
        }
        return session
    }

    /**
     * Cierra la sesión. [completed] es que el texto se leyó entero; si no, es abandono o interrupción.
     * En una sesión con plan es que ningún paso quedó abandonado ([abandonedIn]), y la fila que se
     * guarda sale de sus pasos, leídos aquí ([closedWithSteps]): hasta el cierre, la fila de una sesión
     * con plan no sabe nada de lo que hicieron.
     *
     * En una sesión con plan lo deciden además sus pasos: si ninguno quedó abandonado, es completa
     * aunque quien cierra diga que no. Pasa cuando caduca ([resumable]) o se abandona con todo hecho
     * —se respondió la retención y la app se cerró antes de [FinishTrainingSession]—: sin esto quedaba
     * incompleta y fuera del análisis sin que quien entrena dejara nada a medias (revisión de la tarea D1a).
     *
     * Suma la sesión a los totales del perfil (docs/03 §2.8), solo si la base la tenía abierta:
     * cerrar dos veces la misma no la cuenta dos veces. El cierre y la suma van juntos o no van
     * ([SessionRepository.close]), y la suma se hace en la base, sin reescribir el perfil que se
     * leyó: este cierre corre fuera del cerrojo del barrido del adaptativo, que escribe la misma
     * fila. Sin fila del perfil —una base sin sembrar— falla en vez de callar: los totales son lo
     * que el inicio enseña, y un silencio aquí los dejaría a cero para siempre.
     *
     * **Una sesión del lector cómodo no suma** ([addsToTotals], G578): «Volumen» y el perfil dicen tiempo
     * **entrenado** y palabras **procesadas** entrenando, y leer en páginas no es entrenar. Lo decide este
     * cierre, junto a la regla que la deja fuera del análisis ([withExclusion]), y no la consulta que suma:
     * con la regla en dos sitios, el día que una cambiara la otra no se enteraría.
     *
     * [continuedToEnd] es el cierre de una **continuación** que llegó al final (fase 9): una sesión que
     * empezó en la palabra N > 0 de su trozo, siguiendo otra lectura —la de «Seguir leyendo» otro día,
     * la de G12 o la de un cambio de refresco (G18)—, y que vio todas las palabras desde ahí. Hereda
     * como vistas las de antes sin contarlas, así que no puede ser [completed], que sigue significando
     * «vio el trozo entero en esta sesión»: las dos a la vez se rechazan. Deja leído el trozo para el
     * progreso del libro (`SessionRecord.finishedChunk`) y nada más: queda fuera del análisis, porque
     * no se completó ([withExclusion]), y no puede medir comprensión inmediata, que preguntaría por
     * palabras leídas otro día. Solo lo tiene una sesión de un texto: un paso de una sesión con plan
     * nunca continúa otra lectura, y en ella se rechaza en vez de perderse.
     */
    suspend fun finish(
        session: SessionRecord,
        completed: Boolean,
        continuedToEnd: Boolean = false,
    ): SessionRecord {
        require(!(completed && continuedToEnd)) {
            "una continuación no es completa: completed y continuedToEnd se excluyen"
        }
        require(!continuedToEnd || session.planKind == SessionPlanKind.READING) {
            "una sesión ${session.planKind} no continúa otra lectura: continuedToEnd es de una sesión de un texto"
        }
        val now = clock.instant()
        val closed = if (session.planKind == SessionPlanKind.READING) {
            val ended = session.copy(endedAt = now, completed = completed, continuedToEnd = continuedToEnd)
            // la sexta causa (G676) se deduce de su espejo, que es su lectura
            sessions.closedWithPagesReadBefore<SessionRecord>(
                readings = listOf(SessionStepRecord.mirrorOf(ended)),
                excluded = { it.excludedFromAnalysis },
            ) { pages -> ended.withExclusion(readInPagesBefore = pages) }
        } else {
            val steps = sessions.stepsOf(session.id)
            val done = completed || abandonedIn(steps).isEmpty()
            // la sexta causa (G676), de cualquiera de sus lecturas, como la mala extracción de sus textos
            sessions.closedWithPagesReadBefore<SessionRecord>(
                readings = steps,
                excluded = { it.excludedFromAnalysis },
            ) { pages -> session.closedWithSteps(steps, now, done, readInPagesBefore = pages) }
        }
        sessions.close(closed, addToTotals = closed.addsToTotals)
        return closed
    }

    /**
     * Retoma una sesión abierta con el dispositivo de ahora (docs/10 §103d). Si la tasa de refresco
     * cambió, la fila de docs/03 §2.3 ya no la describe: se cierra como incompleta y devuelve null
     * para que el lector abra otra en la misma palabra, como con G12. Si no, el ahorro de batería
     * activo ahora la marca igual que la habría marcado al empezar.
     *
     * La versión de la app no se mira aquí: una sesión de otra versión no llega, porque quien retoma la
     * lee después de [closeExpired], que ya la ha cerrado, y se trata como una caducada.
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
     * Cierra como incompletas, por [finish], todas las sesiones abiertas sin actividad guardada desde
     * hace más de [RESUME_WINDOW]: su comienzo, el cierre de un fragmento o el final de un paso, no solo
     * `startedAt` (docs/10 §103 b+d, precisado al abrir la fase 6). Las demás no se tocan.
     *
     * Es la mitad de [resumable] que no depende de qué se ofrece, sacada para que la llame también
     * quien retoma sin pasar por el inicio —una pantalla restaurada encima de él, un paso de una sesión
     * con plan—, **antes** de leer la sesión: pasados los 30 minutos, una sesión no se retoma por ningún
     * camino. Con plan, [finish] la cierra completa si ningún paso quedó abandonado (regla D1a).
     *
     * Cierra igual, y por los mismos caminos, las abiertas con otra versión de la app que la instalada
     * ([installedVersionCode]), tengan la actividad que tengan (07-10-2026). Actualizar mata el proceso, así
     * que la sesión que se dejó a medias solo se puede retomar desde una pantalla nueva o restaurada, y todas
     * pasan por aquí antes de leerla: lo que lean después es otra sesión, con la versión de ahora. Retomarla
     * dejaría los pasos y los fragmentos que se leyeran con el código nuevo bajo el `appVersionCode` de la
     * fila, que es el de cuando se abrió (docs/02 §7.2).
     */
    suspend fun closeExpired() {
        sessions.openBefore(clock.instant().minus(RESUME_WINDOW)).forEach { finish(it, completed = false) }
        sessions.openWithOtherVersion(installedVersionCode).forEach { finish(it, completed = false) }
    }

    /**
     * La sesión que se ofrece retomar, si la hay: abierta y con actividad guardada hace menos de
     * [RESUME_WINDOW] —su comienzo, el cierre de un fragmento o el final de un paso, no solo
     * `startedAt` (docs/10 §103, precisado al abrir la fase 6)—. Las que llevan más sin actividad se
     * cierran aquí como incompletas (§103b+d) con [closeExpired], que pasa por [finish] y cierra con
     * ellas su paso 0; y con ellas, las que se abrieron con otra versión de la app.
     *
     * Una del modo 1 no se ofrece nunca, con o sin marcapasos: lo que mide es el tiempo de un tirón
     * hasta «he terminado», y ese cronómetro no se puede retomar. Si quedó abierta —la app murió a
     * media lectura—, se cierra como incompleta. Ofrecerla la abría en el lector RSVP, que guardaba
     * bloques RSVP bajo el modo de control (revisión de la fase 4).
     *
     * Una sesión con plan sí se ofrece, sea cual sea su modo —el de la sesión es `ADAPTIVE`, y cada paso
     * lleva el suyo—: se retoma por su primer paso pendiente ([NextStep], docs/02 §4 y docs/10 §103).
     */
    suspend fun resumable(): SessionRecord? {
        closeExpired()
        val limit = clock.instant().minus(RESUME_WINDOW)
        var open = sessions.latestOpenSince(limit)
        while (open != null && !open.canResume) {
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

        /**
         * Si la sesión se puede retomar: una de un texto, si su modo lo admite ([ReadingMode.canResume]);
         * una con plan, siempre, porque sigue por su primer paso pendiente y no por su modo.
         */
        val SessionRecord.canResume: Boolean
            get() = planKind != SessionPlanKind.READING || mode.canResume

        /**
         * Si al cerrarla se suma a los totales del perfil (docs/03 §2.8): todas menos las del lector cómodo
         * ([ReadingMode.COMFORT], G578), que no son entrenamiento. Una sesión con plan tiene el modo
         * `ADAPTIVE` y suma siempre; ningún plan programa un paso en páginas.
         */
        val SessionRecord.addsToTotals: Boolean
            get() = mode != ReadingMode.COMFORT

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

/**
 * Lo que dice de sí una sesión que empieza (docs/03 §2.3): la lee [SessionLifecycle.start] de un
 * material y [StartTrainingSession] del paso del nivel de un plan, y las dos nacen igual —abiertas, con
 * los agregados a cero y fuera del análisis hasta que se cierren completas y válidas—.
 *
 * [origin] dice **por qué** existe y separa lo que cuenta de lo que no. [role] es su papel para el
 * adaptativo (docs/04 §6.5), por su nombre. [levelId] es el nivel del programa que la planificó y va
 * con [origin] `LEVEL_PROGRAM`: una sesión del programa sin nivel contaría para los totales del perfil y
 * ningún `ofLevel` la devolvería, así que no puede nacer.
 *
 * [text] da el género, la dificultad con su fórmula y la calidad de la extracción que la fila congela.
 * Una sesión de un texto ([SessionPlanKind.READING]) lo nombra, con su trozo [segmentId]; una **con
 * plan** no nombra texto ni trozo —los nombran sus pasos— y [segmentId] tiene que ser null: su fila
 * nombraría uno de los varios que leen sus pasos, y las guardas de la biblioteca, que miran las filas de
 * sesión además de los pasos, protegerían para siempre un texto del que no se leyó nada (revisión de la
 * tarea D1a).
 */
internal data class SessionOpening(
    val mode: ReadingMode,
    val text: TextRecord,
    val segmentId: String?,
    val config: SessionConfigSnapshot,
    val initialWpm: Int,
    val origin: SessionOrigin,
    val role: SessionRole,
    val levelId: Int?,
    val planKind: SessionPlanKind = SessionPlanKind.READING,
    /**
     * El experimento y el brazo que la sesión mide, **solo** en una sesión de una plaza (fase 8). Las
     * columnas están desde la v1 y hasta ahora nadie las escribía. Van juntas o no van: una sesión con
     * experimento y sin brazo no dice qué condición midió, y `ClaimExperimentSlot` comprueba las dos
     * antes de atar la plaza.
     */
    val experimentRunId: String? = null,
    val experimentArm: String? = null,
) {
    init {
        require(origin != SessionOrigin.LEVEL_PROGRAM || levelId != null) {
            "una sesión del programa de niveles nace con su nivel (docs/07 §6)"
        }
        require(planKind == SessionPlanKind.READING || segmentId == null) {
            "la fila de una sesión con plan no nombra trozo: lo nombran sus pasos"
        }
    }

    /** La fila, abierta en [startedAt], con el dispositivo de ahora. */
    fun record(
        id: String,
        startedAt: Instant,
        device: DeviceContext,
    ): SessionRecord = SessionRecord(
        id = id,
        profileId = SessionLifecycle.LOCAL_PROFILE,
        startedAt = startedAt,
        endedAt = null,
        mode = mode,
        textId = text.id.takeIf { planKind == SessionPlanKind.READING },
        segmentId = segmentId,
        levelId = levelId,
        plannedBy = origin,
        role = role.name,
        experimentRunId = experimentRunId,
        experimentArm = experimentArm,
        // el texto puede cambiar de género o de dificultad después: la sesión recuerda los de ahora
        textGenre = text.genre,
        textDifficultyScore = text.difficultyScore,
        difficultyFormulaId = text.difficultyFormulaId,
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
        scoreFormulaId = SessionLifecycle.NO_SCORE,
        retentionImmediate = null,
        backtrackCount = 0,
        pauseCount = 0,
        speedAdjustCount = 0,
        completed = false,
        timingValid = true,
        extractionQualityLow = text.extractionQuality < SessionLifecycle.LOW_EXTRACTION_QUALITY,
        powerSaveActive = device.powerSaveActive,
        excludedFromAnalysis = true, // hasta que se cierre completa y válida
        timingJitterP95Nanos = 0L,
        displayRefreshHz = device.displayRefreshHz,
        deviceModel = device.deviceModel,
        appVersionCode = device.appVersionCode,
        config = config,
        planKind = planKind,
    )
}

/**
 * La sesión cerrada con su exclusión del análisis, por [isExcludedFromAnalysis]: la misma regla que cada
 * paso de lectura al cerrarse (`closedIn`). En una de un texto el paso 0 la copia de la sesión (su espejo).
 *
 * [readInPagesBefore] es la sexta causa (G676), que no está en la fila y se deduce de la base
 * (`closedWithPagesReadBefore`, en `PagesReadBefore.kt`). Sin valor por defecto, para que ningún cierre se
 * quede sin decidirla.
 */
internal fun SessionRecord.withExclusion(readInPagesBefore: Boolean): SessionRecord = copy(
    excludedFromAnalysis = isExcludedFromAnalysis(
        completed = completed,
        timingValid = timingValid,
        extractionQualityLow = extractionQualityLow,
        powerSaveActive = powerSaveActive,
        mode = mode,
        readInPagesBefore = readInPagesBefore,
    ),
)

/**
 * Fuera del análisis si no se completó, si el timing no fue válido, si el texto se extrajo mal, si el
 * ahorro de batería bajó el refresco (docs/10 §106d), si es una lectura del lector cómodo
 * ([ReadingMode.COMFORT], la quinta causa, G577) o si es una lectura medida de un trozo del que ya se
 * habían leído palabras en páginas antes de empezarla ([readInPagesBefore], la sexta, G676). Es **la**
 * regla, con un solo dueño: la usan la sesión ([withExclusion]) y cada paso de lectura (`closedIn`), y con
 * dos copias una causa nueva podría llegar a una y no a la otra. Ningún plan programa hoy un paso en
 * páginas, así que en los pasos la quinta no aparta nada todavía; está para que el día que alguno lo haga
 * no entre en el análisis.
 *
 * La quinta no depende de cómo fue la lectura sino de qué es: una lectura en páginas completa, con el
 * timing válido y el texto bien extraído **no es una medida** —no tiene WPM objetivo, ni marcapasos, ni
 * preguntas, y la letra y los márgenes los elige quien lee—, así que entrar en el análisis la mezclaría
 * con las lecturas que sí lo son.
 *
 * La sexta es la única que no está en la fila que se cierra: es un hecho de **otras** sesiones, los
 * fragmentos en páginas del mismo trozo, y la deduce quien cierra (`readInPagesBefore`, en
 * `PagesReadBefore.kt`). Lo que sí se guarda, como con las otras cinco, es la consecuencia.
 */
@Suppress("LongParameterList") // una causa por parámetro, cada una con su nombre
internal fun isExcludedFromAnalysis(
    completed: Boolean,
    timingValid: Boolean,
    extractionQualityLow: Boolean,
    powerSaveActive: Boolean,
    mode: ReadingMode,
    readInPagesBefore: Boolean,
): Boolean = !completed ||
    !timingValid ||
    extractionQualityLow ||
    powerSaveActive ||
    mode == ReadingMode.COMFORT ||
    readInPagesBefore
