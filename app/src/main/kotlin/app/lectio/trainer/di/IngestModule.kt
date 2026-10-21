package app.lectio.trainer.di

import app.lectio.domain.DocumentExtractor
import app.lectio.domain.IdSource
import app.lectio.domain.ImportDocument
import app.lectio.domain.SettingsRepository
import app.lectio.domain.TextAssetRepository
import app.lectio.domain.TextRepository
import app.lectio.engine.tokenizer.LanguageProfile
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds
import java.time.Clock

/**
 * Los extractores de la ingesta (docs/05 §2): uno por familia de formatos, cada uno en su módulo
 * (`:data:ingest-pdf`, `:data:ingest-text`), que lo añade al conjunto con `@Binds @IntoSet`. La app
 * no los nombra: importar elige el que dice `canRead`.
 */
@Module
@InstallIn(SingletonComponent::class)
interface DocumentExtractorsModule {
    /**
     * El conjunto existe aunque ningún módulo aporte todavía un extractor: entonces importar dice
     * que no sabe leer el fichero, y el grafo no deja de compilar.
     */
    @Multibinds
    fun documentExtractors(): Set<DocumentExtractor>
}

/** Importar un fichero (docs/05 §1): extraer, revisar y guardar, con los extractores del conjunto. */
@Module
@InstallIn(SingletonComponent::class)
object IngestModule {
    @Suppress("LongParameterList") // los del constructor de ImportDocument, ni uno más
    @Provides
    fun importDocument(
        extractors: Set<@JvmSuppressWildcards DocumentExtractor>,
        texts: TextRepository,
        assets: TextAssetRepository,
        settings: SettingsRepository,
        profile: LanguageProfile,
        clock: Clock,
        ids: IdSource,
    ): ImportDocument = ImportDocument(extractors, texts, assets, settings, profile, clock, ids)
}
