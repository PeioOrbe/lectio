package app.lectio.data.strength.remote.di

import app.lectio.data.strength.remote.OkHttpStrengthPcLink
import app.lectio.domain.strength.StrengthPcLink
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * El enlace con el PC de la fuerza en el grafo (fase 12, contrato de la capa B, §4.2; G745). Es el único `@Provides`
 * del módulo: los casos de uso que lo usan, y que deciden qué se manda y cuándo, son de `:domain` y se montan en `:app`
 * (`StrengthModule`).
 *
 * `@Singleton` porque el enlace tiene **un solo cliente** de OkHttp para toda la app, con su reserva de conexiones y
 * sus hilos: uno por quien lo pida los multiplicaría. Y entrar en el grafo es lo que mete `INTERNET` en el manifiesto
 * fusionado desde este módulo (regla 7): hasta que `:app` dependa de él, el permiso no llega por aquí.
 */
@Module
@InstallIn(SingletonComponent::class)
object StrengthRemoteModule {
    @Provides
    @Singleton
    fun strengthPcLink(): StrengthPcLink = OkHttpStrengthPcLink()
}
