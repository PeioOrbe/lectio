package app.lectio.trainer.di

import app.lectio.domain.CompleteReadingStep
import app.lectio.domain.IdSource
import app.lectio.domain.PrepareReading
import app.lectio.domain.PrepareStepReading
import app.lectio.domain.RecordConventionalStep
import app.lectio.domain.RecordStepBlock
import app.lectio.domain.SessionRepository
import app.lectio.domain.TextRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock

/**
 * Los casos de uso con los que el lector y el modo 1 leen un **paso** de una sesión con plan (fase 6,
 * docs/fase-6-diseno.md §3–§4): prepararlo con su configuración congelada, guardar sus fragmentos y
 * cerrarlo. Abandonar la sesión desde un paso es `AbandonTrainingSession`, que da [SessionPlanModule].
 * Como en [DomainModule], el dominio no lleva anotaciones y se construye aquí.
 */
@Module
@InstallIn(SingletonComponent::class)
object StepReadingModule {
    @Provides
    fun prepareStepReading(
        sessions: SessionRepository,
        prepareReading: PrepareReading,
    ): PrepareStepReading = PrepareStepReading(sessions, prepareReading)

    @Provides
    fun recordStepBlock(
        sessions: SessionRepository,
        ids: IdSource,
        clock: Clock,
    ): RecordStepBlock = RecordStepBlock(sessions, ids, clock)

    @Provides
    fun recordConventionalStep(
        sessions: SessionRepository,
        texts: TextRepository,
        ids: IdSource,
        clock: Clock,
    ): RecordConventionalStep = RecordConventionalStep(sessions, texts, ids, clock)

    @Provides
    fun completeReadingStep(
        sessions: SessionRepository,
        texts: TextRepository,
        clock: Clock,
    ): CompleteReadingStep = CompleteReadingStep(sessions, texts, clock)
}
