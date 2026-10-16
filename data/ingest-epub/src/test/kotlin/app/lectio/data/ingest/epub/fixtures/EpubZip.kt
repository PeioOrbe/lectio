package app.lectio.data.ingest.epub.fixtures

import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Escribe un EPUB como pide su formato (OCF): la entrada `mimetype` la primera, **sin comprimir** y sin campo
 * extra, con `application/epub+zip`; detrás, el resto, comprimidas y en el orden en que llegan. Todas con la
 * misma fecha y hora fijas: regenerar un fixture sin cambiar su fuente no cambia ningún byte.
 */
internal object EpubZip {
    const val MIMETYPE = "application/epub+zip"

    /** La fecha de todas las entradas, como hora local de DOS: sin zona horaria, la misma en cualquier máquina. */
    val TIME: LocalDateTime = LocalDateTime.of(2026, 10, 16, 0, 0)

    /** El EPUB con `mimetype` y las entradas de [files], en su orden. */
    fun write(files: Map<String, ByteArray>): ByteArray = writeRaw(files.toList(), withMimetype = true)

    /** Un ZIP con [entries] tal cual, y `mimetype` delante solo si [withMimetype]. */
    fun writeRaw(
        entries: List<Pair<String, ByteArray>>,
        withMimetype: Boolean = false,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.setLevel(Deflater.BEST_COMPRESSION)
            if (withMimetype) {
                val mimetype = MIMETYPE.toByteArray(Charsets.US_ASCII)
                put(zip, storedEntry("mimetype", mimetype), mimetype)
            }
            for ((name, bytes) in entries) put(zip, ZipEntry(name), bytes)
        }
        return out.toByteArray()
    }

    private fun put(
        zip: ZipOutputStream,
        entry: ZipEntry,
        bytes: ByteArray,
    ) {
        entry.timeLocal = TIME
        zip.putNextEntry(entry)
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun storedEntry(
        name: String,
        bytes: ByteArray,
    ): ZipEntry = ZipEntry(name).apply {
        method = ZipEntry.STORED
        size = bytes.size.toLong()
        compressedSize = bytes.size.toLong()
        crc = CRC32().apply { update(bytes) }.value
    }
}
