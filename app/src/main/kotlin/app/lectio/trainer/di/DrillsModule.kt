package app.lectio.trainer.di

import app.lectio.domain.DrillRepository
import app.lectio.domain.IdSource
import app.lectio.domain.RecordDrillRun
import app.lectio.domain.SessionRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock

/**
 * Los casos de uso de los ejercicios (fase 6, docs/04 §8 y docs/07 §4–§5), construidos como los de
 * [DomainModule]: Kotlin puro sin anotaciones. Las palabras de los estímulos (`WordPoolSource`) las da
 * `:data:sessions`, junto a los resultados.
 */
@Module
@InstallIn(SingletonComponent::class)
object DrillsModule {
    /** Una pasada de un ejercicio, entera y de una vez (docs/fase-6-diseno.md §6). */
    @Provides
    fun recordDrillRun(
        drills: DrillRepository,
        sessions: SessionRepository,
        ids: IdSource,
        clock: Clock,
    ): RecordDrillRun = RecordDrillRun(drills, sessions, ids, clock)
}
