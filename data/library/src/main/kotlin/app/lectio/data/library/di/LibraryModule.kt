package app.lectio.data.library.di

import android.content.Context
import app.lectio.core.database.dao.TextDao
import app.lectio.data.library.FileTextAssetRepository
import app.lectio.data.library.FileTextBodyStore
import app.lectio.data.library.FileTextRepository
import app.lectio.data.library.SafWatchedFolderSource
import app.lectio.domain.TextAssetRepository
import app.lectio.domain.TextBodyStore
import app.lectio.domain.TextRepository
import app.lectio.domain.WatchedFolderSource
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object LibraryModule {
    /** Donde [FileTextAssetRepository] escribe antes de cambiar de nombre (`replaceDurably`). */
    private const val ASSET_WRITES_DIR = "text-asset-writes"

    @Provides
    @Singleton
    fun textRepository(
        @ApplicationContext context: Context,
        dao: TextDao,
    ): TextRepository = FileTextRepository(context.filesDir, dao)

    /**
     * Los estilos y la portada de cada texto (fase 11, G591 y G593), en el mismo `filesDir` que el cuerpo. Sus
     * temporales, en `noBackupFilesDir`: Android no lo respalda nunca, ni en la nube ni en la transferencia, y
     * cuelga del mismo directorio de datos que `filesDir`, así que el cambio de nombre sigue siendo atómico.
     */
    @Provides
    @Singleton
    fun textAssetRepository(
        @ApplicationContext context: Context,
        dao: TextDao,
    ): TextAssetRepository = FileTextAssetRepository(
        filesDir = context.filesDir,
        temporaryDir = File(context.noBackupFilesDir, ASSET_WRITES_DIR),
        dao = dao,
    )

    /** Solo para la restauración: si el cuerpo de un texto está en el disco (docs/03 §5.1). */
    @Provides
    @Singleton
    fun textBodyStore(@ApplicationContext context: Context): TextBodyStore = FileTextBodyStore(context.filesDir)

    /**
     * La carpeta vigilada (G615) por el Storage Access Framework: solo el permiso persistente de lectura que el
     * sistema da sobre el árbol elegido, sin permiso de almacenamiento ni red (CLAUDE.md, regla 7).
     */
    @Provides
    @Singleton
    fun watchedFolderSource(@ApplicationContext context: Context): WatchedFolderSource =
        SafWatchedFolderSource(context)
}
