package app.lectio.trainer.di

import app.lectio.domain.ObserveBookProgress
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.SessionRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * La lectura de corrido (fase 9): dónde sigue un libro, con la palabra, el capítulo, la página y el
 * porcentaje. Va aparte de [LibraryUseCasesModule], que lleva la ficha por trozos y de donde sale
 * [ObserveTextOverview], para que cada módulo de Hilt diga una sola cosa; y como en [DomainModule], el
 * dominio no lleva anotaciones y se construye aquí.
 */
@Module
@InstallIn(SingletonComponent::class)
object ReadingFlowModule {
    /**
     * El marcador y el lugar en el libro de un texto, al día: lo piden el inicio, la ficha y el lector.
     * La palabra sale de [SessionRepository.lastWordReadIn], una consulta por emisión; sin ese puerto
     * «Seguir leyendo» no sabría por qué palabra va.
     */
    @Provides
    fun observeBookProgress(
        overview: ObserveTextOverview,
        sessions: SessionRepository,
    ): ObserveBookProgress = ObserveBookProgress(overview, sessions)
}
