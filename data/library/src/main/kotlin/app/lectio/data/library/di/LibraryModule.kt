package app.lectio.data.library.di

import android.content.Context
import app.lectio.core.database.dao.TextDao
import app.lectio.data.library.FileTextAssetRepository
import app.lectio.data.library.FileTextBodyStore
import app.lectio.data.library.FileTextRepository
import app.lectio.domain.TextAssetRepository
import app.lectio.domain.TextBodyStore
import app.lectio.domain.TextRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object LibraryModule {
    @Provides
    @Singleton
    fun textRepository(
        @ApplicationContext context: Context,
        dao: TextDao,
    ): TextRepository = FileTextRepository(context.filesDir, dao)

    /** Los estilos y la portada de cada texto (fase 11, G591 y G593), en el mismo `filesDir` que el cuerpo. */
    @Provides
    @Singleton
    fun textAssetRepository(
        @ApplicationContext context: Context,
        dao: TextDao,
    ): TextAssetRepository = FileTextAssetRepository(context.filesDir, dao)

    /** Solo para la restauración: si el cuerpo de un texto está en el disco (docs/03 §5.1). */
    @Provides
    @Singleton
    fun textBodyStore(@ApplicationContext context: Context): TextBodyStore = FileTextBodyStore(context.filesDir)
}
