package app.lectio.data.ingest.epub

import android.content.Context
import android.net.Uri
import app.lectio.domain.DocumentExtractor
import app.lectio.domain.DocumentRef
import app.lectio.domain.ExtractResult
import app.lectio.domain.OpenResult
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParserException

/**
 * El extractor de EPUB (docs/05 §2.2, G598), detrás del puerto [DocumentExtractor]: un analizador propio y
 * mínimo (docs/10 §66d), sin toolkit de lectura. Lee EPUB 2 y EPUB 3 **sin DRM**; uno con DRM es ilegible
 * con el motivo `UnreadableReasons.DRM`, y no se intenta descifrar.
 *
 * - Lee el fichero por su URI con el `ContentResolver` y lo copia a la caché, porque `ZipFile` necesita un
 *   fichero; la copia se borra al acabar, también si algo falla o se cancela. El EPUB no se guarda (docs/10
 *   §28a), y [open] y [extract] lo copian cada uno: ninguno guarda estado entre llamadas. Las copias que
 *   deja un proceso que el sistema mató a medias se borran la siguiente vez que se lee un EPUB
 *   ([sweepStaleCopies]).
 * - Atiende a la cancelación mientras copia —trozo a trozo: la copia de un libro grande desde un proveedor
 *   en la nube puede tardar— y antes de abrir el paquete y de leer el libro.
 * - Todo lo que se lee pasa por los topes de [EpubLimits], y la copia también.
 * - No abre ninguna conexión: Jsoup solo analiza bytes que ya están en el ZIP (regla 7).
 * - Un fichero que no es un EPUB legible —no es un ZIP, le falta el contenedor o el paquete, no es XML, pasa
 *   de los topes, sus documentos no son texto, el permiso se retiró— es [OpenResult.Unreadable] o
 *   [ExtractResult.Unreadable] con su motivo, nunca una excepción. Lo que lance el `onProgress` de quien
 *   llama le llega tal cual, y la cancelación también.
 *
 * El título, si el paquete no trae ninguno, es el nombre del fichero sin su extensión, como en un TXT.
 */
@Singleton
class EpubDocumentExtractor internal constructor(
    context: Context,
    private val limits: EpubLimits,
    private val io: CoroutineDispatcher,
) : DocumentExtractor {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(context, EpubLimits(), Dispatchers.IO)

    private val appContext: Context = context.applicationContext ?: context

    /**
     * Por el tipo `application/epub+zip` o por la extensión `.epub` (del nombre que dio el sistema o, si no
     * dio ninguno, del final de la URI): basta con una de las dos, como en el PDF.
     */
    override fun canRead(ref: DocumentRef): Boolean {
        val mime = ref.mimeType?.substringBefore(';')?.trim()
        return mime.equals(EPUB_MIME_TYPE, ignoreCase = true) ||
            fileNameOf(ref)?.endsWith(EPUB_EXTENSION, ignoreCase = true) == true
    }

    override suspend fun open(
        ref: DocumentRef,
        password: String?,
    ): OpenResult = withContext(io) {
        when (val read = withBook(ref) { book -> book.info(titleOf(ref)) }) {
            is Read.Ok -> OpenResult.Opened(read.value)
            is Read.Failed -> OpenResult.Unreadable(read.reason)
        }
    }

    /**
     * El libro entero en una página, la 0, con su portada. Con [pages] sin la 0 no queda nada que leer, y el
     * documento sale sin páginas, como en un TXT. [onProgress] se llama desde el hilo de E/S, una vez por
     * documento del spine.
     */
    override suspend fun extract(
        ref: DocumentRef,
        password: String?,
        pages: Set<Int>?,
        onProgress: (done: Int, total: Int) -> Unit,
    ): ExtractResult = withContext(io) {
        val read = try {
            withBook(ref) { book -> book.extract(titleOf(ref), onProgress) }
        } catch (e: ProgressFailure) {
            throw e.original
        }
        when (read) {
            is Read.Ok -> onlyPages(read.value, pages)
            is Read.Failed -> ExtractResult.Unreadable(read.reason)
        }
    }

    /** La única página es la 0: si no se pidió, no queda nada que extraer. */
    private fun onlyPages(
        extracted: ExtractResult.Extracted,
        pages: Set<Int>?,
    ): ExtractResult.Extracted =
        if (pages == null || 0 in pages) extracted else extracted.copy(doc = extracted.doc.copy(pages = emptyList()))

    /**
     * Copia el fichero a la caché, abre el ZIP y el paquete, y pasa el libro a [action]. La copia no
     * sobrevive, ni aunque se cancele; la cancelación se mira en cada trozo de la copia, antes de abrir el
     * paquete y antes de [action].
     */
    private suspend fun <T> withBook(
        ref: DocumentRef,
        action: suspend (EpubBook) -> T,
    ): Read<T> {
        val context = currentCoroutineContext()
        var copy: File? = null
        return try {
            guarded {
                val cache = appContext.cacheDir
                sweepStaleCopies(cache, System.currentTimeMillis())
                val file = File.createTempFile(TEMP_PREFIX, TEMP_SUFFIX, cache).also { copy = it }
                copyTo(ref, file, context)
                context.ensureActive()
                EpubArchive.open(file, limits).use { archive ->
                    val book = EpubBook.open(archive)
                    context.ensureActive()
                    action(book)
                }
            }
        } finally {
            copy?.delete()
        }
    }

    private fun copyTo(
        ref: DocumentRef,
        file: File,
        context: CoroutineContext,
    ) {
        val input = appContext.contentResolver.openInputStream(Uri.parse(ref.uri))
            ?: throw EpubFailure("el proveedor no devolvió contenido")
        input.use { source ->
            file.outputStream().use { sink ->
                Streams.copy(source, sink) { total ->
                    context.ensureActive()
                    if (total > limits.maxFileBytes) {
                        throw EpubFailure("el fichero pasa de ${sizeLabel(limits.maxFileBytes)}")
                    }
                }
            }
        }
    }

    /**
     * Lo que puede salir de leer un fichero que no es un EPUB legible, como un motivo: `IOException` (no es un
     * ZIP, una entrada rota, el fichero ya no está), `XmlPullParserException` (un XML del paquete roto),
     * `SecurityException` (el permiso se retiró) e `IllegalArgumentException` (un nombre del ZIP que no es
     * UTF-8). La cancelación no se toca.
     */
    private inline fun <T> guarded(block: () -> T): Read<T> = try {
        Read.Ok(block())
    } catch (e: EpubFailure) {
        Read.Failed(e.reason)
    } catch (e: IOException) {
        Read.Failed(describe(e))
    } catch (e: XmlPullParserException) {
        Read.Failed(describe(e))
    } catch (e: SecurityException) {
        Read.Failed(describe(e))
    } catch (e: IllegalArgumentException) {
        Read.Failed(describe(e))
    }

    /** El nombre que dio el sistema; si no dio ninguno, el del final de la URI. */
    private fun fileNameOf(ref: DocumentRef): String? = ref.displayName
        ?: Uri.parse(ref.uri).lastPathSegment
            ?.substringAfterLast('/')
            ?.substringAfterLast(':')
            ?.takeIf { it.isNotBlank() }

    /**
     * El título por defecto: el nombre del fichero sin su extensión (`Mi libro.epub` → `Mi libro`), con los guiones
     * bajos como espacios (`mi_libro.epub` → `mi libro`, G905): un nombre sin espacios se partía por la mitad en la
     * portada y en la ficha.
     */
    private fun titleOf(ref: DocumentRef): String? {
        val name = fileNameOf(ref)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        return stem.replace('_', ' ').replace(WHITESPACE, " ").trim().takeIf { it.isNotEmpty() }
    }

    private sealed interface Read<out T> {
        class Ok<T>(val value: T) : Read<T>

        class Failed(val reason: String) : Read<Nothing>
    }

    internal companion object {
        const val EPUB_MIME_TYPE = "application/epub+zip"
        const val EPUB_EXTENSION = ".epub"
        const val TEMP_PREFIX = "lectio-epub"
        const val TEMP_SUFFIX = ".tmp"

        /** Lo que tiene que llevar sin tocarse una copia para ser de un proceso que ya no está: una hora. */
        const val STALE_COPY_MILLIS = 3_600_000L

        /** El motivo de un fallo tal como se enseña: la clase de la excepción y su mensaje. */
        fun describe(e: Exception): String = listOfNotNull(e.javaClass.simpleName, e.message).joinToString(": ")

        /**
         * Borra de [cache] las copias de un EPUB que llevan más de [STALE_COPY_MILLIS] sin tocarse: las que deja
         * un proceso que el sistema mató entre copiar y borrar, y que no borraría nadie más. Una copia en curso
         * se escribe trozo a trozo y una lectura dura segundos, así que no es una de ellas. La edad es la del
         * reloj de pared, porque es el de `lastModified`; aquí no se temporiza nada (regla 4). Si el reloj
         * retrocede, una vieja espera a una apertura posterior.
         */
        fun sweepStaleCopies(
            cache: File,
            nowMillis: Long,
        ) {
            cache.listFiles().orEmpty()
                .filter { it.isFile && it.name.startsWith(TEMP_PREFIX) && it.name.endsWith(TEMP_SUFFIX) }
                .filter { nowMillis - it.lastModified() > STALE_COPY_MILLIS }
                .forEach { it.delete() }
        }
    }
}

/** Los blancos seguidos que deja un nombre de fichero con guiones bajos, que el título reduce a uno (G905). */
private val WHITESPACE = Regex("\\s+")
