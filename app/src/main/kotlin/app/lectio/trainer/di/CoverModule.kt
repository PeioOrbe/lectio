package app.lectio.trainer.di

import app.lectio.domain.AssetCoverLookup
import app.lectio.domain.CoverLookup
import app.lectio.domain.TextAssetRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Las portadas reales (fase 11, G639, G666): dónde está la de cada texto, para la biblioteca, la ficha, el inicio y
 * el lector cómodo. Va aparte para que cada módulo de Hilt diga una sola cosa.
 */
@Module
@InstallIn(SingletonComponent::class)
object CoverModule {
    /**
     * Una para toda la app: recuerda las portadas encontradas, y ese recuerdo solo sirve si todas las pantallas
     * preguntan a la misma. Las que faltan las recuerda cada ViewModel (G666).
     */
    @Provides
    @Singleton
    fun coverLookup(assets: TextAssetRepository): CoverLookup = AssetCoverLookup(assets)
}
