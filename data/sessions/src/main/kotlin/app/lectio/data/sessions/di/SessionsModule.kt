package app.lectio.data.sessions.di

import app.lectio.core.database.dao.AdaptiveDao
import app.lectio.core.database.dao.BlockDao
import app.lectio.core.database.dao.FatigueDao
import app.lectio.core.database.dao.LevelDao
import app.lectio.core.database.dao.ProfileDao
import app.lectio.core.database.dao.SessionDao
import app.lectio.core.database.dao.TimingDao
import app.lectio.data.sessions.RoomAdaptiveRepository
import app.lectio.data.sessions.RoomFatigueRepository
import app.lectio.data.sessions.RoomLevelRepository
import app.lectio.data.sessions.RoomProfileRepository
import app.lectio.data.sessions.RoomSessionRepository
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.FatigueRepository
import app.lectio.domain.LevelRepository
import app.lectio.domain.ProfileRepository
import app.lectio.domain.SessionRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Las sesiones y, desde la fase 5, lo que el adaptativo guarda con ellas: fatiga, estado, niveles y perfil. */
@Module
@InstallIn(SingletonComponent::class)
object SessionsModule {
    @Provides
    @Singleton
    fun sessionRepository(
        sessions: SessionDao,
        blocks: BlockDao,
        timing: TimingDao,
    ): SessionRepository = RoomSessionRepository(sessions, blocks, timing)

    @Provides
    @Singleton
    fun fatigueRepository(fatigue: FatigueDao): FatigueRepository = RoomFatigueRepository(fatigue)

    @Provides
    @Singleton
    fun adaptiveRepository(adaptive: AdaptiveDao): AdaptiveRepository = RoomAdaptiveRepository(adaptive)

    @Provides
    @Singleton
    fun levelRepository(levels: LevelDao): LevelRepository = RoomLevelRepository(levels)

    @Provides
    @Singleton
    fun profileRepository(profiles: ProfileDao): ProfileRepository = RoomProfileRepository(profiles)
}
