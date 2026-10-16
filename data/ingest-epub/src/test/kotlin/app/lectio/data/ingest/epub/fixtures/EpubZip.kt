package app.lectio.data.ingest.epub.fixtures

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDateTime
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Escribe un EPUB como pide su formato (OCF): la entrada `mimetype` la primera, **sin comprimir** y sin campo
 * extra, con `application/epub+zip`; detrás, el resto, en el orden en que llegan. Todas con la misma fecha y
 * hora fijas.
 *
 * El ZIP se escribe aquí byte a byte (PKWARE, APPNOTE 4.3) y no con `ZipOutputStream`, para que la salida no
 * dependa de nada de la máquina: las entradas van **sin comprimir** salvo que se pida otra cosa ([Entry]),
 * porque lo que da `Deflater` depende de la versión de zlib; sin descriptores de datos ni campos extra, y con
 * los nombres en UTF-8 (bit 11). Así regenerar un fixture sin cambiar su fuente no cambia ningún byte, y
 * `FixturesMatchSourceTest` compara los `.epub` del repositorio con lo que escribe esto, byte a byte.
 *
 * Para los tests de los topes ([Entry.deflated], [Entry.declaredSize]) también escribe lo que un ZIP honrado
 * no tiene: una entrada comprimida que dice ocupar descomprimida menos de lo que da.
 */
internal object EpubZip {
    const val MIMETYPE = "application/epub+zip"

    /** La fecha de todas las entradas, como hora local de DOS: sin zona horaria, la misma en cualquier máquina. */
    val TIME: LocalDateTime = LocalDateTime.of(2026, 10, 16, 0, 0)

    /**
     * Una entrada: su nombre, sus bytes y cómo se guardan. [deflated] la comprime con `Deflater` (solo en los
     * tests de los topes: un fixture no la usa). [declaredSize] es el tamaño descomprimido que dicen su
     * cabecera local y el directorio central, si no es el de verdad.
     */
    class Entry(
        val name: String,
        val bytes: ByteArray,
        val deflated: Boolean = false,
        val declaredSize: Long? = null,
    )

    /** El EPUB con `mimetype` y las entradas de [files], en su orden, sin comprimir. */
    fun write(files: Map<String, ByteArray>): ByteArray = writeRaw(files.toList(), withMimetype = true)

    /** Un ZIP con [entries] tal cual, sin comprimir, y `mimetype` delante solo si [withMimetype]. */
    fun writeRaw(
        entries: List<Pair<String, ByteArray>>,
        withMimetype: Boolean = false,
    ): ByteArray {
        val mimetype = Entry("mimetype", MIMETYPE.toByteArray(Charsets.US_ASCII)).takeIf { withMimetype }
        return writeEntries(listOfNotNull(mimetype) + entries.map { (name, bytes) -> Entry(name, bytes) })
    }

    /** Un ZIP con [entries] en su orden, cada una como dice. */
    fun writeEntries(entries: List<Entry>): ByteArray {
        val out = ByteArrayOutputStream()
        val central = ByteArrayOutputStream()
        for (entry in entries) {
            val written = Written(entry, offset = out.size().toLong())
            out.write(written.header(LOCAL_SIGNATURE))
            out.write(written.data)
            central.write(written.header(CENTRAL_SIGNATURE))
        }
        val centralOffset = out.size().toLong()
        out.write(central.toByteArray())
        out.write(endOfCentralDirectory(entries.size, central.size().toLong(), centralOffset))
        return out.toByteArray()
    }

    /** Una entrada ya preparada: sus datos tal como van al ZIP y sus cabeceras. */
    private class Written(
        val entry: Entry,
        val offset: Long,
    ) {
        val data: ByteArray = if (entry.deflated) deflate(entry.bytes) else entry.bytes
        private val crc: Long = CRC32().apply { update(entry.bytes) }.value
        private val name: ByteArray = entry.name.toByteArray(Charsets.UTF_8)

        /** La cabecera local ([LOCAL_SIGNATURE]) o la del directorio central ([CENTRAL_SIGNATURE]). */
        fun header(signature: Int): ByteArray {
            val central = signature == CENTRAL_SIGNATURE
            val size = if (central) CENTRAL_HEADER_BYTES else LOCAL_HEADER_BYTES
            val buffer = ByteBuffer.allocate(size + name.size).order(ByteOrder.LITTLE_ENDIAN)
            buffer.putInt(signature)
            if (central) buffer.putShort(version()) // versión que lo escribe: 2.0 o 1.0, de MS-DOS
            buffer.putShort(version()) // versión necesaria para extraer
            buffer.putShort(UTF_8_NAMES)
            buffer.putShort(if (entry.deflated) DEFLATED else STORED)
            buffer.putShort(DOS_TIME)
            buffer.putShort(DOS_DATE)
            buffer.putInt(crc.toInt())
            buffer.putInt(data.size)
            buffer.putInt((entry.declaredSize ?: entry.bytes.size.toLong()).toInt())
            buffer.putShort(name.size.toShort())
            buffer.putShort(0) // sin campo extra
            if (central) {
                buffer.putShort(0) // sin comentario
                buffer.putShort(0) // disco 0
                buffer.putShort(0) // atributos internos
                buffer.putInt(0) // atributos externos
                buffer.putInt(offset.toInt())
            }
            buffer.put(name)
            return buffer.array()
        }

        private fun version(): Short = if (entry.deflated) VERSION_DEFLATE else VERSION_STORE
    }

    private fun endOfCentralDirectory(
        count: Int,
        size: Long,
        offset: Long,
    ): ByteArray = ByteBuffer.allocate(END_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(END_SIGNATURE)
        .putShort(0) // este disco
        .putShort(0) // el disco del directorio central
        .putShort(count.toShort())
        .putShort(count.toShort())
        .putInt(size.toInt())
        .putInt(offset.toInt())
        .putShort(0) // sin comentario
        .array()

    /** DEFLATE sin envoltorio zlib, que es lo que guarda un ZIP. */
    private fun deflate(bytes: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        try {
            deflater.setInput(bytes)
            deflater.finish()
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(BUFFER_BYTES)
            while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private const val LOCAL_SIGNATURE = 0x04034b50
    private const val CENTRAL_SIGNATURE = 0x02014b50
    private const val END_SIGNATURE = 0x06054b50
    private const val LOCAL_HEADER_BYTES = 30
    private const val CENTRAL_HEADER_BYTES = 46
    private const val END_BYTES = 22
    private const val VERSION_STORE: Short = 10
    private const val VERSION_DEFLATE: Short = 20
    private const val STORED: Short = 0
    private const val DEFLATED: Short = 8

    /** Bit 11 de los indicadores: el nombre va en UTF-8. */
    private const val UTF_8_NAMES: Short = 0x0800

    /** 00:00:00 en el formato de DOS: horas, minutos y segundos entre dos, a cero. */
    private const val DOS_TIME: Short = 0

    /** 16-10-2026 en el formato de DOS: (2026 − 1980) << 9 | 10 << 5 | 16, igual que [TIME]. */
    private const val DOS_DATE: Short = ((2026 - 1980) shl 9 or (10 shl 5) or 16).toShort()
    private const val BUFFER_BYTES = 8_192
}
