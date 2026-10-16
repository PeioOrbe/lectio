package app.lectio.domain

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.InteractionType
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.scheduling.TimingRecorder
import app.lectio.engine.tokenizer.Token
import kotlin.math.roundToInt

/**
 * Lo que una sesión acumula bloque a bloque (docs/03 §2.3): qué palabras llegaron a verse, el
 * tiempo activo, los retrocesos, las pausas y los cambios de velocidad. Releer cuesta tiempo pero
 * no suma palabras (hueco G1): [wordsPresented] cuenta palabras distintas, y una palabra cuenta
 * cuando se ve el ítem que la empieza, no una pausa o un trozo que la siguen.
 *
 * El WPM nominal de la sesión es la media de los WPM pedidos, ponderada por el tiempo nominal
 * que se presentó con cada uno: las repeticiones no lo rebajan. Al retomar, lo guardado se repone
 * con [restoreAggregates] y solo se suma lo nuevo.
 *
 * Los caracteres de cada palabra ([charsPresented]) son sus letras y cifras, como
 * `TextMetrics.charCount` (docs/04 §7.3): sin guiones ni signos internos, así que «teórico-práctico»
 * suma 15 y no 16. Por eso hace falta [text], el texto sobre el que se hicieron [tokens]: el token
 * dice dónde está la palabra, no qué letras tiene. Hasta la fase 2 se sumaba la longitud del núcleo,
 * que con la misma palabra daba otra unidad que la del texto.
 *
 * Vive en el ViewModel del lector mientras dura la sesión; [RecordBlock] lo lee al cerrar cada
 * bloque y [SessionLifecycle.finish] al cerrar la sesión.
 */
class SessionProgress(
    private val tokens: List<Token>,
    private val items: RsvpItems,
    /** El texto que se presenta, el de `ReadingMaterial.content`: el que se tokenizó. */
    text: String,
) {
    private val words: List<Token> = tokens.filter { it.isWord }
    private val shown = BooleanArray(words.size)

    /** Letras y cifras de cada palabra, contadas una vez. */
    private val wordChars = IntArray(words.size) { w ->
        val t = words[w]
        (t.start until t.end).count { text[it].isLetterOrDigit() }
    }

    // lo restaurado de una sesión retomada no se vuelve a contar; lo nuevo se suma encima
    private var restoredWords = 0
    private var restoredChars = 0
    private var restoredSyllables = 0
    private var newWords = 0
    private var newChars = 0
    private var newSyllables = 0

    var activeNanos: Long = 0L
        private set
    var backtrackCount: Int = 0
        private set
    var pauseCount: Int = 0
        private set
    var speedAdjustCount: Int = 0
        private set
    var blockCount: Int = 0
        private set
    var timingValid: Boolean = true
        private set
    var timingJitterP95Nanos: Long = 0L
        private set

    /** Σ WPM pedido × tiempo nominal de cada segmento, y la suma de esos tiempos. */
    private var weightedWpmNanos = 0L
    private var weightNanos = 0L

    /** La media de los WPM pedidos, ponderada por el tiempo nominal presentado con cada uno; 0 sin nada. */
    val nominalWpm: Int get() = if (weightNanos <= 0L) 0 else (weightedWpmNanos.toDouble() / weightNanos).roundToInt()

    /** Tiempo nominal de todo lo mostrado en la sesión: el peso de [nominalWpm]. Se guarda para retomar. */
    val nominalNanos: Long get() = weightNanos

    val wordCount: Int get() = words.size
    val wordsPresented: Int get() = restoredWords + newWords
    val charsPresented: Int get() = restoredChars + newChars
    val syllablesPresented: Int get() = restoredSyllables + newSyllables

    /** Palabras del texto entero que aún no se han visto; -1 si se vieron todas. */
    val firstUnseenWord: Int get() = shown.indexOfFirst { !it }

    /**
     * Que al reponer una sesión o un paso ([restore], [restoreStep]) los extremos de sus fragmentos
     * cubrían palabras que no se vieron: un salto hacia delante (→) dentro de un fragmento, que solo
     * guarda su primera y su última palabra (docs/03 §2.4). No se sabe **cuáles** son, así que
     * [firstUnseenWord] no las ve y se sigue retomando donde se retomaba; pero la lectura ya no se puede
     * dar por completa ([sawEverything]). Solo lo pone [noteRestoredCoverage]: una sesión que no se
     * repuso lo sabe palabra a palabra por [shown].
     */
    private var unlocatedGap = false

    /**
     * Si se vieron todas las palabras del texto: ninguna sin ver ([firstUnseenWord] < 0) y ningún hueco
     * sin situar de lo repuesto. Es lo que decide si una lectura se cierra completa o, en una
     * continuación, terminada (G18): un salto hacia delante deja palabras sin ver y la saca del
     * análisis, también si entre medias el sistema mató el proceso (docs/04 §7.3, docs/00 P1).
     */
    val sawEverything: Boolean get() = firstUnseenWord < 0 && !unlocatedGap

    /** Índice de la última palabra que se ha visto, o -1. */
    val lastSeenWord: Int get() = shown.indexOfLast { it }

    /**
     * Marca como vistas las palabras [from]..[to], ambas incluidas, sin contarlas: para retomar
     * una sesión, cuyos recuentos llegan por [restoreAggregates]. Un rango vacío no marca nada.
     */
    fun markSeen(
        from: Int,
        to: Int,
    ) {
        for (w in from.coerceAtLeast(0)..to.coerceAtMost(words.size - 1)) shown[w] = true
    }

    /**
     * Comprueba lo que acaba de marcar la reposición ([restore], [restoreStep]) contra lo que se vio de
     * verdad, y anota el hueco que no se puede situar ([unlocatedGap]).
     *
     * [counted] es cuántas palabras dice lo guardado que se vieron: las heredadas sin contar de una
     * continuación más el `wordsPresented` de la fila, que cuenta palabras **distintas** con la misma
     * regla que [TallyBuilder] —todas las de cada ítem que llegó a verse—, la misma con que un fragmento
     * fija sus extremos. Si los extremos marcaron más, hubo palabras dentro de ellos que nadie vio.
     *
     * Antes se mira cada fragmento por separado ([fragments]): su `wordsPresented` son las palabras
     * distintas que vio **él**, así que un fragmento que vio todas las de sus extremos no tiene saltos
     * dentro. Si ninguno los tiene, no hay hueco, aunque la cuenta de arriba no cuadre: es lo que pasa
     * cuando una continuación empezó dentro de un grupo, o retrocedió por debajo de su palabra de
     * partida, y la reposición hereda menos palabras de las que la sesión dio por vistas al abrirse. Las
     * dos condiciones a la vez dejan un error, y es el conservador: un salto que otro fragmento volvió a
     * ver por un retroceso sigue contando como hueco si la cuenta tampoco cuadra (docs/00 P1).
     */
    internal fun noteRestoredCoverage(
        counted: Int,
        fragments: List<BlockRecord>,
    ) {
        val skippedInside = fragments.any {
            it.startWordIndex >= 0 && it.wordsPresented < it.endWordIndex - it.startWordIndex + 1
        }
        if (skippedInside && shown.count { it } > counted) unlocatedGap = true
    }

    /** Repone los agregados guardados de una sesión que se retoma. */
    fun restoreAggregates(a: ProgressAggregates) {
        restoredWords = a.words
        restoredChars = a.chars
        restoredSyllables = a.syllables
        activeNanos = a.activeNanos
        weightedWpmNanos = a.nominalWpm.toLong() * a.weightNanos
        weightNanos = a.weightNanos
        backtrackCount = a.backtracks
        pauseCount = a.pauses
        speedAdjustCount = a.speedAdjusts
        blockCount = a.blocks
        timingValid = a.timingValid
        timingJitterP95Nanos = a.jitterP95Nanos
    }

    fun count(type: InteractionType) {
        when (type) {
            InteractionType.BACK -> backtrackCount++
            InteractionType.PAUSE -> pauseCount++
            InteractionType.SPEED_UP, InteractionType.SPEED_DOWN -> speedAdjustCount++
            InteractionType.RESUME, InteractionType.FORWARD, InteractionType.RESTART -> Unit
            // Una marca de relectura NO suma a los retrocesos, aunque docs/10 §58c la llame «la
            // versión barata de una regresión». `backtrackCount` significa «volvió una frase
            // atrás» en los modos con marcapasos y significaría «tocó la pantalla» en el modo 1:
            // la misma columna con dos sentidos según el modo es justo lo que no se puede analizar
            // dos años después. La marca queda en `interaction_event` con su tipo, y quien la
            // quiera contar consulta esa tabla.
            InteractionType.REREAD_MARK -> Unit
        }
    }

    /** Incorpora un bloque cerrado. Devuelve lo que vio: palabras distintas, con sus caracteres y sílabas. */
    fun addBlock(
        recorder: TimingRecorder,
        segments: List<SegmentDraft>,
        activeNanos: Long,
        jitterP95Nanos: Long,
        valid: Boolean,
    ): BlockTally {
        val tally = TallyBuilder(BooleanArray(words.size))
        // un grupo trae todas sus palabras, no solo la primera: si no, un bloque de quinientas
        // palabras agrupadas de cinco en cinco registraría cien (y con él el WPM de la regla 2)
        for (i in 0 until items.size) {
            if (recorder.wasShown(i)) items.wordsOf(i).forEach { tally.see(it) }
        }
        this.activeNanos += activeNanos
        for (seg in segments) {
            val nanos = recorder.nominalNanosShown(seg.index)
            weightedWpmNanos += seg.nominalWpm * nanos
            weightNanos += nanos
        }
        blockCount++
        timingValid = timingValid && valid
        timingJitterP95Nanos = maxOf(timingJitterP95Nanos, jitterP95Nanos)
        return BlockTally(tally.words, tally.chars, tally.syllables)
    }

    /** Las palabras distintas que vio un bloque, y las que la sesión aún no había visto. */
    private inner class TallyBuilder(private val seenInBlock: BooleanArray) {
        var words = 0
        var chars = 0
        var syllables = 0

        fun see(w: Int) {
            if (w < 0 || seenInBlock[w]) return
            seenInBlock[w] = true
            words++
            chars += wordChars[w]
            syllables += this@SessionProgress.words[w].syllables
            if (!shown[w]) {
                shown[w] = true
                newWords++
                newChars += wordChars[w]
                newSyllables += this@SessionProgress.words[w].syllables
            }
        }
    }
}

/** Lo que un bloque llegó a mostrar: palabras distintas y sus caracteres y sílabas (docs/04 §7.3). */
data class BlockTally(
    val words: Int,
    val chars: Int,
    val syllables: Int,
)

/** Lo acumulado por una sesión, tal como se guardó (docs/03 §2.3). */
data class ProgressAggregates(
    val activeNanos: Long,
    val words: Int,
    val chars: Int,
    val syllables: Int,
    val nominalWpm: Int,
    /** Con qué peso entra [nominalWpm] en la media al seguir sumando bloques: el tiempo que lo respalda. */
    val weightNanos: Long,
    val backtracks: Int,
    val pauses: Int,
    val speedAdjusts: Int,
    val blocks: Int,
    val timingValid: Boolean,
    val jitterP95Nanos: Long,
)
