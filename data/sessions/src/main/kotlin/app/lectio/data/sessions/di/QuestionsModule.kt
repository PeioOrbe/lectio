package app.lectio.data.sessions.di

import app.lectio.core.database.dao.AnswerDao
import app.lectio.core.database.dao.QuestionDao
import app.lectio.data.sessions.RoomQuestionRepository
import app.lectio.domain.CuratedSource
import app.lectio.domain.PrepareQuestions
import app.lectio.domain.QuestionRepository
import app.lectio.domain.QuestionResolver
import app.lectio.domain.ScoreAnswers
import app.lectio.domain.StoredCuratedSource
import app.lectio.domain.StoredQuestionSetCache
import app.lectio.domain.TextRepository
import app.lectio.qgen.api.QuestionGenerator
import app.lectio.qgen.api.QuestionSetCache
import app.lectio.qgen.local.LocalHeuristicGenerator
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

/**
 * Preguntas, respuestas y la política que decide cuáles se usan (docs/06 §1).
 *
 * **El remoto y el del dispositivo no se montan**: son de fases posteriores, y un `null` aquí
 * significa «no disponible», que es lo que el resolutor entiende. Dejarlos fuera es también lo
 * que mantiene la regla 7 de `CLAUDE.md` —el permiso `INTERNET` solo en `:qgen:remote`— sin
 * necesidad de vigilarla: el módulo no está en el grafo.
 */
@Module
@InstallIn(SingletonComponent::class)
object QuestionsModule {

    @Provides
    @Singleton
    fun questionRepository(
        questions: QuestionDao,
        answers: AnswerDao,
        clock: Clock,
    ): QuestionRepository = RoomQuestionRepository(questions, answers, clock)

    @Provides
    @Singleton
    fun curatedSource(questions: QuestionRepository): CuratedSource = StoredCuratedSource(questions)

    @Provides
    @Singleton
    fun questionSetCache(questions: QuestionRepository): QuestionSetCache = StoredQuestionSetCache(questions)

    /** El heurístico local de docs/06 §3: sin red y sin descargas, así que siempre está. */
    @Provides
    @Singleton
    fun localGenerator(): QuestionGenerator = LocalHeuristicGenerator()

    @Provides
    @Singleton
    fun questionResolver(
        curated: CuratedSource,
        local: QuestionGenerator,
        cache: QuestionSetCache,
    ): QuestionResolver = QuestionResolver(curated = curated, local = local, cache = cache)

    @Provides
    fun prepareQuestions(
        resolver: QuestionResolver,
        questions: QuestionRepository,
        texts: TextRepository,
    ): PrepareQuestions = PrepareQuestions(resolver, questions, texts)

    @Provides
    fun scoreAnswers(questions: QuestionRepository): ScoreAnswers = ScoreAnswers(questions)
}
