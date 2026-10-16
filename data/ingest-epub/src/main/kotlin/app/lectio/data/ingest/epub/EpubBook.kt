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
     * cada uno y antes de componer las líneas, y llama a [onProgress] después de cada uno, con los hechos y el
     * total.
     *
     * Un documento se busca en el ZIP por su ruta, sin distinguir mayúsculas ([EpubArchive]) y también en NFC
     * y en NFD ([SpinePaths.variants]): un EPUB comprimido en macOS guarda `Capítulo` con la tilde aparte. Uno
     * que el ZIP no tiene de ninguna forma se salta, y el resto del libro se lee igual; si no está **ninguno**,
     * el libro es ilegible ([EpubFailure]). Límite conocido, como el de las páginas de un PDF (docs/05 §2.1):
     * el puerto no tiene dónde decir qué documentos faltaron, y la revisión no lo avisa.
     */
    suspend fun extract(
        fallbackTitle: String?,
        onProgress: (done: Int, total: Int) -> Unit,
    ): ExtractResult.Extracted {
        currentCoroutineContext().ensureActive()
        val items = opf.readingOrder()
        val toc = toc(items)
        val documents = ArrayList<SpineDocument>(items.size)
        items.forEachIndexed { index, item ->
            currentCoroutineContext().ensureActive()
            bytesOf(item.path)?.let { documents += SpineDocument(item.path, XhtmlReader.read(it)) }
            report(onProgress, index + 1, items.size)
        }
        if (documents.isEmpty() && items.isNotEmpty()) throw EpubFailure(NO_DOCUMENTS)
        currentCoroutineContext().ensureActive()
        val meta = DocMeta(
            title = opf.metadata.title ?: fallbackTitle,
            author = Authors.join(opf.metadata.authors),
            language = opf.metadata.language,
            hasGeometry = false,
            // los títulos los marca el libro (h1-h6 y el índice): el limpiador de títulos no los adivina (B1, B3)
            structured = true,
        )
        val page = Page(index = 0, widthPt = 0f, heightPt = 0f, lines = BookLines.of(documents, toc))
        return ExtractResult.Extracted(DocumentModel(listOf(page), meta), cover = cover())
    }

    /**
     * El índice de EPUB 3 y, si no lo hay o ninguna de sus entradas lleva a un documento de [items] (B10: un nav
     * escrito con otras mayúsculas que el spine, o que apunta a ficheros que no están), el de EPUB 2. Uno roto
     * es como si no estuviera.
     */
    private fun toc(items: List<ManifestItem>): List<TocEntry> {
        val nav = opf.navItem()?.let { item -> bytesOf(item.path)?.let { NavToc.entries(Html.parse(it), item.path) } }
        val reading = items.mapTo(HashSet()) { SpinePaths.fold(it.path) }
        val usable = nav.orEmpty().any { SpinePaths.fold(it.path) in reading }
        return if (usable) nav.orEmpty() else ncx().ifEmpty { nav.orEmpty() }
    }

    private fun ncx(): List<TocEntry> = try {
        opf.ncxItem()?.let { item -> bytesOf(item.path)?.let { NcxToc.entries(it, item.path) } }.orEmpty()
    } catch (ignored: XmlPullParserException) {
        // sin índice, los títulos del libro conservan su nivel: el libro se lee igual
        emptyList()
    }

    /** Los bytes de [path] en el ZIP, tal cual o en NFC o en NFD; null si no está de ninguna forma. */
    private fun bytesOf(path: String): ByteArray? =
        SpinePaths.variants(path).firstNotNullOfOrNull { archive.bytesOrNull(it) }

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

        /** Por qué es ilegible un libro al que le faltan todos sus documentos. */
        const val NO_DOCUMENTS = "no está en el EPUB ninguno de los documentos de texto que nombra el paquete del libro"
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
