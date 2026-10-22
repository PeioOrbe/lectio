package app.lectio.data.sessions.di

import app.lectio.core.database.dao.BookmarkDao
import app.lectio.core.database.dao.HighlightDao
import app.lectio.data.sessions.RoomBookmarkRepository
import app.lectio.data.sessions.RoomHighlightRepository
import app.lectio.domain.BookmarkRepository
import app.lectio.domain.HighlightRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Las marcas del lector cómodo (fase 11, G594): **solo los dos repositorios**, sobre `bookmark` y
 * `highlight` (v12).
 *
 * **Módulo propio y no un `@Provides` más en [SessionsModule]**, por lo mismo que [BookQuizDataModule]:
 * una marca no es una sesión ni una medida, y tenerla en el módulo de las sesiones invitaría a leerla
 * como una.
 *
 * **Los DAO llegan inyectados**: los provee `PersistenceModule` de `:app` junto a los demás, así que la
 * decisión de qué sale de [app.lectio.core.database.LectioDatabase] se lee en un solo sitio.
 */
@Module
@InstallIn(SingletonComponent::class)
object AnnotationDataModule {

    /** Uno por proceso, como el resto de repositorios: es el que habla con la base. */
    @Provides
    @Singleton
    fun bookmarkRepository(bookmarks: BookmarkDao): BookmarkRepository = RoomBookmarkRepository(bookmarks)

    @Provides
    @Singleton
    fun highlightRepository(highlights: HighlightDao): HighlightRepository = RoomHighlightRepository(highlights)
}
