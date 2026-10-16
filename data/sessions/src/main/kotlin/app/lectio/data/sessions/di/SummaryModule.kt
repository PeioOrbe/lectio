package app.lectio.data.sessions.di

import android.content.Context
import app.lectio.core.database.dao.SummaryDao
import app.lectio.data.sessions.RoomSummaryRepository
import app.lectio.data.sessions.WorkManagerSummaryScheduler
import app.lectio.domain.BookGenerationStatus
import app.lectio.domain.BookSummaryEnqueuer
import app.lectio.domain.EnqueueBookSummaries
import app.lectio.domain.ObserveBookGeneration
import app.lectio.domain.PresentationGate
import app.lectio.domain.ProbeRemoteModel
import app.lectio.domain.ProcessSummaryQueue
import app.lectio.domain.QuestionRepository
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.SummaryQueueRunner
import app.lectio.domain.SummaryQueueScheduler
import app.lectio.domain.SummaryRepository
import app.lectio.domain.TextRepository
import app.lectio.qgen.api.BookQuestionModel
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

/**
 * La cola del modelo del PC (fase 9, docs/10 §145–§148): las filas de `text_summary`, el trabajo de
 * WorkManager que las vacía, quien encola, la pasada, la puerta de la presentación vista desde la cola, lo que
 * la ficha y el cuestionario leen de ella y «Probar conexión».
 *
 * **Módulo propio y no un `@Provides` más en [SessionsModule]**, como [DashboardModule]: la cola es una pieza
 * entera con su trabajador, y así se lee en un solo sitio qué parte pone Android y qué parte pone `:domain`.
 *
 * **El modelo no se provee aquí.** [BookQuestionModel] lo pone el `RemoteModelModule` de `:qgen:remote` a
 * través del grafo de `:app`; este módulo solo ve la interfaz de `:qgen:api` y **no depende de
 * `:qgen:remote`**, que es el único módulo con `INTERNET` (regla 7). Y [SummaryDao] lo provee
 * `PersistenceModule`, como el resto de los DAO.
 *
 * **Ningún puerto va a `null`**: una cola a medio cablear no falla, se queda quieta, y los trozos esperarían
 * para siempre sin que nada lo dijera. `OptionalPortsTest` no mira los módulos de `:data:sessions`, así que la
 * guarda aquí es no escribirlo (fase 9, arreglo 24).
 */
@Module
@InstallIn(SingletonComponent::class)
object SummaryModule {
    /** Las filas de la cola, que son a la vez el resultado (v11). */
    @Provides
    @Singleton
    fun summaryRepository(summaries: SummaryDao): SummaryRepository = RoomSummaryRepository(summaries)

    /**
     * La puerta de la presentación **del proceso**, la misma que sostienen las pantallas que presentan
     * (`PresentationWindowEffects`). Es el único sitio, fuera de esas pantallas, que lee
     * [PresentationGate.process]: la pasada, quien encola y quien despierta la cola la reciben de aquí, por
     * constructor, y en sus tests cada uno construye la suya (fase 9, arreglo 2).
     */
    @Provides
    fun presentationGate(): PresentationGate = PresentationGate.process

    /** WorkManager, un solo trabajo para toda la cola: un PC con una GPU atiende en serie. */
    @Provides
    @Singleton
    fun summaryQueueScheduler(@ApplicationContext context: Context): SummaryQueueScheduler =
        WorkManagerSummaryScheduler(context)

    /**
     * Quien mete en la cola lo leído. Se provee con su clase y como [BookSummaryEnqueuer], que es **el mismo
     * objeto** visto por su puerto: el enlace de abajo no construye otro.
     */
    @Provides
    @Suppress("LongParameterList") // los tres puertos, los ajustes, la puerta, quien despierta la cola y el reloj
    fun enqueueBookSummaries(
        texts: TextRepository,
        sessions: SessionRepository,
        summaries: SummaryRepository,
        settings: SettingsRepository,
        gate: PresentationGate,
        scheduler: SummaryQueueScheduler,
        clock: Clock,
    ): EnqueueBookSummaries = EnqueueBookSummaries(texts, sessions, summaries, settings, gate, scheduler, clock)

    @Provides
    fun bookSummaryEnqueuer(enqueue: EnqueueBookSummaries): BookSummaryEnqueuer = enqueue

    /**
     * Una pasada de la cola, que es lo que ejecuta `SummaryQueueWorker`. El reloj monótono del presupuesto se
     * queda en su valor por defecto: medir la pasada con otro sería medir otra cosa. Las sesiones le dicen
     * cuándo se leyó cada libro por última vez, que es lo que retiene las filas encoladas antes de confirmar
     * el aviso (`SummaryConsent`, docs/10 §147).
     */
    @Provides
    @Suppress("LongParameterList") // los cuatro puertos que lee y escribe, el modelo, los ajustes, la puerta y el reloj
    fun summaryQueueRunner(
        summaries: SummaryRepository,
        texts: TextRepository,
        questions: QuestionRepository,
        model: BookQuestionModel,
        settings: SettingsRepository,
        gate: PresentationGate,
        clock: Clock,
        sessions: SessionRepository,
    ): SummaryQueueRunner = ProcessSummaryQueue(
        summaries = summaries,
        texts = texts,
        questions = questions,
        model = model,
        settings = settings,
        gate = gate,
        clock = clock,
        sessions = sessions,
    )

    /**
     * Lo que el modelo tiene por hacer de un libro, al día: lo miran la ficha y el cuestionario del libro
     * (`ObserveBookQuizOffer` y `StartBookQuiz`, que se proveen en `:app`). Solo lee la base, nunca la red.
     */
    @Provides
    fun bookGenerationStatus(
        summaries: SummaryRepository,
        texts: TextRepository,
        sessions: SessionRepository,
        settings: SettingsRepository,
    ): BookGenerationStatus = ObserveBookGeneration(summaries, texts, sessions, settings)

    /** «Probar conexión» en Ajustes: la versión del servidor y sus modelos, sin enviar texto. */
    @Provides
    fun probeRemoteModel(
        settings: SettingsRepository,
        model: BookQuestionModel,
    ): ProbeRemoteModel = ProbeRemoteModel(settings, model)
}
