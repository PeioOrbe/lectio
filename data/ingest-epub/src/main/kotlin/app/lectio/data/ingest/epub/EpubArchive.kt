package app.lectio.data.ingest.epub

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * El ZIP de un EPUB, con los topes de [EpubLimits] (G598). Se abre sobre un fichero —`ZipFile` lo necesita,
 * y lee el directorio central, que es lo que manda en un ZIP— y nunca descomprime más de lo que dejan los
 * topes, aunque una entrada mienta sobre su tamaño: lo que se mira al leer son los bytes que salen, a medida
 * que salen, y la lectura se corta en cuanto uno pasa de su tope, con un trozo de más como mucho en memoria.
 *
 * Al abrirlo solo se rechaza un ZIP con más entradas de las que caben. El tamaño de una entrada importa
 * cuando se lee, y solo entonces se mira: un audio, un vídeo o una portada enormes que no se abren no hacen
 * ilegible un libro cuyo texto cabe, y una portada que no cabe es una portada que no se puede leer.
 *
 * Los nombres se buscan tal cual y, si no están, sin distinguir mayúsculas: un EPUB hecho a mano en Windows
 * puede decir `Text/Capitulo1.xhtml` en el OPF y guardar `text/capitulo1.xhtml`.
 */
internal class EpubArchive private constructor(
    private val zip: ZipFile,
    private val limits: EpubLimits,
    private val entries: Map<String, ZipEntry>,
) : Closeable {
    private val folded: Map<String, ZipEntry> = entries.mapKeys { it.key.lowercase() }

    /** Lo descomprimido hasta ahora, para el tope del total. */
    private var bytesRead = 0L

    /** Si el ZIP tiene [path], buscada como en [bytesOrNull], sin leerla. */
    fun contains(path: String): Boolean = entryOf(path) != null

    /**
     * Los bytes de [path], o null si el ZIP no la tiene. Lanza [EpubFailure] si la entrada declara más de lo
     * que cabe, o si lo que sale al descomprimirla pasa de su tope, del total o de la razón de compresión.
     */
    fun bytesOrNull(path: String): ByteArray? = entryOf(path)?.let(::read)

    override fun close() = zip.close()

    private fun entryOf(path: String): ZipEntry? = entries[path] ?: folded[path.lowercase()]

    private fun read(entry: ZipEntry): ByteArray {
        val name = entry.name.removePrefix("/")
        // lo declarado, antes de descomprimir nada: una entrada honrada que no cabe no se empieza a leer
        if (entry.size > limits.maxEntryBytes) throw EpubFailure(entryTooBig(name, limits))
        val bytes = zip.getInputStream(entry).use { input ->
            Streams.read(input, expectedSize = entry.size) { total ->
                problemAt(entry, name, total)?.let { throw EpubFailure(it) }
            }
        }
        bytesRead += bytes.size
        return bytes
    }

    /** El tope que pasa [entry] cuando ya ha dado [total] bytes descomprimidos, o null si no pasa ninguno. */
    private fun problemAt(
        entry: ZipEntry,
        name: String,
        total: Long,
    ): String? = when {
        total > limits.maxEntryBytes -> entryTooBig(name, limits)
        bytesRead + total > limits.maxReadBytes -> totalTooBig(limits)
        limits.isBomb(total, entry.compressedSize) -> bomb(name, limits)
        else -> null
    }

    companion object {
        /**
         * Abre [file] como un EPUB. Lanza [EpubFailure] si tiene más entradas de las que caben, e
         * `IOException` si no es un ZIP.
         */
        fun open(
            file: File,
            limits: EpubLimits,
        ): EpubArchive {
            val zip = ZipFile(file)
            val entries = runCatching { checkedEntries(zip, limits) }.onFailure { zip.close() }.getOrThrow()
            return EpubArchive(zip, limits, entries)
        }

        private fun checkedEntries(
            zip: ZipFile,
            limits: EpubLimits,
        ): Map<String, ZipEntry> {
            if (zip.size() > limits.maxEntries) {
                throw EpubFailure("el EPUB tiene ${zip.size()} ficheros, y un libro no pasa de ${limits.maxEntries}")
            }
            return zip.entries().asSequence().filterNot { it.isDirectory }.associateBy { it.name.removePrefix("/") }
        }

        private fun entryTooBig(
            name: String,
            limits: EpubLimits,
        ): String = "$name pasa de ${sizeLabel(limits.maxEntryBytes)} descomprimido"

        private fun totalTooBig(limits: EpubLimits): String =
            "lo que hay que leer del EPUB pasa de ${sizeLabel(limits.maxReadBytes)} descomprimido"

        private fun bomb(
            name: String,
            limits: EpubLimits,
        ): String = "$name crece más de ${limits.maxCompressionRatio} veces al descomprimirse, y un libro no lo hace"
    }
}

/**
 * Copias de flujos que se cortan en cuanto quien llama lo pide, para que un fichero o una entrada enormes no
 * lleguen a memoria ni al disco, y para que una copia larga atienda a la cancelación.
 */
internal object Streams {
    /**
     * [input] entero en memoria, con [check] como en [copy]. [expectedSize] es lo que se espera leer, si se
     * sabe (-1 si no): se reserva de una vez y, si sale justo eso, el resultado es ese mismo búfer, sin la
     * copia de `toByteArray`.
     */
    fun read(
        input: InputStream,
        expectedSize: Long,
        check: (total: Long) -> Unit,
    ): ByteArray {
        val capacity = if (expectedSize in 0L..MAX_RESERVED_BYTES) expectedSize.toInt() else BUFFER_BYTES
        val out = ExactBuffer(capacity)
        copy(input, out, check)
        return out.bytes()
    }

    /**
     * Copia [input] en [output]. Llama a [check] antes de leer nada, con 0, y después de cada trozo leído,
     * con lo leído hasta entonces y **antes** de escribirlo: [check] corta la copia lanzando (un tope pasado,
     * la cancelación). Devuelve lo copiado.
     */
    fun copy(
        input: InputStream,
        output: OutputStream,
        check: (total: Long) -> Unit,
    ): Long {
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        check(total)
        var n = input.read(buffer)
        while (n >= 0) {
            total += n
            check(total)
            output.write(buffer, 0, n)
            n = input.read(buffer)
        }
        return total
    }

    /** Un `ByteArrayOutputStream` que devuelve su propio búfer si lo ha llenado justo. */
    private class ExactBuffer(capacity: Int) : ByteArrayOutputStream(capacity) {
        fun bytes(): ByteArray = if (count == buf.size) buf else buf.copyOf(count)
    }

    private const val BUFFER_BYTES = 65_536

    /** Lo más que se reserva de una vez por lo que dice una entrada: lo que ya ha pasado por su tope. */
    private const val MAX_RESERVED_BYTES = 67_108_864L // 64 MiB
}
