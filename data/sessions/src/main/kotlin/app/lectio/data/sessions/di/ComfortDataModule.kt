package app.lectio.data.sessions.di

import app.lectio.core.database.dao.SessionDao
import app.lectio.data.sessions.RoomComfortHistory
import app.lectio.domain.ComfortHistory
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * El lector cómodo (fase 11): **solo el puerto del ritmo** de un libro en páginas ([ComfortHistory], G608), sobre
 * los fragmentos `COMFORT` de `session_block`.
 *
 * **Módulo propio y no un `@Provides` más en [SessionsModule]**, por lo mismo que [AnnotationDataModule]: leer en
 * páginas no es entrenar ni una medida (G577), y tenerlo en el módulo de las sesiones invitaría a leer su ritmo como
 * una. Los casos de uso del lector cómodo, que montan las sesiones cómodas sobre los puertos de [SessionsModule], se
 * montan en `:app` con su pantalla.
 *
 * **El DAO llega inyectado**: lo provee `PersistenceModule` de `:app` junto a los demás, así que la decisión de qué
 * sale de [app.lectio.core.database.LectioDatabase] se lee en un solo sitio.
 */
@Module
@InstallIn(SingletonComponent::class)
object ComfortDataModule {

    /** Uno por proceso, como el resto de repositorios: es el que habla con la base. */
    @Provides
    @Singleton
    fun comfortHistory(sessions: SessionDao): ComfortHistory = RoomComfortHistory(sessions)
}
