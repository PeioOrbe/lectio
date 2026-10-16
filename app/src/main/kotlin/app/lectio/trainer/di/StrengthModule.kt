package app.lectio.trainer.di

import app.lectio.domain.IdSource
import app.lectio.domain.strength.BatteryGuard
import app.lectio.domain.strength.CloseInterruptedStrengthSessions
import app.lectio.domain.strength.DeviceStatus
import app.lectio.domain.strength.MonotonicClock
import app.lectio.domain.strength.PairPc
import app.lectio.domain.strength.PcPairingStore
import app.lectio.domain.strength.PcStatus
import app.lectio.domain.strength.RecordingFiles
import app.lectio.domain.strength.StartStrengthSession
import app.lectio.domain.strength.StopStrengthSession
import app.lectio.domain.strength.StrengthCamera
import app.lectio.domain.strength.StrengthPcLink
import app.lectio.domain.strength.StrengthRecorder
import app.lectio.domain.strength.StrengthSessionRepository
import app.lectio.domain.strength.StrengthSettingsRepository
import app.lectio.domain.strength.StrengthTimer
import app.lectio.domain.strength.UploadPendingRecording
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton
import kotlinx.coroutines.delay

/**
 * Los casos de uso de la fuerza de la capa B (fase 12, contrato de la capa B §6.2 y §8.2, G751), construidos como los
 * de [DomainModule]: Kotlin puro sin anotaciones, con sus puertos ya resueltos. Los puertos los ponen en el grafo
 * `:data:strength` —la cámara, los ficheros, el emparejamiento, la base y el estado del dispositivo— y
 * `:data:strength-remote` —el enlace con el PC—; los ajustes, `StrengthDataModule`; el reloj y los ids, [DomainModule].
 * Aquí no se vuelve a decidir de dónde sale ninguno.
 *
 * **Tres son `@Singleton` porque guardan estado del proceso**, y dos instancias lo partirían en dos:
 * - [StrengthRecorder] guarda **la** grabación en curso: con dos, «Grabar» empezaría una segunda cámara y la pantalla
 *   de grabación no encontraría la que se graba.
 * - [StartStrengthSession] lleva el cerrojo que hace que un doble toque en «Grabar» no abra dos sesiones.
 * - [UploadPendingRecording] lleva el cerrojo de «una subida a la vez» y el progreso que ven las dos pantallas que la
 *   lanzan (§4.4).
 *
 * El ámbito donde corre la grabación no se provee aquí: es de `StrengthRecordingHost`, en `:feature:strength`, que es
 * quien la empieza y la vigila (su KDoc dice por qué tiene que ser del proceso y no de un ViewModel).
 */
@Module
@InstallIn(SingletonComponent::class)
object StrengthModule {
    /** El reloj monótono de la grabación: `System.nanoTime`, nunca la hora de pared (regla 4, G719). */
    @Provides
    fun monotonicClock(): MonotonicClock = MonotonicClock(System::nanoTime)

    /**
     * Los plazos que no son de la presentación —reintentar el directo, esperar su apertura, mirar la batería, refrescar
     * el tiempo que corre en la pantalla—: `delay`, cancelable. En `:domain` entran por este puerto para que ningún
     * fichero de allí escriba un `delay` (regla 4, por analogía) y sus tests corran en tiempo virtual.
     */
    @Provides
    fun strengthTimer(): StrengthTimer = StrengthTimer { delay(it) }

    @Provides
    @Singleton
    @Suppress("LongParameterList") // los seis puertos de la grabación, cada uno con su nombre
    fun strengthRecorder(
        camera: StrengthCamera,
        sessions: StrengthSessionRepository,
        pairings: PcPairingStore,
        link: StrengthPcLink,
        monotonic: MonotonicClock,
        timer: StrengthTimer,
    ): StrengthRecorder = StrengthRecorder(camera, sessions, pairings, link, monotonic, timer)

    @Provides
    @Singleton
    fun startStrengthSession(
        settings: StrengthSettingsRepository,
        files: RecordingFiles,
        recorder: StrengthRecorder,
        clock: Clock,
        ids: IdSource,
    ): StartStrengthSession = StartStrengthSession(settings, files, recorder, clock, ids)

    /** Sin estado propio: parar una sola vez lo garantiza la grabación (`LiveRecording.stopOnce`). */
    @Provides
    fun stopStrengthSession(
        recorder: StrengthRecorder,
        clock: Clock,
    ): StopStrengthSession = StopStrengthSession(recorder, clock)

    @Provides
    fun batteryGuard(
        device: DeviceStatus,
        stop: StopStrengthSession,
        timer: StrengthTimer,
    ): BatteryGuard = BatteryGuard(device, stop, timer)

    @Provides
    fun closeInterruptedStrengthSessions(
        sessions: StrengthSessionRepository,
        files: RecordingFiles,
        clock: Clock,
    ): CloseInterruptedStrengthSessions = CloseInterruptedStrengthSessions(sessions, files, clock)

    @Provides
    @Singleton
    fun uploadPendingRecording(
        sessions: StrengthSessionRepository,
        files: RecordingFiles,
        pairings: PcPairingStore,
        link: StrengthPcLink,
        clock: Clock,
    ): UploadPendingRecording = UploadPendingRecording(sessions, files, pairings, link, clock)

    @Provides
    fun pcStatus(
        pairings: PcPairingStore,
        link: StrengthPcLink,
    ): PcStatus = PcStatus(pairings, link)

    @Provides
    fun pairPc(
        pairings: PcPairingStore,
        link: StrengthPcLink,
    ): PairPc = PairPc(pairings, link)
}
