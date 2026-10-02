package app.lectio.data.sessions

import android.content.Context
import app.lectio.domain.FailureLogReader
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.Clock
import java.time.temporal.ChronoUnit
import java.util.Collections
import java.util.IdentityHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * El registro local de fallos (docs/10 §30b: «los fallos a un fichero local», sin telemetría), en
 * `filesDir/logs/failures.log`. Lo escriben el manejador global de excepciones de `LectioApplication`, el
 * mantenimiento del arranque, las dos puertas de las colas y la pasada interrumpida de [SummaryQueueWorker];
 * lo lee Ajustes → Diagnóstico a través de [FailureLogReader]. Lo demás que va a `Log.w` se queda en logcat.
 *
 * **Nunca sale del móvil** salvo que el lector lo comparta, y queda fuera de Auto Backup y de la
 * transferencia entre dispositivos (`logs/` está excluido en las reglas de respaldo): el registro de otro
 * móvil no dice nada de este.
 *
 * **Solo el tipo y el sitio, nunca el mensaje.** Ver [FailureLogFile].
 *
 * Construirlo no toca el disco: el fichero se resuelve la primera vez que se escribe o se lee, así que
 * inyectarlo en `Application.onCreate` no cuesta nada.
 */
@Singleton
class FailureLog @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clock: Clock,
) : FailureLogReader {

    private val file by lazy { FailureLogFile(File(context.filesDir, DIRECTORY), clock) }

    /** Una entrada con un detalle ya escrito por quien llama (por ejemplo, el nombre de un tipo). Nunca lanza. */
    fun record(
        tag: String,
        detail: String,
    ) {
        runCatching { file.record(tag, detail) }
    }

    /** Una entrada con el tipo de [error], el de cada causa y sus marcos, **sin ningún mensaje**. Nunca lanza. */
    fun record(
        tag: String,
        error: Throwable,
    ) {
        runCatching { file.record(tag, error) }
    }

    /** En el hilo de E/S: el registro puede ocupar hasta [FailureLogFile.DEFAULT_MAX_BYTES]. */
    override suspend fun read(): String? = withContext(Dispatchers.IO) { runCatching { file.read() }.getOrNull() }

    private companion object {
        const val DIRECTORY = "logs"
    }
}

/**
 * El manejador global de excepciones que instala `LectioApplication`: apunta el fallo con [log] y **después
 * lo pasa siempre a [previous]**, con el mismo hilo y la misma excepción, también si [log] lanza.
 *
 * [previous] es el manejador de Android, el que mata el proceso y enseña el diálogo: sin encadenarlo, un fallo
 * en un hilo secundario dejaría la app viva y rota, y si el apunte lanzara y se dejara subir, se tragaría el
 * fallo original. Va aquí, en JVM puro, y no dentro de `LectioApplication` para poder probarlo sin Android.
 */
fun chainedUncaughtHandler(
    log: (Throwable) -> Unit,
    previous: Thread.UncaughtExceptionHandler?,
): Thread.UncaughtExceptionHandler = Thread.UncaughtExceptionHandler { thread, error ->
    runCatching { log(error) }
    previous?.uncaughtException(thread, error)
}

/**
 * El núcleo del registro de fallos, en JVM puro para poder probarlo sin Android: un fichero
 * `dir/failures.log` con entradas «instante ISO · etiqueta · detalle», separadas por una línea en blanco.
 *
 * **Escribe de forma síncrona** y bajo un cerrojo: el manejador global de excepciones escribe justo antes de
 * que el proceso muera, y una escritura en otro hilo no llegaría. **Nunca lanza**: un registro de fallos que
 * fallara tumbaría a quien solo quería apuntar algo, y en el manejador global se tragaría el fallo original.
 * Si el directorio no se puede crear o el fichero no se puede escribir, la entrada se pierde y ya.
 *
 * **Con tope** ([maxBytes], 128 KiB por defecto): al pasarlo se conserva la mitad más reciente, cortada por
 * el comienzo de una entrada. Un fallo que se repite en bucle no llena el almacenamiento del móvil.
 *
 * **Privacidad, que es lo que manda sobre el formato.** De un [Throwable] solo se escriben el nombre de su
 * clase, el de cada causa y los marcos de pila (`clase.método:línea`). **Nunca** `message`,
 * `localizedMessage`, `toString()` ni `stackTraceToString()`, que los arrastran, también desde las causas:
 * el mensaje de un analizador de JSON puede llevar un trozo de la respuesta del modelo, y la respuesta habla
 * del texto del lector (la misma regla que el KDoc de [SummaryQueueWorker]). Un detalle en texto lo escribe
 * quien llama, y las puertas pasan solo el nombre del tipo que ya traen.
 */
class FailureLogFile(
    private val dir: File,
    private val clock: Clock,
    private val maxBytes: Int = DEFAULT_MAX_BYTES,
) {
    private val file = File(dir, FILE_NAME)
    private val lock = Any()

    /** Añade una entrada con [detail] tal cual, sin líneas en blanco (son el separador). Nunca lanza. */
    fun record(
        tag: String,
        detail: String,
    ) {
        synchronized(lock) {
            runCatching {
                val entry = entryOf(tag, detail).toByteArray(Charsets.UTF_8)
                dir.mkdirs()
                file.appendBytes(entry)
                if (file.length() > maxBytes) trim()
            }
        }
    }

    /** Añade una entrada con el tipo de [error], el de sus causas y sus marcos, sin mensajes. Nunca lanza. */
    fun record(
        tag: String,
        error: Throwable,
    ) {
        val detail = runCatching { describe(error) }.getOrDefault(UNDESCRIBED)
        record(tag, detail)
    }

    /** El registro entero, o null si no hay fichero o no se puede leer. Nunca lanza. */
    fun read(): String? = synchronized(lock) {
        runCatching { if (file.isFile) file.readText(Charsets.UTF_8) else null }.getOrNull()
    }

    private fun entryOf(
        tag: String,
        detail: String,
    ): String {
        val instant = clock.instant().truncatedTo(ChronoUnit.MILLIS)
        val cleanTag = tag.lines().joinToString(" ").trim()
        val body = detail.lines().filter { it.isNotBlank() }.joinToString("\n")
        return "$instant · $cleanTag · $body\n\n"
    }

    /**
     * Conserva la mitad más reciente, empezando en el comienzo de una entrada: justo después del primer
     * separador (`\n\n`) que cae en esa mitad. El byte 0x0A no aparece nunca dentro de un carácter UTF-8 de
     * varios bytes, así que cortar por él no parte ningún carácter. Si en esa mitad no hay separador —una
     * sola entrada enorme—, se conserva su cola desde el comienzo de un carácter y se marca el recorte.
     */
    private fun trim() {
        val bytes = file.readBytes()
        val from = (bytes.size - maxBytes / 2).coerceAtLeast(0)
        val separator = indexOfSeparator(bytes, from)
        val kept = if (separator >= 0) {
            bytes.copyOfRange(separator + 2, bytes.size)
        } else {
            // Un byte de continuación UTF-8 es 10xxxxxx: se avanza hasta el primero que no lo es.
            val start = (from until bytes.size).firstOrNull { (bytes[it].toInt() and UTF8_TAIL_MASK) != UTF8_TAIL }
                ?: bytes.size
            TRIMMED.toByteArray(Charsets.UTF_8) + bytes.copyOfRange(start, bytes.size)
        }
        file.writeBytes(kept)
    }

    /**
     * El primer separador desde [from] que **no** es el del final del fichero: ese cierra la última entrada,
     * y cortar por él lo dejaría vacío, sin la entrada más reciente.
     */
    private fun indexOfSeparator(
        bytes: ByteArray,
        from: Int,
    ): Int = (from until bytes.size - 2).firstOrNull { bytes[it] == NEWLINE && bytes[it + 1] == NEWLINE } ?: -1

    companion object {
        /** 128 KiB: unos cientos de fallos con su pila, y nada que se note en el almacenamiento. */
        const val DEFAULT_MAX_BYTES = 128 * 1024

        const val FILE_NAME = "failures.log"

        /** Marcos por excepción: la parte que importa de una pila está arriba. */
        internal const val MAX_FRAMES = 40

        /** Causas encadenadas que se siguen, por si alguna cadena es larguísima. */
        internal const val MAX_CAUSES = 10

        private const val NEWLINE: Byte = 0x0A
        private const val UTF8_TAIL_MASK = 0xC0
        private const val UTF8_TAIL = 0x80
        private const val UNDESCRIBED = "fallo sin describir"
        private const val TRIMMED = "… (recortado)\n"

        /**
         * El tipo de [error] y sus marcos, y lo mismo de cada causa. **Sin mensajes**: ver el KDoc de la
         * clase. Las causas se siguen con un conjunto por identidad, porque `initCause` permite cadenas que
         * vuelven sobre sí mismas y seguirlas a ciegas no terminaría nunca.
         */
        internal fun describe(error: Throwable): String {
            val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
            val lines = mutableListOf<String>()
            var current: Throwable? = error
            var depth = 0
            while (current != null && depth <= MAX_CAUSES && seen.add(current)) {
                lines += if (depth == 0) current.javaClass.name else "causa: ${current.javaClass.name}"
                val frames = current.stackTrace
                frames.take(MAX_FRAMES).forEach { lines += "  at ${frameOf(it)}" }
                if (frames.size > MAX_FRAMES) lines += "  … ${frames.size - MAX_FRAMES} marcos más"
                current = current.cause
                depth++
            }
            if (current != null) lines += "causa: … (cadena cortada)"
            return lines.joinToString("\n")
        }

        private fun frameOf(frame: StackTraceElement): String {
            val line = if (frame.lineNumber >= 0) frame.lineNumber.toString() else "?"
            return "${frame.className}.${frame.methodName}:$line"
        }
    }
}
