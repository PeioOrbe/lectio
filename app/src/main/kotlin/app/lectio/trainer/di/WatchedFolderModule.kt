package app.lectio.trainer.di

import app.lectio.domain.ImportDocument
import app.lectio.domain.SettingsRepository
import app.lectio.domain.WatchedFolder
import app.lectio.domain.WatchedFolderSource
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * La carpeta vigilada (fase 11, G615, G648): la revisa la biblioteca. Su fuente, el Storage Access Framework, la
 * provee `:data:library`; aquí solo se decide **qué es importable**, y es `ImportDocument::canRead`, la misma regla
 * que la importación, para que la biblioteca no anuncie como nuevo lo que importar rechaza (G309).
 */
@Module
@InstallIn(SingletonComponent::class)
object WatchedFolderModule {
    @Provides
    fun watchedFolder(
        settings: SettingsRepository,
        source: WatchedFolderSource,
        importDocument: ImportDocument,
    ): WatchedFolder = WatchedFolder(settings, source, importDocument::canRead)
}
