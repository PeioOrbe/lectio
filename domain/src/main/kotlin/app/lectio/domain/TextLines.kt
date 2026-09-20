package app.lectio.domain

/**
 * Cómo se parte en líneas un texto que el usuario escribe o pega: el pegado de la pantalla de
 * importar ([PastedTextNormalizer]) y el editor de la revisión (`DocumentReview`).
 *
 * Un solo sitio, para que las dos vías no puedan divergir. `String.lines()` no sirve: solo parte por
 * `\n`, `\r\n` y `\r`, y deja pasar el NEL (U+0085) y los separadores de línea y de párrafo de
 * Unicode (U+2028 y U+2029), que son lo que trae un texto copiado de un procesador de textos o de
 * algunos PDF. `CharacterNormalizer` los convierte en espacios (docs/05 §3.1), así que sin partir por
 * ellos dos párrafos se fundirían en uno y cambiarían el troceado y `paragraphCount` sin que el
 * usuario haya hecho nada.
 */
internal object TextLines {
    /** Todo lo que separa dos líneas de un texto pegado o editado a mano. */
    val BREAK: Regex = Regex("\\r\\n|[\\r\\n\\u0085\\u2028\\u2029]")

    fun split(text: String): List<String> = text.split(BREAK)
}
