package app.lectio.domain

import app.lectio.core.model.TextSource
import app.lectio.engine.ingest.DocumentModel

/*
 * Puertos de la ingesta (docs/05 §2). Los implementan :data:ingest-pdf, :data:ingest-text y, desde la
 * fase 11, :data:ingest-epub; el dominio no sabe de ContentResolver, de PdfBox ni de Jsoup, solo de URIs
 * como texto y de DocumentModel.
 */

/** Un fichero que el usuario eligió o compartió con la app. */
data class DocumentRef(
    /** URI de contenido, tal cual la dio el sistema (`content://…`). Solo referencia (docs/10 §28a). */
    val uri: String,
    val displayName: String?,
    val mimeType: String?,
)

/** Lo que se sabe de un documento antes de extraerlo. */
data class DocumentInfo(
    val source: TextSource,
    /** Páginas del original; 1 en los formatos sin páginas (TXT, Markdown, EPUB). */
    val pageCount: Int,
    val title: String?,
    val author: String?,
    /**
     * La serie a la que pertenece el libro, si el fichero la declara (fase 11, G592): en un EPUB,
     * `calibre:series` o `belongs-to-collection`. null es «no la declara», no «no tiene».
     */
    val series: String? = null,
    /**
     * Su número dentro de [series] (`calibre:series_index`), que puede llevar decimales («2.5», una novela
     * corta entre dos). **Finito o null**: quien lee el fichero convierte en null un número que no lo es
     * —`"NaN".toDouble()` y `"Infinity".toDouble()` no fallan—, y construirlo con uno así falla aquí, porque
     * la base no lo puede guardar y la biblioteca no lo puede ordenar.
     */
    val seriesIndex: Double? = null,
) {
    init {
        require(seriesIndex?.isFinite() != false) { "número de serie no finito: $seriesIndex" }
    }
}

/**
 * Por qué no se puede leer un documento, cuando la pantalla tiene que decirlo con sus palabras y no con
 * las del extractor. El motivo de [OpenResult.Unreadable] y [ExtractResult.Unreadable] es texto libre y
 * se enseña tal cual; estos se reconocen por igualdad, y su valor es también una explicación que se
 * entiende si alguien lo enseña sin traducir.
 */
object UnreadableReasons {
    /**
     * El libro lleva gestión de derechos digitales (DRM): su texto está cifrado y Lectio no lo descifra ni
     * lo intenta. En un EPUB, `META-INF/encryption.xml` con algún recurso de contenido cifrado (la fuente
     * ofuscada de un EPUB sin DRM no cuenta).
     */
    const val DRM: String = "el libro está protegido con DRM"
}

sealed interface OpenResult {
    data class Opened(val info: DocumentInfo) : OpenResult

    /** Protegido con contraseña (docs/05 §2.1): se pide, y no se guarda. */
    data object PasswordRequired : OpenResult

    data object WrongPassword : OpenResult

    /**
     * No se pudo leer: formato roto, fichero que ya no existe, permiso retirado, un libro con DRM. Los
     * motivos que la pantalla reconoce están en [UnreadableReasons].
     */
    data class Unreadable(val reason: String) : OpenResult
}

sealed interface ExtractResult {
    data class Extracted(
        val doc: DocumentModel,
        /**
         * La portada que trae el fichero, tal como viene (fase 11, G593): en un EPUB, la imagen que el OPF
         * marca como `cover-image` o la de `<meta name="cover">`. null si no trae ninguna. Reducirla a
         * miniatura es de quien la guarda, no del extractor.
         */
        val cover: CoverImage? = null,
    ) : ExtractResult

    data object PasswordRequired : ExtractResult

    data object WrongPassword : ExtractResult

    /** Como [OpenResult.Unreadable]. */
    data class Unreadable(val reason: String) : ExtractResult
}

/**
 * Una imagen de portada sin decodificar: sus bytes y el tipo que declara el fichero (`image/jpeg`,
 * `image/png`…), si lo declara. No es una data class porque un `ByteArray` se compara por identidad: aquí
 * dos portadas son iguales si tienen los mismos bytes y el mismo tipo, y [toString] no vuelca los bytes,
 * que pueden ser cientos de kilobytes en un registro o en un fallo de un test.
 */
class CoverImage(
    val bytes: ByteArray,
    val mimeType: String?,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is CoverImage && mimeType == other.mimeType && bytes.contentEquals(other.bytes))

    override fun hashCode(): Int = 31 * bytes.contentHashCode() + (mimeType?.hashCode() ?: 0)

    override fun toString(): String = "CoverImage(${bytes.size} bytes, mimeType=$mimeType)"
}

/**
 * Convierte un fichero en un [DocumentModel]. Hay uno por familia de formatos, y el caso de uso de
 * importar elige el que dice [canRead].
 */
interface DocumentExtractor {
    fun canRead(ref: DocumentRef): Boolean

    suspend fun open(
        ref: DocumentRef,
        password: String? = null,
    ): OpenResult

    /**
     * Extrae las páginas [pages] (índices desde 0; null = todas), en orden. [onProgress] recibe
     * páginas hechas y total: un PDF grande tarda (docs/05 §2.1). Corre fuera del hilo principal.
     */
    suspend fun extract(
        ref: DocumentRef,
        password: String? = null,
        pages: Set<Int>? = null,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): ExtractResult
}
