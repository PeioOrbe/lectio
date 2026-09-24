package app.lectio.trainer.di

import app.lectio.domain.AbandonTrainingSession
import app.lectio.domain.CompleteWarmup
import app.lectio.domain.CuratedSource
import app.lectio.domain.FinishTrainingSession
import app.lectio.domain.IdSource
import app.lectio.domain.NextStep
import app.lectio.domain.PlanBaselineSession
import app.lectio.domain.PlanProgramSession
import app.lectio.domain.PlanTrainingSession
import app.lectio.domain.ProfileRepository
import app.lectio.domain.SeedSource
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.StartTrainingSession
import app.lectio.domain.SuggestedStart
import app.lectio.domain.TextRepository
import app.lectio.engine.adaptive.LevelTable
import app.lectio.engine.tokenizer.LanguageProfile
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

/**
 * Los casos de uso de la sesión con plan (fase 6, docs/07 §7.1–7.2 y docs/fase-6-diseno.md §3–§4):
 * planificar la completa o la corta, empezarla, saber qué paso toca, marcar el calentamiento y
 * cerrarla. Van aparte de [ProgramModule] y [TrainingModule] para que cada módulo de Hilt diga una sola
 * cosa, y como en [DomainModule] el dominio no lleva anotaciones y se construye aquí.
 */
@Module
@InstallIn(SingletonComponent::class)
object SessionPlanModule {
    @Provides
    @Suppress("LongParameterList") // lo que el plan consulta, cada cosa con su nombre
    fun planTrainingSession(
        texts: TextRepository,
        sessions: SessionRepository,
        settings: SettingsRepository,
        program: PlanProgramSession,
        suggestedStart: SuggestedStart,
        language: LanguageProfile,
        seeds: SeedSource,
    ): PlanTrainingSession = PlanTrainingSession(texts, sessions, settings, program, suggestedStart, language, seeds)

    /** La línea base (docs/10 §84d y §85b): no pasa por `SuggestedStart`, así que no barre nada (G124). */
    @Provides
    @Suppress("LongParameterList") // lo que el plan de la línea base consulta, cada cosa con su nombre
    fun planBaselineSession(
        texts: TextRepository,
        sessions: SessionRepository,
        settings: SettingsRepository,
        profiles: ProfileRepository,
        curated: CuratedSource,
        clock: Clock,
        language: LanguageProfile,
        seeds: SeedSource,
        table: LevelTable,
    ): PlanBaselineSession =
        PlanBaselineSession(texts, sessions, settings, profiles, curated, clock, language, seeds, table)

    /** Una sola en la app: su cerrojo es lo que hace que un doble toque en «Empezar» no abra dos sesiones. */
    @Provides
    @Singleton
    fun startTrainingSession(
        sessions: SessionRepository,
        clock: Clock,
        ids: IdSource,
    ): StartTrainingSession = StartTrainingSession(sessions, clock, ids)

    @Provides
    fun nextStep(sessions: SessionRepository): NextStep = NextStep(sessions)

    @Provides
    fun completeWarmup(
        sessions: SessionRepository,
        clock: Clock,
    ): CompleteWarmup = CompleteWarmup(sessions, clock)

    @Provides
    fun finishTrainingSession(
        sessions: SessionRepository,
        lifecycle: SessionLifecycle,
    ): FinishTrainingSession = FinishTrainingSession(sessions, lifecycle)

    @Provides
    fun abandonTrainingSession(
        sessions: SessionRepository,
        lifecycle: SessionLifecycle,
    ): AbandonTrainingSession = AbandonTrainingSession(sessions, lifecycle)
}
