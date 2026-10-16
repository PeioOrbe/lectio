package app.lectio.data.ingest.epub

/**
 * Los topes de lo que se lee de un EPUB (G598). Un EPUB es un ZIP, y un ZIP puede declarar lo que quiera:
 * diez mil ficheros, o uno de pocos kilobytes que al descomprimirse ocupa gigas. Una novela trae unas
 * decenas de ficheros y pesa unos pocos megas; estos topes quedan muy por encima y solo paran lo que no es
 * un libro. Pasar cualquiera de ellos es un documento ilegible, con el motivo dicho.
 *
 * Se miran dos veces: por lo que **declara** el directorio central del ZIP, al abrirlo, y por lo que de
 * verdad sale al descomprimir, que es lo único de lo que uno se puede fiar ([EpubArchive]).
 */
internal data class EpubLimits(
    /** Bytes descomprimidos de una entrada. Un capítulo son decenas de KB; una portada, pocos MB. */
    val maxEntryBytes: Long = 33_554_432L, // 32 MiB
    /**
     * Bytes descomprimidos del ZIP entero, por lo que declaran sus entradas y por lo que se lee de ellas;
     * también es el tope de la copia del fichero a la caché.
     */
    val maxTotalBytes: Long = 268_435_456L, // 256 MiB
    /** Entradas del ZIP. */
    val maxEntries: Int = 10_000,
)

/** El tamaño de un tope tal como se dice en un motivo: en MiB, o en bytes si no llega a uno. */
internal fun sizeLabel(bytes: Long): String = if (bytes >= MIB) "${bytes / MIB} MiB" else "$bytes bytes"

private const val MIB = 1_048_576L
