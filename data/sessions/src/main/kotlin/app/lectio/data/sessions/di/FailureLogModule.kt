package app.lectio.data.sessions.di

import app.lectio.data.sessions.FailureLog
import app.lectio.domain.FailureLogReader
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * El registro local de fallos (docs/10 §30b) visto como el puerto de lectura de `:domain`.
 *
 * [FailureLog] se construye solo (`@Inject` y `@Singleton`): quien escribe —`LectioApplication` y
 * [app.lectio.data.sessions.SummaryQueueWorker]— lo recibe tal cual, y quien solo lee, Ajustes, recibe
 * [FailureLogReader] y no depende de ninguna clase de la capa de datos.
 *
 * **Módulo propio y no un enlace más en [SessionsModule]**, por lo mismo que [DashboardModule] y
 * [BookQuizDataModule]: el registro de fallos no es una sesión, y así cada módulo se lee en su sitio.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class FailureLogModule {

    @Binds
    abstract fun failureLogReader(log: FailureLog): FailureLogReader
}
