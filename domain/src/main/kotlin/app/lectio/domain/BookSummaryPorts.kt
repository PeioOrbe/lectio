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
 * que esté— y las cuatro escrituras ([markDone], [markAttempt], [markWaiting] y [markBlocked]) actúan
 * **solo sobre filas [SummaryStatus.PENDING]** y dicen si prendieron: una fila DONE no se reescribe nunca,
 * y una FAILED es final en la fase 9 (no hay nada que la devuelva a la cola).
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
     * Apunta un intento que falló por algo que **no es de la fila** —el PC no contestó o contestó con un
     * error, el modelo no está descargado, el servidor no entiende la petición—, **solo si seguía
     * PENDING**: el motivo y el instante del intento, y **no** los intentos gastados. Con el PC apagado los
     * trozos esperan; no caducan. `false` si ya estaba cerrada.
     */
    suspend fun markWaiting(
        id: String,
        error: String,
        at: Instant,
    ): Boolean

    /**
     * Apunta por qué una fila **no se ha podido pedir**, sin que haya habido intento, **solo si seguía
     * PENDING**: el motivo y nada más —ni los intentos ni `lastAttemptAt`—. Es el cuerpo del texto que falta
     * tras una restauración (R1 de la revisión de la fase 9): no salió nada hacia el PC, y un instante de
     * intento haría pasar esa fila por el último intento del libro, que es de donde [BookGeneration] saca
     * qué le pasó al último envío. `false` si ya estaba cerrada.
     */
    suspend fun markBlocked(
        id: String,
        error: String,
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
     * La conexión con el PC no se abrió: apagado, fuera de la red, sin ruta o con el plazo de conexión
     * agotado (`ModelOutcome.Unreachable` con `reachedServer = false`). No gasta intentos, y con el PC así
     * ninguna otra fila iría mejor: se para y se reintenta con backoff.
     */
    UNREACHABLE,

    /**
     * La pasada se quedó sin nada que pedir y **dejó atrás algún texto cuyo PC contestó con un error** —un
     * 5xx o el plazo de lectura agotado después de conectar—. Esos textos se saltaron en esta pasada sin
     * gastar intento, para que una sola unidad no pare la cola de todos (R1 de la revisión de la fase 9), y
     * esperar sí sirve: se reintenta con backoff, y entonces van detrás de los demás (`SummaryQueueOrder`).
     */
    SERVER_ERROR,

    /**
     * El servidor contesta y no tiene el modelo. Se reintenta con backoff (R1): así un `ollama pull` hecho
     * después en el PC se nota solo, sin tocar Ajustes.
     */
    MODEL_MISSING,

    /**
     * Lo que contesta en la dirección de Ajustes no es un Ollama que entienda la petición
     * (`ModelOutcome.ServerIncompatible`). Falla igual con todas las filas: se para **sin** reintentar, y la
     * cola vuelve a arrancar con un cambio de Ajustes, con el arranque o con la salida del lector.
     */
    SERVER_INCOMPATIBLE,
}

/** Lo que hizo una pasada: cuántas unidades cerró o intentó y por qué paró. */
data class QueuePass(
    val processed: Int,
    val stop: QueueStop,
)

/** Una pasada de la cola con un presupuesto de tiempo. Lo implementa `ProcessSummaryQueue`. */
fun interface SummaryQueueRunner {
    suspend fun run(budget: Duration): QueuePass

    /**
     * WorkManager paró la pasada **por tiempo** con una unidad en curso (R2 de la revisión de la fase 9):
     * esa unidad gasta un intento, y a los `ProcessSummaryQueue.MAX_ATTEMPTS` queda FAILED. Sin esto, una
     * unidad que no cabe en la ventana de WorkManager se pediría otra vez desde cero en cada pasada, para
     * siempre y sin ningún error visible. `true` si había una unidad en curso y se le apuntó el intento.
     *
     * Lo llama el trabajador, ya con la pasada cancelada. Por defecto no hay ninguna unidad en curso: una
     * pasada que no llama al PC no tiene nada que cobrar.
     */
    suspend fun spendInterruptedUnit(): Boolean = false
}

/**
 * Meter en la cola lo que se ha leído. Lo implementa `EnqueueBookSummaries`. Hoy lo llama solo la puerta
 * de la cola (`SummaryQueueGate`), al arrancar la app y cada vez que la presentación se libera, con
 * [enqueueTouchedSince] y [enqueueAllInPipeline]. [enqueueRead] es para el lector cómodo, que no toma la
 * puerta de la presentación y encolará él al cerrar cada trozo leído (fase 11, G606); ese lector está
 * previsto para la capa D, y hasta entonces [enqueueRead] no tiene llamador.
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
     * Sobre los textos que ya tienen alguna fila, **solo** los capítulos y el libro que se quedaron sin
     * encolar, tras una restauración o un cierre que no llegó a hacerlo. **No rellena trozos** (R3 de la
     * revisión de la fase 9): al volver a encender la función, los trozos leídos con ella apagada de un libro
     * que no se ha vuelto a tocar no se envían; el relleno es de [enqueueRead] y [enqueueTouchedSince], que
     * solo ven libros tocados, como dice el aviso de Ajustes.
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
 *
 * **Y por qué no avanza** (R1 de la revisión de la fase 9): [lastProblem] y [chunksWithoutBody]. «Espera a
 * tu PC» es falso si al PC le falta el modelo, si lo que contesta no es un Ollama que entienda la
 * petición o si lo que falta es el texto en el móvil, y cada cosa se arregla en un sitio distinto.
 */
data class BookGeneration(
    /**
     * Filas [SummaryLevel.CHUNK] en [SummaryStatus.PENDING] que **pueden** pedirse: sin las de
     * [chunksWithoutBody], que no esperan al PC sino al texto.
     */
    val chunksPending: Int,
    /** Filas [SummaryLevel.CHAPTER] en [SummaryStatus.PENDING]. */
    val chaptersPending: Int,
    /**
     * La fila [SummaryLevel.BOOK] está PENDING, o el libro está terminado, tiene nivel de libro
     * (`BookOutline.hasBookLevel`) y todavía no tiene fila **y va a llegar**: sus preguntas faltan aunque
     * nadie las haya encolado aún. Un trozo de [chunksWithoutBody] no lo hace llegar: sin el texto no se
     * cierra, y sin él el libro no se encola.
     */
    val bookPending: Boolean,
    /**
     * Filas [SummaryLevel.CHUNK] en [SummaryStatus.PENDING] de un texto **cuyo cuerpo falta en el móvil**
     * (`ProcessSummaryQueue.CONTENT_MISSING`: una restauración que no lo trae). No cuentan en
     * [chunksPending] ni hacen [bookPending]: no esperan al PC, que no los recibirá mientras falte el texto,
     * sino a que se vuelva a importar el original.
     */
    val chunksWithoutBody: Int,
    /**
     * Qué le pasó al último intento, leído del `lastError` de la fila con el `lastAttemptAt` más reciente
     * ([QueueProblem]); `null` si esa fila llegó al PC y se procesó, **o si no hubo ningún intento**: lo
     * segundo lo dice [attempted]. Es lo que deja decir «no se pudo conectar con tu PC», «a tu PC le falta
     * el modelo» o «no se envió nada» sin inventarlo.
     */
    val lastProblem: QueueProblem?,
    /**
     * Si alguna fila del libro tiene un intento (`lastAttemptAt`). Sin él, [lastProblem] nulo no distingue
     * «el PC procesó lo que se le envió» de «no se le ha enviado nada», y la primera frase sería falsa en el
     * segundo caso. Una fila en `CONTENT_MISSING` no cuenta: su último motivo ya no es el de su intento.
     */
    val attempted: Boolean,
    /** Si los ajustes dejan enviar ahora ([RemoteModelAccess.of]); sin él, «espera» no dice a qué. */
    val access: RemoteModelAccess,
    /**
     * Filas en [SummaryStatus.PENDING] **retenidas** (docs/10 §147, R3): de un libro leído antes de la última
     * vez que se confirmó el aviso y no tocado después. Están en la cola pero no salen hasta que se vuelva a
     * leer el libro, así que no cuentan como pendientes; y sin contarlas aquí, «tu PC procesó lo leído» o «no
     * se ha enviado nada» podían ser falsos con ellas dentro.
     */
    val held: Int = 0,
) {
    val nothingPending: Boolean
        get() = chunksPending == 0 && chaptersPending == 0 && !bookPending

    /**
     * Lo pendiente llegará solo: hay algo en la cola que se puede pedir, los ajustes dejan enviar y el
     * último intento no dice que al PC le falte el modelo o que no entienda la petición. En esos dos casos
     * lo pendiente no espera a tu PC, espera a que alguien haga algo en él o en Ajustes (R1).
     */
    val waitingForPc: Boolean
        get() = access.sends && !nothingPending && lastProblem !in WAITING_FOR_SOMEONE

    companion object {
        /** Los problemas con los que esperar no arregla nada: hace falta hacer algo en el PC o en Ajustes. */
        private val WAITING_FOR_SOMEONE =
            setOf<QueueProblem?>(QueueProblem.MODEL_MISSING, QueueProblem.SERVER_INCOMPATIBLE)

        /**
         * Nada pendiente, con el acceso que haya. No hay una constante «nada pendiente» sin acceso: una
         * así diría [RemoteModelAccess.OFF] o [RemoteModelAccess.READY] sin saberlo, que es el defecto que
         * [access] existe para evitar.
         */
        fun idle(access: RemoteModelAccess): BookGeneration = BookGeneration(
            chunksPending = 0,
            chaptersPending = 0,
            bookPending = false,
            chunksWithoutBody = 0,
            lastProblem = null,
            attempted = false,
            access = access,
        )
    }
}

/**
 * Por qué no avanzó el último intento de un libro (R1 de la revisión de la fase 9), leído del `lastError`
 * de su fila con el `lastAttemptAt` más reciente (`BookGenerationRules`). Son causas que se arreglan en
 * sitios distintos, y la pantalla tiene que poder decir cuál (P1).
 */
enum class QueueProblem {
    /** La conexión no se abrió: el PC apagado o fuera de la red. Se reintenta solo. */
    UNREACHABLE,

    /**
     * El PC aceptó la conexión y contestó un 5xx, o no terminó dentro del plazo de lectura. No es «no se
     * pudo conectar»: el PC contestó. Se reintenta solo, detrás de los demás textos.
     */
    SERVER_ERROR,

    /**
     * Lo que contesta en la dirección de Ajustes no es un Ollama que entienda la petición: otra dirección,
     * otro servidor o un Ollama demasiado viejo. Se arregla en Ajustes o en el PC, no esperando.
     */
    SERVER_INCOMPATIBLE,

    /** El servidor no tiene el modelo: se arregla en el PC (`ollama pull`) o cambiando el modelo en Ajustes. */
    MODEL_MISSING,

    /**
     * El móvil cerró la unidad **sin enviarla**: no cabe en el contexto del modelo (`TOO_LONG`), su trozo ya
     * no existe o no es el que se encoló (`SEGMENT_MISSING`, `SEGMENT_CHANGED`), o no tenía nada que resumir
     * (`NOTHING_TO_SUMMARIZE`). Decir que el PC la procesó sería falso: no le llegó nada.
     */
    NOT_SENDABLE,
}
