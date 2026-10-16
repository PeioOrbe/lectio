package app.lectio.data.strength.camera

import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * El fichero de una grabación mientras se escribe (fase 12, contrato de la capa B, §4.1, G741 y G743).
 *
 * - **Cada trozo va entero y en el acto al sistema**, sin búfer en el proceso: si el proceso muere, lo escrito ya está
 *   en el fichero, y el lector de `LFZ1` lo lee hasta el último registro bueno. Es el «`flush` en cada registro» del
 *   contrato, que con un `FileOutputStream` sin búfer es la propia escritura.
 * - **Un `sync` cada tanto, en otro hilo** ([startPeriodicSync]): lo que hay en el sistema llega al disco, y un corte
 *   de luz se lleva como mucho ese intervalo. Nunca en el hilo que escribe, que es el de vaciado del códec.
 * - **El SHA-256 y las cuentas son de lo escrito entero**: un trozo que falla al escribirse no entra en ellas, y se
 *   intenta recortar el fichero hasta el último bueno ([truncate]), para que el fichero y sus cuentas digan lo mismo.
 *   Si el recorte también falla, al fichero le queda una cola que el lector ignora (`tailBytesIgnored`).
 *
 * Lo crea [create] sobre un fichero de verdad; los tests lo construyen sobre un flujo que falla cuando se le dice.
 * **No es seguro escribir desde dos hilos**: lo protege quien lo usa ([RecordingPipeline]); [sync] y [close], en
 * cambio, sí se pueden llamar desde otro hilo.
 */
internal class RecordingWriter(
    private val output: OutputStream,
    /** Lo escrito, del sistema al disco: `FileDescriptor.sync()`. */
    private val syncToDisk: () -> Unit = {},
    /** Deja el fichero en los bytes que se le dicen, tras un trozo a medias. */
    private val truncate: (Long) -> Unit = {},
) : Closeable {
    private val digest = MessageDigest.getInstance(SHA_256)
    private val syncLock = Any()
    private var syncer: ScheduledExecutorService? = null
    private var closed = false
    private var hash: String? = null

    /** Los bytes escritos enteros, la cabecera incluida. */
    var bytes: Long = 0
        private set

    /** Los registros escritos enteros, sin la cabecera. */
    var records: Long = 0
        private set

    /** Escribe [chunk] entero; [isRecord] es false para la cabecera, que no cuenta como registro. */
    @Throws(IOException::class)
    fun write(
        chunk: ByteArray,
        isRecord: Boolean,
    ) {
        try {
            output.write(chunk)
        } catch (e: IOException) {
            // Lo que llegó a medias no es un registro: el fichero vuelve al último bueno si se deja.
            runCatching { truncate(bytes) }
            throw e
        }
        digest.update(chunk)
        bytes += chunk.size
        if (isRecord) records++
    }

    /** Lo escrito, del sistema al disco. Desde cualquier hilo; tras [close], nada. */
    @Throws(IOException::class)
    fun sync() {
        synchronized(syncLock) {
            if (!closed) syncToDisk()
        }
    }

    /**
     * Llama a [sync] cada [everyMillis] en un hilo propio hasta [close]. Un `sync` que falla se le dice a
     * [onFailure] y no para nada: lo escrito sigue en el sistema, y si el disco de verdad falla, la escritura
     * siguiente lo dirá.
     */
    fun startPeriodicSync(
        everyMillis: Long,
        onFailure: (IOException) -> Unit,
    ) {
        val executor = Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, SYNC_THREAD).apply { isDaemon = true }
        }
        executor.scheduleWithFixedDelay(
            {
                try {
                    sync()
                } catch (e: IOException) {
                    onFailure(e)
                }
            },
            everyMillis,
            everyMillis,
            TimeUnit.MILLISECONDS,
        )
        synchronized(syncLock) {
            // Cerrado mientras se creaba: el hilo nuevo no tiene nada que hacer.
            if (closed) executor.shutdown() else syncer = executor
        }
    }

    /** El SHA-256 de todo lo escrito, en 64 dígitos hexadecimales en minúscula. Desde que se pide, ya no se escribe. */
    fun sha256(): String = hash ?: digest.digest().toLowerHex().also { hash = it }

    /** Para el `sync` periódico, hace el último y cierra. Se puede llamar más de una vez. */
    override fun close() {
        synchronized(syncLock) {
            if (closed) return
            syncer?.shutdown()
            try {
                syncToDisk()
            } finally {
                closed = true
                output.close()
            }
        }
    }

    companion object {
        private const val SHA_256 = "SHA-256"
        private const val SYNC_THREAD = "LectioStrengthSync"

        /**
         * Crea [file], que **no puede existir**: una grabación no se escribe nunca encima de otra, porque una sesión
         * del gimnasio no se puede repetir. Si ya existe, o no se puede crear, lanza `IOException`.
         */
        @Throws(IOException::class)
        fun create(file: File): RecordingWriter {
            file.parentFile?.mkdirs()
            if (!file.createNewFile()) {
                throw FileAlreadyExistsException(file, reason = "ya hay una grabación con ese nombre")
            }
            val stream = FileOutputStream(file)
            return RecordingWriter(
                output = stream,
                syncToDisk = { stream.fd.sync() },
                truncate = { size -> stream.channel.truncate(size) },
            )
        }
    }
}
