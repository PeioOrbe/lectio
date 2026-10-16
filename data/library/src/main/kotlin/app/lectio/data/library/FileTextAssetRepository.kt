package app.lectio.data.library

import app.lectio.core.database.dao.TextDao
import app.lectio.core.model.TextStyles
import app.lectio.core.model.TextStylesCodec
import app.lectio.domain.TextAssetRepository
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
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
 * Las escrituras de los dos van **a un temporal que se vuelca al disco y se cambia de nombre al final**
 * ([replaceDurably]), y no como el cuerpo, que se escribe en su sitio: el cuerpo no se reescribe nunca, y
 * estos sí —guardar unos estilos o una portada sustituye los que hubiera—. Una escritura cortada a medias
 * en su sitio dejaría un `.styles` truncado que puede seguir leyéndose (un offset con una cifra menos es
 * otro offset válido). El temporal va a [temporaryDir], que Android no respalda: el que deje una escritura
 * cortada no viaja en ninguna copia.
 *
 * Y lo que ya está en el disco no se da por bueno solo por existir: un `.styles` que [TextStylesCodec.decode]
 * no entiende y una portada que no es un JPEG entero ([isWholeJpeg]) cuentan como **ausentes**. [stylesOf] y
 * [coverPath] dan null, y reponer —[restoreStyles], o reimportar, que repone la portada cuando [coverPath]
 * es null— los escribe encima. Así un fichero roto, venga de donde venga, se arregla reimportando el
 * documento en vez de quedarse para siempre.
 *
 * Las de escritura miran la fila en [dao] antes: sin ella se niegan, porque un fichero sin fila no lo
 * borraría nadie ([FileTextRepository.delete] solo borra los de un texto cuya fila borra).
 *
 * [temporaryDir] tiene que quedar fuera de lo que respalda Android y en el **mismo sistema de ficheros**
 * que [filesDir], porque el cambio de nombre solo es atómico dentro de uno: en la app es un directorio de
 * `noBackupFilesDir`, que cuelga como `filesDir` del directorio de datos de la app. Si no lo estuviera, el
 * cambio de nombre fallaría y la escritura con él, sin dejar nada a medias.
 */
class FileTextAssetRepository(
    private val filesDir: File,
    private val temporaryDir: File,
    private val dao: TextDao,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : TextAssetRepository {
    override suspend fun saveStyles(
        textId: String,
        styles: TextStyles,
    ) {
        withContext(io) {
            checkNotNull(dao.get(textId)) { "no existe el texto $textId" }
            replaceDurably(TextAssetFiles.styles(filesDir, textId), styles.toBytes(), temporaryDir)
        }
    }

    /** Sin fichero o con uno que [TextStylesCodec.decode] no entiende, null. */
    override suspend fun stylesOf(textId: String): TextStyles? = withContext(io) {
        readStyles(TextAssetFiles.styles(filesDir, textId))
    }

    /**
     * Como [FileTextRepository.restoreContent], sin fila no hace nada. Con ella escribe si los estilos
     * **faltan**, y faltan también cuando el fichero está pero no se entiende —lo que [stylesOf] lee como
     * null—: darlo por bueno solo por existir dejaría el libro sin cursivas ni títulos sin que nada lo
     * arreglara. Unos que se entienden no se sobrescriben nunca.
     */
    override suspend fun restoreStyles(
        textId: String,
        styles: TextStyles,
    ): Boolean = withContext(io) {
        val file = TextAssetFiles.styles(filesDir, textId)
        val missing = dao.get(textId) != null && readStyles(file) == null
        if (missing) replaceDurably(file, styles.toBytes(), temporaryDir)
        missing
    }

    /**
     * Además de la fila, pide lo que da [CoverThumbnails.encode]: un JPEG **entero** ([isWholeJpeg]) —una
     * portada vacía o cortada no es una portada, y [coverPath] no la reconocería— y de no más de
     * [CoverThumbnails.MAX_BYTES], porque `covers/` viaja a la nube y cuenta en su tope de 25 MB.
     */
    override suspend fun saveCover(
        contentHash: String,
        jpeg: ByteArray,
    ) {
        require(isWholeJpeg(jpeg)) { "una portada tiene que ser un JPEG entero; llegan ${jpeg.size} bytes" }
        require(jpeg.size <= CoverThumbnails.MAX_BYTES) { "una portada de ${jpeg.size} bytes no es una miniatura" }
        withContext(io) {
            checkNotNull(dao.findByHash(contentHash)) { "ningún texto tiene el contenido $contentHash" }
            replaceDurably(TextAssetFiles.cover(filesDir, contentHash), jpeg, temporaryDir)
        }
    }

    /**
     * [CoverThumbnails.encode] y [saveCover]. La fila se mira **antes** de descodificar: sin ella falla
     * siempre, como [saveCover], sea cual sea la imagen. Con ella, una imagen que Android no sabe leer, que no
     * cabe en memoria o cuya miniatura no baja de [CoverThumbnails.MAX_BYTES] da false sin escribir nada y
     * sin tocar la portada que hubiera. Lo que sale de [CoverThumbnails.encode] se comprueba igual que en
     * [saveCover] antes de pasárselo, para que una miniatura que no lo cumpliera dé false y no un
     * `IllegalArgumentException`: este es el camino que no puede lanzar por la imagen.
     */
    override suspend fun saveCoverImage(
        contentHash: String,
        image: ByteArray,
    ): Boolean = withContext(io) {
        checkNotNull(dao.findByHash(contentHash)) { "ningún texto tiene el contenido $contentHash" }
        val thumbnail = CoverThumbnails.encode(image)
            ?.takeIf { isWholeJpeg(it) && it.size <= CoverThumbnails.MAX_BYTES }
        if (thumbnail != null) saveCover(contentHash, thumbnail)
        thumbnail != null
    }

    /**
     * La ruta si el fichero es un JPEG **entero**; null si falta, si está vacío o si está cortado, que
     * reimportar trata igual: repone la portada. Mira cinco bytes del fichero —el principio y el final— y no
     * lo descodifica, porque lo pide la pantalla al pintar.
     */
    override fun coverPath(contentHash: String): String? =
        TextAssetFiles.cover(filesDir, contentHash).takeIf { isWholeJpeg(it) }?.absolutePath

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

    private fun readStyles(file: File): TextStyles? =
        if (file.isFile) TextStylesCodec.decode(file.readText(Charsets.UTF_8)) else null

    private fun TextStyles.toBytes(): ByteArray = TextStylesCodec.encode(this).toByteArray(Charsets.UTF_8)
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
 * Un JPEG **entero**: empieza por la marca SOI seguida de otra marca (`FF D8 FF`) y acaba en la EOI
 * (`FF D9`). Es lo que escribe siempre `Bitmap.compress` y, por tanto, `CoverThumbnails.encode`. No es
 * descodificarlo: es lo que distingue, sin leer más que cinco bytes, una portada completa de una vacía o
 * cortada, que es lo que deja una escritura interrumpida.
 */
internal fun isWholeJpeg(bytes: ByteArray): Boolean {
    val longEnough = bytes.size >= JPEG_START.size + JPEG_END.size
    return longEnough &&
        bytes.copyOfRange(0, JPEG_START.size).contentEquals(JPEG_START) &&
        bytes.copyOfRange(bytes.size - JPEG_END.size, bytes.size).contentEquals(JPEG_END)
}

/** [isWholeJpeg] sobre un fichero, leyendo solo su principio y su final; lo que no se puede leer, false. */
internal fun isWholeJpeg(file: File): Boolean = try {
    file.isFile &&
        RandomAccessFile(file, "r").use { raf ->
            val length = raf.length()
            val start = ByteArray(JPEG_START.size)
            val end = ByteArray(JPEG_END.size)
            val readable = length >= JPEG_START.size + JPEG_END.size
            if (readable) {
                raf.readFully(start)
                raf.seek(length - JPEG_END.size)
                raf.readFully(end)
            }
            readable && start.contentEquals(JPEG_START) && end.contentEquals(JPEG_END)
        }
} catch (ignored: IOException) {
    // borrado entre mirar y abrir, o ilegible: para quien pinta y para quien repone, no hay portada
    false
}

/**
 * Escribe [bytes] en [target] **entero y para quedarse**, sustituyendo el que hubiera: quien lee ve el
 * fichero viejo entero o el nuevo entero, también después de un apagón. Es lo que hace
 * `android.util.AtomicFile`, salvo dónde va el temporal: AtomicFile lo deja junto al destino, y en
 * `covers/` eso es una carpeta que viaja a la nube.
 *
 * 1. Los bytes van a un temporal **de nombre único** en [temporaryDir]: único para que dos escrituras a la
 *    vez del mismo destino no compartan temporal (la segunda en cambiarlo de nombre no lo encontraría), y
 *    en [temporaryDir] para que el de una escritura cortada no se quede en una carpeta que viaja en las
 *    copias.
 * 2. [sync] lo vuelca al disco (`fsync`) **antes** del cambio de nombre: en ext4 y f2fs el nombre nuevo
 *    puede llegar al disco antes que los datos, y sin esto un apagón dejaría [target] con su nombre y vacío.
 *    Es un parámetro solo para que los tests vean cuándo ocurre.
 * 3. Se cambia de nombre a [target] en un solo paso (`ATOMIC_MOVE`), que solo existe dentro de un mismo
 *    sistema de ficheros: con [temporaryDir] en otro, falla, y la escritura con él.
 * 4. Se sincroniza el directorio de [target], para que tampoco el cambio de nombre se pierda, donde el
 *    sistema deja abrir un directorio (Linux y Android sí; Windows no). Si no se puede, tras un apagón puede
 *    volver el fichero de antes —o ninguno, y su temporal en [temporaryDir]—, pero nunca uno a medias.
 *
 * Si algo falla antes del cambio de nombre, el temporal se borra y [target] queda como estaba. Antes de
 * escribir se borran de [temporaryDir] los temporales viejos ([deleteStaleTemporaries]).
 */
internal fun replaceDurably(
    target: File,
    bytes: ByteArray,
    temporaryDir: File,
    nowMillis: Long = System.currentTimeMillis(),
    sync: (FileOutputStream) -> Unit = { it.fd.sync() },
) {
    target.parentFile?.mkdirs()
    temporaryDir.mkdirs()
    deleteStaleTemporaries(temporaryDir, nowMillis)
    val temporary = File.createTempFile(target.name, TEMPORARY_SUFFIX, temporaryDir)
    var moved = false
    try {
        FileOutputStream(temporary).use { out ->
            out.write(bytes)
            sync(out)
        }
        Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        moved = true
    } finally {
        if (!moved) temporary.delete()
    }
    syncDirectory(target.parentFile)
}

/**
 * Borra de [temporaryDir] los temporales que llevan más de una hora sin tocarse: los que deja una escritura
 * que el sistema cortó matando el proceso entre crear el temporal y cambiarlo de nombre, y que no borraría
 * nadie más. Una escritura en curso tarda milisegundos, así que no es uno de ellos; solo un salto del reloj
 * de pared de más de una hora en esos milisegundos lo alcanzaría, y entonces esa escritura falla entera, sin
 * dejar nada a medias. Si el reloj retrocede, uno viejo espera a una escritura posterior.
 */
internal fun deleteStaleTemporaries(
    temporaryDir: File,
    nowMillis: Long,
) {
    val stale = temporaryDir.listFiles().orEmpty().filter { file ->
        file.isFile && file.name.endsWith(TEMPORARY_SUFFIX) && nowMillis - file.lastModified() > STALE_TEMPORARY_MILLIS
    }
    stale.forEach { it.delete() }
}

/** El `fsync` del directorio, donde el sistema deja abrir uno ([replaceDurably], paso 4). */
private fun syncDirectory(directory: File?) {
    if (directory == null) return
    try {
        FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { it.force(true) }
    } catch (ignored: IOException) {
        // Windows no abre un directorio como fichero: el cambio de nombre ya está hecho, solo no se fuerza
    }
}

private const val TEMPORARY_SUFFIX = ".tmp"

/** Una hora: ninguna escritura de unos estilos o de una portada dura tanto. */
private const val STALE_TEMPORARY_MILLIS = 60 * 60 * 1_000L

/** SOI y el principio de la marca siguiente. */
private val JPEG_START = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())

/** EOI. */
private val JPEG_END = byteArrayOf(0xFF.toByte(), 0xD9.toByte())
