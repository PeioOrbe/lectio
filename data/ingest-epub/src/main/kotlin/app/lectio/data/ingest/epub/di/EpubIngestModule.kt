package app.lectio.data.ingest.epub.di

import app.lectio.data.ingest.epub.EpubDocumentExtractor
import app.lectio.domain.DocumentExtractor
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

/**
 * El extractor de EPUB entra en el conjunto de extractores (docs/05 §2): el caso de uso de importar recibe
 * `Set<DocumentExtractor>` y elige por `canRead`, sin saber qué formatos hay. Como ese conjunto no tiene
 * orden, los `canRead` no se pisan: el de texto deja de reclamar un `.epub` aunque el sistema diga que es
 * `text/plain` (G598).
 */
@Module
@InstallIn(SingletonComponent::class)
interface EpubIngestModule {
    @Binds
    @IntoSet
    fun epubExtractor(extractor: EpubDocumentExtractor): DocumentExtractor
}
