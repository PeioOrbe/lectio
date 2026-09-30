package app.lectio.trainer.di

import app.lectio.domain.BookGenerationStatus
import app.lectio.domain.BookQuizRepository
import app.lectio.domain.CompleteBookQuiz
import app.lectio.domain.IdSource
import app.lectio.domain.ObserveBookQuizOffer
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.SeedSource
import app.lectio.domain.StartBookQuiz
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock

/**
 * El cuestionario del libro (fase 9, docs/08 §8): ofrecerlo, empezarlo o retomarlo, y entregarlo. **No
 * es una medida**, y el grafo lo deja ver: ninguno de los tres recibe un puerto que escriba sesiones,
 * respuestas del cuestionario de siempre o el adaptativo, así que no hay por dónde contar sus respuestas
 * en ninguna media. Tampoco leen los ajustes: si la función está encendida y si deja enviar sale solo de
 * `BookGeneration.access`.
 *
 * Sus puertos ya están en el grafo y aquí no se vuelve a decidir de dónde salen: [BookQuizRepository] lo
 * provee `:data:sessions`, y [BookGenerationStatus] —lo que el modelo del PC tiene pendiente— también,
 * junto a la cola del modelo. Como en [DomainModule], el dominio no lleva anotaciones y se construye aquí;
 * aparte de [ReadingFlowModule] para que cada módulo de Hilt diga una sola cosa.
 */
@Module
@InstallIn(SingletonComponent::class)
object BookQuizModule {
    /** Lo que la ficha enseña del cuestionario, al día; el cuestionario lo mira mientras espera. Solo lee. */
    @Provides
    fun observeBookQuizOffer(
        overview: ObserveTextOverview,
        quizzes: BookQuizRepository,
        generation: BookGenerationStatus,
    ): ObserveBookQuizOffer = ObserveBookQuizOffer(overview, quizzes, generation)

    /**
     * Empezar uno, o retomar con las mismas preguntas el que quedó sin entregar con el mismo alcance. La
     * semilla de [SeedSource] se guarda en `book_quiz.seed` (CLAUDE.md: nada de aleatoriedad sin semilla).
     */
    @Provides
    @Suppress("LongParameterList") // los tres puertos, los ids, las semillas y el reloj, cada uno con su nombre
    fun startBookQuiz(
        overview: ObserveTextOverview,
        quizzes: BookQuizRepository,
        generation: BookGenerationStatus,
        ids: IdSource,
        seeds: SeedSource,
        clock: Clock,
    ): StartBookQuiz = StartBookQuiz(overview, quizzes, generation, ids, seeds, clock)

    /** Entregar: corrige contra la correcta enseñada y guarda de una vez; un doble toque no corrige dos veces. */
    @Provides
    fun completeBookQuiz(
        quizzes: BookQuizRepository,
        clock: Clock,
    ): CompleteBookQuiz = CompleteBookQuiz(quizzes, clock)
}
