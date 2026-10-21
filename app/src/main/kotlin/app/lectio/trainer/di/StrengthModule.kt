package app.lectio.trainer.di

import app.lectio.domain.IdSource
import app.lectio.domain.strength.AnswerStrengthDoubt
import app.lectio.domain.strength.ApplyFilePass
import app.lectio.domain.strength.BatteryGuard
import app.lectio.domain.strength.BodyWeightLog
import app.lectio.domain.strength.BodyWeightSource
import app.lectio.domain.strength.CloseInterruptedStrengthSessions
import app.lectio.domain.strength.DeviceStatus
import app.lectio.domain.strength.FetchClip
import app.lectio.domain.strength.MonotonicClock
import app.lectio.domain.strength.ObserveSessionLog
import app.lectio.domain.strength.ObserveStrengthPanel
import app.lectio.domain.strength.PairPc
import app.lectio.domain.strength.PcPairingStore
import app.lectio.domain.strength.PcStatus
import app.lectio.domain.strength.RecordBodyWeight
import app.lectio.domain.strength.RecordingFiles
import app.lectio.domain.strength.StartStrengthSession
import app.lectio.domain.strength.StopStrengthSession
import app.lectio.domain.strength.StrengthCamera
import app.lectio.domain.strength.StrengthHistory
import app.lectio.domain.strength.StrengthLiveStore
import app.lectio.domain.strength.StrengthPcLink
import app.lectio.domain.strength.StrengthRecorder
import app.lectio.domain.strength.StrengthSessionRepository
import app.lectio.domain.strength.StrengthSettingsRepository
import app.lectio.domain.strength.StrengthTimer
import app.lectio.domain.strength.TidyDefinitiveSessions
import app.lectio.domain.strength.UpdateDiscs
import app.lectio.domain.strength.UploadPendingRecording
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import java.time.ZoneId
import javax.inject.Singleton
import kotlinx.coroutines.delay

/**
 * Los casos de uso de la fuerza de las capas B a E (fase 12, contrato de la capa B §6.2 y §8.2, G808; de la capa D
 * §4, G816; de la capa E §3, G824; de la capa C1 §3), construidos como los de [DomainModule]: Kotlin puro sin
 * anotaciones, con sus puertos ya resueltos. Los puertos los ponen en el grafo `:data:strength` —la cámara, los
 * ficheros, el
 * emparejamiento, la base, lo que escribe la sesión en vivo, lo que queda de las sesiones, los pesos corporales y el
 * estado del dispositivo— y
 * `:data:strength-remote` —el enlace con el PC—; los ajustes, `StrengthDataModule`; el reloj y los ids,
 * [DomainModule]. Aquí no se vuelve a decidir de dónde sale ninguno.
 *
 * **Cinco son `@Singleton` porque guardan estado del proceso**, y dos instancias lo partirían en dos:
 * - [StrengthRecorder] guarda **la** grabación en curso y **la sesión en vivo de la última parada**, que sigue
 *   contestando sus dudas del final: con dos, «Grabar» empezaría una segunda cámara, la pantalla de grabación no
 *   encontraría la que se graba, y una respuesta en «Sesión terminada» no llegaría a la sesión en vivo que la ordena
 *   con lo demás —iría a la base, sin las lecturas de los discos—.
 * - [StartStrengthSession] lleva el cerrojo que hace que un doble toque en «Grabar» no abra dos sesiones.
 * - [UploadPendingRecording] lleva el cerrojo de «una subida a la vez» y el progreso que ven las dos pantallas que la
 *   lanzan (§4.4).
 * - [TidyDefinitiveSessions] lleva el cerrojo de «una pasada a la vez» y la pasada en curso, que «Grabar» cancela
 *   desde otra pantalla que la que la lanzó: con dos, la cancelación no llegaría a la que corre.
 * - [ApplyFilePass] (capa C) lleva el cerrojo de «una pasada del fichero a la vez»: dos que recogieran el mismo
 *   análisis a la vez sustituirían dos veces las series de la misma sesión.
 *
 * [AnswerStrengthDoubt] y [CloseInterruptedStrengthSessions] no guardan nada: lo que tienen que saber —qué sesión en
 * vivo pregunta todavía— lo leen del [StrengthRecorder] en cada llamada. Los de la capa E que leen o escriben una vez
 * —el panel, el registro, el peso corporal, los discos y «Ver clip»— tampoco.
 *
 * El ámbito donde corre la grabación no se provee aquí: es de `StrengthRecordingHost`, en `:feature:strength`, que es
 * quien la empieza y la vigila (su KDoc dice por qué tiene que ser del proceso y no de un ViewModel).
 */
@Module
@InstallIn(SingletonComponent::class)
@Suppress("TooManyFunctions") // un @Provides por caso de uso de la fuerza: partirlo separaría lo que se lee junto
object StrengthModule {
    /** El reloj monótono de la grabación: `System.nanoTime`, nunca la hora de pared (regla 4, G776). */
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
    @Suppress("LongParameterList") // los puertos de la grabación y los de la sesión en vivo, cada uno con su nombre
    fun strengthRecorder(
        camera: StrengthCamera,
        sessions: StrengthSessionRepository,
        pairings: PcPairingStore,
        link: StrengthPcLink,
        monotonic: MonotonicClock,
        timer: StrengthTimer,
        liveStore: StrengthLiveStore,
        bodyWeights: BodyWeightSource,
        clock: Clock,
        ids: IdSource,
    ): StrengthRecorder = StrengthRecorder(
        camera = camera,
        sessions = sessions,
        pairings = pairings,
        link = link,
        monotonic = monotonic,
        timer = timer,
        liveStore = liveStore,
        bodyWeights = bodyWeights,
        clock = clock,
        ids = ids,
    )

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
        recorder: StrengthRecorder,
        files: RecordingFiles,
        clock: Clock,
    ): CloseInterruptedStrengthSessions = CloseInterruptedStrengthSessions(recorder, files, clock)

    /** Sin estado propio: la sesión en vivo que contesta, si la hay, es la del [StrengthRecorder]. */
    @Provides
    fun answerStrengthDoubt(recorder: StrengthRecorder): AnswerStrengthDoubt = AnswerStrengthDoubt(recorder)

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

    /**
     * Los días del panel, en la zona del sistema (§3.2): «el martes» es el de quien entrena. Se lee al construirlo, con
     * cada pantalla que lo pide, como la de la copia diaria (`SessionsModule`).
     */
    @Provides
    fun observeStrengthPanel(
        history: StrengthHistory,
        bodyWeights: BodyWeightLog,
        clock: Clock,
    ): ObserveStrengthPanel = ObserveStrengthPanel(history, bodyWeights, clock, ZoneId.systemDefault())

    @Provides
    fun observeSessionLog(
        history: StrengthHistory,
        bodyWeights: BodyWeightLog,
    ): ObserveSessionLog = ObserveSessionLog(history, bodyWeights)

    @Provides
    fun recordBodyWeight(
        bodyWeights: BodyWeightLog,
        clock: Clock,
        ids: IdSource,
    ): RecordBodyWeight = RecordBodyWeight(bodyWeights, clock, ids)

    @Provides
    fun updateDiscs(settings: StrengthSettingsRepository): UpdateDiscs = UpdateDiscs(settings)

    @Provides
    fun fetchClip(
        history: StrengthHistory,
        pairings: PcPairingStore,
        link: StrengthPcLink,
    ): FetchClip = FetchClip(history, pairings, link)

    @Provides
    @Singleton
    fun tidyDefinitiveSessions(
        history: StrengthHistory,
        files: RecordingFiles,
        pairings: PcPairingStore,
        recorder: StrengthRecorder,
        clock: Clock,
    ): TidyDefinitiveSessions = TidyDefinitiveSessions(history, files, pairings, recorder, clock)

    /** La pasada del fichero en la tableta (capa C): lo que el PC vio en la grabación subida entera. */
    @Provides
    @Singleton
    fun applyFilePass(
        history: StrengthHistory,
        pairings: PcPairingStore,
        recorder: StrengthRecorder,
    ): ApplyFilePass = ApplyFilePass(history, pairings, recorder)
}
