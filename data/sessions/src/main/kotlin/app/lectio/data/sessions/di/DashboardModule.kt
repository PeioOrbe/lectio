package app.lectio.data.sessions.di

import app.lectio.core.database.LectioDatabase
import app.lectio.data.sessions.RoomDashboardRepository
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.DashboardRepository
import app.lectio.domain.DrillRepository
import app.lectio.domain.FatigueRepository
import app.lectio.domain.LoadRetentionCard
import app.lectio.domain.ObserveComprehensionChart
import app.lectio.domain.ObserveDrillCards
import app.lectio.domain.ObserveGenreHeatMap
import app.lectio.domain.ObserveReadingCards
import app.lectio.domain.ObserveSustainableSeries
import app.lectio.domain.ProfileRepository
import app.lectio.domain.RetentionRepository
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * El panel de docs/07 §8 (fase 7): su repositorio y los agregados que lo alimentan.
 *
 * **Módulo propio y no dos `@Provides` más en [SessionsModule]** porque son de una pantalla y no de la
 * capa de sesiones: si mañana el panel se va o cambia de forma, lo que se toca es este fichero.
 *
 * El DAO se saca de [LectioDatabase] y no se pide inyectado: el grafo de los DAO vive en `:app`
 * (`PersistenceModule`), y añadir el del panel allí ataría una pantalla nueva a un módulo que describe la
 * persistencia. La base ya está en el grafo —la reciben el exportador y el importador—, así que esto no
 * añade ninguna dependencia.
 *
 * **Los agregados no son `@Singleton`**: son sin estado y cada pantalla que los pida recoge su propio
 * `Flow`. Lo que conviene que sea único es el repositorio, que es el que habla con la base.
 */
@Module
@InstallIn(SingletonComponent::class)
object DashboardModule {

    @Provides
    @Singleton
    fun dashboardRepository(lectio: LectioDatabase): DashboardRepository =
        RoomDashboardRepository(lectio.dashboardDao())

    @Provides
    fun comprehensionChart(
        dashboard: DashboardRepository,
        sessions: SessionRepository,
        adaptive: AdaptiveRepository,
        settings: SettingsRepository,
    ): ObserveComprehensionChart = ObserveComprehensionChart(dashboard, sessions, adaptive, settings)

    @Provides
    fun sustainableSeries(
        adaptive: AdaptiveRepository,
        settings: SettingsRepository,
    ): ObserveSustainableSeries = ObserveSustainableSeries(adaptive, settings)

    @Provides
    fun genreHeatMap(
        adaptive: AdaptiveRepository,
        settings: SettingsRepository,
    ): ObserveGenreHeatMap = ObserveGenreHeatMap(adaptive, settings)

    @Provides
    fun readingCards(
        dashboard: DashboardRepository,
        sessions: SessionRepository,
        fatigue: FatigueRepository,
        profiles: ProfileRepository,
    ): ObserveReadingCards = ObserveReadingCards(dashboard, sessions, fatigue, profiles)

    @Provides
    fun drillCards(
        dashboard: DashboardRepository,
        sessions: SessionRepository,
        drills: DrillRepository,
    ): ObserveDrillCards = ObserveDrillCards(dashboard, sessions, drills)

    @Provides
    fun retentionCard(
        dashboard: DashboardRepository,
        sessions: SessionRepository,
        retention: RetentionRepository,
    ): LoadRetentionCard = LoadRetentionCard(dashboard, sessions, retention)
}
