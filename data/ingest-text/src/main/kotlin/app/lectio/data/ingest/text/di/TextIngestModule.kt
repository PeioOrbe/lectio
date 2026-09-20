package app.lectio.data.ingest.text.di

import app.lectio.data.ingest.text.TextDocumentExtractor
import app.lectio.domain.DocumentExtractor
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

/**
 * El extractor de TXT y Markdown entra en el conjunto de [DocumentExtractor]; el caso de uso de
 * importar elige de ese conjunto el que dice `canRead` (docs/05 §2).
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class TextIngestModule {
    @Binds
    @IntoSet
    abstract fun textExtractor(extractor: TextDocumentExtractor): DocumentExtractor
}
