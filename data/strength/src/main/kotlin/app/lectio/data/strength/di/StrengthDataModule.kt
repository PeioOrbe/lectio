package app.lectio.data.strength.di

import android.content.Context
import android.util.Log
import app.lectio.core.database.StrengthDatabase
import app.lectio.core.database.dao.StrengthDao
import app.lectio.core.datastore.DataStoreStrengthSettings
import app.lectio.data.export.StrengthBackup
import app.lectio.data.strength.RoomStrengthBackup
import app.lectio.domain.strength.StrengthSettingsRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Lo que `:data:strength` pone en el grafo (fase 12): `strength.db`, su DAO, el puerto con que la exportación y la
 * restauración la leen y escriben, y los ajustes de la fuerza. Aquí y no en `PersistenceModule` de `:app`, que es un
 * fichero que la fase 11 también toca (docs/09 G706): quien es dueño de la base la provee.
 *
 * **No provee ninguna `LastActivitySource`**: `SessionsModule` ya liga una, y dos serían un enlace duplicado. La
 * actividad de la fuerza sale por [StrengthBackup.latestActivityAt], que `SessionsModule` ya recibe para el exportador
 * y junta con la de la lectura (G712).
 */
@Module
@InstallIn(SingletonComponent::class)
object StrengthDataModule {
    /** Una por proceso: Room es dueño de su fichero. */
    @Provides
    @Singleton
    fun strengthDatabase(@ApplicationContext context: Context): StrengthDatabase = StrengthDatabase.build(context)

    @Provides
    fun strengthDao(db: StrengthDatabase): StrengthDao = db.strengthDao()

    @Provides
    @Singleton
    fun strengthBackup(db: StrengthDatabase): StrengthBackup = RoomStrengthBackup(db)

    /**
     * Uno por proceso: un DataStore es dueño de su fichero y dos instancias sobre el mismo se pisarían. Un fichero que
     * no se puede leer se aparta a `.corrupt` y se siguen los valores de fábrica (docs/03 §5.1); el aviso va a logcat
     * con el nombre del fichero y la clase del error, nunca con su contenido.
     */
    @Provides
    @Singleton
    fun strengthSettings(@ApplicationContext context: Context): StrengthSettingsRepository =
        DataStoreStrengthSettings.create(context, warn = { Log.w(TAG, it) })

    private const val TAG = "LectioStrength"
}
