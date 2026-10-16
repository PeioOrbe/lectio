package app.lectio.domain

import app.lectio.core.model.FixationLimits
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TimingModeId
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.engine.orp.OrpResolver
import app.lectio.engine.tokenizer.LanguageProfile
import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer
import kotlinx.coroutines.flow.first

/**
 * Todo lo que el lector necesita para presentar un texto: el texto, sus tokens y la
 * configuración ya congelada. La disposición de ítems y el plan se construyen en la pantalla,
 * después de medir qué palabras caben (docs/04 §3.2): no dependen de nada más.
 */
@Suppress("LongParameterList") // es un contenedor: todo lo que el lector necesita, de una vez
class ReadingMaterial(
    val text: TextRecord,
    val content: String,
    val tokens: List<Token>,
    val snapshot: SessionConfigSnapshot,
    /** Los ajustes vigentes al preparar, para lo que no se congela: WPM inicial, paso, límites. */
    val preferences: UserPreferences,
    /**
     * El trozo que se lee (docs/05 §5): [content] es entonces solo su texto. null en el texto entero,
     * que es como se leían los textos de la fase 1 y como se retoman sus sesiones.
     */
    val segment: TextSegmentRecord? = null,
    /** Dónde cae [segment] entre los trozos del texto, para enseñarlo antes de empezar. */
    val chunkPosition: ChunkPosition? = null,
    /**
     * Dónde cae [segment] en el libro —capítulo, palabras de antes y mapa de páginas (fase 9)—, para
     * situar cualquier palabra del trozo con [BookContext.placeAt] sin volver a la base. null en el texto
     * entero y en el bloque de calibración, que no son un trozo de ningún libro.
     */
    val book: BookContext? = null,
) {
    init {
        /*
         * El invariante del que depende la guarda de los trozos: la sesión copia `text.id` en
         * `textId` y `segment.id` en `segmentId` (SessionLifecycle.start), y `TextDao.hasReadSegments`
         * busca las sesiones que leyeron un trozo **de ese texto** por su `segmentId`. Ni `textId` ni
         * `segmentId` son claves ajenas (docs/03 §2.1), así que nada en la base lo impone: un material
         * con el trozo de otro texto dejaría una sesión que la guarda no ve, y volver a trocear el
         * texto del trozo la dejaría apuntando a nada.
         */
        require(segment == null || segment.textId == text.id) {
            "el trozo ${segment?.id} no es del texto ${text.id}"
        }
    }

    /**
     * El mismo material con otra configuración congelada. Lo usan los modos que presentan algo
     * distinto de lo que dicen los ajustes —la página del modo 5 y del modo 1, que no usan la letra
     * del RSVP—, para que la sesión congele lo que de verdad se aplicó (regla 6).
     */
    fun withSnapshot(snapshot: SessionConfigSnapshot): ReadingMaterial =
        ReadingMaterial(text, content, tokens, snapshot, preferences, segment, chunkPosition, book)

    val sentenceIndices: IntArray = OrpResolver.sentenceIndices(tokens)
    val sentenceCount: Int = if (tokens.isEmpty()) 0 else sentenceIndices.last() + 1
}

/** El trozo [index] (desde 0) de [total], con la etiqueta de su capítulo. */
data class ChunkPosition(
    val index: Int,
    val total: Int,
    /**
     * El título del capítulo del trozo, tal como lo puso [PlannedSegment.label]: vacío en un texto sin
     * títulos y también en los trozos anteriores al primero. La pantalla no pinta nada cuando está
     * vacía: ni hueco ni separador suelto.
     */
    val label: String,
)

/**
 * Prepara la lectura de un texto: lo tokeniza con el perfil de lengua y congela los ajustes en
 * un snapshot (docs/03 §2.3). Si la estrategia ORP es A/B, sortea la semilla de la alternancia
 * y la deja en el snapshot: es lo que permite reconstruir el reparto dos años después (el
 * sorteo es del motor y no depende de la versión de Kotlin). Una sesión que se retoma pasa su
 * snapshot [frozen] y no se congela nada nuevo: lo que se presenta es lo que la sesión guarda.
 *
 * Desde la fase 2 se lee por trozos (docs/05 §5, docs/10 §68d): con [segmentId], el material es solo
 * ese trozo y la sesión lo guarda en `segmentId`. Sin él, el texto entero, como en la fase 1. Con el
 * trozo va también su lugar en el libro ([ReadingMaterial.book], fase 9), que cuesta una consulta más:
 * la de los capítulos.
 *
 * [adjust] retoca el snapshot **recién congelado** antes de devolverlo: es por donde el programa de
 * niveles impone la presentación de su nivel (docs/07 §6, `LevelPresentation.applyTo`) sin que el
 * lector tenga que saber qué campos toca. No se aplica a [frozen]: una sesión retomada se presenta
 * con lo que guardó, y lo guardado ya pasó por aquí cuando nació.
 */
class PrepareReading(
    private val texts: TextRepository,
    private val settings: SettingsRepository,
    private val profile: LanguageProfile,
    private val seeds: SeedSource,
) {
    suspend operator fun invoke(
        textId: String,
        segmentId: String? = null,
        frozen: SessionConfigSnapshot? = null,
        adjust: (SessionConfigSnapshot) -> SessionConfigSnapshot = { it },
    ): ReadingMaterial {
        val text = requireNotNull(texts.get(textId)) { "no existe el texto $textId" }
        val whole = texts.content(textId)
        val segment = segmentId?.let { id ->
            requireNotNull(texts.segment(id)) { "no existe el trozo $id" }.also {
                require(it.textId == textId) { "el trozo $id no es del texto $textId" }
            }
        }
        // El texto del trozo, sin el salto que lo separa del siguiente: el mismo cada vez, que es lo
        // que permite retomar una sesión por el índice de palabra (G17).
        val content = segment?.let { whole.substring(it.charStart, it.charEnd).trim() } ?: whole
        val chunks = segment?.let { texts.segments(textId, SegmentKind.CHUNK) }.orEmpty()
        val position = segment?.let { seg ->
            ChunkPosition(index = chunks.indexOfFirst { it.id == seg.id }, total = chunks.size, label = seg.label)
        }
        // el lugar en el libro sale de los mismos segmentos que la ficha (BookProgresses): los dos dicen lo mismo
        val book = segment?.let { seg ->
            BookContext.of(text, chunks, texts.segments(textId, SegmentKind.CHAPTER), seg)
        }
        // coherentes también aquí: el lector compara con lo coherente, y un fichero de ajustes viejo
        // que no lo fuera haría reabrir la sesión (G12) cada vez que la app vuelve al primer plano
        val prefs = settings.preferences.first().coherent()
        val snapshot = frozen ?: run {
            val seed = if (usesAbStrategy(prefs.orpEnabled, prefs.orpStrategyId)) seeds.nextSeed() else null
            adjust(SessionConfigSnapshot.of(prefs, lexiconId = profile.lexicon.id, orpAbSeed = seed))
        }
        return ReadingMaterial(
            text = text,
            content = content,
            tokens = Tokenizer(profile).tokenize(content),
            snapshot = snapshot,
            preferences = prefs,
            segment = segment,
            chunkPosition = position,
            book = book,
        )
    }

    /**
     * El material del bloque de calibración (docs/08 §7): el texto fijo de [CalibrationText] con
     * los ajustes vigentes forzados a lo que la medición necesita: modo constante, sin ORP, tema
     * oscuro (donde la marca blanca contrasta), 400 WPM y **una palabra por ítem**. No hay sesión
     * que congelar, pero el snapshot se construye igual porque el lector lo lee.
     *
     * Lo de una palabra por ítem llegó con la fase 4: sin forzarlo, quien tuviera grupos en sus
     * ajustes calibraría un bloque del modo 4, con menos ítems y duraciones de grupo, y el informe
     * de docs/08 §7 ya no mediría lo mismo que mide en cualquier otro móvil.
     */
    suspend fun calibration(): ReadingMaterial {
        val prefs = settings.preferences.first().coherent().copy(
            timingMode = TimingModeId.CONSTANT,
            orpEnabled = false,
            readerTheme = ReaderTheme.DARK,
            defaultWpm = CalibrationText.WPM,
            wordsPerFixation = FixationLimits.MIN_WORDS_PER_FIXATION,
        )
        val content = CalibrationText.CONTENT
        return ReadingMaterial(
            text = CalibrationText.record(),
            content = content,
            tokens = Tokenizer(profile).tokenize(content),
            snapshot = SessionConfigSnapshot.of(prefs, lexiconId = profile.lexicon.id, orpAbSeed = null),
            preferences = prefs,
        )
    }
}
