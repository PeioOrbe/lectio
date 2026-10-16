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
 * topes, aunque una entrada mienta sobre su tamaño: lo que se mira al leer son los bytes que salen.
 *
 * Al abrirlo se rechaza, sin descomprimir nada, un ZIP con más entradas de las que caben, con una entrada
 * que declara más de lo que cabe o con todas juntas declarando más del total.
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

    /**
     * Los bytes de [path], o null si el ZIP no la tiene. Lanza [EpubFailure] si la entrada o lo leído en
     * total pasan de sus topes.
     */
    fun bytesOrNull(path: String): ByteArray? = (entries[path] ?: folded[path.lowercase()])?.let(::read)

    override fun close() = zip.close()

    private fun read(entry: ZipEntry): ByteArray {
        val bytes = zip.getInputStream(entry).use { input ->
            Streams.readCapped(input, limits.maxEntryBytes) { entryTooBig(entry.name, limits) }
        }
        bytesRead += bytes.size
        if (bytesRead > limits.maxTotalBytes) throw EpubFailure(totalTooBig(limits))
        return bytes
    }

    companion object {
        /** Abre [file] como un EPUB. Lanza [EpubFailure] si pasa de los topes, e `IOException` si no es un ZIP. */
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
            val files = zip.entries().asSequence().filterNot { it.isDirectory }.toList()
            val problem = sizeProblem(files, limits)
            if (problem != null) throw EpubFailure(problem)
            return files.associateBy { it.name.removePrefix("/") }
        }

        /** Lo que declara el directorio central, antes de descomprimir nada; -1 es «no lo dice». */
        private fun sizeProblem(
            files: List<ZipEntry>,
            limits: EpubLimits,
        ): String? {
            val tooBig = files.firstOrNull { it.size > limits.maxEntryBytes }
            return when {
                tooBig != null -> entryTooBig(tooBig.name, limits)
                files.sumOf { it.size.coerceAtLeast(0L) } > limits.maxTotalBytes -> totalTooBig(limits)
                else -> null
            }
        }

        private fun entryTooBig(
            name: String,
            limits: EpubLimits,
        ): String = "$name pasa de ${sizeLabel(limits.maxEntryBytes)} descomprimido"

        private fun totalTooBig(limits: EpubLimits): String =
            "el EPUB pasa de ${sizeLabel(limits.maxTotalBytes)} descomprimido"
    }
}

/** Copias de flujos que no pasan de un tope, para que un fichero o una entrada enormes no lleguen a memoria. */
internal object Streams {
    fun readCapped(
        input: InputStream,
        max: Long,
        tooBig: () -> String,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        copyCapped(input, out, max, tooBig)
        return out.toByteArray()
    }

    /** Copia [input] en [output] y para con un [EpubFailure] en cuanto pasa de [max] bytes. Devuelve lo copiado. */
    fun copyCapped(
        input: InputStream,
        output: OutputStream,
        max: Long,
        tooBig: () -> String,
    ): Long {
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        var n = input.read(buffer)
        while (n >= 0) {
            total += n
            if (total > max) throw EpubFailure(tooBig())
            output.write(buffer, 0, n)
            n = input.read(buffer)
        }
        return total
    }

    private const val BUFFER_BYTES = 65_536
}
