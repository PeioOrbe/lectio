package app.lectio.data.ingest.epub

/**
 * Los topes de lo que se lee de un EPUB (G598). Un EPUB es un ZIP, y un ZIP puede declarar lo que quiera:
 * diez mil ficheros, o uno de pocos kilobytes que al descomprimirse ocupa gigas. Una novela trae unas
 * decenas de ficheros y pesa unos pocos megas; estos topes quedan muy por encima y solo paran lo que no es
 * un libro. Pasar cualquiera de ellos es un documento ilegible, con el motivo dicho.
 *
 * Lo que acotan es la **memoria**: cada entrada que se lee acaba entera en memoria —y un capítulo, además,
 * como árbol de Jsoup—, así que los topes de lo descomprimido se miran en las entradas que se leen, por los
 * bytes que de verdad salen al descomprimir y en cuanto salen, no por lo que declara el ZIP ([EpubArchive]).
 * Lo que el libro trae y no se abre nunca —un audio, un vídeo, las fuentes, las imágenes del cuerpo— no
 * cuenta, por grande que sea: solo pasa por el tope del fichero entero.
 *
 * Las cifras son conjeturas 🟦, puestas muy por encima de un libro y muy por debajo de la memoria de un
 * móvil; ninguna está medida contra libros reales.
 */
internal data class EpubLimits(
    /**
     * Bytes del fichero tal como llega, comprimido: es el tope de su copia a la caché, que `ZipFile`
     * necesita para abrirlo.
     */
    val maxFileBytes: Long = 268_435_456L, // 256 MiB
    /**
     * Bytes descomprimidos de cada entrada que se lee: el contenedor, el OPF, el índice, un capítulo o la
     * portada. Un capítulo son decenas de KB, y un libro entero en un solo XHTML, pocos MB.
     */
    val maxEntryBytes: Long = 8_388_608L, // 8 MiB
    /** Bytes descomprimidos de todo lo que se lee del libro, entrada a entrada. */
    val maxReadBytes: Long = 67_108_864L, // 64 MiB
    /** Entradas del ZIP. */
    val maxEntries: Int = 10_000,
    /**
     * Cuántas veces lo que ocupa comprimida puede crecer una entrada al descomprimirse. El texto de un libro
     * se comprime entre tres y diez veces; cien solo las da algo hecho para llenar la memoria: miles de
     * `<p>x</p>` iguales, que pesan poco descomprimidos y son un árbol de Jsoup enorme.
     */
    val maxCompressionRatio: Long = 100L,
    /**
     * Lo que una entrada puede dar sin que se mire su razón de compresión: un fichero pequeño y repetitivo
     * (un índice, una hoja de estilos) no es una bomba.
     */
    val ratioFreeBytes: Long = 1_048_576L, // 1 MiB
) {
    /**
     * Si una entrada que ocupa [compressedBytes] en el ZIP ha dado ya [decompressedBytes] y eso pasa de la
     * razón permitida. Si el ZIP no dice lo que ocupa (-1), no se mira.
     */
    fun isBomb(
        decompressedBytes: Long,
        compressedBytes: Long,
    ): Boolean = compressedBytes >= 0 &&
        decompressedBytes > ratioFreeBytes &&
        decompressedBytes > maxCompressionRatio * compressedBytes.coerceAtLeast(1L)
}

/** El tamaño de un tope tal como se dice en un motivo: en MiB, o en bytes si no llega a uno. */
internal fun sizeLabel(bytes: Long): String = if (bytes >= MIB) "${bytes / MIB} MiB" else "$bytes bytes"

private const val MIB = 1_048_576L
