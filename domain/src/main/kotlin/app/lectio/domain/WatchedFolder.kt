package app.lectio.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/*
 * La carpeta vigilada (fase 11, G615, G648–G651, G673): una carpeta del móvil que la biblioteca revisa al
 * abrirse y de la que avisa de los libros nuevos. Aquí está la política —qué se mira, qué es nuevo, qué pasa al
 * cambiar de carpeta—; el recorrido del árbol con el Storage Access Framework lo hace `:data:library`, detrás de
 * [WatchedFolderSource]. Sin red y sin permiso de almacenamiento (CLAUDE.md, regla 7): solo el permiso
 * persistente de lectura que el sistema da sobre el árbol que el usuario eligió.
 */

/** Un fichero del árbol vigilado, tal como lo da el proveedor. [uri] es el del documento dentro del árbol. */
data class FolderFile(
    val documentId: String,
    val uri: String,
    val name: String,
    val mimeType: String?,
)

/**
 * Lo que dio un recorrido del árbol. [folderName] es el nombre de la carpeta elegida, como lo da el proveedor.
 * [truncated]: el recorrido paró en el tope de entradas (G648) y quedó algo sin mirar.
 */
data class FolderListing(
    val folderName: String,
    val files: List<FolderFile>,
    val truncated: Boolean,
)

/** Lo implementa `:data:library` con el Storage Access Framework. */
interface WatchedFolderSource {
    /** Toma el permiso persistente de lectura de [treeUri]; false si el sistema no lo da. */
    suspend fun adopt(treeUri: String): Boolean

    /** Suelta el permiso de [treeUri]; uno que no estaba no es un error. */
    suspend fun release(treeUri: String)

    /** Los ficheros del árbol (G648: niveles, ocultos y tope), o null sin permiso o si no se puede leer (G650). */
    suspend fun list(treeUri: String): FolderListing?
}

/** Un documento de la carpeta que la importación sabe leer (G648). */
data class WatchedDocument(
    val documentId: String,
    val uri: String,
    val name: String,
)

/** Lo que dice una revisión de la carpeta vigilada. */
sealed interface WatchedScan {
    /** No hay carpeta vigilada: `watchedFolderUri` es `""`. */
    data object NoFolder : WatchedScan

    /**
     * El URI está y no se puede leer: el permiso se fue —no viaja en la copia de seguridad y el usuario puede
     * retirarlo— o la carpeta ya no existe. Las dos causas se arreglan igual, eligiéndola otra vez (G650), así
     * que son una sola señal.
     */
    data object Lost : WatchedScan

    /**
     * [readable]: los importables del árbol, vistos o no, en el orden del recorrido. [truncated]: el recorrido se
     * cortó en el tope de entradas, y el aviso lo dice (G648).
     */
    data class Found(
        val folderName: String,
        val readable: List<WatchedDocument>,
        val truncated: Boolean,
    ) : WatchedScan
}

/** Los nuevos: los de [WatchedScan.Found.readable] que no están en [seen], en su orden. */
fun WatchedScan.Found.fresh(seen: Set<String>): List<WatchedDocument> = readable.filter { it.documentId !in seen }

/**
 * La carpeta vigilada: revisarla, elegirla, olvidarla y dar por vistos sus documentos (G615).
 *
 * **Qué es importable lo decide [canRead]**, que en la app es `ImportDocument::canRead` (G648): la misma regla
 * que la importación, con un `DocumentRef(uri, nombre, tipo)` por fichero, y no una copia de la lista de
 * formatos, que anunciaría como nuevo lo que la importación rechaza (G309). Lo que la regla acepta y después
 * no se deja leer —un PDF escaneado, uno con contraseña— sigue saliendo hasta que se descarte: es la
 * importación la que dice por qué no entra.
 *
 * **Lo visto** (`watchedFolderSeen`) son los `documentId` importados o descartados. Los de otro árbol no se
 * repiten y los de la misma carpeta sí, así que elegir **otra** carpeta lo vacía y volver a elegir la misma lo
 * conserva (G650).
 *
 * Cuándo se revisa no es cosa de aquí (G673): [scan] es lo caro, un recorrido del árbol, y quien lo llama
 * decide cuándo; los nuevos se recalculan contra [seen] sin recorrer otra vez.
 */
class WatchedFolder(
    private val settings: SettingsRepository,
    private val source: WatchedFolderSource,
    private val canRead: (DocumentRef) -> Boolean,
) {
    /** `watchedFolderSeen`, al día y sin repetir: lo que mueve el aviso sin recorrer el árbol (G673). */
    val seen: Flow<Set<String>> = settings.preferences.map { it.watchedFolderSeen }.distinctUntilChanged()

    /** Un recorrido (lo caro): con el URI de los ajustes; [WatchedScan.NoFolder] con `""`. */
    suspend fun scan(): WatchedScan {
        val treeUri = settings.preferences.first().watchedFolderUri
        val listing = if (treeUri.isEmpty()) null else source.list(treeUri)
        return when {
            treeUri.isEmpty() -> WatchedScan.NoFolder
            listing == null -> WatchedScan.Lost
            else -> WatchedScan.Found(listing.folderName, readableOf(listing.files), listing.truncated)
        }
    }

    private fun readableOf(files: List<FolderFile>): List<WatchedDocument> = files
        .filter { canRead(DocumentRef(uri = it.uri, displayName = it.name, mimeType = it.mimeType)) }
        .map { WatchedDocument(documentId = it.documentId, uri = it.uri, name = it.name) }

    /**
     * Vigila [treeUri] (G650): toma su permiso y lo guarda. Si es **otra** carpeta, vacía lo visto y suelta el
     * permiso de la anterior, después de guardar: si guardar fallara, la anterior seguiría legible. Volver a
     * elegir la misma conserva lo visto. false, sin guardar nada, si el sistema no da el permiso.
     */
    suspend fun choose(treeUri: String): Boolean {
        if (treeUri.isEmpty() || !source.adopt(treeUri)) return false
        var previous = ""
        settings.update { prefs ->
            previous = prefs.watchedFolderUri
            if (prefs.watchedFolderUri == treeUri) {
                prefs
            } else {
                prefs.copy(watchedFolderUri = treeUri, watchedFolderSeen = emptySet())
            }
        }
        if (previous.isNotEmpty() && previous != treeUri) source.release(previous)
        return true
    }

    /** Importados o descartados (G649, G651), en **una** escritura: «Descartar todos» no son cuarenta. */
    suspend fun markSeen(documentIds: Collection<String>) {
        if (documentIds.isEmpty()) return
        settings.update { it.copy(watchedFolderSeen = it.watchedFolderSeen + documentIds) }
    }

    /** «Dejar de vigilar» (G650): URI y vistos vacíos, y el permiso suelto después de guardar. */
    suspend fun forget() {
        var previous = ""
        settings.update { prefs ->
            previous = prefs.watchedFolderUri
            prefs.copy(watchedFolderUri = "", watchedFolderSeen = emptySet())
        }
        if (previous.isNotEmpty()) source.release(previous)
    }
}
