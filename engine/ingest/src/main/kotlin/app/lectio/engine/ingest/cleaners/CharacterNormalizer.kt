package app.lectio.engine.ingest.cleaners

import java.text.Normalizer

/**
 * La normalización de caracteres de docs/05 §3.1, sobre un trozo de línea: un `TextRun` o una
 * línea entera, sin saltos. Deja en el texto solo caracteres que el tokenizador conoce, para que
 * una palabra sacada de un PDF cuente y se ancle igual que la misma palabra pegada:
 *
 * - **Ligaduras** de un solo carácter (U+FB00–U+FB06: ff, fi, fl, ffi, ffl, ſt y st), frecuentes en
 *   los PDF de LaTeX, a sus letras. No se usa NFKC, que también las separa, porque NFKC convierte
 *   `º` en `o` y rompería `3.º`.
 * - **Espacios**: los sin ruptura (U+00A0, U+2007), los anchos (U+2000–U+2008, U+200A, U+205F,
 *   U+3000), el tabulador y todo lo que sea un salto (`\n`, `\r`, U+0085, U+2028, U+2029) pasan a
 *   espacio normal: separan palabras, y quitarlos las pegaría. Se conservan el espacio fino
 *   (U+2009) y el estrecho sin ruptura (U+202F), con los que el tokenizador hace de `EE. UU.` un
 *   solo token (docs/04 §1).
 * - **Invisibles**: el resto de caracteres de control y los de formato (categoría Cf: los espacios
 *   de anchura cero, U+FEFF, las marcas de dirección) se quitan. No se ven, y dentro de una palabra
 *   la partirían o cambiarían su recuento de letras.
 * - **Guiones**: U+2010, U+2011, el guion de cifras U+2012 y el signo menos U+2212 pasan al guion
 *   ASCII, que para el tokenizador une (`teórico-práctico`, `555-1234`). La barra horizontal U+2015,
 *   que algunas tipografías usan como raya de diálogo, y las rayas doble y triple pasan a la raya.
 * - **Comillas** que el tokenizador no conoce (las bajas y las invertidas, U+201A, U+201B, U+201E y
 *   U+201F, y las de anchura completa) pasan a la forma que sí conoce y que abre o cierra igual.
 *   Las que ya conoce (`« » “ ” ‘ ’ " '`), la raya y la semirraya (`— –`) no se tocan: la raya de
 *   diálogo abre unidad para el tokenizador (docs/04 §1, `LoosePunctuation`).
 * - **Guion blando** (U+00AD): al final de la línea se conserva, porque dice que ahí se partió una
 *   palabra y la unión de palabras cortadas (§3.4) lo toma como un corte seguro; en cualquier otro
 *   sitio es invisible y se quita.
 * - **NFC**, para que `ñ` sea un carácter y no `n` más una tilde combinante: si no, el recuento de
 *   caracteres y el ancla ORP fallan (docs/05 §3.1). Va lo último, porque quitar un invisible entre
 *   una letra y su tilde deja la pareja lista para componerse.
 *
 * Es idempotente y nunca deja un salto de línea. En un texto sin caracteres raros solo hace NFC,
 * como la parte de caracteres de `PastedTextNormalizer` (:domain): la ingesta y el texto pegado
 * tienen que dar las mismas palabras.
 */
object CharacterNormalizer {
    const val SOFT_HYPHEN = '\u00AD'

    /** Los dos espacios que no separan para el tokenizador (`TextScanner`): se conservan. */
    const val THIN_SPACE = '\u2009'
    const val NARROW_NO_BREAK_SPACE = '\u202F'

    /** U+FB00–U+FB06, en orden. */
    private val LIGATURES = arrayOf("ff", "fi", "fl", "ffi", "ffl", "st", "st")
    private const val FIRST_LIGATURE = '\uFB00'
    private const val LAST_LIGATURE = '\uFB06'

    /** Los saltos de línea que no son espacio para Java pero sí para el tokenizador. */
    private const val NEXT_LINE = '\u0085'

    /**
     * Guiones, rayas y comillas que el tokenizador no reconoce, con la forma que sí reconoce. Las
     * comillas bajas abren, como las altas de apertura; las de anchura completa son las rectas.
     */
    private val REPLACEMENTS: Map<Char, Char> = mapOf(
        '\u2010' to '-', // guion
        '\u2011' to '-', // guion sin ruptura
        '\u2012' to '-', // guion de cifras: une, como en los teléfonos
        '\u2212' to '-', // signo menos
        '\uFE63' to '-', // guion pequeño
        '\uFF0D' to '-', // guion de anchura completa
        '\u2015' to '—', // barra horizontal: raya de diálogo en algunas tipografías
        '\u2E3A' to '—', // raya doble
        '\u2E3B' to '—', // raya triple
        '\uFE58' to '—', // raya pequeña
        '\uFE31' to '—', // raya vertical
        '\uFE32' to '–', // semirraya vertical
        '\u201A' to '‘', // comilla simple baja
        '\u201B' to '‘', // comilla simple invertida
        '\u201E' to '“', // comilla doble baja
        '\u201F' to '“', // comilla doble invertida
        '\u301D' to '“', // comillas dobles de las tipografías asiáticas
        '\u301E' to '”',
        '\u301F' to '”',
        '\uFF02' to '"', // comilla recta de anchura completa
        '\uFF07' to '\'',
    )

    /**
     * El texto normalizado. [endsLine] dice si el texto acaba la línea: solo ahí se conserva el
     * guion blando del final. Un trozo de en medio de la línea (un `TextRun` que no es el último)
     * o un texto que no viene de un renglón cortado, como el pegado, van con false.
     */
    fun normalize(
        text: String,
        endsLine: Boolean = true,
    ): String {
        val kept = if (endsLine) trailingSoftHyphen(text) else NONE
        val sb = StringBuilder(text.length)
        text.forEachIndexed { i, c ->
            if (c == SOFT_HYPHEN) {
                if (i == kept) sb.append(c)
            } else {
                appendNormalized(sb, c)
            }
        }
        return Normalizer.normalize(sb, Normalizer.Form.NFC)
    }

    /**
     * Relleno invisible: espacios, controles y caracteres de formato, salvo el guion blando, que
     * sí dice algo. Tras el último guion blando solo puede haber relleno para que cuente como final
     * de línea; un `TextRun` hecho solo de relleno no es contenido.
     */
    internal fun isFiller(c: Char): Boolean = c != SOFT_HYPHEN &&
        (c.isWhitespace() || c == NEXT_LINE || isInvisible(Character.getType(c)))

    /** La posición del guion blando que acaba el texto, o [NONE]. */
    private fun trailingSoftHyphen(text: String): Int {
        val last = text.lastIndexOf(SOFT_HYPHEN)
        return if (last >= 0 && (last + 1 until text.length).all { isFiller(text[it]) }) last else NONE
    }

    private fun appendNormalized(
        sb: StringBuilder,
        c: Char,
    ) {
        val type = Character.getType(c)
        when {
            c in FIRST_LIGATURE..LAST_LIGATURE -> sb.append(LIGATURES[c - FIRST_LIGATURE])
            c == THIN_SPACE || c == NARROW_NO_BREAK_SPACE -> sb.append(c)
            isBreakOrSpace(c, type) -> sb.append(' ')
            isInvisible(type) -> Unit
            else -> sb.append(REPLACEMENTS[c] ?: c)
        }
    }

    /** Todo lo que separa palabras: espacios (Zs), separadores de línea y párrafo, tabulador y saltos. */
    private fun isBreakOrSpace(
        c: Char,
        type: Int,
    ): Boolean = when (type.toByte()) {
        Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true
        Character.CONTROL -> Character.isWhitespace(c) || c == NEXT_LINE
        else -> false
    }

    private fun isInvisible(type: Int): Boolean =
        type.toByte() == Character.CONTROL || type.toByte() == Character.FORMAT

    private const val NONE = -1
}
