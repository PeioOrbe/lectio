package app.lectio.qgen.remote

import java.text.Normalizer

/**
 * Dónde está la respuesta, en `[start, end)`: índices de `String` sobre el cuerpo del trozo **tal como
 * llegó, sin `trim`** (docs/06 §2.2), la misma unidad que `GeneratedQuestion.sourceCharStart`.
 */
internal data class Evidence(
    val start: Int,
    val end: Int,
)

/**
 * Convierte la cita que escribe el modelo en la evidencia de una pregunta (docs/06 §2.2, D17 del contrato
 * de la fase 9). Un modelo de 9 B copia bien, pero no letra por letra: cambia las comillas, junta dos
 * espacios, pone en mayúscula la primera palabra o se salta un trozo con «...». Así que la comparación no
 * es de igualdad sino **carácter a carácter con un mapa de índices**, sobre una forma plegada del texto que
 * no cambia su longitud —salvo los blancos, que se colapsan y por eso llevan el mapa—:
 *
 *  - Cualquier racha de blancos, el espacio duro incluido, es un solo espacio.
 *  - Las comillas tipográficas (« » “ ” „) son `"`; los apóstrofos (‘ ’) son `'`; las rayas y los guiones
 *    tipográficos son `-`.
 *  - Todo en minúscula, carácter a carácter (`lowercaseChar`), que tampoco cambia la longitud.
 *  - La cita, además, pasa a NFC: el cuerpo ya lo está desde la ingesta (`CharacterNormalizer`), y una
 *    cita con las tildes descompuestas no se encontraría.
 *
 * De la cita se quitan en los extremos los espacios, las comillas, los paréntesis, los corchetes y `.,;:`
 * —así «[...]» y «(...)» valen como puntos suspensivos—. Si trae «...» o «…», se parte por ahí, y cada
 * trozo, **de 20 caracteres o más**, tiene que aparecer en el cuerpo y en orden, cada uno después del
 * anterior; la evidencia va del principio del primero al final del último, y un tramo de más de 600
 * caracteres no cuenta. Una cita sin «...» es un trozo, y el mínimo le vale igual: menos de 20 caracteres se
 * encuentran por casualidad en cualquier sitio.
 *
 * **Cada tramo se ancla en su última aparición antes del siguiente** (R5 de la revisión de la fase 9). Un
 * texto repite frases —«Juan dijo que no volvería nunca», y años después otra vez, «pero volvió»—, y el
 * modelo cita el pasaje en que las dos mitades van juntas. Anclar el primer tramo en su primera aparición
 * hacía que la evidencia empezara en la frase de antes y abarcara todo lo de en medio: la pantalla que
 * corrige señalaba otro pasaje, y si la primera quedaba a más de 600 caracteres, la pregunta se tiraba
 * aunque la cita estuviera, corta y entera, más adelante.
 */
internal object QuoteLocator {

    fun locate(
        body: String,
        quote: String,
    ): Evidence? {
        val pieces = piecesOf(quote)
        val valid = pieces.isNotEmpty() && pieces.all { it.length >= OllamaLimits.MIN_QUOTE_PIECE_CHARS }
        val evidence = if (valid) find(Folded.of(body), pieces) else null
        return evidence?.takeIf { it.end - it.start <= OllamaLimits.MAX_EVIDENCE_CHARS }
    }

    /** La cita plegada, partida por los puntos suspensivos y recortada. */
    private fun piecesOf(quote: String): List<String> = Folded.of(Normalizer.normalize(quote, Normalizer.Form.NFC)).text
        .split(ELLIPSIS)
        .map { piece -> piece.trim { it in EDGES } }
        .filter { it.isNotEmpty() }

    /**
     * Los trozos en orden ([chained]), y luego, del penúltimo al primero, cada uno movido a su **última**
     * aparición que todavía acaba antes de que empiece el siguiente. El último se queda donde está: es la
     * primera aparición posible, y con él la evidencia acaba lo antes que puede y empieza lo más tarde que
     * puede.
     */
    private fun find(
        body: Folded,
        pieces: List<String>,
    ): Evidence? {
        val starts = chained(body.text, pieces) ?: return null
        for (index in pieces.lastIndex - 1 downTo 0) {
            starts[index] = body.text.lastIndexOf(pieces[index], starts[index + 1] - pieces[index].length)
        }
        val end = starts.last() + pieces.last().length
        return Evidence(body.origin[starts.first()], body.origin[end - 1] + 1)
    }

    /**
     * Dónde empieza cada trozo en [text] si se busca cada uno a partir de donde acabó el anterior, o null
     * si alguno no aparece. Como cada uno cabe entero antes del siguiente, el paso de [find] que los mueve
     * atrás siempre encuentra uno: como poco, este.
     */
    private fun chained(
        text: String,
        pieces: List<String>,
    ): IntArray? {
        val starts = IntArray(pieces.size)
        var from = 0
        for ((index, piece) in pieces.withIndex()) {
            val at = text.indexOf(piece, from)
            if (at < 0) return null
            starts[index] = at
            from = at + piece.length
        }
        return starts
    }

    private val ELLIPSIS = Regex("""\.\.\.|…""")

    /** Lo que sobra en los extremos de una cita o de cada uno de sus trozos. */
    private const val EDGES = " \"'.,;:()[]"
}

/**
 * Un texto plegado ([text]) con, por cada uno de sus caracteres, el índice del carácter del original del
 * que sale ([origin]). Un blanco colapsado apunta al primero de su racha.
 */
private class Folded(
    val text: String,
    val origin: IntArray,
) {
    companion object {
        fun of(source: String): Folded {
            val out = StringBuilder(source.length)
            val origin = IntArray(source.length)
            var previousWasSpace = false
            source.forEachIndexed { index, c ->
                val space = c.isWhitespace() || c == NO_BREAK_SPACE
                if (!(space && previousWasSpace)) {
                    origin[out.length] = index
                    out.append(if (space) ' ' else fold(c))
                }
                previousWasSpace = space
            }
            return Folded(out.toString(), origin)
        }

        private fun fold(c: Char): Char = when (c) {
            in DOUBLE_QUOTES -> '"'
            in SINGLE_QUOTES -> '\''
            in DASHES -> '-'
            else -> c.lowercaseChar()
        }

        private val NO_BREAK_SPACE = Char(0x00A0)

        /** « » “ ” „ ‟ y la recta. */
        private val DOUBLE_QUOTES = setOf('«', '»', '“', '”', '„', Char(0x201F), '"')

        /** ‘ ’ ‚ ‛ ‹ › y el apóstrofo recto. */
        private val SINGLE_QUOTES = setOf('‘', '’', Char(0x201A), Char(0x201B), '‹', '›', '\'')

        /** Guion, guion duro, cifra, semirraya, raya, barra horizontal y el menos. */
        private val DASHES = setOf(
            Char(0x2010),
            Char(0x2011),
            Char(0x2012),
            Char(0x2013),
            Char(0x2014),
            Char(0x2015),
            Char(0x2212),
        )
    }
}
