package app.lectio.data.sessions.di

import app.lectio.core.database.dao.BookQuizDao
import app.lectio.data.sessions.RoomBookQuizRepository
import app.lectio.domain.BookQuizRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * El cuestionario del libro (fase 9): **solo el repositorio**, sobre `book_quiz` y `book_quiz_item` (v11).
 *
 * **Módulo propio y no un `@Provides` más en [SessionsModule]**, por lo mismo que [DashboardModule]: el
 * cuestionario no es una sesión ni una medida, y tenerlo en el módulo de las sesiones invitaría a leerlo
 * como una. Los casos de uso que lo usan —empezar, entregar y la oferta de la ficha— se montan en `:app`
 * (`BookQuizModule`), que es donde están los demás casos de uso de las pantallas.
 *
 * **El DAO llega inyectado**: lo provee `PersistenceModule` de `:app` junto a los demás DAO, como
 * [QuestionsModule] recibe los suyos. Así la decisión de qué sale de [app.lectio.core.database.LectioDatabase]
 * se lee en un solo sitio.
 *
 * Aquí no hay ningún puerto a null ni ninguno opcional: la guarda `OptionalPortsTest` solo lee
 * `app/src/main/.../di`, así que este módulo queda fuera de ella y no puede apoyarse en que alguien lo mire.
 */
@Module
@InstallIn(SingletonComponent::class)
object BookQuizDataModule {

    /** Uno por proceso, como el resto de repositorios: es el que habla con la base. */
    @Provides
    @Singleton
    fun bookQuizRepository(quizzes: BookQuizDao): BookQuizRepository = RoomBookQuizRepository(quizzes)
}
