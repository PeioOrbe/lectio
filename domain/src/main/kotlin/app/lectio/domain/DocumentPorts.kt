package app.lectio.domain

import app.lectio.core.model.TextSource
import app.lectio.engine.ingest.DocumentModel

/*
 * Puertos de la ingesta (docs/05 §2). Los implementan :data:ingest-pdf y :data:ingest-text; el
 * dominio no sabe de ContentResolver ni de PdfBox, solo de URIs como texto y de DocumentModel.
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
    /** Páginas del original; 1 en los formatos sin páginas (TXT, Markdown). */
    val pageCount: Int,
    val title: String?,
    val author: String?,
)

sealed interface OpenResult {
    data class Opened(val info: DocumentInfo) : OpenResult

    /** Protegido con contraseña (docs/05 §2.1): se pide, y no se guarda. */
    data object PasswordRequired : OpenResult

    data object WrongPassword : OpenResult

    /** No se pudo leer: formato roto, fichero que ya no existe, permiso retirado. */
    data class Unreadable(val reason: String) : OpenResult
}

sealed interface ExtractResult {
    data class Extracted(val doc: DocumentModel) : ExtractResult

    data object PasswordRequired : ExtractResult

    data object WrongPassword : ExtractResult

    data class Unreadable(val reason: String) : ExtractResult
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
