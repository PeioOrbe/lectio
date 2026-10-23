package app.lectio.engine.drills.stimulus

import app.lectio.engine.drills.SeededDraws
import java.text.Normalizer

/**
 * Las palabras falsas de una pregunta de elegir, **parecidas** a la correcta (docs/04 §8.1, G909). Son
 * las opciones del campo visual y de las columnas, la que no salió en «¿cuál no salió?», la falsa de cada
 * palabra vista en el flash de grupo y las distractoras de la fila de la palabra objetivo.
 *
 * Hasta la versión 1 de los generadores las falsas solo compartían la longitud de la correcta: «fruta»
 * entre «cielo», «padre» y «playa». En una exposición breve, o fuera del centro de la mirada, lo que se
 * percibe de una palabra es su longitud, su primera letra, su última y su silueta —qué letras suben y
 * cuáles bajan—, y con esas tres opciones bastaba haber visto la «f» para acertar: la pregunta medía la
 * primera letra y no la palabra. Desde la versión 2 las falsas comparten con la correcta **todo lo que se
 * ve barato**, para que acertar pida haber visto lo que cuesta: las letras de dentro.
 *
 * Cómo se eligen, con el mismo sorteo con semilla que todo lo demás:
 *
 *  1. **La misma longitud** que la correcta, como antes; si no hay bastantes palabras de esa longitud, la
 *     horquilla se abre de uno en uno ([MAX_LENGTH_SPREAD]). Fuera, siempre: la correcta, lo que ya está
 *     en pantalla y cualquier palabra que sea la correcta sin tildes («esta» para «está», «ano» para
 *     «año»): a esa distancia una marca de un píxel no se ve, y la falsa sería la misma palabra.
 *  2. **Por peldaños**, y todas las falsas del mismo peldaño: las que empiezan y acaban como la correcta
 *     (su **marco**); si no hay bastantes, las que empiezan igual; si no, las que acaban igual; si no,
 *     cualquiera de la longitud. Un peldaño es una regla para las tres a la vez: con dos del marco y una
 *     que no, la que no está delataría la correcta por eliminación.
 *  3. **Dentro del peldaño, las de silueta más parecida**: se ordenan por cuántas letras, posición a
 *     posición, suben, bajan o se quedan en el cuerpo igual que en la correcta ([envelope]), y se sortean
 *     [count] entre las [TOP_FACTOR]·[count] primeras. Entre las mejores y no las mejores a secas, para que
 *     la correcta no sea la única opción que se parece a todas las demás —el «centro» del conjunto, que
 *     se adivina sin haber visto nada— y para que la misma palabra no lleve siempre las mismas falsas.
 *
 * Las letras de dentro quedan al azar: eso es lo que la pregunta mide. Lo que una palabra guardada
 * reproduce con su semilla y su `wordPoolId` depende de esto, así que cambiarlo sube
 * `DrillConfig.GENERATOR_VERSION`.
 */
internal object SimilarWords {
    /** Hasta cuánto se abre la horquilla de longitud cuando no hay palabras de la de la correcta. */
    private const val MAX_LENGTH_SPREAD = 8

    /** Entre cuántas de las de silueta más parecida se sortean las falsas, por cada una que hace falta 🟦. */
    const val TOP_FACTOR = 2

    /**
     * 🟦 Las letras que **suben** del cuerpo de la palabra: las astas y las que llevan una marca encima
     * —tilde, diéresis, virgulilla—, que a distancia también sobresalen.
     */
    private const val ASCENDERS = "bdfhklt" + "áéíóúüñ"

    /** 🟦 Las letras que **bajan**. */
    private const val DESCENDERS = "gjpqy"

    private const val UP = 'A'
    private const val DOWN = 'D'
    private const val BODY = 'x'

    /** Los peldaños, del más parecido al menos: qué comparten las falsas con la correcta. */
    private val TIERS: List<(String, String) -> Boolean> = listOf(
        { like, word -> like.first() == word.first() && like.last() == word.last() },
        { like, word -> like.first() == word.first() },
        { like, word -> like.last() == word.last() },
        { _, _ -> true },
    )

    /**
     * [count] palabras distintas de [words], parecidas a [like], ninguna de [exclude] ni igual a [like] con o
     * sin tildes. Falla si el conjunto no da ni para las de la longitud abierta al máximo.
     */
    fun choose(
        like: String,
        exclude: Set<String>,
        words: WordPool,
        count: Int,
        draws: SeededDraws,
    ): List<String> {
        require(count >= 0) { "se pidieron $count falsas" }
        if (count == 0) return emptyList()
        val bareLike = bare(like)
        for (spread in 0..MAX_LENGTH_SPREAD) {
            val range = maxOf(1, like.length - spread)..(like.length + spread)
            val candidates = words.ofLength(range)
                .filter { it != like && it !in exclude && bare(it) != bareLike }
                .distinctBy(::bare)
            if (candidates.size < count) continue
            for (tier in TIERS) {
                val tiered = candidates.filter { tier(like, it) }
                if (tiered.size >= count) return closest(like, tiered, count, draws)
            }
        }
        throw IllegalArgumentException("no hay $count palabras parecidas a «$like» en el conjunto ${words.id}")
    }

    /**
     * [count] de [candidates], sorteadas entre las [TOP_FACTOR]·[count] de silueta más parecida a [like]. El
     * orden de los empates lo decide el sorteo, no la lista.
     */
    private fun closest(
        like: String,
        candidates: List<String>,
        count: Int,
        draws: SeededDraws,
    ): List<String> {
        val target = envelope(like)
        val ranked = draws.shuffled(candidates).sortedByDescending { envelopeAgreement(target, envelope(it)) }
        val top = ranked.subList(0, minOf(ranked.size, TOP_FACTOR * count))
        return draws.sample(top, count)
    }

    /**
     * La silueta de [word]: por cada letra, si sube ([UP]), baja ([DOWN]) o se queda en el cuerpo
     * ([BODY]). «casa» es `xxxx`; «lobo», `AxAx`; «playa», `DAxDx`.
     */
    fun envelope(word: String): String = buildString(word.length) {
        for (char in word) {
            append(
                when (char) {
                    in ASCENDERS -> UP
                    in DESCENDERS -> DOWN
                    else -> BODY
                },
            )
        }
    }

    /** Cuántas posiciones, desde el principio, tienen la misma silueta en las dos. */
    private fun envelopeAgreement(
        a: String,
        b: String,
    ): Int {
        var agreement = 0
        for (i in 0 until minOf(a.length, b.length)) if (a[i] == b[i]) agreement++
        return agreement
    }

    /** [word] sin tildes, diéresis ni virgulillas: la secuencia de letras que se percibe a distancia. */
    fun bare(word: String): String = Normalizer.normalize(word, Normalizer.Form.NFD)
        .filterNot { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }
}
