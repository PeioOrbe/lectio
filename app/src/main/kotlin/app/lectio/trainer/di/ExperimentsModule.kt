package app.lectio.trainer.di

import app.lectio.domain.ClaimExperimentSlot
import app.lectio.domain.CuratedSource
import app.lectio.domain.ExperimentRepository
import app.lectio.domain.ExperimentRunner
import app.lectio.domain.IdSource
import app.lectio.domain.PlanExperimentSession
import app.lectio.domain.PlanTransferSession
import app.lectio.domain.PreregisterExperiment
import app.lectio.domain.SeedSource
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.StartExperimentSession
import app.lectio.domain.StartTransferRound
import app.lectio.domain.SuggestedStart
import app.lectio.domain.TextRepository
import app.lectio.domain.TransferRepository
import app.lectio.engine.tokenizer.LanguageProfile
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock

/**
 * Los casos de uso de los experimentos y de las pruebas de transferencia (fase 8, docs/08 §2–§4),
 * construidos como los de [DomainModule]: Kotlin puro sin anotaciones, con sus puertos ya resueltos.
 * Los dos repositorios —[ExperimentRepository] y [TransferRepository]— los provee `:data:sessions`
 * desde la capa C; aquí no se vuelve a decidir de qué DAO salen.
 *
 * Van aparte de [SessionPlanModule], que lleva los planes de la sesión de entrenamiento, por lo de
 * siempre: cada módulo de Hilt dice una sola cosa. Y son lo que faltaba para que las pantallas de
 * `:feature:experiments` puedan pedir su ViewModel: hasta aquí, el motor de la capa B estaba escrito
 * y no estaba en el grafo.
 *
 * **El informe no se provee**, y no es un olvido: `experimentReportOf` es una función sobre datos ya
 * leídos —el experimento, sus plazas, sus sesiones, sus pasos y su fatiga—, no una clase con puertos,
 * y por eso se puede probar entera sin Room (docs/08 §3.2). Quien la llama es el ViewModel de la
 * pantalla, con los repositorios que ya están en el grafo.
 */
@Module
@InstallIn(SingletonComponent::class)
object ExperimentsModule {
    /** El contrapeso ABBA y el emparejamiento por dificultad (docs/08 §3.1): reproducible por semilla. */
    @Provides
    fun experimentRunner(ids: IdSource): ExperimentRunner = ExperimentRunner(ids)

    /**
     * El preregistro (docs/08 §2). **Escribe la fila bloqueada y no hay nada que la reescriba**: la
     * hipótesis y la predicción se fijan aquí y desde aquí (docs/10 §129a), así que este es el único
     * proveedor del grafo capaz de crear un experimento.
     */
    @Provides
    @Suppress("LongParameterList") // los cuatro puertos, el corpus, el reparto, el reloj, los ids y las semillas
    fun preregisterExperiment(
        experiments: ExperimentRepository,
        texts: TextRepository,
        sessions: SessionRepository,
        settings: SettingsRepository,
        curated: CuratedSource,
        runner: ExperimentRunner,
        clock: Clock,
        ids: IdSource,
        seeds: SeedSource,
    ): PreregisterExperiment =
        PreregisterExperiment(experiments, texts, sessions, settings, curated, runner, clock, ids, seeds)

    /**
     * Qué toca leer del experimento en curso (docs/08 §3.1). **No conoce `SuggestedStart` a propósito**:
     * lee al WPM congelado en la fila y nunca al que propondría el adaptativo, que es lo que hace que
     * las 24 sesiones comparen algo.
     */
    @Provides
    @Suppress("LongParameterList") // los tres puertos, los experimentos, el corpus, el léxico y las semillas
    fun planExperimentSession(
        texts: TextRepository,
        sessions: SessionRepository,
        settings: SettingsRepository,
        experiments: ExperimentRepository,
        curated: CuratedSource,
        language: LanguageProfile,
        seeds: SeedSource,
    ): PlanExperimentSession = PlanExperimentSession(texts, sessions, settings, experiments, curated, language, seeds)

    /** Atar la sesión que cumplió una plaza, al empezar a leerla; una plaza cumplida no se reasigna. */
    @Provides
    fun claimExperimentSlot(
        sessions: SessionRepository,
        experiments: ExperimentRepository,
    ): ClaimExperimentSlot = ClaimExperimentSlot(sessions, experiments)

    /**
     * Empezar la sesión de una plaza: la escribe con sus dos pasos y **ata la plaza en la misma
     * llamada** ([claimExperimentSlot]), que es lo que impide que dos lecturas se repartan el mismo
     * trozo. Es el único proveedor del grafo que escribe una sesión de experimento, y lo pide la
     * pantalla del informe (`RunViewModel`), que es donde se ve qué plaza toca.
     */
    @Provides
    fun startExperimentSession(
        sessions: SessionRepository,
        experiments: ExperimentRepository,
        claim: ClaimExperimentSlot,
        clock: Clock,
        ids: IdSource,
    ): StartExperimentSession = StartExperimentSession(sessions, experiments, claim, clock, ids)

    /**
     * Empezar la ronda de transferencia que toca: su sesión con todos sus pasos y **una fila de
     * `transfer_test` por prueba**, con lo que cada una se equiparó. Lo pide la lista
     * (`ExperimentsViewModel`), que es donde se ve si la ronda vence.
     */
    @Provides
    fun startTransferRound(
        sessions: SessionRepository,
        transfers: TransferRepository,
        clock: Clock,
        ids: IdSource,
    ): StartTransferRound = StartTransferRound(sessions, transfers, clock, ids)

    /**
     * La ronda de transferencia que toca (docs/08 §4), **con los experimentos**: sin ese último puerto
     * la ronda se llevaría el trozo que una plaza preregistrada espera y la plaza no tendría forma de
     * enterarse. No tiene valor por defecto desde la capa C, así que este proveedor no puede olvidarse
     * de pasarlo sin dejar de compilar, igual que [ProgramModule.planProgramSession].
     */
    @Provides
    @Suppress("LongParameterList") // todo lo que el plan de una ronda consulta, cada cosa con su nombre
    fun planTransferSession(
        texts: TextRepository,
        sessions: SessionRepository,
        settings: SettingsRepository,
        transfers: TransferRepository,
        curated: CuratedSource,
        suggest: SuggestedStart,
        language: LanguageProfile,
        seeds: SeedSource,
        experiments: ExperimentRepository,
    ): PlanTransferSession =
        PlanTransferSession(texts, sessions, settings, transfers, curated, suggest, language, seeds, experiments)
}
