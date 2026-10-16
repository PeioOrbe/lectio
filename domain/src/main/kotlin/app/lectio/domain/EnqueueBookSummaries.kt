package app.lectio.domain

import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.flow.first

/**
 * **Meter en la cola lo que se ha leído** (fase 9, docs/10 §145–§148b): las filas PENDING de
 * `text_summary` que le faltan a un texto, según `SummaryPlanner.missingRows`. No envía nada y no llama al
 * PC; lo que se envía y cuándo lo decide la pasada de la cola (`ProcessSummaryQueue`), con
 * [RemoteModelAccess].
 *
 * **Quién la llama.** Hoy, solo la puerta de la cola (`SummaryQueueGate`, en `:data:sessions`), al arrancar
 * la app y cada vez que la presentación se libera: primero [enqueueTouchedSince] con el instante en que se
 * confirmó el aviso de docs/10 §147b, después [enqueueAllInPipeline] y después el `kick`. El lector de
 * entrenamiento no sabe que existe una cola (no depende del área 2), y por eso el primer trozo de un libro
 * nuevo no lo encola nadie al cerrarlo: lo encuentra [enqueueTouchedSince] en la liberación siguiente. Así
 * quedan cubiertos también los pasos de las sesiones con plan y un proceso que murió antes de encolar.
 *
 * [enqueueRead] **no tiene llamador todavía**. Es para el lector cómodo (fase 11, G606), que no toma la
 * puerta de la presentación y por eso no la suelta al terminar un trozo: la puerta de la cola no lo
 * encontraría hasta la siguiente lectura de entrenamiento o el siguiente arranque, y G606 decide que ese
 * lector encole al cerrar cada trozo leído. Está previsto para la capa D de la fase 11; hasta entonces nada
 * lo llama.
 *
 * **Qué se encola de cada texto**, en una sola escritura `IGNORE` (idempotente, ver
 * [SummaryRepository.enqueue]):
 *  - sus trozos **leídos enteros** sin fila (`SessionRepository.observeCompletedSegmentIds`: completados o
 *    terminados por una continuación), también los leídos **antes** de encolarlo por primera vez —el
 *    relleno sin el cual su primer capítulo no se completaría nunca, y que el aviso de Ajustes dice—. Solo
 *    desde [enqueueRead] y [enqueueTouchedSince], que ven libros tocados; [enqueueAllInPipeline] no
 *    rellena (R3 de la revisión de la fase 9);
 *  - los capítulos y el libro que ya se pueden resumir, con todas sus partes cerradas.
 *
 * Solo con la función **encendida** (`remoteLlmEnabled`) y solo textos propios (`SummaryPlanner.isEligible`):
 * nunca los del corpus, nunca los reservados para una medida y nunca los quitados. Con la función encendida
 * y el acceso sin confirmar ([RemoteModelAccess.NOT_CONFIRMED]) sí se encola —las filas son locales y
 * esperan— y no se despierta la cola: nada sale del móvil sin el aviso confirmado para ese servidor.
 *
 * Recibe la puerta de la presentación por constructor y nunca lee `PresentationGate.process`
 * (fase 9, arreglo 2).
 */
@Suppress("LongParameterList") // los cuatro puertos que lee y escribe, la puerta, quien despierta la cola y el reloj
class EnqueueBookSummaries(
    private val texts: TextRepository,
    private val sessions: SessionRepository,
    private val summaries: SummaryRepository,
    private val settings: SettingsRepository,
    private val gate: PresentationGate,
    private val scheduler: SummaryQueueScheduler,
    private val clock: Clock,
) : BookSummaryEnqueuer {

    /**
     * Encola lo que falta de [textId] y, si se puede enviar ([RemoteModelAccess.READY]) y nadie presenta,
     * despierta la cola. Con la puerta ocupada no la despierta: la despertará su liberación. 0 sin hacer
     * nada si la función está apagada, el texto no existe o no es elegible.
     */
    override suspend fun enqueueRead(textId: String): Int {
        val preferences = settings.preferences.first()
        if (!preferences.remoteLlmEnabled) return 0
        val added = enqueueOf(textId)
        if (added != null && RemoteModelAccess.of(preferences) == RemoteModelAccess.READY && !gate.isPresenting) {
            scheduler.kick()
        }
        return added ?: 0
    }

    /**
     * Sobre los textos que ya tienen alguna fila, **solo los capítulos y el libro** que se quedaron sin
     * encolar tras una restauración o un cierre perdido, **sin despertar la cola** (lo hace quien llama).
     *
     * **No rellena trozos** (R3 de la revisión de la fase 9). La puerta lo llama en cada paso a READY, y
     * apagar la función deja las filas donde estaban: con relleno, volver a encenderla mandaría al PC los
     * trozos leídos **con ella apagada** de un libro que no se ha vuelto a tocar, que ni la decisión de la
     * fase ni el aviso que se acaba de confirmar permiten. Los trozos de un libro que se sigue leyendo los
     * encuentran [enqueueRead] y [enqueueTouchedSince], con su relleno.
     */
    override suspend fun enqueueAllInPipeline(): Int = enqueueEach(summaries.textIds(), withReadChunks = false)

    /**
     * Lo mismo sobre los textos **leídos desde [since]** (`TextReadingSummary.lastReadAt >= since`: la
     * última lectura empezó ese instante o después), sin despertar la cola. Es lo que encola el primer
     * trozo de un libro nuevo, que [enqueueAllInPipeline] no ve porque todavía no tiene filas.
     *
     * [since] es `UserPreferences.remoteLlmAcceptedAt`: un libro leído antes de encender la función y no
     * tocado después no se envía (decisión de la fase 9). Uno que se vuelve a leer después sí, con su
     * relleno. Quien llama no pasa nunca `Instant.EPOCH` por no tener instante: sin él no se llama.
     */
    override suspend fun enqueueTouchedSince(since: Instant): Int {
        val touched = sessions.observeReadingSummaries().first()
            .filterValues { !it.lastReadAt.isBefore(since) }
            .keys
        return enqueueEach(touched)
    }

    /** [enqueueOf] sobre [textIds] en un orden fijo, con la función encendida; cuántas filas nuevas. */
    private suspend fun enqueueEach(
        textIds: Collection<String>,
        withReadChunks: Boolean = true,
    ): Int {
        if (!settings.preferences.first().remoteLlmEnabled) return 0
        return textIds.sorted().sumOf { enqueueOf(it, withReadChunks) ?: 0 }
    }

    /**
     * Las filas nuevas de [textId], ya escritas; null si el texto no existe o no es elegible, que es
     * distinto de «no faltaba nada» (0) para [enqueueRead]: sobre un texto que no puede ir al PC no se
     * despierta la cola. Sin [withReadChunks], solo capítulos y libro: los trozos leídos no se miran, como
     * en la promoción de la pasada (`ProcessSummaryQueue`).
     */
    private suspend fun enqueueOf(
        textId: String,
        withReadChunks: Boolean = true,
    ): Int? {
        val text = texts.get(textId)?.takeIf { SummaryPlanner.isEligible(it) } ?: return null
        val rows = SummaryPlanner.missingRows(
            text = text,
            outline = texts.outlineOf(textId),
            completedChunkIds = if (withReadChunks) sessions.observeCompletedSegmentIds(textId).first() else emptySet(),
            existing = summaries.ofText(textId),
            now = clock.instant(),
        )
        return if (rows.isEmpty()) 0 else summaries.enqueue(rows)
    }
}
