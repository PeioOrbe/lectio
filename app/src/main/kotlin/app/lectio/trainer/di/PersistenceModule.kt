package app.lectio.trainer.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.dataStoreFile
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.dao.BlockDao
import app.lectio.core.database.dao.SessionDao
import app.lectio.core.database.dao.TextDao
import app.lectio.core.datastore.DataStoreSettingsRepository
import app.lectio.core.datastore.UserSettings
import app.lectio.core.datastore.UserSettingsSerializer
import app.lectio.domain.SettingsRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** La raíz de la persistencia: una base de datos y un DataStore por proceso (docs/02 §1.2). */
@Module
@InstallIn(SingletonComponent::class)
object PersistenceModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): LectioDatabase = LectioDatabase.build(context)

    @Provides
    fun textDao(db: LectioDatabase): TextDao = db.textDao()

    @Provides
    fun sessionDao(db: LectioDatabase): SessionDao = db.sessionDao()

    @Provides
    fun blockDao(db: LectioDatabase): BlockDao = db.blockDao()

    @Provides
    @Singleton
    fun userSettingsStore(@ApplicationContext context: Context): DataStore<UserSettings> = DataStoreFactory.create(
        serializer = UserSettingsSerializer,
        produceFile = { context.dataStoreFile(DataStoreSettingsRepository.FILE_NAME) },
    )

    @Provides
    @Singleton
    fun settingsRepository(store: DataStore<UserSettings>): SettingsRepository = DataStoreSettingsRepository(store)
}
