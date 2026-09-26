package app.lectio.data.export

import app.lectio.domain.DailyBackupOutcome
import app.lectio.domain.DailyBackupStore
import java.io.OutputStream
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException

/** Un fichero que ya está publicado en la carpeta: lo ve el usuario y no se toca. */
internal data class PublishedFile(
    val displayName: String,
    /**
     * Lo que el propio fichero declara como su última modificación, o null si el almacén no lo dice.
     * Nulable a propósito: es la fecha que se anotaría como marca, y una fecha inventada aquí diría
     * que hay una copia de hoy cuando a lo mejor es de hace un mes (docs/00 P1).
     */
    val modifiedAt: Instant?,
)

/**
 * Un sitio reservado y **todavía invisible** para el usuario (`IS_PENDING` de MediaStore).
 *
 * Existe por la razón que da docs/03 §5.2: una escritura cortada a medias no puede dejar un fichero a
 * medio escribir donde el lector crea que tiene su copia. Mientras está pendiente no aparece en
 * Archivos ni en ningún selector; solo [publish] lo hace visible.
 */
internal interface PendingFile {
    /** El flujo donde se escribe. Quien lo abre lo cierra. */
    fun openOutputStream(): OutputStream

    /** Lo hace visible y devuelve **cómo quedó**, que puede no ser el nombre que se pidió. */
    fun publish(): PublishedFile

    /**
     * Tira lo reservado porque la escritura no salió. **No lanza**: ya estamos devolviendo un fallo y
     * el fallo de la limpieza no añade información.
     */
    fun discard()
}

/**
 * La carpeta compartida donde va la copia diaria, vista como lo poco que esta pieza necesita de ella.
 *
 * Es un puerto interno y no un detalle de la clase de abajo para que la **política** —qué nombre, qué
 * pasa si ya hay fichero de hoy, en qué orden se publica— se pueda probar sin MediaStore, que ningún
 * entorno de test de JVM emula.
 */
internal interface DocumentsFolder {
    /** Cómo se nombra la carpeta al usuario, sin barra final. Lo dice quien la abre, no dos sitios. */
    val displayPath: String

    fun findPublished(name: String): PublishedFile?

    fun createPending(name: String): PendingFile
}

/**
 * La copia diaria en `Documents/Lectio/` (docs/03 §5.2), con la política entera y sin una sola llamada
 * a MediaStore: eso es [DocumentsFolder].
 *
 * Las tres decisiones que están aquí y no en otro sitio:
 *
 * 1. **Por debajo de la API 29 no se escribe, y se dice.** `RELATIVE_PATH` de MediaStore no existe
 *    antes de Android 10, y la alternativa —`getExternalStoragePublicDirectory`— pide
 *    `WRITE_EXTERNAL_STORAGE` con `android:maxSdkVersion="28"`, que el manifiesto no declara.
 *    `minSdk` es 26, así que el caso es real. Se devuelve [DailyBackupOutcome.NotSupported] con los dos
 *    números: no se falla en silencio y no se escribe en otro sitio sin avisar. Una copia que el lector
 *    cree que existe y no existe es peor que no tenerla (regla 3).
 * 2. **Si ya hay un fichero de hoy, no se toca.** Sobrescribirlo significaría truncar una copia buena
 *    y, si la escritura muere a mitad, quedarse sin ninguna: es exactamente el fallo que esta copia
 *    existe para evitar. Y no se pierde nada por no rehacerla: el volcado es completo, así que la copia
 *    de mañana llevará lo de esta tarde igual. La fecha que se devuelve es la del fichero, no la de
 *    ahora.
 * 3. **Se escribe en pendiente y se publica al final.** Así «hay un fichero visible de hoy» significa
 *    «hay una copia completa de hoy», que es lo que el punto 2 da por cierto. Si la escritura falla, lo
 *    reservado se tira ([PendingFile.discard]); y eso **no** es borrar un fichero del usuario: nunca
 *    llegó a ser visible, lo creó esta misma llamada hace un segundo y está vacío o a medias. Lo que
 *    docs/03 §5.2 deja fuera de la fase es la rotación con borrado de copias **buenas**, y eso sigue
 *    fuera: aquí no se borra ninguna.
 *
 * **Qué sube de aquí y qué no.** [DailyBackupStore.write] promete que un fallo de escritura sale como
 * [DailyBackupOutcome.Failed] y no como excepción, y esa promesa la cumple [guarded], que es el único
 * `catch` de la clase. No la cumplía una lista de cuatro excepciones concretas: quien recorre `lectio.db`
 * para volcarla lanza también `SQLiteException` —base corrupta, disco lleno—, que es una
 * `RuntimeException` y no ninguna de las cuatro, y subía. Importa porque a esto lo va a llamar un
 * trabajador periódico sin nadie mirando, así que una excepción aquí se lleva el proceso en silencio.
 * Kotlin no tiene excepciones comprobadas, así que la promesa **no la puede sostener el tipo**: la
 * sostiene que haya un solo sitio donde se atrapa y un test que lo recorre con cada familia de fallo.
 *
 * Suben dos cosas a propósito: `CancellationException`, que no es un fallo de la copia —tragarla rompe
 * la cancelación de la corrutina—, y los `Error` (`OutOfMemoryError` y compañía), que no son «un fallo
 * de escritura» sino una máquina que ya no está en condiciones de decir nada cierto sobre la copia.
 */
internal class MediaStoreDailyBackup(
    private val documents: DocumentsFolder,
    private val clock: Clock,
    private val sdkInt: Int,
) : DailyBackupStore {
    override val folder: String get() = documents.displayPath

    override suspend fun write(
        day: LocalDate,
        body: suspend (OutputStream) -> Unit,
    ): DailyBackupOutcome {
        val name = DailyBackupStore.fileNameFor(day)
        return when {
            sdkInt < MIN_SDK -> DailyBackupOutcome.NotSupported(sdkInt, MIN_SDK)
            else -> guarded(name, body)
        }
    }

    /**
     * El **único** `catch` de la clase, y por eso cubre también la consulta de si ya hay copia: preguntar
     * por ella toca el proveedor igual que escribir, así que mirarla fuera de aquí dejaba subir la
     * excepción que el contrato promete no lanzar.
     *
     * `Exception` y no una lista de tipos, con lo que eso tiene de genérico, porque el contrato es por el
     * **efecto** y no por el tipo: nada de lo que pase al abrir, escribir o publicar puede salir como
     * excepción. Con una lista, el primer fallo de una capa nueva —el `SQLiteException` del volcado— se
     * cuela por el hueco, que es justo lo que pasó. Lo que sí se distingue está en el `catch` de arriba y
     * en lo que **no** se atrapa: los `Error` no entran aquí (ver el KDoc de la clase).
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun guarded(
        name: String,
        body: suspend (OutputStream) -> Unit,
    ): DailyBackupOutcome {
        var pending: PendingFile? = null
        return try {
            documents.findPublished(name)?.let(::alreadyThere)
                ?: writeNew(name, body) { reserved -> pending = reserved }
        } catch (e: CancellationException) {
            // Cancelar la corrutina no es un fallo de la copia: se tira lo reservado y la excepción
            // sube. Tragarla dejaría a quien canceló esperando un resultado que ya no significa nada.
            pending?.discard()
            throw e
        } catch (e: Exception) {
            pending?.discard()
            DailyBackupOutcome.Failed(name, describe(e))
        }
    }

    private fun alreadyThere(existing: PublishedFile): DailyBackupOutcome =
        existing.modifiedAt?.let { DailyBackupOutcome.AlreadyThere(existing.displayName, it) }
            ?: DailyBackupOutcome.Failed(existing.displayName, UNDATED)

    /**
     * Reserva, escribe y publica. **No atrapa nada**: lo que lance sale por [guarded], que es quien tiene
     * la red. [onReserved] existe para eso: le pasa lo reservado en cuanto lo hay, de modo que la red de
     * fuera sepa qué tirar aunque el fallo llegue a mitad del volcado.
     */
    private suspend fun writeNew(
        name: String,
        body: suspend (OutputStream) -> Unit,
        onReserved: (PendingFile) -> Unit,
    ): DailyBackupOutcome {
        val reserved = documents.createPending(name)
        onReserved(reserved)
        val bytes = reserved.openOutputStream().use { raw ->
            val counting = CountingOutputStream(raw)
            body(counting)
            counting.flush()
            counting.bytes
        }
        // Publicar va después de cerrar el flujo: lo que se hace visible está completo.
        return DailyBackupOutcome.Written(reserved.publish().displayName, clock.instant(), bytes)
    }

    /** El motivo en las palabras de quien falló, con su tipo: sin el tipo, un mensaje nulo no dice nada. */
    private fun describe(cause: Throwable): String = "${cause.javaClass.simpleName}: ${cause.message ?: SIN_DETALLE}"

    internal companion object {
        /** Android 10: la primera versión con `RELATIVE_PATH` e `IS_PENDING` en MediaStore. */
        const val MIN_SDK = 29

        const val UNDATED = "ya hay un fichero de hoy y no dice de cuándo es: no se pisa"

        const val SIN_DETALLE = "sin detalle"
    }
}

/**
 * Cuenta lo que pasa de verdad por el flujo. Existe para que
 * [DailyBackupOutcome.Written.bytes] sea una medida y no una estimación: el tamaño del volcado no se
 * sabe antes de escribirlo, y un 0 ahí se leería como «se escribió un fichero vacío».
 *
 * **No cierra el flujo que envuelve**: lo cierra quien lo abrió, que es quien sabe qué es.
 */
private class CountingOutputStream(private val out: OutputStream) : OutputStream() {
    var bytes: Long = 0L
        private set

    override fun write(b: Int) {
        out.write(b)
        bytes++
    }

    override fun write(
        b: ByteArray,
        off: Int,
        len: Int,
    ) {
        // Delegado en bloque y no byte a byte, que es lo que haría FilterOutputStream: el volcado son
        // megabytes.
        out.write(b, off, len)
        bytes += len
    }

    override fun flush() = out.flush()

    override fun close() = flush()
}
