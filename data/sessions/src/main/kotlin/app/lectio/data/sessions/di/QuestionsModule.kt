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
import app.lectio.engine.tokenizer.LanguageProfile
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
 * **El remoto y el del dispositivo no se montan en el resolutor**, y un `null` aquí significa «no
 * disponible», que es lo que el resolutor entiende. El del dispositivo no se hace (docs/10 §149); el
 * modelo del PC (`:qgen:remote`, fase 9) sí está en el grafo, pero no entra aquí, porque docs/10 §145
 * manda que sus preguntas no pasen por el `QuestionResolver`: son del cuestionario del libro, que no
 * es una medida, y viven en `SummaryModule`.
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

    /**
     * El heurístico local de docs/06 §3: sin red y sin descargas, así que siempre está. Con el perfil del
     * idioma **con su lista de frecuencias** (G920): sin ella ninguna palabra es rara, y el criterio de
     * «misma clase de frecuencia» de los distractores nunca actuaba.
     */
    @Provides
    @Singleton
    fun localGenerator(profile: LanguageProfile): QuestionGenerator = LocalHeuristicGenerator(profile)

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
