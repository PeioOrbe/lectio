package app.lectio.data.strength.pairing

import app.lectio.core.model.RemoteEndpoint
import app.lectio.core.model.StrengthDefinitions
import app.lectio.domain.strength.PcPairing
import app.lectio.domain.strength.PcPairingStore
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.GeneralSecurityException
import java.security.ProviderException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * El PC emparejado (fase 12, contrato de la capa B, §4.5; G805), en [file] —en la app,
 * `noBackupFilesDir/strength/pc.bin`—: la **dirección en claro** y el **token cifrado** con [cipher], que en la app es
 * AES-GCM con una clave del Android Keystore ([KeystoreTokenCipher]). El encargo decía «el token, en Proto», y no va
 * ahí: ningún número nuevo en `strength_settings.pb` y ningún XML de respaldo tocado.
 *
 * - **Fuera del respaldo, a propósito**: la clave del Keystore no viaja, así que un token restaurado en otra tableta
 *   sería ilegible. Tras restaurar, se vuelve a emparejar.
 * - **Un fichero que no se lee o no se descifra es «sin emparejar»** ([read] da null), nunca un fallo: uno a medias,
 *   uno de otra tableta, uno de otro formato o una clave que el sistema ya no tiene. Se dice a [warn], con la clase
 *   del error y nada del contenido.
 * - **Se escribe entero o nada**: a un temporal al lado, `sync`, y se mueve encima del bueno de una vez.
 * - **Una operación a la vez** (un `Mutex`): guardar y leer a la vez no ven nunca un fichero a medias.
 *
 * El formato, propio y pequeño: `LPC1` (un `Int`), la dirección (`RemoteEndpoint.baseUrl`, con `writeUTF`), la
 * longitud del token cifrado y sus bytes, y nada más detrás. La dirección se vuelve a entender con
 * `RemoteEndpoint.parse` y el puerto del servicio de la fuerza.
 */
internal class KeystorePcPairingStore(
    private val file: File,
    private val cipher: TokenCipher,
    private val warn: (String) -> Unit = {},
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : PcPairingStore {
    private val lock = Mutex()
    private val temporary = File(file.parentFile, file.name + TEMPORARY_SUFFIX)

    override suspend fun read(): PcPairing? = lock.withLock {
        withContext(io) {
            if (file.isFile) readable { DataInputStream(file.inputStream().buffered()).use(::decode) } else null
        }
    }

    /**
     * Lanza `IOException` si no puede cifrar el token o escribir el fichero, y entonces lo que había se queda: el
     * temporal se mueve encima solo si se escribió entero.
     */
    override suspend fun save(pairing: PcPairing) = lock.withLock {
        withContext(io) {
            val sealed = seal(pairing.token)
            file.parentFile?.mkdirs()
            FileOutputStream(temporary).use { stream ->
                val data = DataOutputStream(BufferedOutputStream(stream))
                data.writeInt(MAGIC)
                data.writeUTF(pairing.endpoint.baseUrl)
                data.writeInt(sealed.size)
                data.write(sealed)
                data.flush()
                stream.fd.sync()
            }
            Files.move(
                temporary.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
            Unit
        }
    }

    /** Olvida el PC: borra el fichero. Lanza `IOException` si sigue ahí después. */
    override suspend fun clear() = lock.withLock {
        withContext(io) {
            temporary.delete()
            if (file.exists() && !file.delete()) throw IOException("no se pudo olvidar el PC: ${file.name} sigue ahí")
        }
    }

    /** El token cifrado; los fallos del cifrado, como `IOException`, que es lo que lanza [save]. */
    private fun seal(token: String): ByteArray = try {
        cipher.encrypt(token.toByteArray(Charsets.UTF_8))
    } catch (e: GeneralSecurityException) {
        throw IOException("no se pudo cifrar el token del PC", e)
    } catch (e: ProviderException) {
        throw IOException("el Keystore no dejó cifrar el token del PC", e)
    }

    /** Lo que se leyó, o null si el fichero no se entiende o no se descifra: «sin emparejar». */
    private fun readable(block: () -> PcPairing?): PcPairing? = runCatching(block).getOrElse { cause ->
        when (cause) {
            is IOException, is GeneralSecurityException, is ProviderException, is IllegalArgumentException -> {
                warn("el emparejamiento guardado no se puede leer (${cause.javaClass.simpleName}): sin emparejar")
                null
            }
            else -> throw cause
        }
    }

    /** Un emparejamiento entero y de este formato, o null; lo que no se puede leer lanza, y [readable] lo recoge. */
    private fun decode(input: DataInputStream): PcPairing? {
        val magic = input.readInt()
        val address = input.readUTF()
        val sealedSize = input.readInt()
        val sealed = if (magic == MAGIC && sealedSize in 1..MAX_SEALED_BYTES) ByteArray(sealedSize) else null
        sealed?.let { input.readFully(it) }
        val complete = input.read() == END_OF_STREAM
        val endpoint = RemoteEndpoint.parse(address, StrengthDefinitions.PC_PORT)
        val token = if (sealed != null && complete && endpoint != null) {
            String(cipher.decrypt(sealed), Charsets.UTF_8)
        } else {
            null
        }
        return if (endpoint != null && !token.isNullOrEmpty()) PcPairing(endpoint, token) else null
    }

    companion object {
        /** El nombre del fichero dentro de la carpeta de la fuerza de `noBackupFilesDir`. */
        const val FILE_NAME = "pc.bin"

        /** `LPC1` en ASCII: la primera versión de este formato. */
        private const val MAGIC = 0x4C504331
        private const val TEMPORARY_SUFFIX = ".tmp"

        /** Un token de `secrets.token_urlsafe(24)` cifrado ocupa unos 60 bytes; más de 4 KiB no es de aquí. */
        private const val MAX_SEALED_BYTES = 4 * 1024
        private const val END_OF_STREAM = -1
    }
}
