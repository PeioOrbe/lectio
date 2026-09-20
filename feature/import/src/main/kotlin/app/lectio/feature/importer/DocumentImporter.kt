package app.lectio.feature.importer

import app.lectio.domain.DocumentRef
import app.lectio.domain.DocumentReview
import app.lectio.domain.ExtractOutcome
import app.lectio.domain.ImportDetails
import app.lectio.domain.ImportDocument
import app.lectio.domain.ImportOutcome
import app.lectio.domain.OpenResult
import app.lectio.domain.ReviewChoices
import app.lectio.domain.ReviewSnapshot

/**
 * Lo que la importación necesita del dominio, en una interfaz para que los tests del ViewModel
 * puedan dar resultados fabricados sin extractores ni base de datos. En la app es
 * [DomainDocumentImporter]: [ImportDocument] y [DocumentReview.evaluate], sin nada más.
 */
internal interface DocumentImporter {
    fun canRead(ref: DocumentRef): Boolean

    suspend fun open(
        ref: DocumentRef,
        password: String?,
    ): OpenResult

    suspend fun extract(
        ref: DocumentRef,
        password: String?,
        pages: Set<Int>?,
        onProgress: (done: Int, total: Int) -> Unit,
    ): ExtractOutcome

    /** CPU pura, y larga en un libro: quien la llama la saca del hilo principal. */
    suspend fun evaluate(
        review: DocumentReview,
        choices: ReviewChoices,
    ): ReviewSnapshot

    suspend fun save(
        review: DocumentReview,
        snapshot: ReviewSnapshot,
        details: ImportDetails,
    ): ImportOutcome
}

internal class DomainDocumentImporter(private val importDocument: ImportDocument) : DocumentImporter {
    override fun canRead(ref: DocumentRef): Boolean = importDocument.canRead(ref)

    override suspend fun open(
        ref: DocumentRef,
        password: String?,
    ): OpenResult = importDocument.open(ref, password)

    override suspend fun extract(
        ref: DocumentRef,
        password: String?,
        pages: Set<Int>?,
        onProgress: (done: Int, total: Int) -> Unit,
    ): ExtractOutcome = importDocument.extract(ref, password, pages, onProgress)

    override suspend fun evaluate(
        review: DocumentReview,
        choices: ReviewChoices,
    ): ReviewSnapshot = review.evaluate(choices)

    override suspend fun save(
        review: DocumentReview,
        snapshot: ReviewSnapshot,
        details: ImportDetails,
    ): ImportOutcome = importDocument.save(review, snapshot, details)
}
