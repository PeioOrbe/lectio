package app.lectio.feature.library

import java.util.Locale

/**
 * La portada generada de cada texto (docs/05 §6): un color derivado del hash del título y su
 * inicial encima. No hay imagen que descargar ni permiso `INTERNET` que pedir (CLAUDE.md, regla 7).
 *
 * El color tiene que ser **estable**: el mismo título, el mismo color, hoy y dentro de un año, en
 * este móvil y en el siguiente. Por eso el hash es el de [String.hashCode], que la especificación
 * de Java fija —no el `hashCode` de un objeto, que cambia entre ejecuciones— y el título se
 * normaliza antes, para que un espacio de más no cambie la portada. Las conversiones de caja van con
 * [Locale.ROOT] a propósito: con el idioma del sistema, una «I» se convierte en «ı» en turco y el
 * mismo título daría otro hash y otra inicial en un móvil configurado en turco.
 *
 * Los colores no están aquí: los da el tema (`coverColors`), con pares de Material 3 en los que la
 * inicial contrasta con su fondo por construcción.
 */
internal object CoverArt {
    /** Cuántos colores tiene la paleta del tema. */
    const val PALETTE_SIZE = 4

    /** Qué color de la paleta le toca a un título, en `0 until paletteSize`. */
    fun indexOf(
        title: String,
        paletteSize: Int = PALETTE_SIZE,
    ): Int = normalize(title).hashCode().mod(paletteSize)

    /**
     * La letra o la cifra que se pinta sobre la portada, en mayúscula. Vacía si el título no tiene
     * ninguna —solo signos, o nada—: entonces la portada es el color solo.
     */
    fun initialOf(title: String): String = title.firstOrNull { it.isLetterOrDigit() }?.uppercase(Locale.ROOT).orEmpty()

    private fun normalize(title: String): String = title.trim().lowercase(Locale.ROOT)
}
