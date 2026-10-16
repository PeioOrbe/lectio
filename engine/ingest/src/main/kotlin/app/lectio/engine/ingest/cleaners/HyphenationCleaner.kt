package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.ChangedSpan
import app.lectio.engine.ingest.CleanResult
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextCleaner
import app.lectio.engine.ingest.TextLine
import java.text.Normalizer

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
 *
 * Precisión de la fase 2, salida del fixture `notas-al-pie` (20-09-2026): la regla 3 pide que las dos
 * partes tengan al menos [minCompoundPart] letras. Con la lista de 50.000 formas, `co` y `pistas`
 * están las dos, y «co-
pistas» se quedaba como compuesto con confianza 1. Una primera parte de una
 * o dos letras casi nunca es un compuesto: es el final de un renglón. Con la guarda, esos cortes caen
 * en la regla 4 y se proponen para confirmar (docs/10 §62b), sin aplicarse solos. La contrapartida es
 * que un compuesto real de parte corta, como `ex-libris`, se propone unir y el usuario lo rechaza;
 * `ex-marido` no se ve afectado, porque `exmarido` está en la lista y lo une la regla 1.
 */
fun rejoinHyphenated(
    prev: String,
    next: String,
    lexicon: HyphenLexicon,
    plausibility: SyllablePlausibility,
    minCompoundPart: Int = MIN_COMPOUND_PART,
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
        // 3) ambas partes son palabras completas del léxico, y ninguna tan corta que sea un prefijo → compuesto
        left.length >= minCompoundPart && next.length >= minCompoundPart && known(left) && known(next) ->
            Rejoin.Keep(hyphenated)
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
    /** Letras mínimas de cada parte para que la regla 3 vea un compuesto ([rejoinHyphenated]). */
    val minCompoundPart: Int = MIN_COMPOUND_PART,
) {
    init {
        require(autoJoinThreshold in 0.0..1.0) { "umbral de unión fuera de [0, 1]: $autoJoinThreshold" }
        require(minCompoundPart >= 1) { "partes de menos de una letra: $minCompoundPart" }
    }
}

/** Tres letras: `co-`, `re-` o `in-` son prefijos o finales de renglón, no la mitad de un compuesto. */
const val MIN_COMPOUND_PART: Int = 3

/**
 * Palabras cortadas por guion a final de línea (docs/05 §3.4, [CleanerIds.HYPHENATION]).
 *
 * Recorre el flujo del cuerpo ([BodyFlow]): una línea cuyo texto acaba en un guion pegado a una
 * letra (no en « -» ni en una raya) y que no acaba párrafo se decide con la primera palabra de la
 * siguiente línea de cuerpo, aunque esté en otra página y haya notas al pie en medio. La palabra de
 * antes pierde los signos de apertura (`«concen-`) y la de después los de cierre (`tración»,`).
 *
 * Después recorre, cada uno por su lado, el flujo de las notas al pie y el de la bibliografía, con
 * las mismas reglas: una nota no debe quedar «concen- tración» (revisión de la fase 2,
 * 19-09-2026). Cada flujo se une solo consigo mismo, así que una línea de nota nunca se une con
 * una de cuerpo, y una nota con la siguiente tampoco: la última línea de cada una acaba párrafo.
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
 * Cuatro casos que las cinco reglas no ven:
 *
 * - Un **compuesto cortado por una sílaba** («franco-ale-» / «mán», o «teó-» / «rico-práctico»): se
 *   deciden solo los dos tramos que toca el corte («ale-» / «mán», «teó-» / «rico») y se conservan
 *   los guiones del compuesto, a un lado o a los dos: «franco-alemán», «teórico-práctico». La lista
 *   de frecuencias no trae formas con guion, así que con el compuesto entero ninguna regla
 *   reconocería la unión.
 * - Un guion que **cierra un inciso** abierto con « -», en los textos que escriben la raya como
 *   guion («—Ven aquí -dijo él-» / «y no tardes»): no corta ninguna palabra, y el salto queda para
 *   la reconstrucción de párrafos. Solo se toma por corte si la unión se aplicaría sola (la regla 1:
 *   «-dijo que la concen-» / «tración»). Los incisos se cuentan sobre el párrafo y no sobre la
 *   línea: el « -» que abre el inciso puede estar varias líneas más arriba, y este limpiador corre
 *   antes de la reconstrucción de párrafos (§3.5), así que casi ninguna línea de un PDF trae todavía
 *   su salto decidido. El recuento vuelve a cero al acabar un párrafo, en un título, en una línea en
 *   blanco y en una línea que cierra frase, para que un guion de una lista («- primero») no arrastre
 *   el resto del flujo.
 * - Un **intervalo** entre cifras («entre 1990-» / «1995», «pp. 45-» / «67»): una línea que acaba en
 *   una cifra y un guion, seguida de otra que empieza por cifra. El guion es del texto: se conserva
 *   y las dos partes se unen sin espacio, «1990-1995», como un guion de unión.
 * - El **guion repetido** de la RAE (Ortografía, 2010): cuando la línea se parte justo por el guion
 *   de un compuesto, el guion se escribe al final de una línea y otra vez al principio de la
 *   siguiente («teórico-» / «-práctico»). Se conserva un guion, «teórico-práctico», y se quita el
 *   repetido, pero solo con dos guardas, o el guion de un diálogo se perdería (revisión de la
 *   fase 2, 20-09-2026): no puede haber un inciso abierto con « -» en el párrafo, porque entonces
 *   este guion lo cierra y el de la línea siguiente abre otro parlamento, y el par tiene que ser
 *   creíble como compuesto: la segunda parte en minúscula («teórico-práctico», «físico-químico») o
 *   las dos en mayúscula («Castilla-» / «-La»). Que la primera parte no cierre frase ya lo pide el
 *   guion pegado a una letra («respondió ella.-» no es un corte).
 *
 * [decisions] son las del usuario en la revisión, por [ChangedSpan.key]: true une y false conserva
 * el guion, sea cual sea la propuesta; así el usuario confirma una unión dudosa y también deshace
 * una automática. Un guion blando que el usuario decide conservar se escribe como guion visible. En
 * un guion repetido, false dice que el par no era un compuesto: se conservan los dos guiones y las
 * dos líneas se quedan como estaban, con su salto, y el cambio llega con [ChangedSpan.after] igual
 * a [ChangedSpan.before]. Es la única forma de deshacer el falso positivo de un diálogo que las dos
 * guardas no vean.
 *
 * La clave de cada corte se hace con el [Page.index] de la línea, las dos palabras y el número de
 * veces que el mismo par ha salido antes en esa página, no con posiciones de línea: no la mueven las
 * líneas que aparezcan o desaparezcan delante al apagar un limpiador anterior en la revisión.
 * Las palabras van en NFC, para el léxico y para la clave: sin la normalización (§3.1), un PDF con
 * el texto descompuesto («a» y la tilde combinante) daría otras.
 *
 * Las claves del cuerpo son las de siempre; las de las notas llevan delante `nota:` y las de la
 * bibliografía, `bib:`, para que el mismo par en la misma página sea otro cambio en cada flujo. Lo
 * que sí cambia una clave es apagar un limpiador que decide el papel de una línea: con
 * [CleanerIds.FOOTNOTES] o [CleanerIds.BIBLIOGRAPHY] apagados esas líneas vuelven al cuerpo, su
 * corte pierde el prefijo y la decisión que el usuario había tomado sobre él se queda sin dueño, así
 * que el cambio vuelve a aparecer como propuesta.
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
        val occurrences = HashMap<String, Int>()
        val changes = ArrayList<ChangedSpan>()
        var joins = 0
        var current = doc
        for ((role, keyPrefix) in FLOWS) {
            val flow = BodyFlow.of(current, role)
            val resolved = resolveFlow(flow, keyPrefix, occurrences)
            current = flow.rewrite { i, line ->
                val edited = resolved[i]?.applyTo(line) ?: line
                // el guion repetido de la RAE, al principio de la línea que sigue al corte
                if (resolved[i - 1]?.dropsRepeated == true) edited.withoutLeadingHyphen() else edited
            }
            changes += resolved.values.map { it.change }
            joins += resolved.values.count { it.join }
        }
        return CleanResult(
            doc = current,
            changed = changes,
            confidence = changes.filterNot { it.applied }.minOfOrNull { it.confidence } ?: 1.0,
            affected = joins,
        )
    }

    /**
     * Los cortes de [flow] con su decisión, por el índice de la línea que acaba en el guion. Va
     * línea a línea porque el recuento de incisos abiertos se arrastra de una a la siguiente
     * mientras dure el párrafo.
     */
    private fun resolveFlow(
        flow: BodyFlow,
        keyPrefix: String,
        occurrences: MutableMap<String, Int>,
    ): Map<Int, Resolution> {
        val resolved = LinkedHashMap<Int, Resolution>()
        var asides = 0
        for (i in 0 until flow.size - 1) {
            val cut = HyphenCut.find(flow, i, asides)
            if (cut != null) {
                val proposal = propose(cut)
                val sure = proposal is Rejoin.Join && proposal.confidence >= config.autoJoinThreshold
                if (!cut.closesAside || sure) resolved[i] = resolve(cut, proposal, occurrences, keyPrefix)
            }
            asides = HyphenCut.asidesAfter(flow, i, asides)
        }
        return resolved
    }

    /**
     * La propuesta de §3.4 para [cut]. Un intervalo entre cifras y un guion repetido se conservan
     * siempre. El guion blando siempre es un corte. En un compuesto cortado por una sílaba las reglas
     * se aplican solo a los dos tramos que toca el corte: «ale-» / «mán» en «franco-ale-» / «mán»,
     * «teó-» / «rico» en «teó-» / «rico-práctico», y los dos de dentro si el corte cae entre dos
     * guiones. Sin guion dentro de ninguna de las dos palabras, es [rejoinHyphenated] tal cual.
     *
     * De la propuesta solo se leen el tipo (unir o conservar) y la confianza: el texto que lleva
     * dentro es el de esos dos tramos, no el del compuesto. Las palabras unidas las arma [resolve]
     * desde el corte entero, quitando o conservando el guion del corte, así que los guiones del
     * compuesto («franco-», «-práctico») siguen en su sitio sin que nadie los vuelva a pegar.
     */
    private fun propose(cut: HyphenCut): Rejoin {
        val stem = cut.prev.dropLast(1)
        val inner = stem.lastIndexOf('-')
        // j > 0: un guion delante de todo no es de un compuesto, y `firstWord` tampoco lo deja pasar
        val outer = cut.next.indexOf('-')
        return when {
            cut.range || cut.repeated -> Rejoin.Keep(cut.prev + cut.next)
            cut.soft -> Rejoin.Join(stem + cut.next)
            else -> rejoinHyphenated(
                prev = "${stem.substring(inner + 1)}-",
                next = if (outer > 0) cut.next.substring(0, outer) else cut.next,
                lexicon = lexicon,
                plausibility = plausibility,
                minCompoundPart = config.minCompoundPart,
            )
        }
    }

    private fun resolve(
        cut: HyphenCut,
        proposal: Rejoin,
        occurrences: MutableMap<String, Int>,
        keyPrefix: String,
    ): Resolution {
        val pair = if (cut.repeated) "${cut.prev}|-${cut.next}" else "${cut.prev}|${cut.next}"
        val base = "$keyPrefix${cut.pageIndex}:$pair"
        val seen = occurrences.getOrDefault(base, 0)
        occurrences[base] = seen + 1
        val key = "$base#$seen"

        val joined = cut.prev.dropLast(1) + cut.next
        val hyphenated = cut.prev + cut.next
        val proposedJoin = proposal as? Rejoin.Join
        val confidence = proposedJoin?.confidence ?: (proposal as? Rejoin.Keep)?.confidence ?: 1.0
        val decision = decisions[key]
        val join = decision ?: (proposedJoin != null && confidence >= config.autoJoinThreshold)
        val pending = decision == null && proposedJoin != null && !join
        // conservar el guion de un guion repetido dice que el par no era un compuesto: no se toca nada
        val rejected = cut.repeated && decision == false
        val change = ChangedSpan(
            cleanerId = id,
            key = key,
            pageIndex = cut.pageIndex,
            before = pair,
            after = when {
                rejected -> pair
                join || pending -> joined
                else -> hyphenated
            },
            confidence = if (decision == null) confidence else 1.0,
            applied = !pending,
        )
        return Resolution(cut, join, rejected, change)
    }

    private class Resolution(
        private val cut: HyphenCut,
        /** Se quita el guion. */
        val join: Boolean,
        /** Un guion repetido que el usuario no da por compuesto: la línea y la siguiente no cambian. */
        private val rejected: Boolean,
        val change: ChangedSpan,
    ) {
        /** Si la línea siguiente pierde el guion que la RAE repite al principio. */
        val dropsRepeated: Boolean get() = cut.repeated && !rejected

        fun applyTo(line: TextLine): TextLine {
            if (rejected) return line
            val edited = when {
                join -> line.replaceAt(cut.hyphenAt, "")
                cut.soft -> line.replaceAt(cut.hyphenAt, "-")
                else -> line
            }
            return edited.copy(breakAfter = LineBreak.NONE)
        }
    }
}

/** Un guion a final de línea que puede ser un corte, con las dos palabras que separa. */
private class HyphenCut(
    val pageIndex: Int,
    /** Posición del guion en [TextLine.text]. */
    val hyphenAt: Int,
    /** Guion blando (U+00AD): un corte seguro. */
    val soft: Boolean,
    /** La última palabra de la línea, en NFC, sin signos de apertura y con el guion escrito como `-`. */
    val prev: String,
    /** La primera palabra de la línea siguiente, en NFC, sin signos de cierre ni el guion repetido. */
    val next: String,
    val kind: Kind = Kind.WORD,
) {
    enum class Kind {
        /** Un guion pegado a una letra, que las reglas de §3.4 deciden. */
        WORD,

        /** Como [WORD], pero el párrafo tiene abierto un inciso con « -» que este guion puede estar cerrando. */
        ASIDE,

        /** Un guion entre dos cifras: un intervalo, «1990-1995». */
        RANGE,

        /** La línea siguiente repite el guion, como pide la RAE en un compuesto: «teórico-» / «-práctico». */
        REPEATED,
    }

    val closesAside: Boolean get() = kind == Kind.ASIDE

    val range: Boolean get() = kind == Kind.RANGE

    val repeated: Boolean get() = kind == Kind.REPEATED

    companion object {
        /** El corte que acaba la línea [i] del flujo, con los [asidesOpen] que arrastra el párrafo. */
        fun find(
            flow: BodyFlow,
            i: Int,
            asidesOpen: Int,
        ): HyphenCut? {
            val line = flow.line(i)
            val text = line.text
            val at = text.indexOfLast { !it.isWhitespace() }
            // un hueco entre las páginas elegidas no es un corte de palabra: la 18 y la 25 no se siguen; un
            // título, un cambio de escena o el paso a una cita tampoco (BodyFlow.boundaryAfter)
            val joinsNext = at >= 1 &&
                line.breakAfter != LineBreak.PARAGRAPH &&
                !flow.boundaryAfter(i) &&
                !flow.pageGapAfter(i)
            val found = if (joinsNext) {
                classify(text, at, following = flow.line(i + 1).text.trimStart(), asidesOpen = asidesOpen)
            } else {
                null
            }
            return found?.let { (kind, next) ->
                HyphenCut(
                    pageIndex = flow.page(i).index,
                    hyphenAt = at,
                    soft = text[at] == SOFT_HYPHEN,
                    prev = nfc(lastWord(text, at)) + "-",
                    next = nfc(next),
                    kind = kind,
                )
            }
        }

        /**
         * Qué guion acaba [text] en [at] y cuál es la palabra que lo sigue en [following] (la línea
         * siguiente sin espacios delante), o null si no hay nada que decidir. [asidesOpen] son los
         * incisos que el párrafo trae abiertos de sus líneas anteriores.
         */
        private fun classify(
            text: String,
            at: Int,
            following: String,
            asidesOpen: Int,
        ): Pair<Kind, String>? = when {
            endsInRange(text, at) && following.firstOrNull()?.isDigit() == true ->
                firstWord(following)?.let { Kind.RANGE to it }
            !endsInCut(text, at) -> null
            startsRepeated(following) -> repeated(text, at, following, asidesOpen)
            else -> firstWord(following)?.let {
                (if (text[at] == '-' && openAside(text, at, asidesOpen)) Kind.ASIDE else Kind.WORD) to it
            }
        }

        /**
         * El guion repetido de la RAE («teórico-» / «-práctico») con sus dos guardas, o null si el
         * par no lo es: ni con un inciso abierto con « -» en el párrafo (el guion de la línea
         * siguiente sería el de un diálogo: «…la menor réplica-» / «-Pero no me lo dijiste.») ni con
         * un par que no es creíble como compuesto (la segunda parte en minúscula, o las dos en
         * mayúscula como «Castilla-» / «-La»).
         */
        private fun repeated(
            text: String,
            at: Int,
            following: String,
            asidesOpen: Int,
        ): Pair<Kind, String>? = firstWord(following.substring(1))
            ?.takeUnless { openAside(text, at, asidesOpen) }
            ?.takeIf { isCompound(left = lastWord(text, at), next = it) }
            ?.let { Kind.REPEATED to it }

        /**
         * El último carácter, [at], es un guion con una letra delante, quizá con sus tildes
         * combinantes: en NFD, «rá-» acaba en la tilde (U+0301), no en la «a».
         */
        private fun endsInCut(
            text: String,
            at: Int,
        ): Boolean {
            if (at < 1 || text[at] !in HYPHENS) return false
            var k = at - 1
            while (k > 0 && text[k].isMark()) k--
            return text[k].isLetter()
        }

        /**
         * Cuántos incisos escritos con guion en vez de raya quedan abiertos al acabar la línea [i]
         * del flujo, para la siguiente: los [open] que ya venían más los que abre o cierra su texto.
         * Un fin de párrafo, un título, un cambio de escena o de bloque en medio, una línea en blanco o
         * una línea que cierra frase vuelven a cero, porque un inciso no cruza esas fronteras: así un
         * guion de una lista («- primero»), que abre un inciso que nadie cierra, no arrastra el resto
         * del flujo.
         */
        fun asidesAfter(
            flow: BodyFlow,
            i: Int,
            open: Int,
        ): Int {
            val line = flow.line(i)
            val last = line.text.indexOfLast { !it.isWhitespace() }
            val closed = last < 0 ||
                line.breakAfter == LineBreak.PARAGRAPH ||
                flow.boundaryAfter(i) ||
                line.text[last] in SENTENCE_END
            return if (closed) 0 else asideBalance(line.text, end = last + 1, carried = open)
        }

        private fun nfc(word: String): String = Normalizer.normalize(word, Normalizer.Form.NFC)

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

        private fun Char.isWordChar(): Boolean = isLetterOrDigit() || this == '-' || isMark()

        /** Una marca combinante: la tilde o la diéresis de una letra en NFD. */
        private fun Char.isMark(): Boolean = category == CharCategory.NON_SPACING_MARK ||
            category == CharCategory.COMBINING_SPACING_MARK ||
            category == CharCategory.ENCLOSING_MARK
    }
}

/**
 * La misma línea con el carácter [index] de su texto cambiado por [replacement], dentro del trozo
 * que lo contiene. Los demás trozos no cambian, y el editado conserva su posición y su ancho: el
 * extractor no da el ancho de cada letra, y un guion no mueve el margen que miden los párrafos. Un
 * trozo que se queda vacío desaparece, salvo que sea el único, y con él su ancho: si era el último
 * (el guion en un trozo propio), el borde derecho de la línea retrocede hasta el del anterior.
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

/** El carácter [at], el último de [text], es un guion visible con una cifra delante: «1990-». */
private fun endsInRange(
    text: String,
    at: Int,
): Boolean = text[at] in HYPHENS && text[at] != SOFT_HYPHEN && text[at - 1].isDigit()

/**
 * Si antes de [hyphenAt] queda abierto un inciso escrito con guion en vez de raya (« -dijo él»),
 * contando los [carried] que traen las líneas anteriores del párrafo.
 */
private fun openAside(
    text: String,
    hyphenAt: Int,
    carried: Int,
): Boolean = asideBalance(text, end = hyphenAt, carried = carried) > 0

/**
 * Cuántos incisos quedan abiertos en [text] hasta [end] (excluido), contando los [carried] del
 * párrafo. Lo abre un guion con un espacio delante y una letra detrás, y lo cierra uno pegado a lo
 * anterior y seguido de un espacio, de un signo o del final de la línea («él- y», «él-,», «dijo
 * él-»). Un guion entre dos letras o dos cifras (`teórico-práctico`, `1990-1995`) no abre ni cierra
 * nada.
 */
private fun asideBalance(
    text: String,
    end: Int,
    carried: Int,
): Int {
    var open = carried
    for (p in 1 until end) {
        if (text[p] != '-') continue
        val before = text[p - 1]
        val after = text.getOrElse(p + 1) { ' ' }
        if (before.isWhitespace() && after.isLetter()) {
            open++
        } else if (open > 0 && !before.isWhitespace() && !after.isLetterOrDigit()) {
            open--
        }
    }
    return open
}

/**
 * Si el par de un guion repetido es creíble como compuesto: la segunda parte en minúscula
 * («teórico-» / «-práctico») o las dos en mayúscula («Castilla-» / «-La»). Una segunda parte en
 * mayúscula detrás de una primera en minúscula es la raya de un diálogo escrita con guion.
 */
private fun isCompound(
    left: String,
    next: String,
): Boolean = next[0].isLowerCase() || (next[0].isUpperCase() && left.firstOrNull()?.isUpperCase() == true)

/** El texto, ya sin espacios delante, empieza por un guion visible pegado a una letra: «-práctico». */
private fun startsRepeated(trimmed: String): Boolean = trimmed.length > 1 &&
    trimmed[0] in HYPHENS &&
    trimmed[0] != SOFT_HYPHEN &&
    trimmed[1].isLetter()

/**
 * La línea sin el guion con que empieza su texto, detrás de los espacios: el repetido de la RAE en
 * «-práctico». Los espacios que quedan delante los quita la composición.
 */
private fun TextLine.withoutLeadingHyphen(): TextLine {
    val at = text.indexOfFirst { !it.isWhitespace() }
    return if (at >= 0 && text[at] in HYPHENS) replaceAt(at, "") else this
}

/**
 * Los flujos que se recorren, en este orden, cada uno con el prefijo de sus claves: el cuerpo, las
 * notas al pie y la bibliografía.
 */
private val FLOWS: List<Pair<LineRole, String>> = listOf(
    LineRole.BODY to "",
    LineRole.FOOTNOTE to "nota:",
    LineRole.BIBLIOGRAPHY to "bib:",
)

/** Lo que cierra frase: donde acaba también el inciso que nadie cerró. */
private val SENTENCE_END: Set<Char> = setOf('.', '!', '?', '…')

/** El guion de docs/05 §3.4, el Unicode (U+2010) por si la normalización se apagó, y el blando. */
private val HYPHENS: Set<Char> = setOf('-', Char(0x2010), Char(0x00AD))

/** El guion blando (U+00AD): marca dónde se puede partir una palabra, así que siempre es un corte. */
private val SOFT_HYPHEN: Char = Char(0x00AD)

/** Regla 4: la unión solo es plausible por sus sílabas. */
private const val PLAUSIBLE_JOIN_CONFIDENCE = 0.6

/** Regla 5: ni el léxico ni las sílabas la reconocen; se conserva el guion, sin mucha seguridad. */
private const val UNKNOWN_KEEP_CONFIDENCE = 0.4
