package app.lectio.data.sessions.di

import app.lectio.core.database.dao.AdaptiveDao
import app.lectio.core.database.dao.BlockDao
import app.lectio.core.database.dao.DrillDao
import app.lectio.core.database.dao.FatigueDao
import app.lectio.core.database.dao.LevelDao
import app.lectio.core.database.dao.ProfileDao
import app.lectio.core.database.dao.RetentionDao
import app.lectio.core.database.dao.SessionDao
import app.lectio.core.database.dao.TimingDao
import app.lectio.data.sessions.FrequencyWordPoolSource
import app.lectio.data.sessions.RoomAdaptiveRepository
import app.lectio.data.sessions.RoomDrillRepository
import app.lectio.data.sessions.RoomFatigueRepository
import app.lectio.data.sessions.RoomLevelRepository
import app.lectio.data.sessions.RoomProfileRepository
import app.lectio.data.sessions.RoomRetentionRepository
import app.lectio.data.sessions.RoomSessionRepository
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.DrillRepository
import app.lectio.domain.FatigueRepository
import app.lectio.domain.LevelRepository
import app.lectio.domain.ProfileRepository
import app.lectio.domain.RetentionRepository
import app.lectio.domain.SessionRepository
import app.lectio.domain.WordPoolSource
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

/**
 * Las sesiones y, desde la fase 5, lo que el adaptativo guarda con ellas: fatiga, estado, niveles y
 * perfil. Desde la fase 6, los ejercicios y las palabras de sus estímulos.
 */
@Module
@InstallIn(SingletonComponent::class)
object SessionsModule {
    @Provides
    @Singleton
    fun sessionRepository(
        sessions: SessionDao,
        blocks: BlockDao,
        timing: TimingDao,
        clock: Clock,
    ): SessionRepository = RoomSessionRepository(sessions, blocks, timing, clock)

    @Provides
    @Singleton
    fun fatigueRepository(fatigue: FatigueDao): FatigueRepository = RoomFatigueRepository(fatigue)

    /**
     * Las sondas de retención (v8). Solo el repositorio: **quién las pone en la cola del sistema
     * (`RetentionScheduler`) todavía no se provee**, porque esa mitad es de WorkManager.
     */
    @Provides
    @Singleton
    fun retentionRepository(probes: RetentionDao): RetentionRepository = RoomRetentionRepository(probes)

    @Provides
    @Singleton
    fun adaptiveRepository(adaptive: AdaptiveDao): AdaptiveRepository = RoomAdaptiveRepository(adaptive)

    @Provides
    @Singleton
    fun levelRepository(levels: LevelDao): LevelRepository = RoomLevelRepository(levels)

    @Provides
    @Singleton
    fun profileRepository(profiles: ProfileDao): ProfileRepository = RoomProfileRepository(profiles)

    @Provides
    @Singleton
    fun drillRepository(drills: DrillDao): DrillRepository = RoomDrillRepository(drills)

    /** Uno por proceso: la lista se lee y se filtra una vez. */
    @Provides
    @Singleton
    fun wordPoolSource(): WordPoolSource = FrequencyWordPoolSource()
}
