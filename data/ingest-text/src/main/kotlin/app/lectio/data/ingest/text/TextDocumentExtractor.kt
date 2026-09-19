package app.lectio.data.ingest.text

import android.content.Context
import android.net.Uri
import app.lectio.domain.DocumentExtractor
import app.lectio.domain.DocumentInfo
import app.lectio.domain.DocumentRef
import app.lectio.domain.ExtractResult
import app.lectio.domain.OpenResult
import app.lectio.engine.ingest.DocumentModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [DocumentExtractor] de TXT y Markdown (docs/05 §2.3). Lee el fichero entero por su URI con el
 * `ContentResolver`, fuera del hilo principal, y lo convierte con [TextDocuments]. No hay páginas
 * ni contraseñas: el documento es una sola página, la 0, y la contraseña se ignora.
 *
 * `open` y `extract` leen el fichero cada uno: un texto pesa poco y así ninguno guarda estado
 * entre llamadas. El fichero no se guarda (docs/10 §28a): solo se lee.
 */
class TextDocumentExtractor @Inject constructor(@ApplicationContext private val context: Context) : DocumentExtractor {
    override fun canRead(ref: DocumentRef): Boolean = TextFormat.of(ref.mimeType, fileNameOf(ref)) != null

    override suspend fun open(
        ref: DocumentRef,
        password: String?,
    ): OpenResult = when (val loaded = load(ref)) {
        is Loaded.Read -> OpenResult.Opened(
            DocumentInfo(
                source = loaded.format.source,
                pageCount = 1,
                title = loaded.doc.meta.title,
                author = loaded.doc.meta.author,
            ),
        )
        is Loaded.Failed -> OpenResult.Unreadable(loaded.reason)
    }

    override suspend fun extract(
        ref: DocumentRef,
        password: String?,
        pages: Set<Int>?,
        onProgress: (done: Int, total: Int) -> Unit,
    ): ExtractResult = when (val loaded = load(ref)) {
        is Loaded.Read -> {
            onProgress(1, 1)
            // la única página es la 0: si no se pidió, no queda nada que extraer
            val doc = if (pages == null || 0 in pages) loaded.doc else loaded.doc.copy(pages = emptyList())
            ExtractResult.Extracted(doc)
        }
        is Loaded.Failed -> ExtractResult.Unreadable(loaded.reason)
    }

    private suspend fun load(ref: DocumentRef): Loaded = withContext(Dispatchers.IO) {
        val name = fileNameOf(ref)
        val format = TextFormat.of(ref.mimeType, name)
        val bytes = if (format == null) null else read(ref.uri)
        when {
            format == null -> Loaded.Failed("formato no admitido (${ref.mimeType}, $name)")
            bytes == null -> Loaded.Failed("no se pudo leer el fichero")
            bytes.size > MAX_BYTES -> Loaded.Failed("el fichero pasa de ${MAX_BYTES / MIB} MiB")
            TextDecoding.looksBinary(bytes) -> Loaded.Failed("el fichero no es texto")
            else -> Loaded.Read(format, TextDocuments.parse(bytes, format, TextFormat.titleOf(name)))
        }
    }

    /**
     * Los bytes del fichero, o null si no se puede abrir (ya no existe, se retiró el permiso). Deja de
     * leer en cuanto pasa de [MAX_BYTES]: lo leído, más largo que el límite, basta para rechazarlo.
     */
    private fun read(uri: String): ByteArray? = try {
        context.contentResolver.openInputStream(Uri.parse(uri))?.use(::readCapped)
    } catch (ignored: IOException) {
        null
    } catch (ignored: SecurityException) {
        null
    }

    private fun readCapped(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_BYTES)
        var n = input.read(buffer)
        while (n >= 0 && out.size() <= MAX_BYTES) {
            out.write(buffer, 0, n)
            n = input.read(buffer)
        }
        return out.toByteArray()
    }

    /** El nombre que dio el sistema; si no dio ninguno, el que se lee al final de la URI. */
    private fun fileNameOf(ref: DocumentRef): String? =
        ref.displayName ?: TextFormat.fileNameOf(Uri.parse(ref.uri).lastPathSegment)

    private sealed interface Loaded {
        class Read(
            val format: TextFormat,
            val doc: DocumentModel,
        ) : Loaded

        class Failed(val reason: String) : Loaded
    }

    private companion object {
        const val MIB = 1024 * 1024

        /**
         * Un libro entero en texto plano ocupa 1 o 2 MiB. Por encima de 16, el fichero no es un texto
         * para leer, y cargarlo entero en memoria para averiguarlo podría tumbar la app.
         */
        const val MAX_BYTES = 16 * MIB

        const val BUFFER_BYTES = 64 * 1024
    }
}
