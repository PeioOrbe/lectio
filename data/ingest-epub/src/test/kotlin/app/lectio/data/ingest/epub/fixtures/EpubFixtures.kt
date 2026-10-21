package app.lectio.data.ingest.epub.fixtures

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.Adler32
import java.util.zip.CRC32

/**
 * Los fixtures EPUB de docs/05 §7 que viven en `src/test/resources/fixtures/`: cada `.epub` con su
 * `.expected.txt` (el texto en el formato de `EditableText.from`, sin salto al final) y su
 * `.expected-styles.txt` (los estilos de la composición en el de `TextStylesCodec.encode`). Los `.epub` los
 * escribe [FixtureGenerator] a partir del árbol de `source/NOMBRE/`, más lo que se dibuja en código: las
 * portadas ([COVERS]), las otras imágenes ([OTHER_IMAGES]) y el capítulo cifrado ([ENCRYPTED]).
 *
 * En el XHTML de `source/`, lo que **no** tiene que salir como texto lleva el atributo [EXCLUDED] —notas y
 * sus llamadas, navegación, figuras, scripts, lo oculto y los adornos que son un cambio de escena—. El
 * extractor no lo mira: es lo que dice el propio fixture que espera, y con ello `FixturesMatchExpectedTest`
 * comprueba que cada `.expected.txt` dice lo que trae su fuente, letra a letra, sin pasar por el extractor.
 *
 * **Todo es de dominio público**: fragmentos de *Don Quijote* (Cervantes), del *Lazarillo de Tormes*, de
 * *Marianela* (Galdós), de *Los ojos verdes* y de la Rima LIII (Bécquer), a veces adaptados. Una novela del
 * usuario no entra nunca en el repositorio.
 */
internal object EpubFixtures {
    /**
     * EPUB 3: nav.xhtml (en el spine, y con un `<nav epub:type="landmarks">` que no es el índice), tres
     * capítulos con su título y su subtítulo en cursiva, negrita, un `<hr>`, un epígrafe y un `<h2>` que el
     * índice nombra con un fragmento, un documento `linear="no"` que no se lee, la serie de calibre y la
     * portada `cover-image`, que no es la primera imagen del manifiesto y que gana a un `<meta name="cover">`
     * viejo que nombra otra imagen.
     */
    const val CHAPTERS = "epub3-capitulos"

    /**
     * EPUB 2: toc.ncx con su `<!DOCTYPE>` de NISO, como lo escriben Sigil y casi todos; dos capítulos sin
     * `<h1>` (los títulos son las etiquetas del índice), uno con un espacio en el nombre (`%20` en el OPF),
     * un `* * *`, el editor fuera de los autores y la portada por `<meta name="cover">`, que no es la primera
     * imagen del manifiesto.
     */
    const val NCX = "epub2-ncx"

    /**
     * EPUB 3: llamadas de nota de tres formas, una nota en `<aside>`, un fichero de notas en el spine, una
     * figura, un script y dos párrafos ocultos, que no se leen; y sin portada.
     */
    const val NOTES = "epub-notas"

    /**
     * EPUB 3 con `encryption.xml` que cifra un capítulo con AES, y el `rights.xml` de Adobe: DRM. El capítulo
     * «cifrado» son bytes que no son texto ([cipherText]).
     */
    const val DRM = "epub-drm"

    /** Los que se leen, con su `.expected.txt` y su `.expected-styles.txt`. */
    val READABLE = listOf(CHAPTERS, NCX, NOTES)

    val ALL = READABLE + DRM

    /** El atributo con que el XHTML de `source/` marca lo que no tiene que salir como texto. */
    const val EXCLUDED = "data-fuera"

    /** Las portadas que dibuja el generador: dónde van en el ZIP y cómo son. */
    val COVERS: Map<String, Pair<String, Picture>> = mapOf(
        CHAPTERS to ("OEBPS/imagenes/portada.png" to Picture(30, 45, background = 0xEDE4D3, ink = 0x3A3226)),
        NCX to ("OEBPS/Images/cubierta.png" to Picture(24, 36, background = 0x3A3226, ink = 0xEDE4D3)),
    )

    /**
     * Imágenes que no son la portada y van antes que ella en el manifiesto: con ellas, quedarse con la primera
     * imagen no da la portada.
     */
    val OTHER_IMAGES: Map<String, Pair<String, Picture>> = mapOf(
        CHAPTERS to ("OEBPS/imagenes/grabado.png" to Picture(20, 20, background = 0xFFFFFF, ink = 0x000000)),
        NCX to ("OEBPS/Images/vineta.png" to Picture(16, 16, background = 0x777777, ink = 0x111111)),
    )

    /** El documento «cifrado» de cada fixture con DRM: bytes que no son texto. */
    val ENCRYPTED: Map<String, String> = mapOf(DRM to "OEBPS/capitulo1.xhtml")

    fun bytes(file: String): ByteArray = checkNotNull(EpubFixtures::class.java.getResourceAsStream("/fixtures/$file")) {
        "no está el fixture $file en src/test/resources/fixtures"
    }.use { it.readBytes() }

    fun text(file: String): String = bytes(file).toString(Charsets.UTF_8)

    /** El fixture copiado a [dir], para abrirlo por una URI `file://` como abriría el ContentResolver. */
    fun copy(
        file: String,
        dir: File,
    ): File = File(dir, file).also { it.writeBytes(bytes(file)) }

    /** La portada de [name] tal como la dibuja el generador. */
    fun coverOf(name: String): ByteArray = COVERS.getValue(name).second.png()

    /** Los bytes «cifrados» que ocupan el sitio de [path]: SHA-256 encadenados, sin una sola línea de texto. */
    fun cipherText(path: String): ByteArray {
        val out = ByteArrayOutputStream()
        repeat(CIPHER_BLOCKS) { i ->
            out.write(MessageDigest.getInstance("SHA-256").digest("$path:$i".toByteArray(Charsets.UTF_8)))
        }
        return out.toByteArray()
    }

    private const val CIPHER_BLOCKS = 16

    /**
     * Una imagen pequeña: fondo liso y una franja horizontal del color [ink], en RGB de 8 bits. El IDAT va en
     * un bloque zlib **sin comprimir**, que es el mismo byte a byte en cualquier implementación de zlib: así
     * la imagen de un `.epub` regenerado no cambia según la máquina.
     */
    class Picture(
        val width: Int,
        val height: Int,
        val background: Int,
        val ink: Int,
    ) {
        fun png(): ByteArray {
            val raw = ByteArrayOutputStream()
            val rows = height / 3 until height / 3 + height / 6
            val columns = width / 6 until width - width / 6
            for (y in 0 until height) {
                raw.write(0) // filtro de la fila: ninguno
                for (x in 0 until width) {
                    val color = if (y in rows && x in columns) ink else background
                    raw.write(color shr 16 and 0xFF)
                    raw.write(color shr 8 and 0xFF)
                    raw.write(color and 0xFF)
                }
            }
            val header = ByteBuffer.allocate(13).putInt(width).putInt(height)
                .put(8).put(2).put(0).put(0).put(0).array() // 8 bits, RGB, sin entrelazado
            return SIGNATURE +
                chunk("IHDR", header) +
                chunk("IDAT", stored(raw.toByteArray())) +
                chunk("IEND", ByteArray(0))
        }

        private fun chunk(
            type: String,
            data: ByteArray,
        ): ByteArray {
            val typed = type.toByteArray(Charsets.US_ASCII) + data
            val crc = CRC32().apply { update(typed) }.value.toInt()
            return ByteBuffer.allocate(4).putInt(data.size).array() + typed + ByteBuffer.allocate(4).putInt(crc).array()
        }

        /** Un flujo zlib de un solo bloque sin comprimir (RFC 1950 y 1951). */
        private fun stored(data: ByteArray): ByteArray {
            check(data.size <= 0xFFFF) { "una imagen de prueba cabe en un bloque" }
            val size = data.size
            val inverse = size.inv() and 0xFFFF
            // cabecera zlib (0x78 0x01) y un bloque final sin comprimir: su longitud y su complemento
            val head = byteArrayOf(0x78, 0x01, 0x01) +
                byteArrayOf(size.toByte(), (size shr 8).toByte(), inverse.toByte(), (inverse shr 8).toByte())
            val adler = Adler32().apply { update(data) }.value.toInt()
            return head + data + ByteBuffer.allocate(4).putInt(adler).array()
        }

        private companion object {
            val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        }
    }
}
