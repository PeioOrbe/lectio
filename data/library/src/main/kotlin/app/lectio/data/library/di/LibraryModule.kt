package app.lectio.data.library.di

import android.content.Context
import app.lectio.core.database.dao.TextDao
import app.lectio.data.library.FileTextRepository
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
}
