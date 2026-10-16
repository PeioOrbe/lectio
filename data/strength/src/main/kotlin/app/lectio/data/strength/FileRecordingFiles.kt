package app.lectio.data.strength

import android.content.Context
import app.lectio.data.strength.camera.sha256Of
import app.lectio.domain.strength.LfzScan
import app.lectio.domain.strength.RecordingFiles
import app.lectio.domain.strength.lfz.Lfz1
import java.io.File
import java.io.FileNotFoundException
import java.io.RandomAccessFile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Las grabaciones de la fuerza en la tableta (fase 12, contrato de la capa B, §4.1; G725): `<id>.lfz` en
 * [directory], que en la app es `noBackupFilesDir/strength/`. Fuera de Auto Backup **a propósito** —son gigas, y pasar
 * de 25 MB tumba el respaldo entero (docs/03 §5.1)— y fuera de lo que el sistema purga como caché. Las escribe
 * `StrengthCameraController`; las leen el cierre de las interrumpidas y la subida al PC. **Nada de aquí borra**: el
 * vídeo lo borra la capa E, con el registro definitivo.
 *
 * - **Lo que lee el disco va en [io]**, fuera del hilo principal: el SHA-256 de una sesión de 3 GB son segundos.
 * - **Un nombre que no es de una grabación es «no está»** —vacío, con una barra, o `.` y `..`—: así un `videoFileName`
 *   que llegara torcido de una copia de seguridad no puede hacer leer ni subir otro fichero de la app.
 * - **Un fichero dañado no lanza al escanearlo** (`Lfz1.scan`): se lee hasta el primer registro malo, y una cabecera
 *   inválida da un escaneo sin cabecera. Un fallo de lectura de verdad sí sube.
 */
class FileRecordingFiles(
    /** Donde viven las grabaciones; se crea al escribir la primera. */
    val directory: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : RecordingFiles {
    override fun fileNameFor(sessionId: String): String = "$sessionId$EXTENSION"

    override fun sizeOf(fileName: String): Long? = existing(fileName)?.length()

    override suspend fun scan(fileName: String): LfzScan? = withContext(io) {
        existing(fileName)?.let { file -> file.inputStream().buffered().use { Lfz1.scan(it) } }
    }

    override suspend fun sha256(fileName: String): String? = withContext(io) {
        existing(fileName)?.let { file -> file.inputStream().use { sha256Of(it) } }
    }

    /**
     * Lee [length] bytes desde [offset]; si el fichero acaba antes, los que haya, y ninguno si [offset] está más allá
     * del final. Lanza `FileNotFoundException` si la grabación no está.
     */
    override suspend fun read(
        fileName: String,
        offset: Long,
        length: Int,
    ): ByteArray = withContext(io) {
        require(offset >= 0 && length >= 0) { "un trozo desde $offset de $length bytes no existe" }
        val file = existing(fileName) ?: throw FileNotFoundException("no está la grabación $fileName")
        RandomAccessFile(file, READ_ONLY).use { input ->
            val available = (input.length() - offset).coerceIn(0, length.toLong()).toInt()
            val bytes = ByteArray(available)
            input.seek(offset)
            input.readFully(bytes)
            bytes
        }
    }

    /** El fichero de [fileName] dentro de [directory], esté o no; null si el nombre no es de una grabación. */
    fun fileOf(fileName: String): File? = fileName
        .takeIf { name -> name.isNotEmpty() && name != "." && name != ".." && name.none { it in SEPARATORS } }
        ?.let { File(directory, it) }

    private fun existing(fileName: String): File? = fileOf(fileName)?.takeIf { it.isFile }

    companion object {
        /** La carpeta de las grabaciones dentro de `noBackupFilesDir` (G725). */
        const val DIRECTORY = "strength"

        /** `LFZ1`, el formato de las grabaciones (G741). */
        const val EXTENSION = ".lfz"

        private const val READ_ONLY = "r"

        /** La barra de Android y la de Windows, donde corren los tests. */
        private const val SEPARATORS = "/\\"

        /** Las de la app: `noBackupFilesDir/strength/`. */
        fun inNoBackupFiles(context: Context): FileRecordingFiles =
            FileRecordingFiles(File(context.noBackupFilesDir, DIRECTORY))
    }
}
