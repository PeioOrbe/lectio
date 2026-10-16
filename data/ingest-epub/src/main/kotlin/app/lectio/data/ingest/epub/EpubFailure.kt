package app.lectio.data.ingest.epub

import app.lectio.domain.UnreadableReasons

/**
 * Un EPUB que no se puede leer, con el motivo que verá quien lo importa: va tal cual a
 * `OpenResult.Unreadable` y a `ExtractResult.Unreadable`. Se lanza desde lo más hondo de la lectura —un
 * tope superado, un paquete que no está, un libro con DRM— y lo recoge [EpubDocumentExtractor], que nunca
 * lo deja salir.
 */
internal class EpubFailure(
    val reason: String,
) : Exception(reason) {
    companion object {
        /** El libro tiene DRM: el motivo que la pantalla de importar reconoce por igualdad. */
        fun drm(): EpubFailure = EpubFailure(UnreadableReasons.DRM)
    }
}

/**
 * Lo que lanzó el `onProgress` de quien llama, de paso por la lectura del libro: le llega tal cual y no
 * como un libro ilegible, aunque sea una `IOException` (como en el extractor de PDF).
 */
internal class ProgressFailure(
    val original: Exception,
) : RuntimeException(original)
