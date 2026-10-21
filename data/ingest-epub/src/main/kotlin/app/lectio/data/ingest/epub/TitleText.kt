package app.lectio.data.ingest.epub

import java.util.Locale

/**
 * Cuándo un texto corto hace de título (G598). Lo usan el índice, para el título de un capítulo escrito
 * en un `<p>` ([TocLayout]), y los grupos de título de un XHTML (`<hgroup>`, `<header>`), para sus
 * subtítulos. Las cifras son 🟦 conjeturas de la app.
 */
internal object TitleText {
    /** Las palabras de un título como mucho; más es un párrafo. El mismo tope que `HeadingConfig.maxWords`. */
    const val MAX_WORDS = 12

    /** Lo que acaba una frase y no un título: punto, coma, dos puntos, punto y coma, «…», «?» y «!». */
    private val SENTENCE_END: Set<Int> = setOf(
        '.'.code,
        ','.code,
        ':'.code,
        ';'.code,
        '?'.code,
        '!'.code,
        0x2026,
    )

    /** Lo que abre un diálogo o una cita: raya, semirraya, guion, comillas latinas, inglesas y rectas. */
    private val OPENERS: Set<Int> = setOf(
        0x2014,
        0x2013,
        '-'.code,
        0xAB,
        '"'.code,
        0x201C,
        '\''.code,
        0x2018,
    )

    /** De una a [MAX_WORDS] palabras. */
    fun isShort(text: String): Boolean = HtmlText.tokens(text).size in 1..MAX_WORDS

    /**
     * Un párrafo que parece un título: corto, con alguna letra o cifra, que no acaba como una frase y no
     * empieza como un diálogo o una cita. «Capítulo 1», «I», «La partida» lo parecen; «—Hola», «Era de
     * noche.» y «¿Quién llama?» no.
     */
    fun isTitleLike(text: String): Boolean {
        val trimmed = text.trim()
        val shaped = trimmed.any { it.isLetterOrDigit() } && isShort(trimmed)
        return shaped && trimmed.last().code !in SENTENCE_END && trimmed.first().code !in OPENERS
    }

    /** Si [a] y [b] dicen lo mismo: sin distinguir mayúsculas, con los espacios juntados y sin un punto final. */
    fun same(
        a: String,
        b: String,
    ): Boolean = key(a) == key(b)

    /** La forma de [text] con la que se comparan dos títulos ([same]). */
    fun key(text: String): String = HtmlText.clean(text).removeSuffix(".").trimEnd().lowercase(Locale.ROOT)
}
