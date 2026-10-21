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
import app.lectio.core.datastore.DataStoreDailyExportMark
import app.lectio.core.model.DeviceModel
import app.lectio.data.export.StrengthBackup
import app.lectio.data.sessions.AndroidProbeNotifier
import app.lectio.data.sessions.FrequencyWordPoolSource
import app.lectio.data.sessions.ProbeNotifier
import app.lectio.data.sessions.RoomAdaptiveRepository
import app.lectio.data.sessions.RoomDataExporter
import app.lectio.data.sessions.RoomDataImporter
import app.lectio.data.sessions.RoomDrillRepository
import app.lectio.data.sessions.RoomExperimentRepository
import app.lectio.data.sessions.RoomFatigueRepository
import app.lectio.data.sessions.RoomLastActivity
import app.lectio.data.sessions.RoomLevelRepository
import app.lectio.data.sessions.RoomProfileRepository
import app.lectio.data.sessions.RoomRetentionRepository
import app.lectio.data.sessions.RoomSessionRepository
import app.lectio.data.sessions.RoomTransferRepository
import app.lectio.data.sessions.WorkManagerRetentionScheduler
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.ComposedExportStateStore
import app.lectio.domain.DailyBackupStore
import app.lectio.domain.DailyExportMark
import app.lectio.domain.DataExporter
import app.lectio.domain.DataImporter
import app.lectio.domain.DrillRepository
import app.lectio.domain.ExperimentRepository
import app.lectio.domain.ExportStateStore
import app.lectio.domain.FatigueRepository
import app.lectio.domain.IdSource
import app.lectio.domain.LastActivitySource
import app.lectio.domain.LatestActivity
import app.lectio.domain.LevelRepository
import app.lectio.domain.PresentationGate
import app.lectio.domain.ProfileRepository
import app.lectio.domain.RescheduleRetention
import app.lectio.domain.RetentionRepository
import app.lectio.domain.RetentionScheduler
import app.lectio.domain.RunDailyExport
import app.lectio.domain.ScheduleRetention
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.TextBodyStore
import app.lectio.domain.TransferRepository
import app.lectio.domain.WordPoolSource
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Singleton

/**
 * Las sesiones y, desde la fase 5, lo que el adaptativo guarda con ellas: fatiga, estado, niveles y
 * perfil. Desde la fase 6, los ejercicios y las palabras de sus estímulos. Desde la fase 7, las sondas de
 * retención **con su cola**: las filas, el trabajo de WorkManager que las avisa y los dos casos de uso que
 * las ponen y las reponen (docs/09 G294). Desde la fase 8, los dos repositorios de la v10 —los
 * experimentos con sus plazas y las pruebas de transferencia—, **solo las filas**: los casos de uso que
 * las leen y las escriben son de la capa D, con su pantalla.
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

    /** Las sondas de retención (v8): las filas, que son la fuente de la verdad de una prueba diferida. */
    @Provides
    @Singleton
    fun retentionRepository(probes: RetentionDao): RetentionRepository = RoomRetentionRepository(probes)

    /**
     * La cola del sistema (docs/06 §7, docs/09 G294): WorkManager, un trabajo único por sonda.
     *
     * **Con `@Singleton`**, al contrario que `runDailyExport`, aunque las dos usen la zona del lector: aquí
     * la zona **no** se resuelve al inyectar, entra como una función y se llama en cada `schedule`, así que
     * un singleton no puede quedarse con la de cuando arrancó el proceso.
     */
    @Provides
    @Singleton
    fun retentionScheduler(
        @ApplicationContext context: Context,
        settings: SettingsRepository,
        clock: Clock,
    ): RetentionScheduler = WorkManagerRetentionScheduler(context, settings, clock)

    /** Quien avisa de una sonda vencida: el canal y la notificación del sistema. */
    @Provides
    @Singleton
    fun probeNotifier(notifier: AndroidProbeNotifier): ProbeNotifier = notifier

    /**
     * Programar las sondas de una lectura recién cerrada, y reponer la cola.
     *
     * Se proveen aquí y no en `:app` por lo mismo que `runDailyExport`: son casos de uso de `:domain` cuyo
     * puerto de Android nace en este módulo, y tenerlos juntos deja en un solo sitio la decisión de qué
     * mitad pone la cita y qué mitad la guarda.
     */
    @Provides
    fun scheduleRetention(
        probes: RetentionRepository,
        scheduler: RetentionScheduler,
        ids: IdSource,
    ): ScheduleRetention = ScheduleRetention(probes, scheduler, ids)

    /**
     * Repone en la cola las sondas que siguen sin responder (docs/03 §5.1): la base de WorkManager no se
     * respalda, así que tras un cambio de móvil o una restauración las filas están y las citas no.
     *
     * **Quien lo llama es `RetentionQueueGate`** y no `LectioApplication` directamente, que es como estaba
     * y era el defecto: reponer sin mirar el interruptor de Ajustes volvía a poner en cada arranque los
     * avisos que el lector acababa de apagar. El portero lee el interruptor y decide si esto se llama o si
     * lo que toca es lo contrario, sacar las citas de la cola.
     */
    @Provides
    fun rescheduleRetention(
        probes: RetentionRepository,
        scheduler: RetentionScheduler,
    ): RescheduleRetention = RescheduleRetention(probes, scheduler)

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
        strength: StrengthBackup,
        clock: Clock,
        @ApplicationContext context: Context,
    ): DataExporter = RoomDataExporter(lectio, timing, strength, clock, appVersionCode(context))

    /**
     * La marca de la última copia diaria (docs/03 §5.1 punto 2): su propio DataStore, uno por proceso.
     *
     * **Se provee desde aquí y no desde `PersistenceModule`**, que es donde están los demás DataStore,
     * porque este módulo es el que reúne las dos mitades de [ExportStateStore] y así la decisión de
     * dónde vive la marca se lee en un solo sitio. La fábrica devuelve ya el puerto, de modo que este
     * módulo no nombra ningún tipo de `androidx.datastore`.
     */
    @Provides
    @Singleton
    fun dailyExportMark(@ApplicationContext context: Context): DailyExportMark =
        DataStoreDailyExportMark.create(context)

    /** «Hubo actividad» (docs/10 §24c): se lee de `lectio.db`, que es la base entera, no un DAO. */
    @Provides
    @Singleton
    fun lastActivitySource(
        lectio: LectioDatabase,
        strength: StrengthBackup,
    ): LastActivitySource = LatestActivity(
        RoomLastActivity(lectio),
        // La fuerza (fase 12, G769): un día solo de gimnasio también es un día con actividad, y sin esto no tendría
        // su copia diaria. Sale del puerto de `:data:strength`, que ya está en el grafo para el exportador.
        object : LastActivitySource {
            override suspend fun lastActivityAt(): Instant? = strength.latestActivityAt()
        },
    )

    /**
     * Las dos mitades juntas. Sin lógica: si la tuviera, alguna de las dos estaría mal partida.
     */
    @Provides
    @Singleton
    fun exportStateStore(
        mark: DailyExportMark,
        activity: LastActivitySource,
    ): ExportStateStore = ComposedExportStateStore(mark, activity)

    /**
     * La copia diaria (docs/03 §5.1 punto 2). **Quien la dispara una vez al día es `DailyExportWorker`**,
     * el trabajo periódico que `LectioApplication` deja puesto al arrancar con `KEEP`. Antes aquí decía
     * «nadie la dispara todavía», y dejarlo puesto haría que quien añada la siguiente pieza creyera que
     * falta el disparador y encadenara una segunda llamada: dos copias al día, o una copia por cierre de
     * sesión, que es justo lo que el trabajo periódico evita.
     *
     * **Sin `@Singleton` a propósito.** La zona se lee al inyectar, y `ZoneId.systemDefault()` cambia
     * cuando el lector viaja o cambia la del sistema: un singleton se quedaría con la de cuando arrancó
     * el proceso y el día local del nombre del fichero sería el de otro sitio. Y **no** sale de `Clock`,
     * que en este proyecto es `Clock.systemUTC()`: su zona es UTC, no la del lector.
     *
     * **La puerta es la del proceso**, la que provee `SummaryModule` ([PresentationGate.process]) y
     * sostienen las pantallas que miden: con otra instancia, la copia esperaría a una puerta que nadie
     * ocupa y volcaría las bases en mitad de una lectura (docs/02 §2.3).
     */
    @Provides
    fun runDailyExport(
        state: ExportStateStore,
        exporter: DataExporter,
        backups: DailyBackupStore,
        gate: PresentationGate,
    ): RunDailyExport = RunDailyExport(state, exporter, backups, ZoneId.systemDefault(), gate)

    /**
     * Quien restaura una copia (docs/03 §5). Recibe el modelo de ESTE móvil para poder avisar de que
     * la copia viene de otro: sin el aviso, un salto de 40 WPM al cambiar de dispositivo parecería
     * progreso (docs/10 §25d).
     *
     * **Con [DeviceModel.of]**, el mismo formato con que `deviceContext` lo guarda en cada sesión. Antes
     * se pasaba `Build.MODEL` a secas, la restauración lo comparaba con «fabricante modelo» y restaurar
     * en el mismo móvil daba siempre «otro dispositivo», con una marca de discontinuidad falsa que nada
     * borra.
     */
    @Provides
    @Singleton
    fun dataImporter(
        lectio: LectioDatabase,
        timing: TimingDatabase,
        strength: StrengthBackup,
        bodies: TextBodyStore,
    ): DataImporter = RoomDataImporter(
        lectio,
        timing,
        strength,
        bodies,
        DeviceModel.of(Build.MANUFACTURER, Build.MODEL),
    )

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

    /**
     * Los experimentos preregistrados y sus plazas (v10, docs/08 §2–§3). **Es lo que convierte el
     * descuento de la reserva en algo que pasa de verdad**: hasta ahora `PlanProgramSession` y
     * `PlanTransferSession` recibían null y no había ningún trozo reservado que descontar, porque nadie
     * implementaba el puerto.
     *
     * Los dos DAO salen de [LectioDatabase] y no se piden inyectados, como en [DashboardModule]: el grafo
     * de los DAO vive en `:app` (`PersistenceModule`) y la base ya está en el grafo —la reciben el
     * exportador y el importador—, así que esto no añade ninguna dependencia nueva.
     */
    @Provides
    @Singleton
    fun experimentRepository(lectio: LectioDatabase): ExperimentRepository =
        RoomExperimentRepository(lectio.experimentDao())

    /**
     * Las pruebas de transferencia hechas (v10, docs/08 §4).
     *
     * **Hoy nadie lo inyecta todavía**, y es la única excepción a «un proveedor que nadie inyecta no lo
     * comprueba nada»: `PlanTransferSession` lo pide como parámetro obligatorio y no tiene proveedor
     * —eso es de la capa D, que es la que sabe qué necesita cada ViewModel—, y los dos sitios que ya
     * están en el grafo y podrían usarlo, `ObserveLevelStatus` y `ApplySessionOutcome`, lo reciben como
     * null. Se provee igual porque sin él la capa D tendría que escribir el proveedor **y** decidir de
     * qué DAO sale, que es una decisión de esta capa; y porque el criterio del nivel 7 no se puede
     * cablear a medias (ver el informe de la capa C).
     */
    @Provides
    @Singleton
    fun transferRepository(lectio: LectioDatabase): TransferRepository = RoomTransferRepository(lectio.transferDao())

    /** Uno por proceso: la lista se lee y se filtra una vez. */
    @Provides
    @Singleton
    fun wordPoolSource(): WordPoolSource = FrequencyWordPoolSource()
}
