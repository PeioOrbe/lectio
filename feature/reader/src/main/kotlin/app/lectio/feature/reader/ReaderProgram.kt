package app.lectio.feature.reader

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.UserPreferences
import app.lectio.domain.StartSuggestion
import app.lectio.domain.applyTo
import app.lectio.engine.adaptive.LevelDefinition
import app.lectio.engine.adaptive.LevelTable
import app.lectio.feature.reader.paged.asPaged

/**
 * Lo que el lector decide sobre el programa de niveles (docs/07 §6 y §7.1) y sobre la velocidad de
 * partida (docs/07 §2.4). Son funciones puras, como [ReaderChunks], para poder probarlas sin
 * ViewModel: `ReaderViewModel` solo les pasa lo que ya sabe y hace lo que devuelven.
 */
internal object ReaderProgram {
    /**
     * Qué es la lectura que se prepara.
     *
     * @property level el nivel del programa que la planificó; null en una lectura libre.
     * @property role el papel con el que empezó, si ya se sabe (docs/04 §6.5); null si hay que pedirlo.
     * @property guided si va sobre la página con zonas (modo 5, docs/07 §2.3).
     */
    data class Origin(
        val level: LevelDefinition?,
        val role: SessionRole?,
        val guided: Boolean,
    )

    /** Con qué velocidad y qué papel se abre la sesión. */
    data class Start(
        val wpm: Int,
        val role: SessionRole,
    )

    /** Qué sigue a cerrar la sesión, con el resumen ya en pantalla. */
    enum class AfterClose {
        /** Derecho al cuestionario: es parte de la sesión del programa (docs/07 §7.1). */
        MEASURE,

        /** El resumen, y ofrecer el trozo siguiente si la biblioteca propone uno (docs/10 §70d). */
        OFFER_NEXT_CHUNK,

        /** El resumen y nada más: el texto entero de la fase 1 no tiene trozo siguiente. */
        SUMMARY,
    }

    /** El nivel que pide la navegación; uno que la tabla no tiene se lee como lectura libre. */
    fun levelFromRoute(
        levelId: Int?,
        table: LevelTable,
    ): LevelDefinition? = levelId?.let { table.find(it) }

    /**
     * De dónde sale lo que es esta lectura. La calibración no es del programa ni va sobre página.
     * Una sesión que se retoma **manda**, como manda en el trozo y en el snapshot: su nivel si la
     * planificó el programa (`plannedBy = LEVEL_PROGRAM` y `levelId`), su papel y su modo. Sin esto,
     * una sesión del programa retomada desde Inicio —o reabierta después por un ajuste (hueco G12) o
     * por un cambio de refresco— se cerraba como libre y no iba al cuestionario. Si no se retoma, lo
     * que pidió la navegación o lo que ya decidió una carga anterior ([requestedLevel] y
     * [requestedRole]); una lectura con nivel va siempre sobre la página.
     */
    @Suppress("LongParameterList") // cada fuente de la decisión con su nombre: la ruta, lo ya decidido y la sesión
    fun origin(
        requestedLevel: LevelDefinition?,
        requestedRole: SessionRole?,
        requestedGuided: Boolean,
        resumed: SessionRecord?,
        calibration: Boolean,
        table: LevelTable,
    ): Origin = when {
        calibration -> Origin(level = null, role = null, guided = false)
        resumed != null -> Origin(
            level = levelOf(resumed, table),
            role = roleOf(resumed),
            guided = resumed.mode == ReadingMode.GUIDED_FIXATIONS,
        )
        else -> Origin(requestedLevel, requestedRole, guided = requestedGuided || requestedLevel != null)
    }

    /** El nivel de una sesión guardada: solo si la planificó el programa y la tabla lo tiene. */
    fun levelOf(
        session: SessionRecord,
        table: LevelTable,
    ): LevelDefinition? = session.levelId
        ?.takeIf { session.plannedBy == SessionOrigin.LEVEL_PROGRAM }
        ?.let { table.find(it) }

    /**
     * El papel guardado. Una fila anterior a la v6 no lo registró (`SessionRole.NOT_RECORDED`) y
     * sigue como corriente: el sondeo no existía, y así lo trata también el adaptativo.
     */
    fun roleOf(session: SessionRecord): SessionRole = SessionRole.of(session.role) ?: SessionRole.STANDARD

    /** El origen que guarda la sesión: del programa si tiene nivel. */
    fun sessionOrigin(level: LevelDefinition?): SessionOrigin =
        if (level == null) SessionOrigin.FREE else SessionOrigin.LEVEL_PROGRAM

    /**
     * Si hay que preguntar al adaptativo (`SuggestedStart`). Solo cuando la lectura no trae velocidad:
     * una sesión reabierta por un ajuste (G12) o retomada tras un cambio de refresco sigue a la que
     * llevaba, y la sugerencia es justo para eso.
     */
    fun needsSuggestion(carriedWpm: Int?): Boolean = carriedWpm == null

    /**
     * La velocidad y el papel de partida. **El papel va con la velocidad**: si la lectura trae la
     * suya ([carriedWpm]), conserva también su papel —un sondeo interrumpido sigue siendo el mismo
     * sondeo—, o es corriente si no lo traía; si no, la sugerencia pone las dos cosas, y sin ella
     * (la consulta falló) el WPM inicial de los ajustes con papel corriente. Un papel de sondeo sin
     * su velocidad de sondeo sería una sesión mal etiquetada. Todo acotado al rango de los ajustes.
     */
    @Suppress("LongParameterList") // lo que se trae, lo que se sugiere y los tres números de los ajustes
    fun start(
        carriedWpm: Int?,
        carriedRole: SessionRole?,
        suggestion: StartSuggestion?,
        defaultWpm: Int,
        minWpm: Int,
        maxWpm: Int,
    ): Start = if (carriedWpm != null) {
        Start(carriedWpm.coerceIn(minWpm, maxWpm), carriedRole ?: SessionRole.STANDARD)
    } else {
        Start((suggestion?.wpm ?: defaultWpm).coerceIn(minWpm, maxWpm), suggestion?.role ?: SessionRole.STANDARD)
    }

    /**
     * Qué sigue al cierre. Una sesión del programa **completa** va derecha al cuestionario, sin
     * quedarse en el resumen; una incompleta no, porque preguntar por lo que no se leyó no mide
     * comprensión. Lo demás es el resumen, con el trozo siguiente si lo leído era un trozo.
     */
    fun afterClose(
        program: Boolean,
        completed: Boolean,
        readChunk: Boolean,
    ): AfterClose = when {
        program && completed -> AfterClose.MEASURE
        readChunk -> AfterClose.OFFER_NEXT_CHUNK
        else -> AfterClose.SUMMARY
    }

    /**
     * Lo que una sesión del programa no deja cambiar: la guía y las palabras por fijación, que las fija
     * el nivel (`LevelPresentation.applyTo`). Cambiarlas cerraría la sesión como incompleta (G12),
     * guardaría la preferencia y el nivel volvería a imponer las suyas al reabrir: no se ofrecen en el
     * panel ni en los atajos, y si llegan no se atienden.
     */
    fun lockedByLevel(intent: ReaderIntent): Boolean = intent is ReaderIntent.SetGuideLevel ||
        intent is ReaderIntent.CycleGuideLevel ||
        intent is ReaderIntent.SetWordsPerFixation

    /**
     * La presentación del nivel sobre el snapshot (docs/07 §6, `LevelPresentation.applyTo`), o nada
     * en una lectura libre.
     */
    fun adjustFor(level: LevelDefinition?): (SessionConfigSnapshot) -> SessionConfigSnapshot =
        level?.let { { snapshot: SessionConfigSnapshot -> it.presentation.applyTo(snapshot) } } ?: { it }

    /**
     * El snapshot con el que se presenta la lectura. Sobre la página (`asPaged`, G79), la letra del
     * RSVP, la guía central y las palabras por fijación no se usan; y en una sesión del programa el
     * nivel vuelve a poner **después** su guía y sus palabras por fijación, que `asPaged` había dejado
     * en una ([adjustFor]).
     */
    fun presented(
        snapshot: SessionConfigSnapshot,
        guided: Boolean,
        level: LevelDefinition?,
    ): SessionConfigSnapshot = if (guided) adjustFor(level)(snapshot.asPaged()) else snapshot

    /**
     * Si lo cambiado en Ajustes obliga a reabrir la sesión en la misma palabra (G12), que cierra la
     * abierta como incompleta. Se comparan las preferencias de la preparación ([before]) y las de
     * ahora ([now]) **como se presentarían** ([presented]): lo que no cambia lo que se ve no reabre.
     * Sobre una página no cuentan la letra del RSVP, la guía central ni las palabras por fijación
     * (revisión de E); y en una sesión del programa tampoco la guía, que la impone el nivel
     * ([lockedByLevel]): cambiarla en Ajustes perdería la medida de la sesión para volver a verla igual.
     */
    @Suppress("LongParameterList") // las dos preferencias, lo que la sesión congeló aparte y cómo se presenta
    fun reopensAfterSettings(
        before: UserPreferences,
        now: UserPreferences,
        lexiconId: String,
        orpAbSeed: Long?,
        guided: Boolean,
        level: LevelDefinition?,
    ): Boolean {
        fun frozen(p: UserPreferences) = presented(SessionConfigSnapshot.of(p, lexiconId, orpAbSeed), guided, level)
        return frozen(before) != frozen(now)
    }

    private fun LevelTable.find(id: Int): LevelDefinition? = levels.firstOrNull { it.id == id }
}
