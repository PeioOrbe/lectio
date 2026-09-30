package app.lectio.domain

import app.lectio.core.model.SummaryLevel
import app.lectio.core.model.SummaryStatus
import app.lectio.core.model.TextSummaryRecord
import java.time.Instant
import kotlin.time.Duration
import kotlinx.coroutines.flow.Flow

/*
 * Los puertos de la cola del modelo del PC (fase 9, docs/10 §145–§148): la tabla `text_summary` vista
 * desde el dominio, el trabajo de fondo que la vacía y lo que la pantalla lee de ella. Los implementa
 * `:data:sessions` —Room y WorkManager—; aquí están para que `:domain` no nombre ni a `androidx.room` ni
 * a `androidx.work` (regla 1).
 *
 * Ninguno lleva un valor por defecto ni se inyecta como `…? = null`: una cola a medio cablear no falla,
 * se queda quieta, y los trozos esperarían para siempre sin que nada lo dijera (OptionalPortsTest no
 * mira los módulos de Hilt de `:data:sessions`, así que la guarda es no escribirlo).
 */

/**
 * Las filas de `text_summary` (v11): una por unidad de un libro —trozo, capítulo o libro entero—, que
 * es **a la vez la cola y el resultado** ([TextSummaryRecord]).
 *
 * La promesa que sostiene todo el puerto es la de docs/10 §145 y docs/06 §4: **un trozo se envía una
 * sola vez**. Por eso encolar es `IGNORE` —una unidad que ya tiene fila se queda como está, en el estado
 * que esté— y las tres escrituras ([markDone], [markAttempt] y [markWaiting]) actúan **solo sobre filas
 * [SummaryStatus.PENDING]** y dicen si prendieron: una fila DONE no se reescribe nunca, y una FAILED es
 * final en la fase 9 (no hay nada que la devuelva a la cola).
 */
interface SummaryRepository {
    /**
     * Encola [rows] con `IGNORE` y devuelve **cuántas eran nuevas**. Una unidad que ya tenía fila —por su
     * id o por su trío (texto, nivel, orden)— no cuenta ni cambia: releer un trozo ya resumido no lo
     * vuelve a poner en la cola.
     */
    suspend fun enqueue(rows: List<TextSummaryRecord>): Int

    /** Las filas de un texto: trozos, capítulos y libro, y dentro de cada nivel por `orderIndex`. */
    suspend fun ofText(textId: String): List<TextSummaryRecord>

    /** [ofText] al día: lo que mira [BookGenerationStatus] para decir qué falta de un libro. */
    fun observeOfText(textId: String): Flow<List<TextSummaryRecord>>

    /**
     * Las filas [SummaryStatus.PENDING] de todos los textos, en un orden estable que **no** es el de la
     * cola: el siguiente lo elige [SummaryQueueOrder].
     */
    suspend fun pending(): List<TextSummaryRecord>

    /** Los textos que tienen alguna fila, sin repetir. */
    suspend fun textIds(): List<String>

    /**
     * Cierra una unidad con lo que devolvió el modelo, **solo si seguía PENDING**: el resumen, el modelo
     * que contestó, la versión de los prompts y el conjunto de preguntas (`null` si no quedó ninguna
     * utilizable), con [at] como último intento y como cierre. [note] va a `lastError` y dice, en una
     * fila sin preguntas, por qué se descartaron todas. `false` si la fila ya estaba cerrada, y entonces
     * se queda el resumen de antes.
     */
    @Suppress("LongParameterList") // todo lo que cierra la unidad, en una sola escritura
    suspend fun markDone(
        id: String,
        summary: String,
        model: String,
        promptVersion: String,
        questionSetId: String?,
        note: String?,
        at: Instant,
    ): Boolean

    /**
     * Apunta un intento de **contenido** que no sirvió, **solo si la fila seguía PENDING**. [attempts] es
     * el total ya gastado —no un incremento—, y [failed] la cierra como [SummaryStatus.FAILED]: se
     * acabaron los intentos o el trozo no cabe en el contexto. `false` si ya estaba cerrada.
     */
    suspend fun markAttempt(
        id: String,
        attempts: Int,
        failed: Boolean,
        error: String,
        at: Instant,
    ): Boolean

    /**
     * Apunta un fallo que **no es de la fila** —el PC no contestó, el modelo no está descargado, el
     * contenido del texto no se pudo leer—, **solo si seguía PENDING**: el motivo y el instante, y **no**
     * los intentos. Con el PC apagado los trozos esperan; no caducan. `false` si ya estaba cerrada.
     */
    suspend fun markWaiting(
        id: String,
        error: String,
        at: Instant,
    ): Boolean
}

/**
 * El trabajo de fondo que vacía la cola. Lo implementa `:data:sessions` con WorkManager: **un solo
 * trabajo global** y no uno por texto, porque un PC con una GPU atiende las peticiones en serie, y con
 * red como única restricción. Nada de esto temporiza la presentación (regla 4): el backoff decide
 * cuándo se vuelve a llamar al PC, no cuándo se enseña una palabra.
 */
interface SummaryQueueScheduler {
    /**
     * Procesar en cuanto haya red. Si hay una pasada **corriendo** no hace nada; si solo hay una
     * esperando su backoff, la adelanta: al abrir la app no se espera a un reintento que podía tardar
     * horas.
     */
    suspend fun kick()

    /** Otra pasada detrás de la actual, que se quedó sin tiempo ([QueueStop.BUDGET]) con cola por delante. */
    suspend fun continueAfterCurrent()

    /** Quita el trabajo: la función se ha apagado. Las filas se quedan como están. */
    suspend fun cancel()
}

/**
 * Por qué terminó una pasada de la cola. Lo que importa de cada caso es qué hace después el trabajador,
 * y eso depende de **si esperar sirve de algo**.
 */
enum class QueueStop {
    /** No queda nada pendiente que se pueda procesar en esta pasada. */
    EMPTY,

    /**
     * Se acabó el tiempo de la pasada con cola por delante (`ProcessSummaryQueue.PASS_BUDGET`, por debajo
     * del límite de WorkManager): sigue otra pasada detrás ([SummaryQueueScheduler.continueAfterCurrent]).
     */
    BUDGET,

    /**
     * Algo empezó a presentar —o ya presentaba— y la llamada en curso se canceló sin tocar su fila
     * (regla 4). No se reintenta con backoff: la cola vuelve a arrancar cuando la puerta se libera.
     */
    PRESENTING,

    /**
     * Los ajustes no dejan enviar ([RemoteModelAccess] distinto de [RemoteModelAccess.READY]): apagada,
     * sin servidor, http fuera de la red local o sin confirmar el aviso de docs/10 §147b. Reintentar no
     * cambia los ajustes; la cola vuelve a arrancar cuando cambian.
     */
    NOT_ALLOWED,

    /**
     * El PC no contestó: apagado, fuera de la red, un tiempo agotado o un 5xx. No gasta intentos, y es el
     * único caso en que esperar y reintentar sirve de algo.
     */
    UNREACHABLE,

    /**
     * El servidor contesta y no tiene el modelo. Para sin reintentar: con los ajustes como están ninguna
     * otra fila iría mejor, y la cola vuelve a arrancar cuando cambian.
     */
    MODEL_MISSING,
}

/** Lo que hizo una pasada: cuántas unidades cerró o intentó y por qué paró. */
data class QueuePass(
    val processed: Int,
    val stop: QueueStop,
)

/** Una pasada de la cola con un presupuesto de tiempo. Lo implementa `ProcessSummaryQueue`. */
fun interface SummaryQueueRunner {
    suspend fun run(budget: Duration): QueuePass
}

/**
 * Meter en la cola lo que se ha leído. Lo implementa `EnqueueBookSummaries`, y lo llaman la puerta de la
 * cola (`SummaryQueueGate`) al arrancar la app y cada vez que la presentación se libera.
 *
 * Los tres devuelven **cuántas filas nuevas** escribieron, y los tres son idempotentes: lo que ya tiene
 * fila no se vuelve a encolar (ver [SummaryRepository.enqueue]). Ninguno envía nada: solo escriben filas
 * PENDING; lo que se envía y cuándo lo decide la pasada, con [RemoteModelAccess].
 */
interface BookSummaryEnqueuer {
    /**
     * Encola lo que falta de un texto: sus trozos leídos enteros sin fila —también los leídos **antes**
     * de encolarlo por primera vez, que es el relleno sin el cual su primer capítulo no se completaría—,
     * y los capítulos y el libro que ya se pueden resumir (`SummaryPlanner.missingRows`).
     */
    suspend fun enqueueRead(textId: String): Int

    /**
     * [enqueueRead] sobre los textos que ya tienen alguna fila: promueve los capítulos o el libro que se
     * quedaron sin encolar, tras una restauración o un cierre que no llegó a hacerlo.
     */
    suspend fun enqueueAllInPipeline(): Int

    /**
     * [enqueueRead] sobre los textos leídos **desde [since]** (`lastReadAt >= since`), con su relleno. Es
     * lo que encola el **primer** trozo de un libro nuevo, que [enqueueAllInPipeline] no puede ver porque
     * todavía no tiene filas; y cubre los pasos de las sesiones con plan y un proceso que murió antes de
     * encolar.
     *
     * [since] es `UserPreferences.remoteLlmAcceptedAt`, el instante en que se encendió la función: los
     * libros leídos antes y no tocados después **no se envían**, porque encender la función no puede
     * mandar al PC de golpe todo lo leído en meses. Sin ese instante no se llama: nunca con `Instant.EPOCH`.
     */
    suspend fun enqueueTouchedSince(since: Instant): Int
}

/**
 * Lo que el modelo del PC tiene todavía por hacer de un libro, al día: lo que enseñan la ficha y el
 * cuestionario del libro mientras esperan (área 3). Lo implementa `ObserveBookGeneration` sobre
 * [SummaryRepository.observeOfText] y los ajustes. **Solo lee la base, nunca la red.**
 */
fun interface BookGenerationStatus {
    fun observe(textId: String): Flow<BookGeneration>
}

/**
 * Qué falta de un libro y **por qué falta**. Lo segundo es [access], y no es un adorno (P1): con el PC
 * sin configurar o el aviso sin confirmar, «tres trozos esperan a que tu PC los procese» es falso —no
 * esperan al PC, esperan a Ajustes— y la pantalla tiene que poder decir lo que es.
 *
 * Los recuentos salen de las filas de `text_summary`, con las reglas de `SummaryPlanner`: una fila
 * [SummaryStatus.FAILED] no cuenta como pendiente —es final en la fase 9, y sus preguntas no llegan
 * nunca—, y un trozo leído que todavía no tiene fila tampoco, porque lo que no está en la cola no se
 * puede decir que espere en ella.
 */
data class BookGeneration(
    /** Filas [SummaryLevel.CHUNK] en [SummaryStatus.PENDING]. */
    val chunksPending: Int,
    /** Filas [SummaryLevel.CHAPTER] en [SummaryStatus.PENDING]. */
    val chaptersPending: Int,
    /**
     * La fila [SummaryLevel.BOOK] está PENDING, o el libro está terminado, tiene nivel de libro
     * (`BookOutline.hasBookLevel`) y todavía no tiene fila: sus preguntas faltan aunque nadie las haya
     * encolado aún.
     */
    val bookPending: Boolean,
    /**
     * Si el último intento llegó al servidor: `null` si no ha habido ninguno; si lo hubo, `false` cuando
     * el `lastError` de la fila con el `lastAttemptAt` más reciente empieza por `UNREACHABLE`, y `true` en
     * cualquier otro caso. Es lo que deja decir «no se pudo conectar con tu PC» sin inventarlo.
     */
    val lastAttemptReachedServer: Boolean?,
    /** Si los ajustes dejan enviar ahora ([RemoteModelAccess.of]); sin él, «espera» no dice a qué. */
    val access: RemoteModelAccess,
) {
    val nothingPending: Boolean
        get() = chunksPending == 0 && chaptersPending == 0 && !bookPending

    companion object {
        /**
         * Nada pendiente, con el acceso que haya. No hay una constante «nada pendiente» sin acceso: una
         * así diría [RemoteModelAccess.OFF] o [RemoteModelAccess.READY] sin saberlo, que es el defecto que
         * [access] existe para evitar.
         */
        fun idle(access: RemoteModelAccess): BookGeneration = BookGeneration(
            chunksPending = 0,
            chaptersPending = 0,
            bookPending = false,
            lastAttemptReachedServer = null,
            access = access,
        )
    }
}
