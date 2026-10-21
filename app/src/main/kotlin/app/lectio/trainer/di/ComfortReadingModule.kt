package app.lectio.trainer.di

import app.lectio.domain.BookSummaryEnqueuer
import app.lectio.domain.BookmarkRepository
import app.lectio.domain.ComfortSessions
import app.lectio.domain.EnsureSegments
import app.lectio.domain.FindFirstUnread
import app.lectio.domain.HighlightRepository
import app.lectio.domain.IdSource
import app.lectio.domain.MarkActions
import app.lectio.domain.ObserveTextMarks
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.OpenComfortBook
import app.lectio.domain.PrepareReading
import app.lectio.domain.RecordComfortFragment
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.TextAssetRepository
import app.lectio.domain.TextRepository
import app.lectio.engine.tokenizer.LanguageProfile
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock

/**
 * El lector en páginas (fase 11, capa D): los casos de uso que pide `BookReaderViewModel` y que no estaban ya en el
 * grafo. Como en [DomainModule], el dominio no lleva anotaciones y se construye aquí; va aparte para que cada módulo
 * de Hilt diga una sola cosa, y aquí la cosa es **leer a gusto, fuera de la medida** (G577).
 *
 * El grafo lo deja ver: ninguno de estos recibe el adaptativo, su cierre (`ApplySessionOutcome`), la sugerencia de
 * partida ni la retención, y ninguno toma la puerta de la presentación —la cola del PC solo mira si está ocupada
 * para no despertarse mientras se presenta—, que es lo que `BookReaderIsolationTest` prohíbe en
 * `:feature:bookreader` (G578, G587). Las sesiones cómodas se abren y se cierran por la puerta de siempre
 * ([SessionLifecycle]), que decide la exclusión y que no sumen al perfil.
 *
 * Lo demás que pide el lector ya está y aquí no se vuelve a decidir de dónde sale: el ritmo del libro
 * (`ComfortHistory`) lo provee `ComfortDataModule` en `:data:sessions`; el marcador (`ObserveBookProgress`),
 * [ReadingFlowModule]; la oferta de preguntas (`ObserveBookQuizOffer`), [BookQuizModule]; el resumen del texto
 * ([ObserveTextOverview]), [LibraryUseCasesModule]; y la fábrica de páginas (`PaginatorFactory`) se inyecta sola.
 */
@Module
@InstallIn(SingletonComponent::class)
object ComfortReadingModule {
    /** Guardar cada fragmento leído en páginas (G584): el tramo de palabras y su tiempo activo. */
    @Provides
    fun recordComfortFragment(
        sessions: SessionRepository,
        ids: IdSource,
        clock: Clock,
    ): RecordComfortFragment = RecordComfortFragment(sessions, ids, clock)

    /**
     * Las sesiones de una apertura del lector: la configuración congelada de cada una sin sortear semilla (G635), la
     * tanda que las une y la cola del PC al cerrar cada trozo leído entero ([BookSummaryEnqueuer.enqueueRead], G606):
     * el lector en páginas no toma la puerta de la presentación, así que la cola no lo encontraría al soltarse.
     */
    @Provides
    @Suppress("LongParameterList") // los siete puertos de ComfortSessions, cada uno con su papel en su KDoc
    fun comfortSessions(
        prepare: PrepareReading,
        lifecycle: SessionLifecycle,
        record: RecordComfortFragment,
        sessions: SessionRepository,
        enqueuer: BookSummaryEnqueuer,
        settings: SettingsRepository,
        profile: LanguageProfile,
    ): ComfortSessions = ComfortSessions(prepare, lifecycle, record, sessions, enqueuer, settings, profile)

    /** Abrir un libro, o decir por qué no (G579): un curado o uno quitado no se abren por ningún camino. */
    @Provides
    fun openComfortBook(
        texts: TextRepository,
        assets: TextAssetRepository,
        ensureSegments: EnsureSegments,
        profile: LanguageProfile,
    ): OpenComfortBook = OpenComfortBook(texts, assets, ensureSegments, profile)

    /** «Ir al primero sin leer» de la página «Fin» (G583). */
    @Provides
    fun findFirstUnread(
        overview: ObserveTextOverview,
        sessions: SessionRepository,
    ): FindFirstUnread = FindFirstUnread(overview, sessions)

    /** Los marcadores y los subrayados de un texto, al día. Solo lee. */
    @Provides
    fun observeTextMarks(
        bookmarks: BookmarkRepository,
        highlights: HighlightRepository,
    ): ObserveTextMarks = ObserveTextMarks(bookmarks, highlights)

    /** Poner y quitar marcadores, subrayar y anotar: no escriben ninguna sesión. */
    @Provides
    fun markActions(
        bookmarks: BookmarkRepository,
        highlights: HighlightRepository,
        ids: IdSource,
        clock: Clock,
    ): MarkActions = MarkActions(bookmarks, highlights, ids, clock)
}
