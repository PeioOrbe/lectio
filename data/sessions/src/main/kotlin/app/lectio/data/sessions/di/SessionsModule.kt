package app.lectio.data.sessions.di

import android.content.Context
import android.os.Build
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.TimingDatabase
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
import app.lectio.data.sessions.RoomDataExporter
import app.lectio.data.sessions.RoomDataImporter
import app.lectio.data.sessions.RoomDrillRepository
import app.lectio.data.sessions.RoomFatigueRepository
import app.lectio.data.sessions.RoomLevelRepository
import app.lectio.data.sessions.RoomProfileRepository
import app.lectio.data.sessions.RoomRetentionRepository
import app.lectio.data.sessions.RoomSessionRepository
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.DataExporter
import app.lectio.domain.DataImporter
import app.lectio.domain.DrillRepository
import app.lectio.domain.FatigueRepository
import app.lectio.domain.LevelRepository
import app.lectio.domain.ProfileRepository
import app.lectio.domain.RetentionRepository
import app.lectio.domain.SessionRepository
import app.lectio.domain.TextBodyStore
import app.lectio.domain.WordPoolSource
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

/**
 * Las sesiones y, desde la fase 5, lo que el adaptativo guarda con ellas: fatiga, estado, niveles y
 * perfil. Desde la fase 6, los ejercicios y las palabras de sus estímulos.
 */
@Module
@InstallIn(SingletonComponent::class)
// Un @Provides por pieza de la capa de datos de las sesiones: repartirlos en dos módulos no
// repartiría nada, dejaría el grafo de Hilt en dos sitios donde buscarlo.
@Suppress("TooManyFunctions")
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

    /**
     * Quien escribe las exportaciones (docs/03 §5). Recibe las **dos bases** y no sus DAO sueltos:
     * las versiones de esquema que el fichero declara salen así de las propias bases, y no de un
     * número que alguien pasa aparte y se queda viejo en la siguiente migración.
     */
    @Provides
    @Singleton
    fun dataExporter(
        lectio: LectioDatabase,
        timing: TimingDatabase,
        clock: Clock,
        @ApplicationContext context: Context,
    ): DataExporter = RoomDataExporter(lectio, timing, clock, appVersionCode(context))

    /**
     * Quien restaura una copia (docs/03 §5). Recibe el modelo de ESTE móvil para poder avisar de que
     * la copia viene de otro: sin el aviso, un salto de 40 WPM al cambiar de dispositivo parecería
     * progreso (docs/10 §25d).
     */
    @Provides
    @Singleton
    fun dataImporter(
        lectio: LectioDatabase,
        timing: TimingDatabase,
        bodies: TextBodyStore,
    ): DataImporter = RoomDataImporter(lectio, timing, bodies, Build.MODEL)

    /**
     * El `versionCode` del paquete instalado, que cada exportación deja escrito: sin él, dos ficheros
     * de hace meses no se pueden distinguir cuando el cálculo de algo cambió entre versiones.
     */
    private fun appVersionCode(context: Context): Int {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            info.versionCode
        }
    }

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
