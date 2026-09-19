package app.lectio.data.ingest.pdf

import android.content.Context
import android.net.Uri
import app.lectio.core.model.TextSource
import app.lectio.domain.DocumentExtractor
import app.lectio.domain.DocumentInfo
import app.lectio.domain.DocumentRef
import app.lectio.domain.ExtractResult
import app.lectio.domain.OpenResult
import app.lectio.engine.ingest.DocMeta
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.Page
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * El extractor de PDF (docs/05 §2.1) con PdfBox-Android (docs/10 §59d), detrás del puerto
 * [DocumentExtractor]: cambiar de biblioteca solo tocaría este módulo.
 *
 * - Lee el fichero por su URI con el `ContentResolver`: el PDF no se copia ni se guarda (docs/10
 *   §28a), y cada llamada lo vuelve a abrir.
 * - **La contraseña no se guarda en ningún sitio** (docs/05 §2.1): llega en cada llamada, se pasa a
 *   PdfBox y se olvida. Por eso [open] y [extract] no comparten un documento abierto.
 * - PdfBox guarda en memoria hasta [PdfExtractorConfig.mainMemoryBytes] y el resto en un fichero
 *   temporal de la caché, que borra al cerrar: un libro grande no agota el montón.
 * - Extrae página a página fuera del hilo principal, con progreso y atento a la cancelación.
 * - Inicializa `PDFBoxResourceLoader` una sola vez y por su cuenta. docs/05 §2.1 lo ponía en
 *   `Application`; aquí queda encapsulado, y la app no sabe que hay PdfBox.
 *
 * Un PDF escaneado no es un error: sus páginas salen sin líneas, y quien lo importa lo detecta
 * por los caracteres de cada página (docs/05 §2.1, docs/10 §60).
 */
@Singleton
class PdfDocumentExtractor internal constructor(
    context: Context,
    private val config: PdfExtractorConfig,
    private val io: CoroutineDispatcher,
) : DocumentExtractor {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(context, PdfExtractorConfig(), Dispatchers.IO)

    private val appContext: Context = context.applicationContext ?: context

    override fun canRead(ref: DocumentRef): Boolean = ref.mimeType.equals(PDF_MIME_TYPE, ignoreCase = true) ||
        ref.displayName?.endsWith(PDF_EXTENSION, ignoreCase = true) == true

    override suspend fun open(
        ref: DocumentRef,
        password: String?,
    ): OpenResult = withContext(io) {
        when (val loaded = load(ref, password)) {
            is Loaded.Ready -> loaded.document.use { document ->
                val meta = metaOf(document)
                OpenResult.Opened(
                    DocumentInfo(
                        source = TextSource.PDF,
                        pageCount = document.numberOfPages,
                        title = meta.title,
                        author = meta.author,
                    ),
                )
            }
            Loaded.PasswordRequired -> OpenResult.PasswordRequired
            Loaded.WrongPassword -> OpenResult.WrongPassword
            is Loaded.Failed -> OpenResult.Unreadable(loaded.reason)
        }
    }

    /**
     * Los índices de [pages] que no existen en el documento se ignoran: un rango como `40-` en un
     * PDF de 38 páginas no es un error, se queda en nada. Las páginas salen en orden y cada una con
     * su índice original (docs/05 §5). [onProgress] se llama desde el hilo de E/S, una vez por
     * página extraída.
     */
    override suspend fun extract(
        ref: DocumentRef,
        password: String?,
        pages: Set<Int>?,
        onProgress: (done: Int, total: Int) -> Unit,
    ): ExtractResult = withContext(io) {
        when (val loaded = load(ref, password)) {
            is Loaded.Ready -> loaded.document.use { document -> extractPages(document, pages, onProgress) }
            Loaded.PasswordRequired -> ExtractResult.PasswordRequired
            Loaded.WrongPassword -> ExtractResult.WrongPassword
            is Loaded.Failed -> ExtractResult.Unreadable(loaded.reason)
        }
    }

    private suspend fun extractPages(
        document: PDDocument,
        requested: Set<Int>?,
        onProgress: (done: Int, total: Int) -> Unit,
    ): ExtractResult {
        val indices = (0 until document.numberOfPages).filter { requested == null || it in requested }
        // Se crea con la primera página: su constructor también puede fallar, y así falla dentro de guarded.
        val stripper by lazy { PositionalStripper(config) }
        val pages = ArrayList<Page>(indices.size)
        for ((done, index) in indices.withIndex()) {
            currentCoroutineContext().ensureActive()
            when (val page = guarded { stripper.page(document, index) }) {
                is Guarded.Ok -> pages += page.value
                is Guarded.Failed -> return ExtractResult.Unreadable(page.reason)
            }
            onProgress(done + 1, indices.size)
        }
        return ExtractResult.Extracted(DocumentModel(pages, metaOf(document)))
    }

    private fun load(
        ref: DocumentRef,
        password: String?,
    ): Loaded {
        ensureResourceLoader(appContext)
        return when (val opened = guarded { appContext.contentResolver.openInputStream(Uri.parse(ref.uri)) }) {
            is Guarded.Failed -> Loaded.Failed(opened.reason)
            is Guarded.Ok -> opened.value?.use { parse(it, password) }
                ?: Loaded.Failed("el proveedor no devolvió contenido")
        }
    }

    /** PdfBox copia el documento a su memoria (o a un temporal), así que el flujo se puede cerrar después. */
    @Suppress(
        "TooGenericExceptionCaught", // ver guarded()
        "SwallowedException", // la excepción de la contraseña no lleva nada más que el resultado
    )
    private fun parse(
        stream: InputStream,
        password: String?,
    ): Loaded = try {
        val memory = MemoryUsageSetting.setupMixed(config.mainMemoryBytes).setTempDir(appContext.cacheDir)
        Loaded.Ready(PDDocument.load(stream, password.orEmpty(), memory))
    } catch (e: InvalidPasswordException) {
        if (password.isNullOrEmpty()) Loaded.PasswordRequired else Loaded.WrongPassword
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Loaded.Failed(describe(e))
    }

    /**
     * PdfBox no solo lanza `IOException`: un PDF roto puede acabar en `NullPointerException`,
     * `IllegalArgumentException` o `ClassCastException`, y un permiso retirado, en
     * `SecurityException`. Todo eso es un documento ilegible, no un cierre de la app.
     */
    @Suppress("TooGenericExceptionCaught")
    private inline fun <T> guarded(block: () -> T): Guarded<T> = try {
        Guarded.Ok(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Guarded.Failed(describe(e))
    }

    private fun metaOf(document: PDDocument): DocMeta {
        val info = document.documentInformation
        return DocMeta(
            title = info?.title?.trim()?.takeIf { it.isNotEmpty() },
            author = info?.author?.trim()?.takeIf { it.isNotEmpty() },
            language = document.documentCatalog?.language?.trim()?.takeIf { it.isNotEmpty() },
            hasGeometry = true,
        )
    }

    private fun describe(e: Exception): String = listOfNotNull(e.javaClass.simpleName, e.message).joinToString(": ")

    private sealed interface Loaded {
        class Ready(val document: PDDocument) : Loaded

        data object PasswordRequired : Loaded

        data object WrongPassword : Loaded

        data class Failed(val reason: String) : Loaded
    }

    private sealed interface Guarded<out T> {
        data class Ok<T>(val value: T) : Guarded<T>

        data class Failed(val reason: String) : Guarded<Nothing>
    }

    internal companion object {
        const val PDF_MIME_TYPE = "application/pdf"
        const val PDF_EXTENSION = ".pdf"

        private val resourceLock = Any()

        /**
         * PdfBox-Android lee de los assets las métricas de las 14 fuentes estándar, los CMaps y la
         * lista de glifos, y necesita el `AssetManager` antes de tocar cualquiera de sus clases.
         */
        fun ensureResourceLoader(context: Context) {
            if (PDFBoxResourceLoader.isReady()) return
            synchronized(resourceLock) {
                if (!PDFBoxResourceLoader.isReady()) PDFBoxResourceLoader.init(context)
            }
        }
    }
}
