package app.lectio.trainer.di

import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.ApplyPendingOutcomes
import app.lectio.domain.ApplySessionOutcome
import app.lectio.domain.ChangeCurrentLevel
import app.lectio.domain.FatigueRepository
import app.lectio.domain.IdSource
import app.lectio.domain.LevelRepository
import app.lectio.domain.ProfileRepository
import app.lectio.domain.QuestionRepository
import app.lectio.domain.ReconstructAdaptiveState
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.SuggestedStart
import app.lectio.domain.TransferRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

/**
 * Los casos de uso del adaptativo y los niveles (fase 5, docs/04 §6 y docs/07 §6), construidos
 * como los de [DomainModule]: Kotlin puro sin anotaciones, con sus puertos ya resueltos por los
 * módulos de data/.
 */
@Module
@InstallIn(SingletonComponent::class)
object TrainingModule {
    /**
     * **Con las pruebas de transferencia** desde la fase 8, como `ObserveLevelStatus`: el criterio del
     * nivel 7 pide una prueba número 2 con comprensión bruta ≥ 0,80, y con el puerto a null entraba
     * siempre como no superada. `transfers` va por nombre porque `levelTable` queda en medio con su
     * valor por defecto.
     */
    @Provides
    @Suppress("LongParameterList") // los puertos que el cierre de una sesión toca, cada uno con su nombre
    fun applySessionOutcome(
        sessions: SessionRepository,
        questions: QuestionRepository,
        adaptive: AdaptiveRepository,
        fatigue: FatigueRepository,
        levels: LevelRepository,
        profiles: ProfileRepository,
        settings: SettingsRepository,
        clock: Clock,
        ids: IdSource,
        transfers: TransferRepository,
    ): ApplySessionOutcome = ApplySessionOutcome(
        sessions, questions, adaptive, fatigue, levels, profiles, settings, clock, ids,
        transfers = transfers,
    )

    /**
     * Uno solo en el proceso: su cerrojo es lo que impide que los que lo llaman —el inicio al pasar a
     * primer plano, `SuggestedStart` (el lector y el marcapasos al empezar una lectura, «Entrenar» al
     * pasar a primer plano) y el resumen con `upTo`— apliquen la misma sesión a la vez. No se llama
     * al arrancar la app: ver el KDoc de `ApplyPendingOutcomes`.
     */
    @Provides
    @Singleton
    fun applyPendingOutcomes(
        sessions: SessionRepository,
        apply: ApplySessionOutcome,
    ): ApplyPendingOutcomes = ApplyPendingOutcomes(sessions, apply)

    /** Con el barrido de las pendientes, que es el mismo del proceso: su cerrojo es lo que lo hace seguro. */
    @Provides
    fun suggestedStart(
        adaptive: AdaptiveRepository,
        settings: SettingsRepository,
        pending: ApplyPendingOutcomes,
    ): SuggestedStart = SuggestedStart(adaptive, settings, pending)

    @Provides
    @Suppress("LongParameterList") // los puertos que la reconstrucción lee, cada uno con su nombre
    fun reconstructAdaptiveState(
        sessions: SessionRepository,
        questions: QuestionRepository,
        adaptive: AdaptiveRepository,
        fatigue: FatigueRepository,
        profiles: ProfileRepository,
        settings: SettingsRepository,
    ): ReconstructAdaptiveState = ReconstructAdaptiveState(sessions, questions, adaptive, fatigue, profiles, settings)

    @Provides
    fun changeCurrentLevel(
        levels: LevelRepository,
        profiles: ProfileRepository,
    ): ChangeCurrentLevel = ChangeCurrentLevel(levels, profiles)
}
