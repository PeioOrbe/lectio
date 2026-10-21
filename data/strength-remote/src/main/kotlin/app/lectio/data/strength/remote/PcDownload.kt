package app.lectio.data.strength.remote

import app.lectio.domain.strength.ClipDownload
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody

/*
 * La descarga de un clip del PC (`GET …/clips/{name}`, `pc/fuerza/protocol.md` §2.4; capa E, G826): **en flujo a un
 * fichero** de la caché de la tableta, con su SHA-256 calculado mientras se escribe y un tope de tamaño. Va **fuera de
 * `exchange`**, que lee como mucho `MAX_REPLY_BYTES` y como texto: un clip son decenas de megas de MP4.
 */

/**
 * Lo más que puede ocupar un clip 🟦: 1 GiB. Es un tope contra un servidor que no acabe nunca —que no llene la
 * tableta—, no una medida: a 8 Mbit/s, la tasa de fábrica, son casi 18 minutos de clip, y con la más alta que admiten
 * los ajustes (40 Mbit/s), 3 min 35 s, más del doble de una serie de 80 s con sus 3 s de margen a cada lado. Un clip
 * que pase se deja de leer, se borra y es [ClipDownload.Corrupt].
 */
internal const val MAX_CLIP_BYTES = 1L shl 30

private const val HTTP_OK = 200
private const val HTTP_BAD_REQUEST = 400
private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_NOT_FOUND = 404

/** Lo que se lee y se escribe de cada vez. */
private const val CHUNK_BYTES = 64 * 1024

private const val SHA_256 = "SHA-256"
private const val BYTE_MASK = 0xFF
private const val HEX_RADIX = 16

/** El principio y el final del nombre de un clip en la caché; en medio, lo que haga falta para que no se repita. */
private const val CLIP_PREFIX = "clip-"
private const val CLIP_SUFFIX = ".mp4"

/**
 * Adónde va un clip y cómo se comprueba: su carpeta, el SHA-256 que tiene que tener y el tope.
 *
 * @property leftovers true hasta que se guarda el primer clip de este proceso, que antes borra los que dejó en
 *   [directory] uno anterior ([sweep]); lo comparten todas las descargas del enlace.
 */
internal class ClipTarget(
    val directory: File,
    val sha256: String,
    val maxBytes: Long,
    val leftovers: AtomicBoolean = AtomicBoolean(false),
)

/**
 * Pide el clip de [request] y lo guarda en un fichero nuevo de la carpeta de [target]. Como `exchange`, **cancelar la
 * corrutina cancela la llamada**, que corta la descarga; y lo que estuviera escrito se borra, también un clip entero
 * que ya no llega a nadie. Nunca lanza.
 *
 * - `200`: el clip, si su SHA-256 es el de [target]: [ClipDownload.Saved]. Si no, o si pasa del tope —por su
 *   `Content-Length` o por lo que llega—, [ClipDownload.Corrupt], con el fichero ya borrado. Un fallo al escribir en la
 *   tableta también es `Corrupt`: lo que hay en el fichero no es el clip.
 * - `404`, y `400` —el nombre no es el de un clip que pueda tener (`protocol.md` §2.4)—: [ClipDownload.NotOnPc].
 * - `401`: [ClipDownload.Unauthorized].
 * - Sin respuesta, un corte de la red a medias o cualquier otro estado —un 5xx, un 403, una redirección que no se
 *   sigue—: [ClipDownload.Unreachable]. El PC no dio el clip y no dijo que no lo tenga.
 */
internal suspend fun OkHttpClient.download(
    request: Request,
    target: ClipTarget,
): ClipDownload = suspendCancellableCoroutine { continuation ->
    val call = newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(DownloadCallback(continuation, target))
}

/** Lee la respuesta en el hilo de OkHttp, que es donde se puede esperar a la red, y la cierra allí mismo. */
private class DownloadCallback(
    private val continuation: CancellableContinuation<ClipDownload>,
    private val target: ClipTarget,
) : Callback {
    override fun onFailure(
        call: Call,
        e: IOException,
    ) = deliver(ClipDownload.Unreachable)

    override fun onResponse(
        call: Call,
        response: Response,
    ) = deliver(response.use { outcomeOf(it) })

    /** Lo que se descargó, a quien espera; si ya no espera nadie, el fichero no se queda en la caché. */
    private fun deliver(outcome: ClipDownload) {
        continuation.resume(outcome) { _, rejected, _ -> rejected.discard() }
    }

    private fun outcomeOf(response: Response): ClipDownload = when (response.code) {
        HTTP_OK -> save(response.body, target)
        HTTP_NOT_FOUND, HTTP_BAD_REQUEST -> ClipDownload.NotOnPc
        HTTP_UNAUTHORIZED -> ClipDownload.Unauthorized
        else -> ClipDownload.Unreachable
    }
}

/** El cuerpo de un `200`, a un fichero nuevo; todo lo que no es [ClipDownload.Saved] lo deja borrado. */
private fun save(
    body: ResponseBody,
    target: ClipTarget,
): ClipDownload {
    if (target.leftovers.compareAndSet(true, false)) sweep(target.directory)
    val file = if (body.contentLength() > target.maxBytes) null else newClipFile(target.directory)
    var outcome: ClipDownload = ClipDownload.Corrupt
    try {
        if (file != null) outcome = copyChecked(body, file, target)
    } finally {
        if (outcome !is ClipDownload.Saved) file?.delete()
    }
    return outcome
}

/** Copia y compara: un fallo del fichero es [ClipDownload.Corrupt], y uno de la red, [ClipDownload.Unreachable]. */
private fun copyChecked(
    body: ResponseBody,
    file: File,
    target: ClipTarget,
): ClipDownload = try {
    val sha256 = copy(body.byteStream(), file, target.maxBytes)
    if (sha256 != null && sha256.equals(target.sha256, ignoreCase = true)) {
        ClipDownload.Saved(file)
    } else {
        ClipDownload.Corrupt
    }
} catch (ignored: DiskFailure) {
    ClipDownload.Corrupt
} catch (ignored: IOException) {
    ClipDownload.Unreachable
}

/**
 * Copia [input] en [file] y devuelve el SHA-256 de lo copiado, en hexadecimal; null si pasa de [maxBytes], y entonces
 * deja de leer. Un fallo al escribir es [DiskFailure]; uno al leer, el `IOException` de la red, tal cual.
 */
private fun copy(
    input: InputStream,
    file: File,
    maxBytes: Long,
): String? {
    val digest = MessageDigest.getInstance(SHA_256)
    val buffer = ByteArray(CHUNK_BYTES)
    var total = 0L
    ClipFile(file).use { output ->
        while (total <= maxBytes) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total <= maxBytes) {
                digest.update(buffer, 0, read)
                output.write(buffer, read)
            }
        }
    }
    return if (total > maxBytes) null else digest.digest().toHex()
}

/**
 * Borra de [directory] los clips que dejó un proceso anterior: uno que murió con un clip abierto no llegó a borrarlo, y
 * si no, se quedaría en la caché hasta que el sistema la purgara. Se hace al guardar el primero de cada proceso, cuando
 * ninguno de los que hay puede ser de este: quien enseña un clip no pide otro hasta cerrarlo.
 */
private fun sweep(directory: File) {
    directory.listFiles { file -> file.name.startsWith(CLIP_PREFIX) && file.name.endsWith(CLIP_SUFFIX) }
        ?.forEach { it.delete() }
}

/** Un fichero nuevo y vacío en [directory], con un nombre que no tiene otro; null si no se puede crear. */
private fun newClipFile(directory: File): File? = try {
    directory.mkdirs()
    File.createTempFile(CLIP_PREFIX, CLIP_SUFFIX, directory)
} catch (ignored: IOException) {
    null
}

/** El fichero de un clip, que dice sus fallos como [DiskFailure], para que no se confundan con los de la red. */
private class ClipFile(file: File) : Closeable {
    private val output = onDisk { FileOutputStream(file) }

    fun write(
        bytes: ByteArray,
        count: Int,
    ) = onDisk { output.write(bytes, 0, count) }

    override fun close() = onDisk { output.close() }
}

/** Un fallo al escribir el clip en la tableta, que no es de la red. */
private class DiskFailure(cause: IOException) : RuntimeException(cause)

private inline fun <T> onDisk(block: () -> T): T = try {
    block()
} catch (e: IOException) {
    throw DiskFailure(e)
}

/** Si un clip guardado ya no llega a nadie, su fichero no se queda en la caché. */
private fun ClipDownload.discard() {
    if (this is ClipDownload.Saved) file.delete()
}

private fun ByteArray.toHex(): String =
    joinToString(separator = "") { byte -> (byte.toInt() and BYTE_MASK).toString(HEX_RADIX).padStart(2, '0') }
