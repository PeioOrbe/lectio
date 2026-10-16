package app.lectio.data.export

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.IOException
import java.io.OutputStream
import java.time.Instant

/**
 * `Documents/Lectio/` por MediaStore (docs/03 §5.2), o `Documents/Lectio-dev/` en la compilación de
 * depuración ([folderFor]). Es la mitad que toca Android y **no tiene política**: la política —el
 * nombre del día, qué pasa si ya hay copia, el orden de publicación— está en [MediaStoreDailyBackup],
 * que es la mitad que se puede probar.
 *
 * Esta clase **no se prueba con tests**, salvo [folderFor], que es pura: ni Robolectric ni ningún JVM
 * emulan el proveedor de MediaStore, así que un test de aquí probaría el doble y no el proveedor. Lo que
 * la cubre es la prueba en el dispositivo, y por eso se ha dejado tan fina que apenas hay dónde
 * equivocarse: cuatro llamadas al `ContentResolver` y ninguna decisión.
 *
 * **Se construye en cualquier versión de Android y solo se usa desde la 29.** El guardián es
 * [MediaStoreDailyBackup], que devuelve `NotSupported` antes de llamar aquí: `RELATIVE_PATH` e
 * `IS_PENDING` no existen antes de Android 10. Las dos son constantes de compilación, así que la clase
 * carga sin problema en la 26; lo que no se puede es llamarla.
 *
 * **Lo que MediaStore no deja ver, dicho en voz alta:** con el almacenamiento con ámbito, [query] solo
 * devuelve lo que ha escrito esta instalación de la app. Un fichero con el mismo nombre que hubiera
 * puesto ahí el usuario —o una instalación anterior— es invisible desde aquí, así que
 * [findPublished] diría que no hay nada y MediaStore renombraría el nuestro a
 * `lectio-full-AAAA-MM-DD (1).json`. Por eso [publish] **relee el nombre** en vez de devolver el que se
 * pidió: el resultado dice cómo quedó el fichero de verdad.
 */
internal class MediaStoreDocumentsFolder(private val context: Context) : DocumentsFolder {

    private val resolver get() = context.contentResolver

    /**
     * `"external"` en lugar de `MediaStore.VOLUME_EXTERNAL`, que es de la API 29: el valor es el mismo
     * y así no hay ninguna referencia a la 29 en la carga de la clase.
     */
    private val collection: Uri get() = MediaStore.Files.getContentUri("external")

    /** Con barra final: es como MediaStore guarda y compara `RELATIVE_PATH`. */
    private val relativePath = "${Environment.DIRECTORY_DOCUMENTS}/${folderFor(context.packageName)}/"

    override val displayPath: String = relativePath.trimEnd('/')

    override fun findPublished(name: String): PublishedFile? {
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? " +
            "AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ? " +
            // Un pendiente no cuenta como copia: es una escritura que no terminó (o no ha terminado).
            "AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
        return read(collection, selection, arrayOf(relativePath, name), fallbackName = name)
    }

    /**
     * Lee nombre y fecha de la primera fila que salga. Con [selection] nula sirve para describir un
     * `content://` concreto, que es lo que hace falta tras publicar: **el nombre con el que quedó**
     * puede no ser el que se pidió, porque MediaStore no sobrescribe y renombra a `… (1)`.
     */
    private fun read(
        uri: Uri,
        selection: String?,
        args: Array<String>?,
        fallbackName: String,
    ): PublishedFile? {
        val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_MODIFIED)
        return resolver.query(uri, projection, selection, args, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                PublishedFile(
                    displayName = cursor.getString(0) ?: fallbackName,
                    // En segundos, como lo guarda MediaStore. 0 es «no lo dice», no 1970.
                    modifiedAt = cursor.getLong(1).takeIf { it > 0 }?.let(Instant::ofEpochSecond),
                )
            } else {
                null
            }
        }
    }

    override fun createPending(name: String): PendingFile {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, MIME_JSON)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            // Invisible hasta que la escritura termine. MediaStore caduca solo los pendientes que
            // nadie publica, así que un corte de corriente no deja basura para siempre.
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values)
            ?: throw IOException("MediaStore no dio sitio en $relativePath para $name")
        return MediaStorePendingFile(uri, name)
    }

    private inner class MediaStorePendingFile(
        private val uri: Uri,
        private val requested: String,
    ) : PendingFile {
        override fun openOutputStream(): OutputStream =
            resolver.openOutputStream(uri) ?: throw IOException("no se pudo abrir $uri para escribir")

        override fun publish(): PublishedFile {
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            // Se relee la fila por su propio `content://`, no por el nombre pedido: así el resultado
            // dice cómo quedó el fichero y no cómo se quiso llamar.
            return read(uri, selection = null, args = null, fallbackName = requested)
                ?: PublishedFile(requested, null)
        }

        override fun discard() {
            // Lo reservado por esta misma llamada, que nunca fue visible: tirarlo no es borrar un
            // fichero del usuario. Y si el borrado falla, da igual: ya vamos a devolver un fallo.
            runCatching { resolver.delete(uri, null, null) }
        }
    }

    internal companion object {
        /**
         * La carpeta de cada compilación (docs/02 §7.3). La de depuración es otra app,
         * `app.lectio.trainer.debug`, que puede convivir en el mismo móvil con la de publicación: con la
         * misma carpeta y el mismo nombre de fichero, sus copias se mezclarían con las de verdad, el aviso de
         * fecha de `scripts/movil/instalar.sh` tomaría una por otra y al restaurar nada diría de cuál es cada
         * una. Se decide por el paquete instalado y no por una bandera de compilación, que la app no tiene.
         */
        fun folderFor(packageName: String): String = if (packageName.endsWith(DEBUG_SUFFIX)) DEBUG_FOLDER else FOLDER

        const val FOLDER = "Lectio"
        const val DEBUG_FOLDER = "Lectio-dev"
        private const val DEBUG_SUFFIX = ".debug"

        private const val MIME_JSON = "application/json"
    }
}
