package app.lectio.data.sessions.di

import app.lectio.core.database.dao.BlockDao
import app.lectio.core.database.dao.SessionDao
import app.lectio.core.database.dao.TimingDao
import app.lectio.data.sessions.RoomSessionRepository
import app.lectio.domain.SessionRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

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
}
