package app.lectio.qgen.remote.di

import app.lectio.qgen.api.BookQuestionModel
import app.lectio.qgen.remote.OllamaBookQuestionModel
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * El modelo del PC en el grafo (docs/10 §145–§148). Es el único `@Provides` del módulo: la cola que lo usa,
 * y que decide qué se envía y cuándo, es de `:domain` y se monta en `:data:sessions`.
 *
 * Entrar en el grafo es lo que mete `INTERNET` en el manifiesto fusionado de la app (regla 7): hasta que
 * `:app` dependa de este módulo, el permiso no está en el APK.
 */
@Module
@InstallIn(SingletonComponent::class)
object RemoteModelModule {
    @Provides
    @Singleton
    fun bookQuestionModel(): BookQuestionModel = OllamaBookQuestionModel()
}
