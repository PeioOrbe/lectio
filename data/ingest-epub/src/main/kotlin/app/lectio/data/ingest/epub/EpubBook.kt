package app.lectio.data.ingest.epub

import app.lectio.core.model.TextSource
import app.lectio.domain.CoverImage
import app.lectio.domain.DocumentInfo
import app.lectio.domain.ExtractResult
import app.lectio.engine.ingest.DocMeta
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.Page
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.xmlpull.v1.XmlPullParserException

/**
 * Un EPUB abierto (docs/05 §2.2, G598): `META-INF/container.xml` → el paquete (OPF) → el spine, con el
 * índice (`nav.xhtml` o, si no hay, `toc.ncx`) para el nivel de los títulos. Se abre con [open], que ya
 * comprueba el DRM, y vive lo que vive su [EpubArchive].
 *
 * El documento sale **en una sola página** (`pageCount = 1`), sin geometría: un EPUB no tiene páginas, y la
 * revisión lo trata como un TXT o un Markdown, con los limpiadores que no se guían por coordenadas.
 */
internal class EpubBook private constructor(
    private val archive: EpubArchive,
    private val opf: OpfPackage,
) {
    /** Lo de `open`: título, autores (varios, «A, B y C»), serie y su número. */
    fun info(fallbackTitle: String?): DocumentInfo = DocumentInfo(
        source = TextSource.EPUB,
        pageCount = 1,
        title = opf.metadata.title ?: fallbackTitle,
        author = Authors.join(opf.metadata.authors),
        series = opf.metadata.series,
        seriesIndex = opf.metadata.seriesIndex,
    )

    /**
     * El libro entero y su portada. Lee los documentos del spine de uno en uno, mira la cancelación antes de
     * cada uno y llama a [onProgress] después, con los hechos y el total. Un documento que el OPF nombra y el
     * ZIP no tiene se salta: el resto del libro se lee igual.
     */
    suspend fun extract(
        fallbackTitle: String?,
        onProgress: (done: Int, total: Int) -> Unit,
    ): ExtractResult.Extracted {
        val items = opf.readingOrder()
        val toc = toc()
        val documents = ArrayList<SpineDocument>(items.size)
        items.forEachIndexed { index, item ->
            currentCoroutineContext().ensureActive()
            archive.bytesOrNull(item.path)?.let { documents += SpineDocument(item.path, XhtmlReader.read(it)) }
            report(onProgress, index + 1, items.size)
        }
        val meta = DocMeta(
            title = opf.metadata.title ?: fallbackTitle,
            author = Authors.join(opf.metadata.authors),
            language = opf.metadata.language,
            hasGeometry = false,
        )
        val page = Page(index = 0, widthPt = 0f, heightPt = 0f, lines = BookLines.of(documents, toc))
        return ExtractResult.Extracted(DocumentModel(listOf(page), meta), cover = cover())
    }

    /** El índice de EPUB 3 y, si no lo hay o está vacío, el de EPUB 2. Uno roto es como si no estuviera. */
    private fun toc(): List<TocEntry> {
        val nav = opf.navItem()?.let { item ->
            archive.bytesOrNull(item.path)?.let { NavToc.entries(Html.parse(it), item.path) }
        }
        return nav.orEmpty().ifEmpty { ncx() }
    }

    private fun ncx(): List<TocEntry> = try {
        opf.ncxItem()?.let { item -> archive.bytesOrNull(item.path)?.let { NcxToc.entries(it, item.path) } }.orEmpty()
    } catch (ignored: XmlPullParserException) {
        // sin índice, los títulos del libro conservan su nivel: el libro se lee igual
        emptyList()
    }

    /** La portada tal como viene. Una que no se puede leer o pasa de los topes es como si no la hubiera. */
    private fun cover(): CoverImage? {
        val item = opf.coverItem() ?: return null
        val bytes = try {
            archive.bytesOrNull(item.path)
        } catch (ignored: EpubFailure) {
            null
        } catch (ignored: IOException) {
            null
        }
        return bytes?.let { CoverImage(it, item.mediaType) }
    }

    @Suppress("TooGenericExceptionCaught") // lo de onProgress es de quien llama: sale tal cual (ProgressFailure)
    private fun report(
        onProgress: (done: Int, total: Int) -> Unit,
        done: Int,
        total: Int,
    ) {
        try {
            onProgress(done, total)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ProgressFailure(e)
        }
    }

    companion object {
        /**
         * Abre el paquete de [archive]: el contenedor, el OPF y la comprobación de DRM ([EpubDrm]). Lanza
         * [EpubFailure] si falta alguno de los dos o el libro tiene DRM, y `XmlPullParserException` si no son
         * XML.
         */
        fun open(archive: EpubArchive): EpubBook {
            val opfPath = packagePath(archive)
            val opf = OpfReader.read(archive.bytesOrNull(opfPath) ?: throw EpubFailure(missing(opfPath)), opfPath)
            if (EpubDrm.protects(archive, opf)) throw EpubFailure.drm()
            return EpubBook(archive, opf)
        }

        private fun packagePath(archive: EpubArchive): String {
            val container = archive.bytesOrNull(ContainerReader.PATH)
                ?: throw EpubFailure("falta ${ContainerReader.PATH}: no es un EPUB")
            return ContainerReader.packagePath(container)
                ?: throw EpubFailure("${ContainerReader.PATH} no dice dónde está el paquete del libro (OPF)")
        }

        private fun missing(opfPath: String): String =
            "falta el paquete del libro ($opfPath), que nombra ${ContainerReader.PATH}"
    }
}

/** Los autores de un libro en una cadena, como se dicen en español: «A», «A y B», «A, B y C». */
internal object Authors {
    fun join(names: List<String>): String? = when (names.size) {
        0 -> null
        1 -> names.single()
        else -> names.dropLast(1).joinToString(", ") + " y " + names.last()
    }
}
