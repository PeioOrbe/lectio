package app.lectio.feature.bookreader

import app.lectio.domain.BodyWordMap
import app.lectio.domain.ComfortBook
import app.lectio.domain.TextMarks
import app.lectio.engine.tokenizer.LanguageProfile

/**
 * El porcentaje del libro de cada marca de «Marcadores y subrayados» (G612), con la regla de la ficha
 * (`BodyWordMap.percentAt` de `wordAt`), calculado **antes** de que la lista lo pida.
 *
 * `wordAt` tokeniza el trozo de su offset la primera vez, y la lista lo pedía de cada marca al componerse, en el hilo
 * principal: con marcas en más trozos de los que guarda el mapa del lector (ocho), cada vez que se abría la lista o se
 * borraba, recoloreaba o anotaba una marca eran tantos trozos tokenizados seguidos como marcas, con la interfaz
 * parada; y además echaban de ese mapa los trozos de la página a la vista, que el siguiente paso de página volvía a
 * tokenizar. Por eso aquí:
 *
 * - se calcula **fuera del hilo principal** ([include], que el lector llama en su `work` antes de publicar las marcas)
 *   y **con un mapa de palabras propio** ([words]: otro `BodyWordMap` sobre el mismo cuerpo, los mismos trozos y el
 *   mismo idioma, así que da las mismas palabras), y el mapa de la página no se toca;
 * - cada offset se calcula **una vez** por apertura: quitar, recolorear o anotar una marca no vuelve a tokenizar nada,
 *   y una marca nueva cuesta como mucho su trozo, que casi siempre es el de la página a la vista;
 * - [percentAt] solo busca en lo ya calculado. Un offset que no se calculó no debería llegar —el lector publica las
 *   marcas después de calcularlas—; si llega, se calcula ahí con el mapa propio: exacto, aunque en el hilo de quien
 *   pregunta.
 *
 * Es segura entre hilos: lo calculado es un mapa que no cambia, y se sustituye entero. El mapa de palabras guarda
 * trozos tokenizados y no es seguro entre hilos, así que se toca de uno en uno ([exact]): aunque el cálculo de reserva
 * de [percentAt] coincidiera con un [include] en otro hilo.
 */
internal class MarkPercents(private val words: BodyWordMap) {
    @Volatile
    private var known: Map<Int, Int> = emptyMap()

    /** Calcula el porcentaje de cada marca de [marks] que aún no lo tenía. Fuera del hilo principal. */
    fun include(marks: TextMarks) {
        val wanted = marks.bookmarks.map { it.bodyOffset } + marks.highlights.map { it.startOffset }
        val missing = wanted.distinct().filterNot { it in known }
        if (missing.isNotEmpty()) known = known + missing.associateWith(::exact)
    }

    /** El porcentaje del libro en el offset [bodyOffset] del cuerpo, el de una marca. */
    fun percentAt(bodyOffset: Int): Int = known[bodyOffset] ?: exact(bodyOffset)

    @Synchronized
    private fun exact(bodyOffset: Int): Int = words.percentAt(words.wordAt(bodyOffset))

    companion object {
        /** Las de [book], con un mapa de palabras propio en el idioma [profile], el del libro. */
        fun of(
            book: ComfortBook,
            profile: LanguageProfile,
        ): MarkPercents = MarkPercents(BodyWordMap(book.body, book.chunks, profile))
    }
}
