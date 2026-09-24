package app.lectio.trainer.di

import app.lectio.domain.PrepareQuestions
import app.lectio.domain.PrepareStepQuestions
import app.lectio.domain.QuestionRepository
import app.lectio.domain.ScoreStepQuestions
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.TextRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock

/**
 * Las preguntas de un paso `TEST` de una sesión con plan (fase 6, docs/fase-6-diseno.md §3.4): prepararlas
 * al llegar al paso, con el reparto 3 + 3 del par y su retención, y puntuarlas con el paso en una
 * transacción. Las usa el cuestionario cuando la navegación le pasa un `stepIndex`. Aparte de
 * [SessionPlanModule], que es el plan y el anfitrión, como en [DomainModule] el dominio no lleva
 * anotaciones y se construye aquí.
 */
@Module
@InstallIn(SingletonComponent::class)
object StepQuestionsModule {
    @Provides
    fun prepareStepQuestions(
        sessions: SessionRepository,
        texts: TextRepository,
        questions: QuestionRepository,
        prepare: PrepareQuestions,
        clock: Clock,
    ): PrepareStepQuestions = PrepareStepQuestions(sessions, texts, questions, prepare, clock)

    @Provides
    fun scoreStepQuestions(
        sessions: SessionRepository,
        questions: QuestionRepository,
        settings: SettingsRepository,
        clock: Clock,
    ): ScoreStepQuestions = ScoreStepQuestions(sessions, questions, settings, clock)
}
