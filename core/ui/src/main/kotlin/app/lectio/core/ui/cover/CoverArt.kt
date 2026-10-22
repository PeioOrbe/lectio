package app.lectio.core.ui.cover

import androidx.compose.ui.graphics.Color
import java.util.Locale

/**
 * La portada generada de cada texto (docs/05 §6, G640): un color de [PALETTE] derivado del hash del título, y
 * encima el título y un pie en [PAPER]. No hay imagen que descargar ni permiso `INTERNET` que pedir (CLAUDE.md,
 * regla 7). Vive en `:core:ui` porque la pintan la biblioteca, la ficha, el inicio y el índice del lector cómodo
 * (G639): dos copias de la paleta se separarían sin que nadie lo notara.
 *
 * El color tiene que ser **estable**: el mismo título, el mismo color, hoy y dentro de un año, en este móvil y en
 * el siguiente. Por eso el hash es el de [String.hashCode], que la especificación de Java fija —no el `hashCode`
 * de un objeto, que cambia entre ejecuciones— y el título se normaliza antes, para que un espacio de más no
 * cambie la portada. Las conversiones de caja van con [Locale.ROOT] a propósito: con el idioma del sistema, una
 * «I» se convierte en «ı» en turco y el mismo título daría otro hash y otra inicial en un móvil configurado en
 * turco.
 */
object CoverArt {
    /**
     * Los ocho colores de las maquetas aprobadas (G640) 🟦. Todos dejan [PAPER] encima por encima del 4,5:1, que
     * es lo que vigila `CoverArtTest`: el título y el pie se pintan siempre en papel.
     */
    val PALETTE: List<Color> = listOf(
        Color(0xFF2F4858),
        Color(0xFF7A2E2E),
        Color(0xFF3E5A3A),
        Color(0xFF5B4A6E),
        Color(0xFF8A5A2B),
        Color(0xFF4D6B75),
        Color(0xFF6E3D4F),
        Color(0xFF6B6457),
    )

    /** El papel de la paleta de la app (G638): el color del título y del pie de toda portada generada. */
    val PAPER: Color = Color(0xFFF4F2ED)

    /** Qué color de una paleta de [paletteSize] colores le toca a un título, en `0 until paletteSize`. */
    fun indexOf(
        title: String,
        paletteSize: Int = PALETTE.size,
    ): Int = normalize(title).hashCode().mod(paletteSize)

    /**
     * La letra o la cifra con que empieza el título, en mayúscula. Vacía si el título no tiene ninguna —solo
     * signos, o nada—.
     */
    fun initialOf(title: String): String = title.firstOrNull { it.isLetterOrDigit() }?.uppercase(Locale.ROOT).orEmpty()

    /**
     * El autor corto del pie (G640), el de las maquetas: «B. Pérez Galdós», «M. de Cervantes»; con un alias entre
     * «», el alias («Clarín»); con varios autores («A y B», «A, B y C», como los junta la importación), el
     * primero; un nombre de una sola palabra, tal cual. Un «Apellidos, Nombre» se lee al derecho antes de
     * acortarlo. Vacío si [author] está en blanco.
     */
    fun shortAuthor(author: String): String {
        val first = firstAuthor(author.trim())
        val alias = ALIAS.find(first)?.groupValues?.get(1)?.trim()
        val words = first.split(BLANKS).filter { it.isNotEmpty() }
        val initial = words.firstOrNull()?.firstOrNull { it.isLetter() }
        return when {
            alias != null -> alias
            words.size < 2 || initial == null -> words.joinToString(" ")
            else -> (listOf("${initial.uppercase(Locale.ROOT)}.") + words.drop(1)).joinToString(" ")
        }
    }

    /**
     * El primer autor de [author]: lo de antes del primer « y » (o « and », « & », «;»); si eso aún lleva comas,
     * es una lista y va lo de antes de la primera. Una sola coma sin más autores es «Apellidos, Nombre», y se da
     * la vuelta. Un « y » seguido de una sola palabra no separa dos autores sino dos apellidos: «José Ortega y
     * Gasset» es uno.
     */
    private fun firstAuthor(author: String): String {
        val parts = author.split(SEPARATORS)
        val head = parts.first().trim()
        val commas = head.count { it == ',' }
        return when {
            commas == 0 -> head
            commas == 1 && parts.size == 1 -> head.substringAfter(',').trim() + " " + head.substringBefore(',').trim()
            else -> head.substringBefore(',').trim()
        }
    }

    private fun normalize(title: String): String = title.trim().lowercase(Locale.ROOT)

    /** « y », « and » o « & » seguidos de dos palabras por lo menos (un autor nuevo), o un «;». */
    private val SEPARATORS = Regex("\\s+(?:y|and|&)\\s+(?=[^\\s,]+\\s+\\S)|;")
    private val ALIAS = Regex("«([^»]+)»")
    private val BLANKS = Regex("\\s+")
}
