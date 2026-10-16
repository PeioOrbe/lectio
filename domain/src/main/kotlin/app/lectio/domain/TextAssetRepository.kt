package app.lectio.domain

import app.lectio.core.model.TextStyles

/**
 * Lo que acompaña a un texto desde la fase 11 sin estar en la base: sus **estilos** (G591) y su **portada**
 * (G593). Lo implementa `:data:library` sobre `filesDir`, junto al cuerpo que guarda `TextRepository`.
 *
 * Cada uno vive donde lo pide su respaldo (docs/03 §5.1):
 *
 * - Los estilos, en `texts/{id}.styles`, al lado del cuerpo: sus offsets son del cuerpo entero y sin él no
 *   apuntan a nada, así que se van y vuelven con él —fuera de la nube, dentro de la transferencia entre
 *   dispositivos—. Reimportar el documento repone los dos ([restoreStyles]).
 * - La portada, en `covers/{contentHash}.jpg`, **fuera de `texts/`**: es pequeña y la nube sí se la lleva,
 *   así que tras restaurar la biblioteca enseña sus portadas aunque los cuerpos falten. Va por
 *   `contentHash` y no por id porque la restauración reenlaza un texto con otro id y el mismo contenido.
 *
 * Los dos se escriben **después** de guardar la fila con `TextRepository.save`, y los de escritura se niegan
 * sin ella: un fichero sin fila no lo borraría nadie, que es la regla de los ficheros del cuerpo. Borrar el
 * texto con `TextRepository.delete` se lleva los dos.
 */
interface TextAssetRepository {
    /**
     * Guarda los estilos de un texto ya guardado, en lugar de los que tuviera. [TextStyles.EMPTY] también se
     * escribe: dice que se buscaron y no había ninguno, que no es lo mismo que no tener fichero. Falla si el
     * texto no existe.
     */
    suspend fun saveStyles(
        textId: String,
        styles: TextStyles,
    )

    /**
     * Los estilos guardados, o null si no hay fichero —un texto de antes de la v12, uno restaurado sin
     * reimportar— o si el fichero no se entiende (`TextStylesCodec.decode`). Las dos cosas se pintan igual,
     * en redonda y sin títulos: quien pinta usa [TextStyles.EMPTY].
     */
    suspend fun stylesOf(textId: String): TextStyles?

    /**
     * Repone los estilos de un texto que existe **si faltan o no se pueden leer**, y devuelve si los
     * escribió: unos estilos legibles no se sobrescriben nunca, y un fichero cortado o ilegible se rehace,
     * porque si no lo roto se quedaría así para siempre. Es lo que hace reimportar el mismo documento,
     * también cuando el cuerpo ya estaba (G591).
     */
    suspend fun restoreStyles(
        textId: String,
        styles: TextStyles,
    ): Boolean

    /**
     * Guarda la portada del texto con ese contenido, ya reducida a miniatura JPEG (cabe en 240×360 px y no
     * pasa de 40 KB 🟦, G593; en `:data:library` lo hace `CoverThumbnails.encode`), en lugar de la que
     * hubiera. Falla si ningún texto tiene ese [contentHash], o si [jpeg] no es un JPEG entero o pasa del
     * tope.
     */
    suspend fun saveCover(
        contentHash: String,
        jpeg: ByteArray,
    )

    /**
     * Reduce a miniatura la portada **tal como viene en el libro** —[image], en cualquier formato que el
     * sistema sepa leer— y la guarda como [saveCover], en lugar de la que hubiera. Devuelve si la guardó.
     *
     * false, **sin lanzar**, si [image] no se puede descodificar o no cabe en la miniatura (G593): una
     * portada que falla deja el libro sin portada, como uno que no la traía, y no tumba lo que la trae
     * —importar el libro o reimportarlo—. Lo que no es de la imagen falla como en [saveCover]: que ningún
     * texto tenga ese [contentHash], que es un error de quien llama, o el disco.
     */
    suspend fun saveCoverImage(
        contentHash: String,
        image: ByteArray,
    ): Boolean

    /**
     * La ruta absoluta de la portada si hay un JPEG entero; null si falta, está vacío o está cortado. No
     * suspende porque solo mira el principio y el final del fichero, y lo pide la pantalla al pintar; leerlo
     * es cosa de quien lo pinta.
     */
    fun coverPath(contentHash: String): String?

    /** Borra los estilos de [textId] y la portada de [contentHash]; lo que no esté no cuenta. */
    suspend fun deleteAssets(
        textId: String,
        contentHash: String,
    )
}
