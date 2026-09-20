package app.lectio.data.corpus.di

import android.content.Context
import app.lectio.data.corpus.AssetCorpusCatalog
import app.lectio.data.corpus.CuratedCorpusReader
import app.lectio.domain.CorpusCatalog
import app.lectio.domain.IdSource
import app.lectio.domain.ImportCuratedText
import app.lectio.domain.LoadCorpus
import app.lectio.domain.QuestionRepository
import app.lectio.domain.TextRepository
import app.lectio.engine.tokenizer.LanguageProfile
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object CorpusModule {

    @Provides
    @Singleton
    fun catalog(@ApplicationContext context: Context): CorpusCatalog = AssetCorpusCatalog(context)

    /**
     * El lector del fichero se construye aquí y no se publica como dependencia: nadie más lo
     * necesita, y así el proveedor se queda en cinco parámetros.
     */
    @Provides
    @Singleton
    fun importCuratedText(
        texts: TextRepository,
        questions: QuestionRepository,
        profile: LanguageProfile,
        clock: Clock,
        ids: IdSource,
    ): ImportCuratedText = ImportCuratedText(texts, questions, CuratedCorpusReader(), profile, clock, ids)

    @Provides
    @Singleton
    fun loadCorpus(
        catalog: CorpusCatalog,
        importer: ImportCuratedText,
    ): LoadCorpus = LoadCorpus(catalog, importer)
}
