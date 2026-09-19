package app.lectio.data.ingest.pdf.di

import app.lectio.data.ingest.pdf.PdfDocumentExtractor
import app.lectio.domain.DocumentExtractor
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

/**
 * El extractor de PDF entra en el conjunto de extractores (docs/05 §2): el caso de uso de importar
 * recibe `Set<DocumentExtractor>` y elige por `canRead`, sin saber qué formatos hay.
 */
@Module
@InstallIn(SingletonComponent::class)
interface PdfIngestModule {
    @Binds
    @IntoSet
    fun pdfExtractor(extractor: PdfDocumentExtractor): DocumentExtractor
}
