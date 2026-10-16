package app.lectio.data.library

import app.lectio.core.database.dao.TextDao
import app.lectio.core.model.TextStyles
import app.lectio.core.model.TextStylesCodec
import app.lectio.domain.TextAssetRepository
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * [TextAssetRepository] sobre `filesDir` (fase 11): los estilos en `texts/{id}.styles`, junto al cuerpo y
 * con las mismas reglas de respaldo que él (G591), y la portada en `covers/{contentHash}.jpg`, fuera de
 * `texts/` para que la nube se la lleve (G593). Dónde va cada uno lo dice [TextAssetFiles], que es también
 * lo que usa [FileTextRepository] para borrarlos con el texto.
 *
 * Las escrituras de los dos van **a un fichero aparte y se cambian de nombre al final**, y no como el
 * cuerpo, que se escribe en su sitio: el cuerpo no se reescribe nunca, y estos sí —guardar unos estilos o
 * una portada sustituye los que hubiera—. Una escritura cortada a medias en su sitio dejaría un `.styles`
 * truncado que puede seguir leyéndose (un offset con una cifra menos es otro offset válido), y como
 * [restoreStyles] solo escribe si el fichero falta, nada lo arreglaría después.
 *
 * Las de escritura miran la fila en [dao] antes: sin ella se niegan, porque un fichero sin fila no lo
 * borraría nadie ([FileTextRepository.delete] solo borra los de un texto cuya fila borra).
 */
class FileTextAssetRepository(
    private val filesDir: File,
    private val dao: TextDao,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : TextAssetRepository {
    override suspend fun saveStyles(
        textId: String,
        styles: TextStyles,
    ) {
        withContext(io) {
            checkNotNull(dao.get(textId)) { "no existe el texto $textId" }
            replaceAtomically(TextAssetFiles.styles(filesDir, textId), TextStylesCodec.encode(styles).toUtf8())
        }
    }

    /** Sin fichero o con uno que [TextStylesCodec.decode] no entiende, null. */
    override suspend fun stylesOf(textId: String): TextStyles? = withContext(io) {
        val file = TextAssetFiles.styles(filesDir, textId)
        if (file.isFile) TextStylesCodec.decode(file.readText(Charsets.UTF_8)) else null
    }

    /** Como [FileTextRepository.restoreContent]: sin fila, o con el fichero ya ahí, no hace nada. */
    override suspend fun restoreStyles(
        textId: String,
        styles: TextStyles,
    ): Boolean = withContext(io) {
        val file = TextAssetFiles.styles(filesDir, textId)
        if (file.exists() || dao.get(textId) == null) return@withContext false
        replaceAtomically(file, TextStylesCodec.encode(styles).toUtf8())
        true
    }

    override suspend fun saveCover(
        contentHash: String,
        jpeg: ByteArray,
    ) {
        require(jpeg.isNotEmpty()) { "una portada vacía no es una portada" }
        withContext(io) {
            checkNotNull(dao.findByHash(contentHash)) { "ningún texto tiene el contenido $contentHash" }
            replaceAtomically(TextAssetFiles.cover(filesDir, contentHash), jpeg)
        }
    }

    override fun coverPath(contentHash: String): String? =
        TextAssetFiles.cover(filesDir, contentHash).takeIf { it.isFile }?.absolutePath

    /** Sin cancelación, como el borrado del texto: a medias quedaría la mitad de lo que se pidió borrar. */
    override suspend fun deleteAssets(
        textId: String,
        contentHash: String,
    ) {
        withContext(io + NonCancellable) {
            TextAssetFiles.styles(filesDir, textId).delete()
            TextAssetFiles.cover(filesDir, contentHash).delete()
        }
    }

    private fun String.toUtf8(): ByteArray = toByteArray(Charsets.UTF_8)
}

/**
 * Dónde van los ficheros de la fase 11 que no son el cuerpo ni lo apartado. Una sola definición para
 * escribirlos ([FileTextAssetRepository]) y para borrarlos con el texto ([FileTextRepository.delete]).
 */
internal object TextAssetFiles {
    /** El mismo directorio que el cuerpo, `texts/{id}.txt`, y que las notas: viaja con ellos. */
    private const val TEXTS_DIR = "texts"
    private const val STYLES_SUFFIX = ".styles"

    /** Fuera de `texts/`: lo que respalda la nube (docs/03 §5.1, `BackupRulesTest`). */
    private const val COVERS_DIR = "covers"
    private const val COVER_SUFFIX = ".jpg"

    fun styles(
        filesDir: File,
        textId: String,
    ): File = File(filesDir, "$TEXTS_DIR/$textId$STYLES_SUFFIX")

    fun cover(
        filesDir: File,
        contentHash: String,
    ): File = File(filesDir, "$COVERS_DIR/$contentHash$COVER_SUFFIX")
}

/**
 * Escribe [bytes] en un fichero al lado de [target] y lo cambia de nombre a [target] en un solo paso,
 * sustituyendo el que hubiera: quien lee ve el fichero viejo entero o el nuevo entero, nunca uno a medias.
 * Si algo falla antes del cambio de nombre, el temporal se borra y [target] queda como estaba.
 */
private fun replaceAtomically(
    target: File,
    bytes: ByteArray,
) {
    target.parentFile?.mkdirs()
    val temporary = File(target.parentFile, target.name + TEMPORARY_SUFFIX)
    var moved = false
    try {
        temporary.writeBytes(bytes)
        Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        moved = true
    } finally {
        if (!moved) temporary.delete()
    }
}

private const val TEMPORARY_SUFFIX = ".tmp"
