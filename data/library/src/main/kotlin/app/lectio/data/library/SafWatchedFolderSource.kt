package app.lectio.data.library

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import app.lectio.domain.FolderFile
import app.lectio.domain.FolderListing
import app.lectio.domain.WatchedFolderSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * La carpeta vigilada por el Storage Access Framework (G615, G648, G650): el árbol que el usuario eligió con
 * `ACTION_OPEN_DOCUMENT_TREE` y el permiso **persistente de lectura** que el sistema da sobre él. Nada más:
 * ni permiso de almacenamiento ni red (CLAUDE.md, regla 7), así que el manifiesto no gana nada.
 *
 * Es la mitad que toca Android y **no tiene política**: qué se mira lo decide [FolderWalk], que es pura y tiene
 * su test, y qué es importable y qué es nuevo, `WatchedFolder` en `:domain`. Esta clase no se prueba con tests
 * —Robolectric no emula un proveedor de documentos, y un test probaría el doble—: la cubre la prueba en el
 * emulador, y por eso es tan fina: cuatro llamadas distintas al `ContentResolver` y ninguna decisión.
 *
 * **Sin poder leer es null**, sea cual sea la causa: el permiso no está entre los persistentes (no viaja en la
 * copia de seguridad, y el usuario puede retirarlo), el sistema lo niega (`SecurityException`), el URI no es el
 * de un árbol (`IllegalArgumentException`) o la carpeta ya no existe (el proveedor devuelve un cursor nulo).
 * `WatchedFolder` lo dice como una sola señal, porque las dos causas se arreglan igual (G650). Una
 * **subcarpeta** que falla a mitad del recorrido —borrada mientras se miraba— se da por vacía, y no por perdida
 * la carpeta entera: decir «ya no puede leer tu carpeta» sería falso, y lo de dentro sale en la revisión
 * siguiente.
 *
 * Todo en [io], y el recorrido mira entre carpeta y carpeta si lo cancelaron: una biblioteca de Calibre son
 * cientos de consultas, y salir de la biblioteca las corta.
 */
class SafWatchedFolderSource(
    private val context: Context,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : WatchedFolderSource {
    private val resolver: ContentResolver get() = context.contentResolver

    override suspend fun adopt(treeUri: String): Boolean = withContext(io) {
        try {
            resolver.takePersistableUriPermission(Uri.parse(treeUri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            true
        } catch (ignored: SecurityException) {
            false
        }
    }

    override suspend fun release(treeUri: String) {
        withContext(io) {
            try {
                resolver.releasePersistableUriPermission(Uri.parse(treeUri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (ignored: SecurityException) {
                // no lo tenía: soltar un permiso que no está no es un error
            }
        }
    }

    override suspend fun list(treeUri: String): FolderListing? = withContext(io) {
        val tree = Uri.parse(treeUri)
        try {
            if (holdsRead(tree)) listHeld(tree) { ensureActive() } else null
        } catch (ignored: SecurityException) {
            null
        } catch (ignored: IllegalArgumentException) {
            null
        }
    }

    private fun holdsRead(tree: Uri): Boolean =
        resolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission }

    private fun listHeld(
        tree: Uri,
        checkActive: () -> Unit,
    ): FolderListing? {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val folderName = displayNameOf(tree, rootId)
        val top = if (folderName == null) null else childrenOf(tree, rootId)
        if (folderName == null || top == null) return null
        val walk = FolderWalk.walk(rootId) { parentId ->
            checkActive()
            if (parentId == rootId) top else subfolderChildren(tree, parentId)
        }
        val files = walk.files.map { child ->
            FolderFile(
                documentId = child.documentId,
                uri = DocumentsContract.buildDocumentUriUsingTree(tree, child.documentId).toString(),
                name = child.name,
                mimeType = child.mimeType,
            )
        }
        return FolderListing(folderName, files, walk.truncated)
    }

    /** El nombre de la carpeta elegida; null si el proveedor ya no la tiene. */
    private fun displayNameOf(
        tree: Uri,
        documentId: String,
    ): String? = resolver.query(
        DocumentsContract.buildDocumentUriUsingTree(tree, documentId),
        arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
        null,
        null,
        null,
    )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) ?: documentId else null }

    /** Los hijos de [parentId]; null si el proveedor no da cursor (la carpeta ya no está). */
    private fun childrenOf(
        tree: Uri,
        parentId: String,
    ): List<FolderWalk.Child>? = resolver.query(
        DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId),
        CHILD_COLUMNS,
        null,
        null,
        null,
    )?.use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                childOf(cursor)?.let { add(it) }
            }
        }
    }

    private fun subfolderChildren(
        tree: Uri,
        parentId: String,
    ): List<FolderWalk.Child> = try {
        childrenOf(tree, parentId).orEmpty()
    } catch (ignored: SecurityException) {
        emptyList()
    } catch (ignored: IllegalArgumentException) {
        emptyList()
    }

    private fun childOf(cursor: Cursor): FolderWalk.Child? {
        val documentId = cursor.getString(ID_COLUMN) ?: return null
        val mimeType: String? = cursor.getString(MIME_COLUMN)
        return FolderWalk.Child(
            documentId = documentId,
            name = cursor.getString(NAME_COLUMN) ?: documentId,
            mimeType = mimeType,
            isDirectory = mimeType == DocumentsContract.Document.MIME_TYPE_DIR,
        )
    }

    private companion object {
        val CHILD_COLUMNS = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        const val ID_COLUMN = 0
        const val NAME_COLUMN = 1
        const val MIME_COLUMN = 2
    }
}
