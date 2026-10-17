package app.lectio.data.strength.di

import android.content.Context
import android.util.Log
import app.lectio.core.database.dao.StrengthDao
import app.lectio.data.strength.AndroidDeviceStatus
import app.lectio.data.strength.FileRecordingFiles
import app.lectio.data.strength.RoomBodyWeights
import app.lectio.data.strength.RoomStrengthHistory
import app.lectio.data.strength.RoomStrengthLiveStore
import app.lectio.data.strength.RoomStrengthSessions
import app.lectio.data.strength.camera.STRENGTH_TAG
import app.lectio.data.strength.camera.StrengthCameraController
import app.lectio.data.strength.pairing.KeystorePcPairingStore
import app.lectio.data.strength.pairing.KeystoreTokenCipher
import app.lectio.domain.strength.BodyWeightLog
import app.lectio.domain.strength.BodyWeightSource
import app.lectio.domain.strength.ColorSampler
import app.lectio.domain.strength.DeviceStatus
import app.lectio.domain.strength.PcPairingStore
import app.lectio.domain.strength.RecordingFiles
import app.lectio.domain.strength.StrengthCamera
import app.lectio.domain.strength.StrengthHistory
import app.lectio.domain.strength.StrengthLiveStore
import app.lectio.domain.strength.StrengthSessionRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

/**
 * Lo que la capa B de la fuerza pone en el grafo desde `:data:strength` (fase 12, contrato de la capa B, §4.1, §4.5 y
 * §4.6): la cámara, las grabaciones, el emparejamiento con el PC, las sesiones y el estado de la tableta, cada uno
 * detrás de su puerto de `:domain`. Desde la capa D (G759), también lo que escribe la sesión en vivo —las series, sus
 * reps y sus dudas— y los pesos corporales que lee para las dominadas. Desde la capa E (G769), lo que queda de las
 * sesiones para el registro, el panel y los clips, los pesos corporales para apuntarlos y la lectura del color de un
 * disco. Los casos de uso que los usan los construye `:app` (`StrengthModule`).
 *
 * **Un módulo aparte de [StrengthDataModule]**, que es la base y los ajustes de la capa A: así cada uno se lee en su
 * sitio. Son `@Singleton` los que guardan estado —la cámara, con su captura y su `Mutex`; el emparejamiento, con el
 * suyo; y las grabaciones, que la cámara recibe para escribir donde las demás leen—. Las sesiones, lo del directo, lo
 * que queda de ellas, los pesos y el estado de la tableta no guardan nada: lo que hay que ordenar lo ordena quien
 * escribe. La lectura del color tampoco: es la cámara, que sí es `@Singleton`.
 */
@Module
@InstallIn(SingletonComponent::class)
@Suppress("TooManyFunctions") // un @Provides por puerto de la fuerza: partirlo separaría lo que se busca junto
object StrengthCaptureModule {
    /** `noBackupFilesDir/strength/` (G725): donde la cámara escribe y de donde leen el cierre y la subida. */
    @Provides
    @Singleton
    fun recordingFiles(@ApplicationContext context: Context): FileRecordingFiles =
        FileRecordingFiles.inNoBackupFiles(context)

    @Provides
    fun recordingFilesPort(files: FileRecordingFiles): RecordingFiles = files

    /** La misma cámara que reciben las pantallas para el encuadre (`StrengthCameraController.viewfinderFor`). */
    @Provides
    fun strengthCamera(controller: StrengthCameraController): StrengthCamera = controller

    /**
     * `noBackupFilesDir/strength/pc.bin`, con el token cifrado por el Keystore (G748). Un aviso de un fichero que no se
     * lee va a logcat con la clase del error, nunca con su contenido ni el token.
     */
    @Provides
    @Singleton
    fun pcPairingStore(@ApplicationContext context: Context): PcPairingStore = KeystorePcPairingStore(
        file = File(File(context.noBackupFilesDir, FileRecordingFiles.DIRECTORY), KeystorePcPairingStore.FILE_NAME),
        cipher = KeystoreTokenCipher(),
        warn = { Log.w(STRENGTH_TAG, it) },
    )

    @Provides
    fun strengthSessions(dao: StrengthDao): StrengthSessionRepository = RoomStrengthSessions(dao)

    /** Las series, las reps y las dudas que escribe la sesión en vivo (capa D, G759). */
    @Provides
    fun strengthLiveStore(dao: StrengthDao): StrengthLiveStore = RoomStrengthLiveStore(dao)

    /** Lo que queda de las sesiones, para el registro, el panel y los clips (capa E, G769). */
    @Provides
    fun strengthHistory(dao: StrengthDao): StrengthHistory = RoomStrengthHistory(dao)

    /** El único lector de `body_weight`, detrás de sus dos puertos: el de las dominadas y el de apuntar (G769). */
    @Provides
    fun bodyWeights(dao: StrengthDao): RoomBodyWeights = RoomBodyWeights(dao)

    /** Los pesos corporales apuntados, para la carga de las dominadas (G716). */
    @Provides
    fun bodyWeightSource(weights: RoomBodyWeights): BodyWeightSource = weights

    /** Los pesos corporales, al día, y apuntar uno nuevo: la pantalla de los discos (capa E, G769). */
    @Provides
    fun bodyWeightLog(weights: RoomBodyWeights): BodyWeightLog = weights

    /**
     * «Leer el color» de un disco con la cámara frontal (capa E, G769): la misma cámara, que lo ordena con el encuadre
     * y la grabación bajo su cerrojo (`StrengthCameraController.sampleColor`).
     */
    @Provides
    fun colorSampler(controller: StrengthCameraController): ColorSampler = ColorSampler { controller.sampleColor() }

    @Provides
    fun deviceStatus(@ApplicationContext context: Context): DeviceStatus =
        AndroidDeviceStatus(context, context.noBackupFilesDir)
}
