package app.lectio.data.export.di

import android.content.Context
import android.os.Build
import app.lectio.data.export.MediaStoreDailyBackup
import app.lectio.data.export.MediaStoreDocumentsFolder
import app.lectio.domain.DailyBackupStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

/**
 * Quien escribe la copia diaria en `Documents/Lectio/` (docs/03 §5.2).
 *
 * Es el único `@Provides` de este módulo: `:data:export` da forma a los datos y no lee ninguna base, así
 * que lo demás de la exportación se provee donde están las bases (`:data:sessions`).
 *
 * **`Build.VERSION.SDK_INT` entra como parámetro y no se lee dentro de la clase** para que la política
 * de «por debajo de la 29 no hay copia» se pueda probar en las dos versiones sin un emulador.
 */
@Module
@InstallIn(SingletonComponent::class)
object DailyBackupModule {
    @Provides
    @Singleton
    fun dailyBackupStore(
        @ApplicationContext context: Context,
        clock: Clock,
    ): DailyBackupStore = MediaStoreDailyBackup(
        documents = MediaStoreDocumentsFolder(context),
        clock = clock,
        sdkInt = Build.VERSION.SDK_INT,
    )
}
