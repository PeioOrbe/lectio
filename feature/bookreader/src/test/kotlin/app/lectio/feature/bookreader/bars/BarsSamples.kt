package app.lectio.feature.bookreader.bars

import app.lectio.domain.BookChapter

/**
 * Un libro de mentira para las barras, el índice y las páginas de fin: nueve capítulos con sus palabras, como los
 * daría `OpenComfortBook` —seguidos desde la palabra 0 y cada uno con su segmento—, el primero **sin título** (lo
 * que va antes del primer título, que el índice nombra con su frase) y los demás con las etiquetas del Quijote. Solo
 * importan las palabras y las etiquetas: los offsets del cuerpo no los mira ninguna de estas piezas.
 *
 * Todo es fijo, sin sorteos (CLAUDE.md).
 */
internal object BarsSamples {
    /** El título del libro, largo a propósito: en la barra del móvil se corta con puntos suspensivos. */
    const val TITLE = "El ingenioso hidalgo don Quijote de la Mancha"

    /** Dónde empieza cada capítulo, en palabras del libro, y el total al final. */
    private val STARTS = intArrayOf(0, 150, 2_400, 4_100, 6_300, 8_000, 10_200, 12_500, 14_000)

    /** Las palabras del libro. */
    const val TOTAL = 15_600

    private val LABELS = listOf(
        "",
        "Capítulo primero",
        "Capítulo II",
        "Capítulo III",
        "Capítulo IV",
        "Capítulo V",
        "Capítulo VI",
        "Capítulo VII",
        "Capítulo VIII",
    )

    /** Los nueve capítulos, con un segmento cada uno (`cap-0`…`cap-8`). */
    val chapters: List<BookChapter> = LABELS.mapIndexed { index, label ->
        val end = STARTS.getOrElse(index + 1) { TOTAL }
        BookChapter(
            index = index,
            segmentId = "cap-$index",
            label = label,
            bodyStart = index * CHARS_PER_CHAPTER,
            bodyEnd = (index + 1) * CHARS_PER_CHAPTER,
            firstWord = STARTS[index],
            endWord = end,
        )
    }

    /** Las marcas de capítulo del deslizador: donde empieza cada uno menos el primero, en fracción del libro. */
    val ticks: List<Float> = chapters.drop(1).map { it.firstWord.toFloat() / TOTAL }

    /** La palabra de la página de las capturas: en el «Capítulo primero». */
    const val WORD = 620

    /** El porcentaje de [WORD], con la regla de `BodyWordMap.percentAt`. */
    val PERCENT: Int = (100L * WORD / TOTAL).toInt()

    /** Un texto sin capítulos: uno solo, sin segmento ni etiqueta. */
    val wholeText: BookChapter = BookChapter(0, null, "", 0, CHARS_PER_CHAPTER, 0, TOTAL)

    /** Lo que mide un capítulo en el cuerpo, que aquí no importa. */
    private const val CHARS_PER_CHAPTER = 10_000
}
