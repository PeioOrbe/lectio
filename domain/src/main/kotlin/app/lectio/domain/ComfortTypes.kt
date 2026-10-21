package app.lectio.domain

/*
 * Los tipos del lector cómodo (fase 11, G580–G585 y G619–G637). La máquina de la sesión cómoda
 * (`ComfortTracker`) recibe un estado y un evento y devuelve el estado siguiente con lo que hay que escribir; el
 * lector produce los eventos y `ComfortSitting` ejecuta los efectos. Aquí solo están los tipos: la conducta vive en
 * la máquina, que es pura y se prueba en JVM.
 *
 * Todo va en **palabras globales** —las de los trozos anteriores, por su `wordCount`, más la palabra dentro del
 * trozo, como en [BookContext] y en [BodyWordMap]— salvo los efectos, que hablan ya en palabras **locales** del
 * trozo: las que guardan los fragmentos, contadas como las cuenta el lector al leer el trozo aparte
 * (`PrepareReading`). El tiempo es el **activo** del cronómetro del lector (G585), en nanosegundos.
 */

/**
 * Una página del lector cómodo, en palabras globales: `[first, end)`.
 *
 * [first] es la palabra que contiene el primer carácter de la página ([BodyWordMap.wordAt]) y [end], la primera de
 * la página siguiente: dos páginas seguidas se tocan sin hueco ni solape, y la última del libro acaba en el total.
 * Las páginas de fin ([PageKind.CHAPTER_END], [PageKind.BOOK_END]) no tienen palabras: `first == end`, la palabra
 * que sigue al capítulo o el total del libro. Una de texto también puede quedarse sin ninguna —un cambio de escena
 * solo en su página—, y entonces pasarla no mide nada.
 */
data class PageSpan(
    val first: Int,
    val end: Int,
    val kind: PageKind = PageKind.TEXT,
) {
    init {
        require(first in 0..end) { "una página va de su primera palabra a la de la siguiente: [$first, $end)" }
        require(kind == PageKind.TEXT || first == end) { "una página de fin no tiene palabras: $kind [$first, $end)" }
    }
}

/** Qué es una página: del cuerpo o una de las dos de fin, que no tienen palabras. */
enum class PageKind {
    /** Una página del cuerpo del libro. */
    TEXT,

    /**
     * «Fin del capítulo» (G609): sale solo si las preguntas del capítulo están listas (G632). Mirar atrás desde ella
     * no vuelve a contar nada, tampoco si la última página del capítulo cruza dos trozos: sin run, atrás desde una
     * página de fin es relectura.
     */
    CHAPTER_END,

    /**
     * «Fin», detrás de la última página (G583): pasar a ella con tiempo cierra el último trozo. Como desde «Fin del
     * capítulo», mirar atrás desde ella no vuelve a contar nada.
     */
    BOOK_END,
}

/**
 * Dónde empieza y acaba cada trozo del libro en palabras globales: con esto la máquina parte una página entre los
 * trozos que toca (G622) y sabe cuándo uno queda leído.
 *
 * [starts] son las palabras de los trozos anteriores a cada uno, por `orderIndex` —así que `starts[0] == 0` y van
 * en orden— y [totalWords], las del libro. Un trozo sin palabras empieza donde el siguiente: no tiene ninguna, y la
 * palabra de su inicio es del siguiente. [starts] no se modifica después de construirlo.
 */
class ChunkBounds(
    val starts: IntArray,
    val totalWords: Int,
) {
    init {
        require(starts.isNotEmpty() && starts[0] == 0) { "el primer trozo empieza en la palabra 0" }
        require((1 until starts.size).all { starts[it - 1] <= starts[it] } && starts.last() <= totalWords) {
            "los trozos van en orden y dentro del libro: ${starts.joinToString()} de $totalWords palabras"
        }
    }

    /** Cuántos trozos tiene el libro. */
    val count: Int get() = starts.size

    /**
     * El trozo de la palabra global [word]: el último que empieza en ella o antes. Acotado a `[0, count - 1]`: lo de
     * antes del libro es del primero, y [totalWords] y lo de después, del último.
     */
    fun chunkOf(word: Int): Int = (firstAbove(starts, word) - 1).coerceIn(0, starts.lastIndex)

    /** La primera palabra global de [chunk]. */
    fun startOf(chunk: Int): Int = starts[chunk]

    /** La palabra global que sigue a [chunk], exclusive: la primera del siguiente, o el total tras el último. */
    fun endOf(chunk: Int): Int = if (chunk == starts.lastIndex) totalWords else starts[chunk + 1]
}

/**
 * Las dos cifras de la máquina, las dos conjeturas 🟦.
 *
 * - [maxWpm]: una página cuenta como leída si estuvo a la vista al menos lo que se tarda en leer sus palabras a
 *   este ritmo (G581, decisión del usuario): `palabras × 60 / 1.000` segundos con el de fábrica. Pasarla antes es
 *   un **salto**, y no cuenta.
 * - [visitCapNanos]: lo más que acredita una visita a una página (G621), 10 minutos: una página olvidada a la vista
 *   no infla el tiempo leído en páginas ni el ritmo de G608.
 */
data class ComfortRules(
    val maxWpm: Int = 1_000,
    val visitCapNanos: Long = 600_000_000_000L,
) {
    init {
        require(maxWpm > 0) { "el tope de ritmo es positivo: $maxWpm" }
        require(visitCapNanos > 0) { "el tope de una visita es positivo: $visitCapNanos" }
    }

    /** Lo que tiene que estar a la vista una página de [words] palabras para contar como leída, en nanosegundos. */
    fun dwellNanos(words: Int): Long = words * NANOS_PER_MINUTE / maxWpm

    private companion object {
        const val NANOS_PER_MINUTE = 60_000_000_000L
    }
}

/**
 * Lo que le pasa al lector cómodo, en el orden en que pasa. [at] es el tiempo **activo** del cronómetro del lector
 * (`ReadingStopwatch`, G585), en nanosegundos: sin el segundo plano, los paneles propios ni la ventana sin foco. Con
 * él se mide cuánto estuvo una página a la vista (G581) y cuánto tiempo lleva cada fragmento (G584).
 */
sealed interface ComfortEvent {
    val at: Long

    /**
     * Se aterriza en [page] con el ancla [anchor], la primera palabra que cuenta de la página. Es **exacta** al abrir
     * el libro en el marcador, al volver del RSVP y con «Ir al primero sin leer»; es `page.first` tras un salto del
     * índice, del deslizador, de la búsqueda, de un marcador o de un subrayado. Cierra la sesión que hubiera abierta,
     * guardando lo que faltaba.
     */
    data class Landed(
        val anchor: Int,
        val page: PageSpan,
        override val at: Long,
    ) : ComfortEvent

    /**
     * Se pasa adelante, a [to]. La página que se deja cuenta desde el ancla si estuvo a la vista el tiempo mínimo
     * ([ComfortRules.dwellNanos]); si no, es un salto. El primer paso que cuenta abre la sesión (G580).
     */
    data class TurnedForward(
        val to: PageSpan,
        override val at: Long,
    ) : ComfortEvent

    /**
     * Se vuelve atrás, a [to]. Atrás no reduce lo visto: el ancla vuelve al suelo ([ComfortState.floor]), así que lo
     * ya contado es relectura y lo que se saltó se puede contar al pasarlo con tiempo. Atrás a una página que empieza
     * en un trozo anterior al de la sesión abierta la cierra (G623); sin sesión y desde una página de fin, nunca.
     */
    data class TurnedBackward(
        val to: PageSpan,
        override val at: Long,
    ) : ComfortEvent

    /**
     * La misma lectura, paginada de nuevo —otra letra, otro tamaño de ventana—: [page] es la página nueva que
     * contiene la primera palabra de la que se veía. No mide nada, y la visita vuelve a empezar: la página nueva puede
     * tener más palabras que la vieja (G581).
     */
    data class Repaginated(
        val page: PageSpan,
        override val at: Long,
    ) : ComfortEvent

    /**
     * Cambió algo de lo que congela la sesión cómoda (regla 6, G586): se guarda y se cierra la sesión, y la siguiente
     * pasada abre otra en la misma palabra, sin avisar. La visita vuelve a empezar: la sesión nueva no se lleva el
     * tiempo que la página estuvo a la vista con la presentación de antes.
     */
    data class PresentationChanged(override val at: Long) : ComfortEvent

    /**
     * El lector deja de verse (`ON_PAUSE`, también al abrir el diccionario): se guarda lo leído con tiempo y la
     * sesión sigue abierta.
     */
    data class Backgrounded(override val at: Long) : ComfortEvent

    /**
     * La sesión del run [run] ya no está abierta —la cerró `closeExpired`, o no se pudo escribir—: la máquina la
     * olvida sin escribir nada y sigue en la misma palabra. Uno de un run que ya no es el abierto no hace nada.
     */
    data class Lapsed(
        val run: Long,
        override val at: Long,
    ) : ComfortEvent

    /**
     * «Entrenar desde aquí» (G605): se guarda lo leído hasta la página anterior y se cierra la sesión. La página a la
     * vista no cuenta, y el RSVP empieza en su primera palabra (G627, [ComfortStep.trainFrom]).
     */
    data class TrainFromHere(override val at: Long) : ComfortEvent

    /** Se sale del lector: se guarda lo que faltaba y se cierra la sesión abierta, sin completar. */
    data class Exited(override val at: Long) : ComfortEvent
}

/**
 * Lo que la máquina pide escribir, en el orden en que hay que hacerlo; lo ejecuta `ComfortSitting`. Cada efecto
 * nombra su [run]: una tirada contigua de palabras de un trozo, que es **una** sesión cómoda (G580).
 *
 * Aquí las palabras son **locales** al trozo, las que guardan los fragmentos (`startWordIndex`, `endWordIndex`), y
 * el trozo es su índice entre los del libro por `orderIndex`, el de [ChunkBounds] y [BodyWordMap].
 */
sealed interface ComfortEffect {
    val run: Long

    /**
     * Abre la sesión del run sobre el trozo [chunk], empezando en su palabra [startWord]. Sale siempre junto al
     * [Save] de su primer fragmento: la apertura es perezosa (G580), y un vistazo o un salto no abren nada.
     */
    data class Open(
        override val run: Long,
        val chunk: Int,
        val startWord: Int,
    ) : ComfortEffect

    /**
     * Guarda un fragmento del run (G584): las palabras [fromWord]..[toWord] del trozo [chunk], **las dos incluidas**,
     * con [activeNanos] de tiempo activo. Nunca es de 0 palabras.
     */
    data class Save(
        override val run: Long,
        val chunk: Int,
        val fromWord: Int,
        val toWord: Int,
        val activeNanos: Long,
    ) : ComfortEffect {
        init {
            require(fromWord in 0..toWord) { "un fragmento tiene al menos una palabra: $fromWord..$toWord" }
            require(activeNanos >= 0) { "el tiempo activo de un fragmento no es negativo: $activeNanos" }
        }
    }

    /**
     * Cierra la sesión del run. [completed] si leyó el trozo entero empezando en la palabra 0; [continuedToEnd] si
     * llegó a su final empezando más adelante (G581, como el RSVP de corrido). Nunca las dos: `SessionLifecycle.finish`
     * tampoco las admite.
     */
    data class Finish(
        override val run: Long,
        val completed: Boolean,
        val continuedToEnd: Boolean,
    ) : ComfortEffect {
        init {
            require(!(completed && continuedToEnd)) { "un trozo se completa o se continúa hasta el final, no las dos" }
        }
    }
}

/**
 * El run abierto: la sesión cómoda de un trozo mientras se pasan sus páginas. Sus palabras son **globales**.
 *
 * - [id]: lo nombra en los efectos y en [ComfortEvent.Lapsed].
 * - [chunk]: el trozo, por su índice.
 * - [startWord]: la primera palabra de la sesión, la de su [ComfortEffect.Open].
 * - [savedEnd]: hasta dónde hay fragmentos guardados, exclusive: `[startWord, savedEnd)`.
 * - [frontier]: hasta dónde se ha leído con tiempo, exclusive; es el ancla de la máquina mientras el run sigue
 *   abierto.
 * - [pendingNanos]: el tiempo activo de `[savedEnd, frontier)`, todavía sin guardar.
 */
data class ComfortRun(
    val id: Long,
    val chunk: Int,
    val startWord: Int,
    val savedEnd: Int,
    val frontier: Int,
    val pendingNanos: Long,
)

/**
 * El estado de la máquina entre dos eventos.
 *
 * - [anchor]: desde qué palabra global cuenta la página a la vista. Nunca está antes de `page.first`, y con un run
 *   abierto es su [ComfortRun.frontier]. Es siempre `max(page.first, floor)`: el suelo, o la primera palabra de la
 *   página si se llegó a ella saltando.
 * - [page]: la página a la vista.
 * - [shownAt]: desde cuándo se ve la página tal como se ve —el último aterrizaje, paso de página, repaginación o
 *   cambio de «Aa»—, en tiempo activo, como [ComfortEvent.at].
 * - [run]: el run abierto, o null; nunca hay más de uno.
 * - [nextRun]: el id del siguiente run. Solo crece, así que un [ComfortEvent.Lapsed] de un run viejo no se confunde
 *   con el abierto.
 * - [floor]: el **suelo**. Todo lo anterior a él ya se contó en esta visita o quedaba antes del aterrizaje, y nada de
 *   lo que hay desde él se ha contado todavía. Nunca está después de [anchor]: los dos son el mismo salvo tras un
 *   salto, que lleva el ancla a la página siguiente y deja el suelo donde estaba, para que volver atrás deje contar
 *   la página saltada. Con un run abierto es también su frontera. Por defecto es [anchor], que es lo que vale al
 *   aterrizar.
 */
data class ComfortState(
    val anchor: Int,
    val page: PageSpan,
    val shownAt: Long,
    val run: ComfortRun?,
    val nextRun: Long,
    val floor: Int = anchor,
)

/**
 * Lo que devuelve un paso de la máquina: el estado siguiente, los efectos que hay que ejecutar en orden y, tras
 * [ComfortEvent.TrainFromHere], [trainFrom]: la palabra global donde empieza el RSVP, la primera de la página a la
 * vista (G627). null con cualquier otro evento.
 */
data class ComfortStep(
    val state: ComfortState,
    val effects: List<ComfortEffect>,
    val trainFrom: Int? = null,
)

/**
 * Un fragmento leído en páginas, para el ritmo del libro (G608): cuántas palabras se pasaron con tiempo y en cuánto
 * tiempo activo. Es un hecho para estimar «quedan aprox. N min del capítulo»; nunca se enseña como un WPM (regla 2).
 */
data class ComfortPaceSample(
    val words: Int,
    val activeMillis: Long,
)

/**
 * Lo leído en páginas de un libro, para su ritmo (G608): los [limit] fragmentos cómodos más recientes de `textId`,
 * **el último primero**, de cualquier sesión —también de la que sigue abierta—. Lo da `:data:sessions` sobre
 * `SessionDao.recentComfortReadingOf`; los umbrales que los filtran son de `ComfortPace`.
 */
fun interface ComfortHistory {
    suspend fun recent(
        textId: String,
        limit: Int,
    ): List<ComfortPaceSample>
}

/**
 * Un capítulo tal como lo usa el lector cómodo: el índice, la búsqueda, las marcas y «Fin del capítulo».
 *
 * - [index]: su orden, desde 0.
 * - [segmentId]: su segmento CHAPTER; null en un texto sin capítulos, que es entonces **uno** solo, con el cuerpo
 *   entero.
 * - [label]: su etiqueta, como la guardó `SegmentPlanner` («Parte I · Capítulo 1»); vacía sin título.
 * - [bodyStart] y [bodyEnd]: `[charStart, charEnd)` del cuerpo; sin capítulos, `[0, body.length)`.
 * - [firstWord] y [endWord]: sus palabras globales, `[firstWord, endWord)`; su «Fin del capítulo» es
 *   `[endWord, endWord)`.
 */
data class BookChapter(
    val index: Int,
    val segmentId: String?,
    val label: String,
    val bodyStart: Int,
    val bodyEnd: Int,
    val firstWord: Int,
    val endWord: Int,
)
