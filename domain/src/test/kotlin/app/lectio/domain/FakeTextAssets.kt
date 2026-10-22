package app.lectio.domain

import app.lectio.core.model.TextStyles
import java.io.IOException

/**
 * Los estilos y las portadas en memoria, con la semántica del puerto: reponer escribe solo si falta, la
 * portada va por `contentHash`, y [saveCoverImage] dice false sin lanzar con una imagen que no se puede
 * leer —la que [readable] rechaza; de fábrica, la vacía—. Con [rows], además, las escrituras se niegan sin la
 * fila del texto, como en `:data:library`: así se ve que quien importa escribe **después** de guardarla.
 *
 * La «miniatura» que guarda [saveCoverImage] es la propia imagen: aquí no hay nada que reducir, y así un test
 * puede ver qué imagen llegó.
 *
 * Con [failing], las escrituras de esa clase lanzan una `IOException`, como un disco lleno: [STYLES] las de los
 * estilos (también al reponerlos) y [COVER] las de la portada.
 */
class FakeTextAssets(
    private val rows: TextRepository? = null,
    private val readable: (ByteArray) -> Boolean = { it.isNotEmpty() },
) : TextAssetRepository {
    val styles = mutableMapOf<String, TextStyles>()

    /** Como listas: dos `ByteArray` con los mismos bytes no son iguales. */
    val covers = mutableMapOf<String, List<Byte>>()

    /** Cada escritura que llegó a guardarse, en orden: `styles:{id}` y `cover:{hash}`. */
    val writes = mutableListOf<String>()

    /** Las imágenes que llegaron a [saveCoverImage], se pudieran leer o no. */
    val coverImages = mutableListOf<List<Byte>>()

    /** Cuántas veces se llamó a [saveCover] directamente, sin pasar por [saveCoverImage]. */
    var rawCoverSaves = 0
        private set

    /** Las escrituras que fallan: [STYLES], [COVER] o las dos. */
    var failing: Set<String> = emptySet()

    override suspend fun saveStyles(
        textId: String,
        styles: TextStyles,
    ) {
        check(rows == null || rows.get(textId) != null) { "no existe el texto $textId" }
        if (STYLES in failing) throw IOException("no queda sitio en el disco")
        writes += "styles:$textId"
        this.styles[textId] = styles
    }

    override suspend fun stylesOf(textId: String): TextStyles? = styles[textId]

    override suspend fun restoreStyles(
        textId: String,
        styles: TextStyles,
    ): Boolean {
        if (textId in this.styles || (rows != null && rows.get(textId) == null)) return false
        saveStyles(textId, styles)
        return true
    }

    override suspend fun saveCover(
        contentHash: String,
        jpeg: ByteArray,
    ) {
        rawCoverSaves++
        store(contentHash, jpeg)
    }

    override suspend fun saveCoverImage(
        contentHash: String,
        image: ByteArray,
    ): Boolean {
        check(rows == null || rows.findByHash(contentHash) != null) { "ningún texto tiene el contenido $contentHash" }
        if (COVER in failing) throw IOException("no queda sitio en el disco")
        coverImages += image.toList()
        val ok = readable(image)
        if (ok) store(contentHash, image)
        return ok
    }

    override fun coverPath(contentHash: String): String? =
        if (contentHash in covers) "/covers/$contentHash.jpg" else null

    override suspend fun deleteAssets(
        textId: String,
        contentHash: String,
    ) {
        styles.remove(textId)
        covers.remove(contentHash)
    }

    private suspend fun store(
        contentHash: String,
        bytes: ByteArray,
    ) {
        require(bytes.isNotEmpty())
        check(rows == null || rows.findByHash(contentHash) != null) { "ningún texto tiene el contenido $contentHash" }
        writes += "cover:$contentHash"
        covers[contentHash] = bytes.toList()
    }

    companion object {
        const val STYLES = "styles"
        const val COVER = "cover"
    }
}
