package app.lectio.trainer.di

import app.lectio.domain.ChangeGenre
import app.lectio.domain.EnsureSegments
import app.lectio.domain.FindFreshChunk
import app.lectio.domain.IdSource
import app.lectio.domain.ObserveCorpus
import app.lectio.domain.ObserveLibrary
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.ObserveTextReadings
import app.lectio.domain.ObserveTimeReadInPages
import app.lectio.domain.PruneTimingSamples
import app.lectio.domain.QuestionRepository
import app.lectio.domain.RemoveText
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.TextRepository
import app.lectio.engine.tokenizer.LanguageProfile
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock

/**
 * Los casos de uso de la biblioteca y del progreso por trozos (docs/05 §6, docs/10 §70d), y la poda
 * de las muestras de timing (docs/10 §29b). Como en [DomainModule], el dominio no lleva anotaciones
 * y se construye aquí; van aparte para que cada módulo de Hilt diga una sola cosa.
 */
@Module
@InstallIn(SingletonComponent::class)
object LibraryUseCasesModule {
    @Provides
    fun observeLibrary(
        texts: TextRepository,
        sessions: SessionRepository,
    ): ObserveLibrary = ObserveLibrary(texts, sessions)

    @Provides
    fun observeTextOverview(
        texts: TextRepository,
        sessions: SessionRepository,
    ): ObserveTextOverview = ObserveTextOverview(texts, sessions)

    /** Las lecturas de un texto para su ficha: los pasos que lo leyeron, de cualquier sesión (fase 6). */
    @Provides
    fun observeTextReadings(
        sessions: SessionRepository,
        questions: QuestionRepository,
    ): ObserveTextReadings = ObserveTextReadings(sessions, questions)

    /**
     * La pestaña «Corpus» de la biblioteca (G647): los curados con su estado y la comprensión de su primera lectura.
     */
    @Provides
    fun observeCorpus(readings: ObserveTextReadings): ObserveCorpus = ObserveCorpus(readings)

    /** El tiempo leído en páginas de un texto, para el pie de «Capítulos» de la ficha (G656): tiempo, nunca un WPM. */
    @Provides
    fun observeTimeReadInPages(sessions: SessionRepository): ObserveTimeReadInPages = ObserveTimeReadInPages(sessions)

    /** El trozo que «Medir» propone en la ficha: el primero que nadie ha empezado (G669). */
    @Provides
    fun findFreshChunk(sessions: SessionRepository): FindFreshChunk = FindFreshChunk(sessions)

    @Provides
    fun removeText(
        texts: TextRepository,
        sessions: SessionRepository,
        clock: Clock,
    ): RemoveText = RemoveText(texts, sessions, clock)

    @Provides
    fun changeGenre(texts: TextRepository): ChangeGenre = ChangeGenre(texts)

    @Provides
    fun ensureSegments(
        texts: TextRepository,
        settings: SettingsRepository,
        profile: LanguageProfile,
        ids: IdSource,
    ): EnsureSegments = EnsureSegments(texts, settings, profile, ids)

    @Provides
    fun pruneTimingSamples(
        sessions: SessionRepository,
        clock: Clock,
    ): PruneTimingSamples = PruneTimingSamples(sessions, clock)
}
