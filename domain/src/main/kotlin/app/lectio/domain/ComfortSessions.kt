package app.lectio.domain

import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.asComfort
import app.lectio.core.model.coherent
import app.lectio.core.model.finishedChunk
import app.lectio.engine.tokenizer.LanguageProfile
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.first

/**
 * Lo que pinta la página cómoda y congela su sesión (CLAUDE.md, regla 6; G586 y G588): los ajustes del lector
 * cómodo tal como se aplican y el margen **ya resuelto** por la geometría de la página ([marginDp]), que en una
 * pantalla ancha lo fija el tope de renglón y no el ajuste (G618). Es lo que va a
 * `SessionConfigSnapshot.asComfort` al abrir cada sesión.
 */
data class ComfortPresentation(
    val comfort: ComfortPreferences,
    val marginDp: Int,
) {
    /**
     * Si la sesión abierta con [o] ya no describe lo que se pinta con esto, y hay que cerrarla y abrir otra en la
     * misma palabra (G586). **Las teclas de volumen no cuentan**: cambian cómo se pasa la página, no lo que se ve,
     * y no van al snapshot. **Ni el interruptor de la animación en desplazamiento continuo** (v13): no hay paso
     * de página que animar, y el snapshot congela lo mismo con él encendido que apagado
     * ([ComfortPreferences.animatesPageTurns]).
     */
    fun differsFrom(o: ComfortPresentation): Boolean = painted() != o.painted()

    /** Esto con lo que no se congela igualado: sin las teclas de volumen y con la animación que de verdad se ve. */
    private fun painted(): ComfortPresentation =
        copy(comfort = comfort.copy(volumeKeys = false, pageAnimation = comfort.animatesPageTurns))
}

/**
 * Las sesiones del lector cómodo (fase 11, G580–G586 y G606): lo que ejecuta los efectos de la máquina
 * (`ComfortTracker`) contra la base. Aquí no se decide **qué** se escribe —eso es de la máquina, que es pura—, sino
 * **cómo**: qué sesión es la de cada run, con qué configuración congelada nace, qué tanda la une a las demás y qué
 * pasa cuando una ya no se puede escribir.
 *
 * Una apertura del lector es una **tanda** ([ComfortSitting]), y [sittingFor] da la suya. Lo que necesita cada
 * pieza:
 * - [prepare]: el material del trozo, con la configuración **congelada** que le da la tanda (`frozen`): así no se
 *   sortea la semilla del ORP A/B (G635), porque una sesión que nunca presenta ORP no debe gastarla.
 * - [lifecycle]: abrir y cerrar cada sesión por la puerta de siempre, que decide la exclusión (G577) y que una
 *   cómoda no suma al perfil (G578); y el barrido de los 30 minutos al volver a primer plano (G629).
 * - [record]: guardar cada fragmento (G584).
 * - [sessions]: releer las filas y escribir la tanda en cada sesión (`sittingId`).
 * - [enqueuer]: la cola del PC al cerrar un trozo leído (G606).
 * - [settings] y [profile]: lo que no es del lector cómodo y la configuración congelada guarda igual, y el léxico.
 */
@Suppress("LongParameterList") // siete puertos, cada uno con su papel en el KDoc
class ComfortSessions(
    internal val prepare: PrepareReading,
    internal val lifecycle: SessionLifecycle,
    internal val record: RecordComfortFragment,
    internal val sessions: SessionRepository,
    internal val enqueuer: BookSummaryEnqueuer,
    internal val settings: SettingsRepository,
    internal val profile: LanguageProfile,
) {
    /**
     * La tanda de una apertura del lector sobre [textId], cuyo libro sitúa [words]. [sittingId] es el de una tanda
     * anterior que hay que continuar —la que el lector guardó antes de que el proceso muriera—; null en una tanda
     * nueva, que toma el id de su primera sesión, como la de corrido del RSVP.
     */
    fun sittingFor(
        textId: String,
        words: BodyWordMap,
        sittingId: String?,
    ): ComfortSitting = ComfortSitting(textId, words, sittingId, this)
}

/**
 * Una tanda del lector cómodo: ejecuta en orden los efectos de la máquina sobre la base, y recuerda qué sesión es la
 * de cada run. **Tiene estado y no es segura entre hilos**: la usa un solo actor, el ejecutor del lector, que la
 * llama de uno en uno.
 *
 * **Un run perdido** es uno cuyos efectos ya no se pueden escribir: su sesión se cerró por otro lado —el barrido de
 * los 30 minutos—, no se llegó a abrir, o una escritura falló. [apply] lo devuelve y no vuelve a escribir nada de él;
 * el lector lo pasa a la máquina como `Lapsed`, que lo olvida y sigue en la misma palabra, y la siguiente pasada que
 * cuente abre otra sesión allí. Si la sesión de un run perdido sigue abierta en la base, se cierra sin completar en
 * el acto: el lector no la volverá a nombrar.
 */
class ComfortSitting internal constructor(
    private val textId: String,
    private val words: BodyWordMap,
    sittingId: String?,
    private val use: ComfortSessions,
) {
    /**
     * La tanda (`session.sittingId`): la que se pasó al crearla o, si no, el id de la primera sesión que abrió.
     * null hasta entonces. El lector la guarda para continuarla si el proceso muere (G634).
     */
    var sittingId: String? = sittingId
        private set

    /** La sesión del run abierto, o null. El lector la guarda para cerrarla si el proceso muere ([closeOrphan]). */
    val openSessionId: String? get() = open?.sessionId

    private var open: OpenRun? = null
    private val lost = HashSet<Long>()

    /**
     * Ejecuta [effects] en orden, abriendo con [p] y [device] las sesiones que pidan, y devuelve los runs de
     * [effects] que se han perdido (sin repetir): cuya sesión ya estaba cerrada o no llegó a abrirse, o cuya
     * escritura falló. El lector manda un `Lapsed` por cada uno. Un efecto de un run perdido no escribe nada.
     *
     * Lo que hace con cada efecto:
     * - **`Open`**: congela `SessionConfigSnapshot.of(ajustes coherentes, léxico, sin semilla).asComfort(p)`, prepara
     *   el trozo con esa configuración (`frozen`, G635), abre una sesión [ReadingMode.COMFORT] `FREE` con velocidad
     *   pedida 0 y le escribe la tanda.
     * - **`Save`**: guarda el fragmento con lo que suman sus palabras ([BodyWordMap.counts]) por
     *   [RecordComfortFragment], que no escribe en una sesión ya cerrada.
     * - **`Finish`**: relee la sesión y la cierra por `SessionLifecycle.finish`. Si con eso queda leído su trozo
     *   (`finishedChunk`), encola lo leído para el modelo del PC (G606); un fallo de la cola no deshace el cierre.
     */
    suspend fun apply(
        effects: List<ComfortEffect>,
        p: ComfortPresentation,
        device: DeviceContext,
    ): List<Long> {
        val lostHere = LinkedHashSet<Long>()
        for (effect in effects) {
            val written = effect.run !in lost && tolerantly { write(effect, p, device) } == true
            if (!written) {
                lostHere += effect.run
                forget(effect.run)
            }
        }
        return lostHere.toList()
    }

    /**
     * Pasa el barrido de los 30 minutos (`SessionLifecycle.closeExpired`, G629) y dice si la sesión abierta sigue
     * abierta. Lo llama el lector al volver a primer plano: si el barrido la cerró —el lector estuvo fuera más de 30
     * minutos desde el último guardado—, devuelve false, olvida su run y el lector manda `Lapsed`. **Sin sesión
     * abierta devuelve true**: no se ha perdido nada.
     */
    suspend fun stillOpen(): Boolean {
        use.lifecycle.closeExpired()
        val run = open ?: return true
        val alive = use.sessions.get(run.sessionId)?.isOpen == true
        if (!alive) {
            lost += run.run
            open = null
        }
        return alive
    }

    /**
     * Cierra sin completar la sesión [sessionId] si sigue abierta (G634): la que dejó abierta un proceso que murió,
     * y que el lector guardó. Lo que no se guardó desde el último `ON_PAUSE` se pierde. Solo cierra una sesión del
     * lector cómodo: el id viene de un estado guardado, y ninguna otra lectura se cierra desde aquí.
     */
    suspend fun closeOrphan(sessionId: String) {
        val orphan = use.sessions.get(sessionId)?.takeIf { it.isOpen && it.mode == ReadingMode.COMFORT } ?: return
        use.lifecycle.finish(orphan, completed = false)
        open?.takeIf { it.sessionId == sessionId }?.let {
            lost += it.run
            open = null
        }
    }

    /** Escribe [effect]; false si su run se pierde. */
    private suspend fun write(
        effect: ComfortEffect,
        p: ComfortPresentation,
        device: DeviceContext,
    ): Boolean = when (effect) {
        is ComfortEffect.Open -> open(effect, p, device)
        is ComfortEffect.Save -> save(effect)
        is ComfortEffect.Finish -> finish(effect)
    }

    private suspend fun open(
        effect: ComfortEffect.Open,
        p: ComfortPresentation,
        device: DeviceContext,
    ): Boolean {
        check(open == null) { "el run ${open?.run} sigue abierto: la máquina cierra uno antes de abrir otro" }
        val place = words.locate(words.bounds.startOf(effect.chunk))
        require(place.chunk == effect.chunk) { "el trozo ${effect.chunk} no tiene palabras: no se abre en él" }
        val prefs = use.settings.preferences.first().coherent()
        val snapshot = SessionConfigSnapshot.of(prefs, lexiconId = use.profile.lexicon.id, orpAbSeed = null)
            .asComfort(p.comfort, p.marginDp)
        val material = use.prepare(textId, place.segmentId, frozen = snapshot)
        val opened = use.lifecycle.start(
            material = material,
            mode = ReadingMode.COMFORT,
            device = device,
            initialWpm = NO_REQUESTED_SPEED,
            origin = SessionOrigin.FREE,
            role = SessionRole.STANDARD,
        )
        // antes de escribir la tanda: si esa escritura falla, el run se pierde y su sesión se cierra
        open = OpenRun(effect.run, effect.chunk, opened.id)
        val sitting = sittingId ?: opened.id
        use.sessions.update(opened.copy(sittingId = sitting))
        sittingId = sitting
        return true
    }

    private suspend fun save(effect: ComfortEffect.Save): Boolean {
        val run = open?.takeIf { it.run == effect.run } ?: return false
        require(effect.chunk == run.chunk) { "el run ${run.run} es del trozo ${run.chunk}, no del ${effect.chunk}" }
        val counts = words.counts(effect.chunk, effect.fromWord, effect.toWord)
        val fragment = ComfortFragment(effect.fromWord, effect.toWord, counts, effect.activeNanos)
        return use.record(run.sessionId, fragment) != null
    }

    private suspend fun finish(effect: ComfortEffect.Finish): Boolean {
        val session = liveSessionOf(effect.run) ?: return false
        val closed = use.lifecycle.finish(session, effect.completed, effect.continuedToEnd)
        open = null
        if (closed.finishedChunk) tolerantly { use.enqueuer.enqueueRead(textId) }
        return true
    }

    /** La sesión de [run] si es el run abierto y la base la tiene todavía abierta. */
    private suspend fun liveSessionOf(run: Long): SessionRecord? =
        open?.takeIf { it.run == run }?.let { use.sessions.get(it.sessionId) }?.takeIf { it.isOpen }

    /** Da [run] por perdido; si era el abierto y su sesión sigue abierta, la cierra sin completar. */
    private suspend fun forget(run: Long) {
        lost += run
        val dropped = open?.takeIf { it.run == run } ?: return
        open = null
        tolerantly {
            val session = use.sessions.get(dropped.sessionId)
            if (session != null && session.isOpen) use.lifecycle.finish(session, completed = false)
        }
    }

    /**
     * [block] sin dejar escapar un fallo de escritura: null si falla. La cancelación y los `Error` siguen su camino:
     * no son un fallo de la base que se pueda decir y seguir.
     */
    private suspend fun <T> tolerantly(block: suspend () -> T): T? = runCatching { block() }
        .onFailure { if (it !is Exception || it is CancellationException) throw it }
        .getOrNull()

    /** El run abierto: su id en la máquina, su trozo y su sesión. */
    private class OpenRun(
        val run: Long,
        val chunk: Int,
        val sessionId: String,
    )

    private companion object {
        /** Leer en páginas no pide ninguna velocidad: la sesión nace con la pedida a 0. */
        const val NO_REQUESTED_SPEED = 0
    }
}
