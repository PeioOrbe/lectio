package app.lectio.trainer.di

import app.lectio.domain.LevelRepository
import app.lectio.domain.ObserveLevelStatus
import app.lectio.domain.PlanProgramSession
import app.lectio.domain.ProfileRepository
import app.lectio.domain.SessionRepository
import app.lectio.domain.TextRepository
import app.lectio.engine.adaptive.LevelTable
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Los casos de uso del programa de niveles (fase 5, capa E; docs/07 §6, docs/02 §4): qué toca leer
 * y dónde está cada nivel. Van aparte de [TrainingModule], que lleva el adaptativo, para que cada
 * módulo de Hilt diga una sola cosa, y como en [DomainModule] el dominio no lleva anotaciones y se
 * construye aquí.
 */
@Module
@InstallIn(SingletonComponent::class)
object ProgramModule {
    /** La tabla de docs/07 §6, una para toda la app: el lector, el inicio y el perfil leen la misma. */
    @Provides
    @Singleton
    fun levelTable(): LevelTable = LevelTable()

    @Provides
    fun planProgramSession(
        texts: TextRepository,
        sessions: SessionRepository,
        profiles: ProfileRepository,
        table: LevelTable,
    ): PlanProgramSession = PlanProgramSession(texts, sessions, profiles, table)

    @Provides
    fun observeLevelStatus(
        sessions: SessionRepository,
        levels: LevelRepository,
        profiles: ProfileRepository,
        table: LevelTable,
    ): ObserveLevelStatus = ObserveLevelStatus(sessions, levels, profiles, table)
}
