package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.ChangedSpan
import app.lectio.engine.ingest.CleanResult
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextCleaner
import app.lectio.engine.ingest.TextLine

/**
 * El léxico que dice si una unión es una palabra (docs/05 §3.4). Es la lista de frecuencias de la
 * dificultad, pero entera: las 50.000 formas de FrequencyWords 2018 y no las 5.000 de P7, que
 * dejarían fuera muchas palabras cortadas de verdad (decidido al abrir la fase 2, 19-09-2026). La
 * conecta quien construye la cadena; el motor solo pregunta.
 */
fun interface HyphenLexicon {
    /** [lowercaseWord] llega en minúsculas, como están las formas de la lista. */
    fun contains(lowercaseWord: String): Boolean
}

/**
 * Si una palabra que no está en el léxico podría ser española por sus sílabas (docs/05 §3.4,
 * regla 4). Quien construye la cadena la conecta con `SpanishSyllables.isPlausible`, que cierra el
 * hueco H6 (docs/09 §4).
 */
fun interface SyllablePlausibility {
    /** [word] llega en minúsculas: que una sílaba sea posible no depende de las mayúsculas. */
    fun isPlausible(word: String): Boolean
}

/** Qué hacer con una palabra partida por un guion a final de línea (docs/05 §3.4). */
sealed class Rejoin {
    /** La primera parte no acababa en guion: no hay nada que unir. */
    data object NoChange : Rejoin()

    /** Guion de corte: se quita, y las dos partes forman [joined]. */
    data class Join(
        val joined: String,
        val confidence: Double = 1.0,
    ) : Rejoin()

    /** Guion de unión: se conserva, y las dos partes forman una sola palabra, [hyphenated]. */
    data class Keep(
        val hyphenated: String,
        val confidence: Double = 1.0,
    ) : Rejoin()
}

/**
 * La decisión de docs/05 §3.4 con sus cinco reglas en su orden: distinguir el **guion de corte**
 * (`concen-` / `tración`), que se quita, del **guion de unión** (`teórico-práctico`,
 * `Castilla-La Mancha`, `ex-marido`), que se conserva.
 *
 * [prev] es la última palabra de la línea con su guion y [next] la primera de la siguiente, tal
 * como están en el texto. El léxico y la plausibilidad se consultan en minúsculas, porque la lista
 * lo está y porque «Concen-» a principio de frase tiene que unirse igual que «concen-»; la regla 2
 * sí mira la mayúscula de [next], que es de lo que trata. Las partes unidas conservan su forma.
 */
fun rejoinHyphenated(
    prev: String,
    next: String,
    lexicon: HyphenLexicon,
    plausibility: SyllablePlausibility,
): Rejoin {
    if (!prev.endsWith("-")) return Rejoin.NoChange
    val left = prev.dropLast(1)
    val joined = left + next // "concentración"
    val hyphenated = "$left-$next" // "concen-tración"
    fun known(word: String) = lexicon.contains(word.lowercase())

    return when {
        // 1) la unión existe en el léxico y la forma con guion no → unir
        known(joined) && !known(hyphenated) -> Rejoin.Join(joined)
        // 2) la segunda parte empieza por mayúscula → probable nombre compuesto, conservar
        next.firstOrNull()?.isUpperCase() == true -> Rejoin.Keep(hyphenated)
        // 3) ambas partes son palabras completas del léxico → probable compuesto
        known(left) && known(next) -> Rejoin.Keep(hyphenated)
        // 4) la unión no está en el léxico pero produce sílabas válidas → unir con baja confianza
        plausibility.isPlausible(joined.lowercase()) -> Rejoin.Join(joined, PLAUSIBLE_JOIN_CONFIDENCE)
        else -> Rejoin.Keep(hyphenated, UNKNOWN_KEEP_CONFIDENCE)
    }
}

data class HyphenationConfig(
    /**
     * Confianza desde la que una unión se aplica sola (docs/10 §62b). Por debajo queda propuesta:
     * la revisión la resalta y el usuario la confirma en bloque. Es el mismo 0,7 que
     * [CleanResult.LOW_CONFIDENCE].
     */
    val autoJoinThreshold: Double = CleanResult.LOW_CONFIDENCE,
) {
    init {
        require(autoJoinThreshold in 0.0..1.0) { "umbral de unión fuera de [0, 1]: $autoJoinThreshold" }
    }
}

/**
 * Palabras cortadas por guion a final de línea (docs/05 §3.4, [CleanerIds.HYPHENATION]).
 *
 * Recorre el flujo del cuerpo ([BodyFlow]): una línea cuyo texto acaba en un guion pegado a una
 * letra (no en « -» ni en una raya) y que no acaba párrafo se decide con la primera palabra de la
 * siguiente línea de cuerpo, aunque esté en otra página y haya notas al pie en medio. La palabra de
 * antes pierde los signos de apertura (`«concen-`) y la de después los de cierre (`tración»,`).
 *
 * - **Unión** con confianza de al menos [HyphenationConfig.autoJoinThreshold]: la línea pierde el
 *   guion y se une sin espacio ([LineBreak.NONE]): «concentración».
 * - **Unión dudosa** (la regla 4, 0,6): no se aplica del todo. La línea conserva el guion y se une
 *   sin espacio, «concen-tración», que el tokenizador lee como una palabra y no como dos, y el
 *   cambio llega con `applied = false`: es la propuesta que la revisión pide confirmar (docs/10
 *   §62b).
 * - **Conservar**: la línea conserva el guion y se une sin espacio: «teórico-práctico».
 * - Un **guion blando** (U+00AD) a final de línea, que la normalización (§3.1) deja ahí, es un
 *   corte seguro: se quita y se une con confianza 1, sin preguntar al léxico.
 *
 * [decisions] son las del usuario en la revisión, por [ChangedSpan.key]: true une y false conserva
 * el guion, sea cual sea la propuesta; así el usuario confirma una unión dudosa y también deshace
 * una automática. Un guion blando que el usuario decide conservar se escribe como guion visible.
 *
 * La clave de cada corte se hace con el [Page.index] de la línea, las dos palabras y el número de
 * veces que el mismo par ha salido antes en esa página, no con posiciones de línea: sigue siendo la
 * misma aunque en la revisión se apague un limpiador anterior y aparezcan o desaparezcan líneas.
 *
 * [CleanResult.affected] cuenta las uniones aplicadas. [CleanResult.confidence] es la más baja de
 * las uniones que esperan confirmación, o 1 si no hay ninguna.
 */
class HyphenationCleaner(
    private val lexicon: HyphenLexicon,
    private val plausibility: SyllablePlausibility,
    private val config: HyphenationConfig = HyphenationConfig(),
    private val decisions: Map<String, Boolean> = emptyMap(),
) : TextCleaner {
    override val id: String = CleanerIds.HYPHENATION

    override fun clean(doc: DocumentModel): CleanResult {
        val flow = BodyFlow.of(doc)
        val occurrences = HashMap<String, Int>()
        val resolved = LinkedHashMap<Int, Resolution>()
        for (i in 0 until flow.size - 1) {
            val cut = HyphenCut.find(flow, i)
            if (cut != null) resolved[i] = resolve(cut, occurrences)
        }
        val changes = resolved.values.map { it.change }
        return CleanResult(
            doc = flow.rewrite { i, line -> resolved[i]?.applyTo(line) ?: line },
            changed = changes,
            confidence = changes.filterNot { it.applied }.minOfOrNull { it.confidence } ?: 1.0,
            affected = resolved.values.count { it.join },
        )
    }

    private fun resolve(
        cut: HyphenCut,
        occurrences: MutableMap<String, Int>,
    ): Resolution {
        val pair = "${cut.prev}|${cut.next}"
        val base = "${cut.pageIndex}:$pair"
        val seen = occurrences.getOrDefault(base, 0)
        occurrences[base] = seen + 1
        val key = "$base#$seen"

        val joined = cut.prev.dropLast(1) + cut.next
        val hyphenated = cut.prev + cut.next
        val proposal = when {
            cut.soft -> Rejoin.Join(joined)
            else -> rejoinHyphenated(cut.prev, cut.next, lexicon, plausibility)
        }
        val proposedJoin = proposal as? Rejoin.Join
        val confidence = proposedJoin?.confidence ?: (proposal as? Rejoin.Keep)?.confidence ?: 1.0
        val decision = decisions[key]
        val join = decision ?: (proposedJoin != null && confidence >= config.autoJoinThreshold)
        val pending = decision == null && proposedJoin != null && !join
        val change = ChangedSpan(
            cleanerId = id,
            key = key,
            pageIndex = cut.pageIndex,
            before = pair,
            after = if (join || pending) joined else hyphenated,
            confidence = if (decision == null) confidence else 1.0,
            applied = !pending,
        )
        return Resolution(cut, join, change)
    }

    private class Resolution(
        val cut: HyphenCut,
        /** Se quita el guion. */
        val join: Boolean,
        val change: ChangedSpan,
    ) {
        fun applyTo(line: TextLine): TextLine {
            val edited = when {
                join -> line.replaceAt(cut.hyphenAt, "")
                cut.soft -> line.replaceAt(cut.hyphenAt, "-")
                else -> line
            }
            return edited.copy(breakAfter = LineBreak.NONE)
        }
    }
}

/** Un guion a final de línea de cuerpo que puede ser un corte, con las dos palabras que separa. */
private class HyphenCut(
    val pageIndex: Int,
    /** Posición del guion en [TextLine.text]. */
    val hyphenAt: Int,
    /** Guion blando (U+00AD): un corte seguro. */
    val soft: Boolean,
    /** La última palabra de la línea, sin signos de apertura y con el guion escrito como `-`. */
    val prev: String,
    /** La primera palabra de la línea siguiente, sin signos de cierre. */
    val next: String,
) {
    companion object {
        fun find(
            flow: BodyFlow,
            i: Int,
        ): HyphenCut? {
            val line = flow.line(i)
            if (line.breakAfter == LineBreak.PARAGRAPH || flow.headingAfter(i)) return null
            val text = line.text
            val at = text.indexOfLast { !it.isWhitespace() }
            val endsInCut = at >= 1 && text[at] in HYPHENS && text[at - 1].isLetter()
            val next = firstWord(flow.line(i + 1).text)
            return if (endsInCut && next != null) {
                HyphenCut(flow.page(i).index, at, text[at] == SOFT_HYPHEN, lastWord(text, at) + "-", next)
            } else {
                null
            }
        }

        /** Las letras, cifras y guiones de unión pegados delante del guion final: `«concen-` da `concen`. */
        private fun lastWord(
            text: String,
            hyphenAt: Int,
        ): String {
            var start = hyphenAt
            while (start > 0 && text[start - 1].isWordChar()) start--
            return text.substring(start, hyphenAt).trimStart('-')
        }

        /**
         * La primera palabra, hasta el primer signo que no es letra, cifra ni guion de unión:
         * `tración»,` da `tración`. Null si no empieza por letra o cifra (`—dijo`).
         */
        private fun firstWord(text: String): String? {
            val trimmed = text.trimStart()
            val end = trimmed.indexOfFirst { !it.isWordChar() }.let { if (it < 0) trimmed.length else it }
            val word = trimmed.substring(0, end).trimEnd('-')
            return word.takeIf { it.firstOrNull()?.isLetterOrDigit() == true }
        }

        private fun Char.isWordChar(): Boolean = isLetterOrDigit() || this == '-'
    }
}

/**
 * La misma línea con el carácter [index] de su texto cambiado por [replacement], dentro del trozo
 * que lo contiene: los demás trozos, y las medidas de todos, no cambian. Un trozo que se queda
 * vacío desaparece, salvo que sea el único.
 */
private fun TextLine.replaceAt(
    index: Int,
    replacement: String,
): TextLine {
    var start = 0
    val edited = runs.mapNotNull { run ->
        val offset = index - start
        start += run.text.length
        if (offset in run.text.indices) {
            val text = run.text.substring(0, offset) + replacement + run.text.substring(offset + 1)
            run.copy(text = text).takeIf { text.isNotEmpty() || runs.size == 1 }
        } else {
            run
        }
    }
    return copy(runs = edited)
}

/** El guion de docs/05 §3.4, el Unicode (U+2010) por si la normalización se apagó, y el blando. */
private val HYPHENS: Set<Char> = setOf('-', Char(0x2010), Char(0x00AD))

/** El guion blando (U+00AD): marca dónde se puede partir una palabra, así que siempre es un corte. */
private val SOFT_HYPHEN: Char = Char(0x00AD)

/** Regla 4: la unión solo es plausible por sus sílabas. */
private const val PLAUSIBLE_JOIN_CONFIDENCE = 0.6

/** Regla 5: ni el léxico ni las sílabas la reconocen; se conserva el guion, sin mucha seguridad. */
private const val UNKNOWN_KEEP_CONFIDENCE = 0.4
