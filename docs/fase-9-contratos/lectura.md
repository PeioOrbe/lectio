# Área 1: lectura de corrido, progreso (capítulo, página y %) y el gancho que dispara la cola del modelo (fase 9, rama fase-9-llm-aplicado)

## Decisiones
- D1. «Leer de corrido» es lo que hace «Seguir leyendo» sobre un texto PROPIO (`!text.isCurated`): la tarjeta del inicio, «Retomar» de una sesión libre suya y el botón principal de la ficha. No es un ajuste de UserSettings ni va al snapshot. Porqué: el usuario no quiere decidir nada; un ajuste global alcanzaría también al corpus curado; y encadenar no cambia cómo se presenta ninguna sesión (la regla 6 no aplica, igual que con «la sesión que Entrenar ofrece primero», docs/03 §2.3). Abrir un trozo de la lista de la ficha y «Repetir» siguen yendo trozo a trozo, con su resumen y sus preguntas. CONTRADICE docs/07 §7.4 (resumen tras cada trozo) y §8 (tarjeta «Capítulo 3 · trozo 2 de 5») para textos propios: hay que reescribirlas.
- D2. Nunca va de corrido: (a) un texto curado, porque su primera lectura gasta variantes que solo sirven como medida (docs/06 §2.5, regla 8); (b) una sesión del programa con nivel, porque su cierre va al cuestionario (docs/07 §6, ReaderProgram.afterClose MEASURE); (c) un paso de una sesión con plan (StepSession); (d) el modo 1, porque su medida es el cronómetro hasta «He terminado», va derecho a las preguntas y es la condición de control. Encadenan los modos 2–4 (RSVP) y el 5 (guiado), que van los dos por FreeSession/ReaderViewModel. El modo 5 de corrido no tiene botón propio en esta fase: solo lo tiene una sesión guiada que se retoma (así la ficha no crece).
- D3. Una sesión por trozo, como hasta ahora. Encadenar es cerrar la sesión del trozo y abrir la del siguiente DENTRO del mismo ReaderViewModel, sin navegar y sin resumen. Navegar, como hace «Siguiente trozo», crearía una entrada de pila y un ViewModel por trozo y perdería la suma de la tanda. La tanda (en el código `sitting`) es solo la suma que el resumen enseña al parar, y no se guarda. Porqué: la sesión es la unidad de medida (docs/03 §2.3) y el trozo la del libro; meter varios trozos en una sesión rompería segmentId y completed.
- D4. Entre dos trozos: carga, la cuenta atrás 3·2·1 de siempre (tiempo no medido: el reloj arranca en CountdownFinished) y, sobre ella, la línea «Capítulo · página N de M · P %». Si el trozo abre un capítulo con título, el título va en grande. No hay ningún delay nuevo (regla 4) ni se compila el trozo siguiente mientras se presenta (docs/02 §5). La línea también sale en el panel. Durante PRESENTING no se pinta nada (docs/07 §2.1).
- D5. Velocidad. El primer trozo de cada tanda pide `SuggestedStart(genre, mode, allowProbe = false)` con papel STANDARD: sin preguntas no hay sondeo, el mismo criterio del KDoc de SuggestedStart y de docs/07 §7.1, y el sondeo anunciado sigue en pie para la próxima sesión que sí pueda llevarlo. Los trozos siguientes heredan el WPM en curso (`Carried(word = 0, wpm)`) sin volver a preguntar: un salto de velocidad a mitad de libro no lo ha pedido nadie.
- D6. De corrido no hay preguntas por trozo. Cada sesión se cierra «sin medir», el adaptativo la recibe como NOT_MEASURED (solo mueve la fatiga, AdaptiveSteps.feedsCurve/isMeasuredIn) y no se programan sondas, que solo se programan al escribir comprensión (ScheduleRetentionOnClose). Medir sigue a un toque: se abre un trozo desde la ficha.
- D7. Parar es el diálogo de salida con su propio texto («¿Parar aquí?»). Confirmarlo guarda el fragmento, cierra incompleta la sesión del trozo y enseña el RESUMEN DE LA TANDA: el WPM real de la tanda (Σ palabras / Σ tiempo activo) con «Comprensión: sin medir» al lado (regla 2), las palabras, el tiempo, los trozos terminados, la línea de lugar y los botones «Seguir leyendo» y «Terminar». Al final del libro sale el mismo resumen con «Responder las preguntas del libro», que lleva a un destino del área 2. Salir sin confirmar sigue siendo el punto de guardado de siempre (G17): la sesión queda abierta.
- D8. Retomar otro día. La ventana de 30 min no cambia (docs/10 §103). Dentro de ella, «Seguir leyendo» retoma la MISMA sesión abierta de ese trozo (FreeSession mira `SessionLifecycle.resumable()`), que todavía puede completarse. Fuera de ella abre una sesión NUEVA que empieza en la palabra exacta: una continuación. Ampliar la ventana no sirve, porque una sesión que dura días no describe ni un dispositivo ni una sentada.
- D9. Una continuación es una sesión que empieza en la palabra N>0 de su trozo: la de «Seguir leyendo», la de G12 y la de un cambio de refresco (G18). Hereda como vistas las palabras 0..N−1 sin contarlas (`SessionProgress.markSeen`, que ya existe). `completed` no cambia de significado (docs/03 §2.3, G18: vio el trozo entero en esta sesión), así que una continuación NUNCA es completa. Queda fuera del análisis y NO PUEDE MEDIR COMPRENSIÓN INMEDIATA, porque preguntaría por palabras leídas otro día. Las guardas que ya existen no se tocan: canMeasure = completed (ReaderViewModel:493), ComprehensionViewModel.kt:179 e isMeasuredIn.
- D10. Hace falta columna v11: `continuedToEnd` INTEGER NOT NULL DEFAULT 0 en `session` y en `session_step`, que es su espejo. Marca la continuación que llega al final del trozo con todas sus palabras vistas. El progreso del libro (trozos leídos, seguir o repetir, la cola de los planes y la biblioteca) pasa a leer `completed = 1 OR continuedToEnd = 1`. Sin ella, cada tanda dejaría para siempre un trozo «sin leer», y los planes lo leerían como si fuera virgen (docs/07 §7.1). Las filas viejas quedan a 0, y ese 0 no es un valor por defecto: es el hecho de la v10, cuya regla no dejaba que ninguna continuación terminara un trozo. `completed` y `continuedToEnd` son excluyentes.
- D11. El marcador de la palabra NO es una columna: se deriva de lo que ya se guarda. El trozo es `ReadingSuggestion.continueWith`. La palabra es la siguiente al `endWordIndex` del fragmento más reciente de ese trozo, acotada a `wordCount − 1`; sale de una consulta nueva sobre session_block ⨝ session_step que usa índices ya existentes. Así hay una sola fuente de verdad, que viaja en el respaldo junto con las sesiones.
- D12. Se precisa la regla de seguir (docs/05 §5.3, docs/10 §70d): una relectura a medias de un trozo que YA está terminado no mueve el marcador, porque no es «dónde te quedaste» en el libro. En ese caso se sigue por el primer trozo sin leer tras el último terminado. Es coherente con docs/07 §7.1 («ningún paso relee»). Cambia Library.kt:329-332.
- D13. Progreso. El porcentaje va por palabras: (palabras de los trozos anteriores + palabra) / palabras de todos los trozos, redondeado hacia abajo y 100 solo al terminar. El capítulo es la ETIQUETA de su título tal como la guardó SegmentPlanner, no un ordinal: el preámbulo sin título también es un capítulo, y «Parte I · Capítulo 1» ya dice lo que dice el libro. Si no hay título, no se nombra capítulo. El fin del libro es que no quede ningún trozo sin leer DETRÁS del actual (`TextOverview.nextToReadAfter`).
- D14. Mapa de páginas. Solo se calcula para un PDF con geometría importado desde la v11, porque el original no se guarda (docs/10 §28a). Es una función pura en :engine:ingest que alinea anclas —las primeras 40 letras o cifras del cuerpo de cada página del documento LIMPIO (`pipeline.cleaned`), buscadas en orden y dentro de una ventana— con el cuerpo final, ya con limpiadores y edición. Se guarda por índice de PALABRA global y no de carácter, en `text.pageMap` (TEXT, «pm1:p,w;…»), así que el lector, la ficha y el inicio lo leen solo con los segmentos, sin cargar el cuerpo. Página = índice del original + 1 «de» `sourcePageCount`: con un rango sigue siendo la del PDF original, que no es la numeración impresa.
- D15. Centinela de `pageMap`: 'UNKNOWN' en los PDF anteriores a la v11 (no se calculó), NULL en lo que no tiene páginas (pegado, TXT, MD, curado) y «pm1:» vacío en un PDF donde no se encontró ninguna ancla. Si el ancla de una página no aparece porque el texto se editó, la página no entra y sus palabras se atribuyen a la anterior. El error es de ±1 página y solo en zonas editadas; es una conjetura 🟦 y va a docs/01. Reimportar un PDF viejo no rellena el mapa: fuera de la fase, como pidió el usuario.
- D16. El gancho de la cola del modelo es `PresentationGate` en :domain, sostenido por `PresentationWindowEffects` (core/ui/presentation/PresentationWindow.kt:25-42), que ya llevan el lector (con su resumen), el modo 1, la calibración y los ejercicios. El área 2 escucha `PresentationGate.process.released` (emite cuando sale el último que presentaba) para encolar su trabajo de WorkManager, y su trabajador llama a `awaitIdle()` antes de cada petición y antes de tratar cada respuesta. Así «ninguna llamada al modelo con un bloque en curso» (docs/08 §8, criterio 3) se cumple por construcción en toda pantalla que mide tiempo, sin tocar ReaderViewModel ni ConventionalViewModel, y el lector no depende del área 2. Mientras se ve el resumen de la tanda el lector sigue compuesto, así que la cola corre al salir de él.
- D17. El lector avisa del final del libro con `ReaderEvent.BookQuestions(textId)`; el destino lo declara el área 2. «Retomar» en el inicio abre de corrido (`continuous = true`) una sesión libre, sin nivel, de un texto propio, para que siga encadenando después de retomarla.
- D18. No se añade ninguna columna que marque las sesiones encadenadas, ni un SessionOrigin nuevo: siguen siendo sesiones FREE de un trozo sin comprensión. Un SessionOrigin nuevo alteraría feedsCurve y todos los `when` sobre el origen sin comprarle nada a esta fase. Si el análisis llega a necesitarlo, sería la v12; mientras, se reconocen por el hueco de segundos entre startedAt consecutivos del mismo texto.

## Tipos
// ================= :engine:ingest (Kotlin puro) =================
// engine/ingest/src/main/kotlin/app/lectio/engine/ingest/PageAligner.kt  (NUEVO)
data class PageAlignConfig(
    /** Letras y cifras (plegadas a minúscula) que forman el ancla de cada página. */
    val anchorChars: Int = 40,
    /** Una página con menos letras de cuerpo no tiene ancla fiable y no entra en el mapa. */
    val minAnchorChars: Int = 12,
    /** La búsqueda de la página p no pasa de cursor + factor × (letras de la página anterior localizada + letras de p). */
    val searchWindowFactor: Int = 4,
) { init { require(minAnchorChars in 1..anchorChars && searchWindowFactor >= 1) } }

/** Dónde empieza cada página del original en el cuerpo final: offsets de carácter, las dos listas estrictamente crecientes. */
class PageStarts(val pages: IntArray, val offsets: IntArray) {
    init { require(pages.size == offsets.size) }
    val size: Int get() = pages.size
}

object PageAligner {
    /**
     * [doc] es el documento LIMPIO (`PipelineResult.cleaned`), cuyas páginas conservan el índice del original;
     * [body] es el cuerpo final (ComposedText.body, editado o no). Algoritmo:
     *  1) norm(body) = cada char con isLetterOrDigit(), Character.toLowerCase, e IntArray norm→offset en body;
     *  2) por página, pageNorm = norm de la concatenación de sus líneas LineRole.BODY; si pageNorm.length < minAnchorChars se salta;
     *     ancla = pageNorm.take(anchorChars);
     *  3) se busca el ancla desde el cursor dentro de la ventana; si aparece en j: off = offset(j), retrocediendo hasta el
     *     inicio de su token (mientras body[off-1] no sea espacio), y se registra solo si off > el último registrado;
     *     cursor = j + ancla.length. Si no aparece, la página no entra y el cursor no se mueve.
     * Sin NFC propio: el cuerpo y las líneas vienen ya normalizados por CharacterNormalizer.
     */
    fun align(doc: DocumentModel, body: String, config: PageAlignConfig = PageAlignConfig()): PageStarts
}

// engine/ingest/src/main/kotlin/app/lectio/engine/ingest/PageMap.kt  (NUEVO)
/** Página del original (índice desde 0) → primera palabra del cuerpo (índice de palabra global, el de Token.isWord). */
class PageMap(val pages: IntArray, val firstWords: IntArray) {
    val size: Int
    /** La página de la palabra [wordIndex]: la última entrada con firstWords[i] <= wordIndex; null antes de la primera o sin entradas. */
    fun pageAt(wordIndex: Int): Int?
    /** "pm1:" + "p,w" separados por ';' (vacío tras los dos puntos si size == 0). */
    fun encode(): String
    override fun equals(other: Any?): Boolean   // por contenido
    override fun hashCode(): Int
    companion object {
        const val FORMAT: String = "pm1"
        val EMPTY: PageMap
        /** Cada offset → primera palabra con start >= offset (búsqueda binaria en [wordStarts]); iguales: gana la página posterior; más allá de la última palabra: fuera. */
        fun of(starts: PageStarts, wordStarts: IntArray): PageMap
        /** null con null, "UNKNOWN", otro formato o cualquier cosa mal formada (nunca lanza). */
        fun decode(encoded: String?): PageMap?
    }
}

// ================= :core:model =================
// TextRecord.kt (tras hyphenJoinsApplied):
    /** El mapa de páginas (PageMap.encode) de un PDF importado desde la v11; null = sin páginas; "UNKNOWN" = PDF anterior a la v11. */
    val pageMap: String? = null,
// SessionRecords.kt, SessionRecord (tras planKind, línea 84):
    /** Empezó a mitad de su trozo, continuando otra lectura, y llegó al final con todas las palabras vistas (fase 9). Excluye completed. */
    val continuedToEnd: Boolean = false,
// SessionStepRecord (tras accuracy, ~línea 280):
    val continuedToEnd: Boolean = false,
// mirrorOf (línea 355-387): continuedToEnd = session.continuedToEnd
val SessionRecord.finishedChunk: Boolean get() = completed || continuedToEnd
val SessionStepRecord.finishedChunk: Boolean get() = completed || continuedToEnd

// ================= :core:database (v11) =================
// TextEntity: val pageMap: String? = null        SessionEntity / SessionStepEntity: val continuedToEnd: Boolean = false   (al final)
LectioDatabase.VERSION = 11
val MIGRATION_10_11 = object : Migration(10, 11) { override fun migrate(connection: SQLiteConnection) {
    "ALTER TABLE `text` ADD COLUMN `pageMap` TEXT"
    "UPDATE `text` SET `pageMap` = 'UNKNOWN' WHERE `source` = 'PDF'"
    "ALTER TABLE `session` ADD COLUMN `continuedToEnd` INTEGER NOT NULL DEFAULT 0"
    "ALTER TABLE `session_step` ADD COLUMN `continuedToEnd` INTEGER NOT NULL DEFAULT 0"
    // + las tablas del área 2 (cola del modelo) EN ESTA MISMA migración: un solo dueño de LectioDatabase.kt
} }
// SessionDao: en latestCompletedOfText, completedSegmentIds, observeCompletedSegmentIds y la columna completedSegments de
//   observeReadingSummaries, `completed = 1` → `(completed = 1 OR continuedToEnd = 1)`; readWholeBeforeChunks no cambia.
// BlockDao (NUEVA consulta):
@Query("SELECT b.endWordIndex FROM session_block AS b JOIN session_step AS st ON st.sessionId = b.sessionId AND st.stepIndex = b.stepIndex " +
       "WHERE st.segmentId = :segmentId AND b.endWordIndex >= 0 ORDER BY b.endedAt DESC, b.orderIndex DESC LIMIT 1")
suspend fun lastEndWordOfSegment(segmentId: String): Int?

// ================= :domain =================
// Ports.kt, SessionRepository (tras observeReadingsOf):
    /** El endWordIndex del fragmento más reciente (por endedAt) de cualquier paso que leyó [segmentId]; null sin fragmentos con palabra. */
    suspend fun lastWordReadIn(segmentId: String): Int?          // ABSTRACTA
// Library.kt (nueva extensión junto a nextUnread):
/** El primer trozo sin leer DETRÁS de [segmentId], en orden; null si no queda ninguno (fin del libro) o si el id no es un trozo del texto. */
internal fun TextOverview.nextToReadAfter(segmentId: String): ChunkEntry?     // (public si FreeSession la necesita: :feature:reader la llama → public)

// domain/src/main/kotlin/app/lectio/domain/BookProgress.kt  (NUEVO)
/** Dónde sigue la lectura del libro: un trozo y la primera palabra sin leer de él (índice de palabra dentro del trozo). */
data class ReadingPosition(val chunk: ChunkEntry, val word: Int)
/** Dónde está una palabra en el libro. page desde 1; pageCount = text.sourcePageCount; los dos null sin mapa o sin página localizada. */
data class BookPlace(val chapterLabel: String, val page: Int?, val pageCount: Int?, val percent: Int, val finished: Boolean)
/** Lo que el lector necesita para situar cualquier palabra de su trozo en el libro. */
class BookContext(
    val chapterId: String?,          // capítulo del trozo (el CHAPTER que contiene su charStart); null sin capítulos
    val chapterLabel: String,        // "" sin título
    val firstChunkOfChapter: Boolean,
    val wordsBefore: Int,            // Σ wordCount de los trozos anteriores
    val chunkWords: Int,             // wordCount del trozo
    val totalWords: Int,             // Σ wordCount de todos los trozos
    val pageMap: PageMap?,
    val pageCount: Int?,             // text.sourcePageCount, solo si pageMap no es null ni vacío
) {
    /** global = wordsBefore + word.coerceIn(0, chunkWords); percent = floor(100·min(global,total)/total); finished = global >= total. */
    fun placeAt(word: Int): BookPlace
    companion object {
        /** [chunks] y [chapters]: los segmentos CHUNK y CHAPTER del texto, en cualquier orden. */
        fun of(text: TextRecord, chunks: List<TextSegmentRecord>, chapters: List<TextSegmentRecord>, segment: TextSegmentRecord): BookContext
    }
}
/** La ficha con el marcador y el lugar; position null si está terminado o sin trozos; place «terminado» (100 %) si lo está, null sin trozos. */
data class BookProgress(val overview: TextOverview, val position: ReadingPosition?, val place: BookPlace?)
object BookProgresses { fun of(overview: TextOverview, lastWord: Int?): BookProgress }   // puro: word = (lastWord+1).coerceIn(0, wordCount-1), 0 sin lastWord
class ObserveBookProgress(private val overview: ObserveTextOverview, private val sessions: SessionRepository) {
    operator fun invoke(textId: String): Flow<BookProgress?>   // overview(textId).map { o -> BookProgresses.of(o, o.suggestion.continueWith?.let { sessions.lastWordReadIn(it.segment.id) }) }
}
// PrepareReading.kt: ReadingMaterial(..., chunkPosition: ChunkPosition? = null, val book: BookContext? = null); withSnapshot la conserva.
// SessionLifecycle.kt:
suspend fun finish(session: SessionRecord, completed: Boolean, continuedToEnd: Boolean = false): SessionRecord   // require(!(completed && continuedToEnd))
// domain/src/main/kotlin/app/lectio/domain/PresentationGate.kt  (NUEVO; kotlinx.coroutines, sin Android)
class PresentationGate {
    val holders: StateFlow<Int>
    val isPresenting: Boolean               // holders.value > 0
    fun enter()                             // +1
    fun exit()                              // −1, nunca por debajo de 0
    /** Emite Unit cada vez que se pasa de >0 a 0 (el último que presentaba sale); conflado como todo StateFlow. */
    val released: Flow<Unit>
    suspend fun awaitIdle()                 // vuelve en cuanto holders == 0
    companion object { val process: PresentationGate }   // la del proceso: la sostienen las pantallas y la mira el área 2
}

// ================= :core:ui =================
// core/ui/src/main/kotlin/app/lectio/core/ui/text/BookPlaceLabels.kt  (NUEVO)
data class BookPlaceLabel(val chapter: String, val page: Int?, val pageCount: Int?, val percent: Int, val finished: Boolean)
fun BookPlace.toLabel(): BookPlaceLabel
@StringRes fun bookPlaceTemplate(label: BookPlaceLabel): Int     // puro: finished → book_place_finished; chapter+page → ..._chapter_page_percent; page → ..._page_percent; chapter → ..._chapter_percent; si no → book_place_percent
@Composable fun bookPlaceText(label: BookPlaceLabel): String

// ================= :feature:reader =================
enum class AfterClose { MEASURE, CONTINUE, OFFER_NEXT_CHUNK, SUMMARY }          // ReaderProgram, CONTINUE nuevo (no se persiste)
fun afterClose(program: Boolean, completed: Boolean, readChunk: Boolean, continuous: Boolean = false): AfterClose
    // program && completed → MEASURE; continuous → CONTINUE; readChunk → OFFER_NEXT_CHUNK; si no, SUMMARY
internal sealed interface ContinuousStep { data class Next(val segmentId: String) : ContinuousStep; data object BookEnd : ContinuousStep; data object Unavailable : ContinuousStep }
internal object ContinuousReading {                                             // ContinuousReading.kt (NUEVO)
    fun applies(requested: Boolean, level: LevelDefinition?, text: TextRecord): Boolean   // requested && level == null && !text.isCurated
    fun chapterCard(book: BookContext?, openingWord: Int): String?                       // label si word == 0 && firstChunkOfChapter && label no vacío
    fun summary(textId: String, sessions: List<SessionRecord>, place: BookPlace?, bookFinished: Boolean): SittingSummary
}
// ReaderUiState.kt
data class SittingEnded(val summary: SittingSummary) : ReaderUiState
data class SittingSummary(val textId: String, val wordsPresented: Int, val activeMillis: Long, val achievedWpm: Double,
                          val chunksFinished: Int, val place: BookPlaceLabel?, val bookFinished: Boolean)
// Reading: + val continuous: Boolean = false, + val book: BookContext? = null, + val chapterCard: String? = null
// ReaderIntent: + data object ContinueReading, + data object BookQuestions
// ReaderEvent (ReaderViewModel.kt): + data class BookQuestions(val textId: String) : ReaderEvent
// ReaderUseCases (SessionBinding.kt): + val bookProgress: ObserveBookProgress
// FreeSession: constructor + continuous: Boolean = false; val textId público; var continuous: Boolean (efectivo tras prepare);
//   private var startWord = 0; private var bookmarkWord: Int? = null; private var book: BookContext? = null; private val sitting = ArrayList<SessionRecord>()
//   suspend fun advance(): ContinuousStep; suspend fun stop(): SessionRecord?; fun restartFromBookmark(); fun sittingSessions(): List<SessionRecord>;
//   fun stoppedPlace(): BookPlace?  (book.placeAt(lastSeenWord+1)); fun endPlace(): BookPlace?  (book.placeAt(chunkWords))
// ReaderViewModel.start(textId, segmentId, sessionId, guided = false, levelId = null, stepIndex = null, continuous = false)
// ReaderRoute(..., continuous: Boolean = false, onBookQuestions: (textId: String) -> Unit = {})

// ================= :feature:home / :feature:library / :app =================
ResumeCard(+ val continuous: Boolean = false); ContinueCard(+ val continuous: Boolean = false, + val place: BookPlaceLabel? = null)
HomeMapping.state(entries, progress: BookProgress?, resumable, currentLevel, recentLimit)   // antes: overview: TextOverview?
HomeRoute(+ onReadContinuously: (textId: String) -> Unit; onResumeSession: (sessionId: String, textId: String, continuous: Boolean) -> Unit)
TextDetailContent(+ val continuous: Boolean = false, + val place: BookPlaceLabel? = null, + val anyReading: Boolean = false)
TextDetailIntent.ReadContinuously : data object;  TextDetailRoute(+ onReadContinuously: (textId: String) -> Unit)
Destinations.kt: data class Reader(..., val continuous: Boolean = false)
app/di/ReadingFlowModule.kt: @Provides ObserveBookProgress(observeTextOverview, sessions)

## Tareas
### T1 — engine:ingest — alineación de páginas y mapa de páginas
- crear: ['engine/ingest/src/main/kotlin/app/lectio/engine/ingest/PageAligner.kt', 'engine/ingest/src/main/kotlin/app/lectio/engine/ingest/PageMap.kt', 'engine/ingest/src/test/kotlin/app/lectio/engine/ingest/PageAlignerTest.kt', 'engine/ingest/src/test/kotlin/app/lectio/engine/ingest/PageMapTest.kt']
- modificar: []
- depende de: []

Kotlin puro (regla 1), sin tocar ningún fichero existente. PageAlignConfig, PageStarts y PageAligner.align con las firmas y el algoritmo de «tipos»: normalización letra a letra con su IntArray de vuelta a offsets; ancla de 40 letras o cifras de las líneas LineRole.BODY de cada página, en el orden de doc.pages; búsqueda desde el cursor dentro de la ventana; retroceso hasta el inicio del token (así una palabra cortada entre dos páginas —«concen-»/«tración», unida con LineBreak.NONE por HyphenationCleaner— lleva la página al comienzo de «concentración»); solo se registra un offset estrictamente mayor que el anterior. PageMap con of/pageAt/encode/decode y el formato «pm1:p,w;p,w». decode no lanza nunca: null con null, 'UNKNOWN', otro prefijo o números mal formados. Sin asignaciones por fotograma: esto corre una vez al importar. KDoc en español que diga que los 40/12/4 son conjeturas 🟦 (docs/01) y que la página es la del PDF original, no la impresa. Kover ≥ 85 %.

Tests:
  - Propiedad (kotest-property) de exactitud sin edición: documentos generados de 1 a 40 páginas, con líneas BODY de palabras ÚNICAS (palabra+contador, con tildes), breakAfter SPACE o PARAGRAPH y páginas que solo tienen HEADING o FOOTNOTE. El generador arma a la vez el cuerpo esperado y el offset de la primera línea de cada página; se comprueba que DocumentComposer.compose(doc).body es ese cuerpo y que align da exactamente las páginas con ≥ minAnchorChars letras, en esos offsets.
  - Propiedad de invariantes con vocabulario repetido y cuerpo arbitrario, incluso uno que no tiene nada que ver con el documento: pages y offsets estrictamente crecientes, 0 <= offset < body.length y cada offset en un inicio de token (0 o body[offset-1] es espacio).
  - Propiedad de robustez a la edición: borrar un párrafo al azar del cuerpo. Toda página cuyo ancla no se solape con lo borrado se sigue encontrando, en su offset desplazado; las que sí se solapan faltan y no rompen la monotonía.
  - Ejemplo: una palabra unida por guion entre la página 3 y la 4 lleva la página 4 al inicio de la palabra unida.
  - Ejemplo: un documento vacío o sin cuerpo da PageStarts vacío; una página en blanco no entra.
  - Un rango de páginas (índices 12, 13, 14) conserva los índices del original.
  - PageMap: propiedad de ida y vuelta decode(encode(m)) == m; decode(null), decode("UNKNOWN"), decode("pmX:1,2") y decode("pm1:a,b") dan null; decode("pm1:") da un mapa vacío con pageAt siempre null.
  - PageMap: propiedad de que pageAt no decrece con la palabra, pageAt(firstWords[i]) == pages[i] y pageAt(w < firstWords[0]) == null.
  - PageMap.of: cada offset va a la primera palabra con start >= offset; dos páginas con la misma palabra se quedan con la posterior; un offset más allá de la última palabra no entra.

### T2a — Modelo y base v11: pageMap, continuedToEnd, consultas del progreso y última palabra de un trozo
- crear: ['core/database/src/test/kotlin/app/lectio/core/database/ChunkProgressDaoTest.kt']
- modificar: ['core/model/src/main/kotlin/app/lectio/core/model/TextRecord.kt', 'core/model/src/main/kotlin/app/lectio/core/model/SessionRecords.kt', 'core/database/src/main/kotlin/app/lectio/core/database/entity/TextEntity.kt', 'core/database/src/main/kotlin/app/lectio/core/database/entity/SessionEntity.kt', 'core/database/src/main/kotlin/app/lectio/core/database/entity/SessionStepEntity.kt', 'core/database/src/main/kotlin/app/lectio/core/database/LectioDatabase.kt', 'core/database/src/main/kotlin/app/lectio/core/database/dao/Daos.kt', 'core/database/src/test/kotlin/app/lectio/core/database/MigrationTest.kt']
- depende de: []

Modelo. TextRecord gana pageMap: String? = null después de hyphenJoinsApplied (hacia la línea 150), con un KDoc de sus tres estados: null, 'UNKNOWN' y 'pm1:…'. En SessionRecords.kt, SessionRecord gana continuedToEnd = false después de planKind (línea 84) y SessionStepRecord lo mismo después de accuracy (hacia la 280); mirrorOf (líneas 355-387) lo copia; y se añaden las extensiones finishedChunk para los dos. Son @Serializable, así que el volcado JSON las lleva solo.
Entidades. Los campos van al final, con valor por defecto: TextEntity.kt:125, SessionEntity.kt:134 y SessionStepEntity.kt:126.
LectioDatabase.kt. VERSION = 11 (línea 176); párrafo «Versión 11 (fase 9)» en el KDoc de la clase (tras la línea 90); MIGRATION_10_11 después de MIGRATION_9_10 (línea 459), con el SQL de «tipos» y su KDoc de centinelas (D10, D15); se añade a migrations() (líneas 468-478). Pensada para el SQLite 3.18 de la API 26: solo ALTER ADD COLUMN y un UPDATE simple.
Daos.kt. `completed = 1` → `(completed = 1 OR continuedToEnd = 1)` en las líneas 419, 430, 437 y 476; la 477 (readWholeBeforeChunks) no cambia. Se actualiza el KDoc de las cuatro consultas y BlockDao (línea 701) gana lastEndWordOfSegment.
El 11.json de schemas/ lo genera KSP al compilar: lo compromete quien integra. COORDINACIÓN: las tablas del área 2 entran en la MISMA MIGRATION_10_11; esta tarea es la única dueña de LectioDatabase.kt y Daos.kt.

Tests:
  - MigrationTest 10→11: sembrada una v10 con un texto PDF, uno PASTED, una sesión completada con su paso 0 y un paso de un plan; tras migrar, el PDF tiene pageMap 'UNKNOWN', el pegado NULL, las filas de session y session_step tienen continuedToEnd = 0, ninguna otra columna cambia y la base valida contra 11.json.
  - La guarda que ya existe de «cada salto tiene su migración» sigue pasando con la v11.
  - ChunkProgressDaoTest (Robolectric, Room en memoria), con pasos del mismo texto: A completado, B con continuedToEnd = 1 y C con los dos a 0. completedSegmentIds y observeCompletedSegmentIds dan {A, B}; observeReadingSummaries cuenta completedSegments = 2; latestCompletedOfText devuelve B si es el más reciente.
  - lastEndWordOfSegment: con dos fragmentos del trozo C terminados en t1 < t2 devuelve el endWordIndex del de t2; ignora los fragmentos con endWordIndex = -1 (RecordBlock.NO_WORD) y los de otro trozo; sin fragmentos da null; también encuentra el fragmento de un paso de un plan (stepIndex > 0) que leyó C.
  - TextDao: pageMap sale igual que entró, tanto null como 'pm1:…'.

### T2b — Datos: traductores, repositorios y exportación de las columnas v11
- crear: []
- modificar: ['data/sessions/src/main/kotlin/app/lectio/data/sessions/RoomSessionRepository.kt', 'data/sessions/src/test/kotlin/app/lectio/data/sessions/RoomSessionRepositoryTest.kt', 'data/library/src/main/kotlin/app/lectio/data/library/FileTextRepository.kt', 'data/library/src/test/kotlin/app/lectio/data/library/FileTextRepositoryTest.kt', 'data/export/src/main/kotlin/app/lectio/data/export/SessionCsv.kt', 'data/export/src/main/kotlin/app/lectio/data/export/StepCsv.kt', 'data/export/src/main/kotlin/app/lectio/data/export/VariableDictionary.kt', 'data/export/src/test/kotlin/app/lectio/data/export/CsvTest.kt', 'data/export/src/test/kotlin/app/lectio/data/export/FullJsonTest.kt']
- depende de: ['T2a']

RoomSessionRepository.kt. Los cuatro traductores (líneas 254-340) llevan continuedToEnd en las dos direcciones. Se implementa `override suspend fun lastWordReadIn(segmentId: String): Int? = blocks.lastEndWordOfSegment(segmentId)` con el campo `blocks` de la línea 48. El KDoc de observeCompletedSegmentIds (línea 138) dice «completados o continuaciones terminadas».
FileTextRepository.kt. TextRecord.toEntity (línea 229) y TextEntity.toRecord (línea 252) llevan pageMap; RoomDataImporter usa estos mismos traductores, así que la restauración no se toca.
SessionCsv y StepCsv. Columna nueva `continued_to_end` AL FINAL de la cabecera (no se reordena nada de lo que leen los scripts) y `.flag(session.continuedToEnd)` al final de la fila. El schema.json sale de las cabeceras. VariableDictionary: la variable en sessions.csv y en steps.csv, con este texto: la lectura empezó a mitad de su trozo, continuando otra, y llegó al final con todo visto; un trozo está leído si completed o continued_to_end; las filas anteriores a la v11 dan 0, que es la regla de la v10.
El volcado completo (FullJson) no se toca, porque los registros ya son @Serializable. El esquema del volcado sigue a LectioDatabase.VERSION, y un volcado de la v10 se rechaza con WrongSchema: es la política de siempre, y hay que decirla en el riesgo.

Tests:
  - RoomSessionRepositoryTest: crear y cerrar una sesión READING con continuedToEnd = true; la fila y su paso 0 (espejo) lo guardan, y un update posterior de la sesión no lo pierde.
  - RoomSessionRepositoryTest: lastWordReadIn devuelve el endWordIndex del fragmento más reciente del trozo, incluso si viene del paso de un plan, y null sin fragmentos.
  - FileTextRepositoryTest: pageMap sale igual que entró por save/get y observeAll; null sigue siendo null.
  - CsvTest: sessions.csv y steps.csv acaban en continued_to_end, con valor 1 o 0; el schema.json coincide con las cabeceras, y la guarda que ya compara fichero a fichero pasa; el diccionario nombra la variable.
  - FullJsonTest: ida y vuelta de un volcado con un texto que lleva pageMap y una sesión y un paso con continuedToEnd = true.

### T3a — Dominio: marcador, lugar en el libro y regla de seguir
- crear: ['domain/src/main/kotlin/app/lectio/domain/BookProgress.kt', 'domain/src/test/kotlin/app/lectio/domain/BookProgressTest.kt']
- modificar: ['domain/src/main/kotlin/app/lectio/domain/Ports.kt', 'domain/src/main/kotlin/app/lectio/domain/Library.kt', 'domain/src/main/kotlin/app/lectio/domain/PrepareReading.kt', 'domain/src/test/kotlin/app/lectio/domain/Fakes.kt', 'domain/src/test/kotlin/app/lectio/domain/LibraryTest.kt', 'domain/src/test/kotlin/app/lectio/domain/SegmentPlannerTest.kt']
- depende de: ['T1', 'T2a']

Ports.kt. SessionRepository gana `suspend fun lastWordReadIn(segmentId: String): Int?`, ABSTRACTA, después de observeReadingsOf (línea 244). El KDoc de observeCompletedSegmentIds (línea 235) dice «completados o continuaciones terminadas (continuedToEnd)».
Library.kt. En TextProgress.suggest (líneas 301-316), lastCompleted usa `it.finishedChunk && it.segmentId != null`. En continueWith (líneas 323-337), `unfinished = latest?.takeIf { !it.finishedChunk }?.segmentId?.let { byId[it] }?.takeIf { !it.read }` (D12), y se reescribe el KDoc de ReadingSuggestion (170-173) con la precisión. Se añade la extensión PÚBLICA `TextOverview.nextToReadAfter(segmentId)` después de nextUnread (línea 359), porque :feature:reader la llama.
BookProgress.kt. Tipos de «tipos». BookContext.of busca el capítulo que contiene chunk.charStart, suma los wordCount de los trozos con orderIndex menor y decodifica text.pageMap con PageMap.decode: pageCount solo si el mapa decodifica y no está vacío. BookProgresses.of: position null si continueWith es null; si no, `ReadingPosition(c, (lastWord?.plus(1) ?: 0).coerceIn(0, (c.segment.wordCount - 1).coerceAtLeast(0)))`; place es el de la posición o, si el texto está terminado y tiene trozos, el placeAt(chunkWords) del último trozo, con finished = true. ObserveBookProgress es un map sobre ObserveTextOverview que hace UNA llamada lastWordReadIn por emisión. Solo lo usan el inicio, la ficha y el lector: ObserveTextOverview no cambia de firma, así que los planes y sus falsos no se enteran.
PrepareReading.kt. ReadingMaterial gana `val book: BookContext? = null` después de chunkPosition (líneas 24-38), y withSnapshot (58-59) lo pasa. invoke (98-134): cuando hay segment, reutiliza los `chunks` de la línea 115, pide `texts.segments(textId, SegmentKind.CHAPTER)` y construye BookContext.of(text, chunks, chapters, seg). El material de calibración queda sin book.

Tests:
  - BookProgressTest: wordsBefore es la suma de los trozos anteriores; firstChunkOfChapter; placeAt(0) del primer trozo da 0 %; placeAt(chunkWords) del último da 100 % y finished; propiedad de que el porcentaje no decrece al recorrer las palabras de todos los trozos en orden, con tamaños de trozo aleatorios.
  - BookProgressTest (páginas): con un PageMap la página es pageAt(global) + 1 y pageCount es sourcePageCount; sin mapa, con 'UNKNOWN' o con «pm1:» las dos son null; un texto sin títulos da chapterLabel vacío.
  - BookProgressTest (lector y ficha dicen lo mismo): PrepareReading con los falsos da material.book.placeAt(w) igual a BookProgresses.of(overview, w - 1).place para el trozo de continueWith.
  - BookProgressTest (marcador): lastWord = 199 da word 200; lastWord igual a la última palabra se acota a wordCount - 1; sin fragmentos da 0; con el texto terminado, position es null y place.finished con 100 %.
  - LibraryTest: un paso con continuedToEnd = true cuenta como trozo leído (chunksRead, read, repeat).
  - LibraryTest: una relectura A MEDIAS de un trozo ya terminado, siendo la última lectura, NO es continueWith: se propone el primer trozo sin leer tras el último terminado. Una lectura a medias de un trozo sin terminar sí lo es.
  - LibraryTest: nextToReadAfter se salta los trozos leídos, da null al final (no vuelve al principio aunque haya huecos antes) y da null con un id que no es de un trozo.
  - SegmentPlannerTest, propiedad: la suma de chunk.wordCount es igual a las palabras de Tokenizer(body), y para cada trozo, las palabras de Tokenizer(body.substring(charStart, charEnd).trim()) son su wordCount. Es la condición de la que depende el índice de palabra global del mapa de páginas.
  - Fakes.kt: FakeSessionRepository implementa lastWordReadIn con sus fragmentos y pasos guardados, y observeCompletedSegmentIds con completed || continuedToEnd.

### T3b — Dominio: cierre de una continuación, retomar con prefijo heredado, mapa al importar y la puerta de presentación
- crear: ['domain/src/main/kotlin/app/lectio/domain/PresentationGate.kt', 'domain/src/test/kotlin/app/lectio/domain/PresentationGateTest.kt', 'domain/src/test/kotlin/app/lectio/domain/ContinuationProgressTest.kt']
- modificar: ['domain/src/main/kotlin/app/lectio/domain/SessionLifecycle.kt', 'domain/src/main/kotlin/app/lectio/domain/ResumeProgress.kt', 'domain/src/main/kotlin/app/lectio/domain/ImportDocument.kt', 'domain/src/test/kotlin/app/lectio/domain/ImportDocumentTest.kt']
- depende de: ['T1', 'T2a']

SessionLifecycle.finish (líneas 93-106) gana `continuedToEnd: Boolean = false` con require(!(completed && continuedToEnd)). La rama READING copia `continuedToEnd = continuedToEnd`, y withExclusion ya la deja fuera del análisis porque no está completa; la rama con plan no lo usa. KDoc con D9 y D10.
ResumeProgress.restore (líneas 25-47): antes de marcar los bloques, `blocks.filter { it.startWordIndex >= 0 }.minByOrNull { it.orderIndex }?.startWordIndex?.takeIf { it > 0 }?.let { markSeen(0, it - 1) }`, porque una sesión que empezó en N continúa otra lectura y hereda 0..N-1 sin contarlas; si la sesión se retoma dentro de los 30 minutos, tiene que poder terminar el trozo. restoreStep no se toca.
ImportDocument. En save (líneas 205-221) y newRecord (229-283), si `review.info?.source == TextSource.PDF && review.extracted.meta.hasGeometry`: `val words = Tokenizer(profile).tokenize(body).filter { it.isWord }.map { it.start }.toIntArray()` y `pageMap = PageMap.of(PageAligner.align(snapshot.pipeline.cleaned, body), words).encode()`, al lado de sourcePageCount (línea 278). En cualquier otro caso, null. El camino de reimportar (TextImports.reimported) no rellena nada.
PresentationGate.kt. La clase de «tipos», con MutableStateFlow<Int>. released = holders.map { it > 0 }.distinctUntilChanged().drop(1).filter { !it }.map { }. `companion val process`. El KDoc dice el contrato para el área 2: esperar awaitIdle() antes de cada petición y antes de tratar cada respuesta; nada de trabajo del modelo con un holder dentro (regla 4, docs/08 §8 criterio 3).

Tests:
  - ContinuationProgressTest: una sesión cuyo primer fragmento empieza en N = 120 y llega al final hasta la última palabra, restaurada, da firstUnseenWord == -1. Una normal (primer fragmento en 0) queda igual que antes. Los fragmentos con startWordIndex = -1 se ignoran.
  - ContinuationProgressTest: finish(completed = false, continuedToEnd = true) guarda continuedToEnd, deja completed en false y excludedFromAnalysis en true; finish(true, true) lanza IllegalArgumentException; finish(s, true) sigue igual que antes (continuedToEnd false).
  - PresentationGateTest: enter/enter/exit deja isPresenting true; el segundo exit lo pone a false y released emite UNA vez; exit con 0 no baja de 0 ni emite; awaitIdle suspende mientras hay holders y vuelve al salir el último (runTest); un colector que empieza mientras se presenta recibe la emisión al salir.
  - ImportDocumentTest: un PDF de tres páginas (fixtures de IngestFixtures con geometría) guarda un pageMap que decodifica, con pageAt(0) igual a la primera página con cuerpo y pageAt(la primera palabra de cada página) igual a su índice.
  - ImportDocumentTest: un TXT, un Markdown y un texto que llega como texto (sin DocumentInfo) guardan pageMap null.
  - ImportDocumentTest: con editedText que borra el párrafo de la página 2, el mapa sigue siendo monótono y las páginas 1 y 3 siguen dentro.

### T4 — core:ui y core:i18n: la línea del lugar en el libro y la puerta sostenida por las pantallas que presentan
- crear: ['core/ui/src/main/kotlin/app/lectio/core/ui/text/BookPlaceLabels.kt', 'core/ui/src/test/kotlin/app/lectio/core/ui/text/BookPlaceTextTest.kt', 'core/ui/src/test/kotlin/app/lectio/core/ui/presentation/PresentationGateEffectTest.kt']
- modificar: ['core/ui/src/main/kotlin/app/lectio/core/ui/presentation/PresentationWindow.kt', 'core/i18n/src/main/res/values/strings.xml', 'core/i18n/src/main/res/values-en/strings.xml']
- depende de: ['T3a', 'T3b']

PresentationWindow.kt (líneas 25-42): `PresentationGate.process.enter()` al empezar el DisposableEffect, ANTES del return temprano sin ventana, y `exit()` en los DOS onDispose. Con eso la sostienen el lector (resumen de la tanda incluido), el modo 1, la calibración, los ejercicios y el calentamiento, sin tocar sus rutas. El KDoc explica el porqué (D16).
BookPlaceLabels.kt: BookPlaceLabel, BookPlace.toLabel(), bookPlaceTemplate (pura) y bookPlaceText (@Composable, que elige la plantilla y formatea). Las cinco cadenas book_place_* van a core/i18n (ver «cadenas»), en un bloque con el comentario `<!-- fase 9, área 1: lugar en el libro -->` para facilitar la fusión con las del área 2. El «%» español lleva espacio duro escrito como `&#160;`, no como escape \u (las herramientas lo vuelven invisible).

Tests:
  - BookPlaceTextTest (JVM puro) sobre bookPlaceTemplate: terminado → book_place_finished; con capítulo y página → chapter_page_percent; página sin capítulo → page_percent; capítulo sin página → chapter_percent; nada más que el porcentaje → book_place_percent.
  - BookPlaceTextTest (Robolectric): en ES y EN, «La memoria · página 132 de 300 · 44 %» / «La memoria · page 132 of 300 · 44%».
  - PresentationGateEffectTest (Robolectric con compose): mientras PresentationWindowEffects está compuesto, isPresenting es true; al quitarlo de la composición vuelve a false y released emite; dos efectos a la vez cuentan dos.
  - ForbiddenClaimsTest y la guarda de mismas claves en ES y EN pasan con las cadenas nuevas.

### T5a — feature:reader — lógica de la lectura de corrido (FreeSession, ReaderProgram, ReaderViewModel, estado)
- crear: ['feature/reader/src/main/kotlin/app/lectio/feature/reader/ContinuousReading.kt', 'feature/reader/src/test/kotlin/app/lectio/feature/reader/ContinuousReadingTest.kt', 'feature/reader/src/test/kotlin/app/lectio/feature/reader/ReaderContinuousTest.kt']
- modificar: ['feature/reader/src/main/kotlin/app/lectio/feature/reader/FreeSession.kt', 'feature/reader/src/main/kotlin/app/lectio/feature/reader/ReaderProgram.kt', 'feature/reader/src/main/kotlin/app/lectio/feature/reader/ReaderViewModel.kt', 'feature/reader/src/main/kotlin/app/lectio/feature/reader/ReaderUiState.kt', 'feature/reader/src/main/kotlin/app/lectio/feature/reader/SessionBinding.kt', 'feature/reader/src/test/kotlin/app/lectio/feature/reader/ReaderProgramTest.kt', 'feature/reader/src/test/kotlin/app/lectio/feature/reader/ReaderRig.kt', 'feature/reader/src/test/kotlin/app/lectio/feature/reader/ReaderPorts.kt']
- depende de: ['T3a', 'T3b', 'T4']

SessionBinding.kt. ReaderUseCases (líneas 102-117) gana `val bookProgress: ObserveBookProgress`.
ReaderProgram.kt. AfterClose (líneas 37-46) gana CONTINUE; afterClose (132-140) gana `continuous: Boolean = false`.
FreeSession.kt.
(1) El constructor (líneas 46-55) gana `requestedContinuous: Boolean = false`; textId pasa a público.
(2) prepare (93-121): si requestedContinuous && chosenSegment == null && no se retoma, `tolerantly { use.ensureSegments(textId) }` y `val bp = tolerantly { use.bookProgress(textId).first() }`; `continuous = ContinuousReading.applies(requestedContinuous, level, bp.overview.text)`; se elige `bp.position?.chunk?.segment?.id` (sin posición, ReaderChunks.firstChunk) y, SOLO si es de corrido, bookmarkWord = position.word. Si `use.lifecycle.resumable()` devuelve una sesión FREE, sin nivel y abierta de ESTE texto y ESTE trozo, con mode.canResume, se retoma esa (resumedSession) en vez de continuar. En continuous se ignora el segmentId de la ruta. Después de prepareReading, book = m.book.
(3) open (123-178): palabra de partida = carried?.word ?: bookmarkWord ?: 0. En la rama retomada, startWord = el startWordIndex del primer fragmento con palabra, o 0; restore ya hereda. En la rama nueva y en la de refresco cambiado, startWord = word y, si word > 0, p.markSeen(0, word - 1). La sugerencia (153-157) pasa allowProbe = !continuous.
(4) finish (222-227): allSeen como hoy; completed = allSeen && startWord == 0; continuedToEnd = allSeen && startWord > 0; lifecycle.finish(it, completed, continuedToEnd); se añade a sitting; afterClose(..., continuous).
(5) abandon (189-191) y stop() añaden a sitting la fila cerrada; stop devuelve esa fila.
(6) advance(): relee la ficha (use.observeTextOverview(textId).first()) y nextToReadAfter(segmentId). Si hay siguiente: chosenSegment = Chosen(id), session = null, progress = null, resumedSession = null, role = STANDARD, startWord = 0, bookmarkWord = null, y devuelve Next. Si no, BookEnd. Si la consulta falla, Unavailable.
(7) restartFromBookmark(): chosenSegment = null, session = null, role = null, startWord = 0 y sitting.clear().
(8) stoppedPlace() y endPlace() como en «tipos».
ReaderViewModel.kt.
- La @Inject constructor (líneas 110-140) recibe ObserveBookProgress.
- start (188-210) gana `continuous = false` y lo pasa a FreeSession.
- beginPass (220-223) gana `carried: Carried? = null`, que se pone en la pasada nueva antes de load().
- onCompiled (259-281): Reading con continuous = (binding as? FreeSession)?.continuous == true, book = m.book, y chapterCard = ContinuousReading.chapterCard(m.book, opening.word) solo si es de corrido.
- onIntent (293-307) atiende ContinueReading (restartFromBookmark + beginPass) y BookQuestions (emite ReaderEvent.BookQuestions(textId)).
- ConfirmExit (323-330): de corrido, closeFragment → b.stop() → SittingEnded(ContinuousReading.summary(textId, b.sittingSessions(), b.stoppedPlace(), false)), SIN emitir Exit.
- finishFree (476-507): con CONTINUE no se pinta Finished, sino `when (b.advance())`: Next → `_uiState = Loading; _material = null; beginPass(Carried(0, s.wpm))`; BookEnd → SittingEnded(summary con endPlace(), bookFinished = true); Unavailable → SittingEnded(summary con stoppedPlace(), false).
- warningsShown sigue en true entre trozos.
- ReaderEvent.BookQuestions va junto a los demás eventos (líneas 48-75).
ReaderUiState.kt: SittingEnded, SittingSummary y los tres campos nuevos de Reading, ContinueReading y BookQuestions (ver «tipos»). ContinuousReading.summary: achievedWpm = RecordBlock.wpm(Σ wordsPresented, Σ activeMillis × NANOS_PER_MILLI); chunksFinished = número de sesiones con finishedChunk. El lector no tiene NINGUNA dependencia del área 2.

Tests:
  - ContinuousReadingTest: applies es false con texto curado, con nivel o sin pedirlo, y true en otro caso; chapterCard sale solo con palabra 0, primer trozo del capítulo y etiqueta no vacía; summary suma palabras y tiempo de todas las sesiones (también la parada y la de G12), su WPM sale de las sumas y no es la media de los WPM, y chunksFinished cuenta las completas y las continuedToEnd.
  - ReaderProgramTest: afterClose con continuous da CONTINUE, salvo program && completed, que sigue dando MEASURE; sin continuous, los resultados de siempre.
  - ReaderContinuousTest (ReaderRig, texto propio de 3 trozos): al terminar el trozo 1 no se llega a Finished; carga el trozo 2 con el WPM que había al final del 1; la sesión 1 queda completed = true y continuedToEnd = false; SuggestedStart se consulta una sola vez, con allowProbe = false, y el papel es STANDARD aunque el bucket anuncie un sondeo.
  - ReaderContinuousTest: parar a mitad del trozo 2 (RequestExit + ConfirmExit) da SittingEnded con las sumas de las dos sesiones y bookFinished = false; la sesión 2 queda cerrada con completed = false y continuedToEnd = false; no se emite ni Exit ni Measure.
  - ReaderContinuousTest: ContinueReading abre una sesión 3 NUEVA en la palabra siguiente a la última vista (runner.currentWord y Reading.resumed); al llegar al final queda completed = false y continuedToEnd = true, y la ficha da el trozo 2 por leído.
  - ReaderContinuousTest (otro día): con el reloj adelantado más de 30 minutos, un ViewModel nuevo con start(continuous = true) y sin trozo cierra la sesión vieja y abre otra en la palabra exacta.
  - ReaderContinuousTest (dentro de la ventana): con un punto de guardado (WentToBackground) y un ViewModel nuevo antes de 30 minutos, se retoma la MISMA sesión, que al terminar queda completed = true.
  - ReaderContinuousTest (final del libro): al acabar el último trozo sale SittingEnded con bookFinished = true y place.finished; BookQuestions emite ReaderEvent.BookQuestions(textId).
  - ReaderContinuousTest (capítulo): la cuenta atrás de un trozo que abre un capítulo con título lleva chapterCard == título; la de uno a mitad de capítulo, null.
  - ReaderContinuousTest (curado): un texto curado con continuous = true se lee trozo a trozo, con Finished y canMeasure = true al terminar.
  - ReaderContinuousTest (G12 de corrido): cambiar el ORP a mitad del trozo cierra y reabre en la misma palabra; al final, esa sesión queda continuedToEnd = true y la tanda sigue.
  - ReaderPorts.kt: MemorySessions implementa lastWordReadIn y observeCompletedSegmentIds con finishedChunk. ReaderRig construye ReaderUseCases con ObserveBookProgress.

### T5b — feature:reader — pantallas: resumen de la tanda, tarjeta de capítulo, línea de lugar, diálogo de parar y la ruta
- crear: ['feature/reader/src/main/kotlin/app/lectio/feature/reader/components/SittingSummaryScreen.kt', 'feature/reader/src/main/kotlin/app/lectio/feature/reader/components/ChapterCard.kt', 'feature/reader/src/test/kotlin/app/lectio/feature/reader/SittingScreenshotTest.kt']
- modificar: ['feature/reader/src/main/kotlin/app/lectio/feature/reader/ReaderScreen.kt', 'feature/reader/src/main/kotlin/app/lectio/feature/reader/ReaderRoute.kt', 'feature/reader/src/main/kotlin/app/lectio/feature/reader/components/ControlSheet.kt', 'feature/reader/src/main/res/values/strings.xml', 'feature/reader/src/main/res/values-en/strings.xml']
- depende de: ['T5a', 'T4']

ReaderScreen.kt.
- El `when` (líneas 79-87) gana la rama `is ReaderUiState.SittingEnded -> SittingSummaryScreen(state.summary, onIntent)`.
- La cuenta atrás (134-146), si !state.started: de corrido, ChapterCard(state.chapterCard) centrado encima del ancla, cuando lo hay, y arriba la línea bookPlaceText(state.book.placeAt(state.runner.currentWord).toLabel()), con el mismo estilo tenue que ChunkPositionLabel; si no es de corrido, ChunkPositionLabel como hoy.
- ExitDialog (478-499) pasa a ExitDialog(planned, continuous, onIntent): de corrido, título, cuerpo y confirmación reader_continuous_stop_*, y cancelación I18nR.reader_exit_cancel.
- Nada se recompone por fotograma (.claude/rules/compose.md): la línea solo se lee en la cuenta atrás y en el panel.
ControlSheet.kt (61/79): de corrido, la línea de lugar arriba del panel, con runner.currentWord leído al componerse.
SittingSummaryScreen. El título es reader_sitting_title_stopped o _book_end, y debajo la línea de lugar. Las filas son las de BlockSummaryScreen, a las que se ACOMPAÑA sin tocarlas: «WPM real» con I18nR.reader_summary_wpm_real, «Comprensión» con reader_summary_comprehension_unmeasured justo debajo (regla 2), palabras, tiempo y reader_sitting_chunks. Luego la nota reader_sitting_unmeasured_note. Botones: si paró, «Seguir leyendo» (ContinueReading) y «Terminar» (Leave); al final del libro, «Responder las preguntas del libro» (BookQuestions), su nota reader_sitting_book_questions_note y «Terminar».
ReaderRoute.kt. La función (61-85) gana `continuous: Boolean = false` y `onBookQuestions: (textId: String) -> Unit = {}`; se pasa continuous a start y a la clave de LaunchedEffect. ReaderHost (121-161) colecciona ReaderEvent.BookQuestions. El KDoc explica el modo de corrido.
Cadenas: las reader_continuous_* y reader_sitting_*.

Tests:
  - SittingScreenshotTest (Roborazzi con LectioScreenshots.options): resumen de una tanda parada y del final del libro, en tema oscuro, con la línea de lugar; la cuenta atrás con la tarjeta de capítulo y la línea; el diálogo de parar. Los PNG los graba quien integra (recordRoborazziDebug).
  - Test de pantalla (Robolectric): en SittingEnded el WPM real sale SIEMPRE con «sin medir» al lado (regla 2); con bookFinished no sale «Seguir leyendo» y sí «Responder las preguntas del libro»; sin bookFinished, al revés.
  - Test de pantalla: en una lectura que no es de corrido la cuenta atrás sigue enseñando ChunkPositionLabel, y las capturas de ChunkScreenshotTest no cambian.
  - ForbiddenClaimsTest y la guarda de mismas claves pasan.

### T6 — feature:library — «Seguir leyendo» de corrido en la ficha, con capítulo, página y %
- crear: []
- modificar: ['feature/library/src/main/kotlin/app/lectio/feature/library/TextDetailUiState.kt', 'feature/library/src/main/kotlin/app/lectio/feature/library/TextDetailMapping.kt', 'feature/library/src/main/kotlin/app/lectio/feature/library/TextDetailViewModel.kt', 'feature/library/src/main/kotlin/app/lectio/feature/library/TextDetailScreen.kt', 'feature/library/src/main/kotlin/app/lectio/feature/library/TextDetailRoute.kt', 'feature/library/src/main/res/values/strings.xml', 'feature/library/src/main/res/values-en/strings.xml', 'feature/library/src/test/kotlin/app/lectio/feature/library/FakeRepositories.kt', 'feature/library/src/test/kotlin/app/lectio/feature/library/TextDetailMappingTest.kt', 'feature/library/src/test/kotlin/app/lectio/feature/library/TextDetailViewModelTest.kt', 'feature/library/src/test/kotlin/app/lectio/feature/library/TextDetailScreenshotTest.kt']
- depende de: ['T3a', 'T4']

TextDetailViewModel (líneas 44-52 y 131-137) recibe ObserveBookProgress en lugar de ObserveTextOverview, y Load.Loaded lleva el BookProgress.
TextDetailMapping. toContent (líneas 26-46) gana `place: BookPlaceLabel? = null` y `continuous` (= !text.isCurated) y calcula `anyReading` (readings no vacía o chunksRead > 0). En toRow, `finished = step.finishedChunk` (línea 71): una continuación que terminó el trozo no se enseña como «sin terminar».
TextDetailUiState. TextDetailContent (55-69) gana los tres campos; TextDetailIntent (176-231) gana ReadContinuously.
TextDetailViewModel.onIntent (81-106): ReadContinuously se añade a la rama «Los resuelve la navegación».
TextDetailScreen.ReadingActions (288-345). Si es de corrido y hay continueWith, el botón principal pasa a ser library_continue_reading, o library_start_reading si no hay ninguna lectura, y dispara ReadContinuously; debajo van la línea bookPlaceText(place) y la nota library_continue_reading_hint. Si está terminado, se queda library_finished. «Repetir», el modo 1, el marcapasos y el modo 5 siguen como están sobre el mismo trozo: trozo a trozo, con sus preguntas. Un texto curado no cambia nada.
TextDetailRoute (líneas 18-50) gana `onReadContinuously: (textId: String) -> Unit`, sin valor por defecto, y atiende ReadContinuously.
FakeRepositories.kt implementa lastWordReadIn y la regla finishedChunk. COORDINACIÓN: el área 2 añade en esta misma pantalla «Responder las preguntas del libro».

Tests:
  - TextDetailMappingTest: texto propio → continuous = true y place con capítulo, página y %; curado → continuous = false; sin lecturas → anyReading = false; ReadingRow.finished es true para una lectura con continuedToEnd.
  - TextDetailViewModelTest: la ficha llega desde ObserveBookProgress y un fallo sigue dando Load.Failed; ReadContinuously no toca el estado.
  - Test de ruta/pantalla: tocar «Seguir leyendo» en un texto propio llama a onReadContinuously(textId), y en un curado a onRead(textId, segmentId).
  - TextDetailScreenshotTest: capturas nuevas de la ficha de un libro PDF a medias (capítulo · página · %) y de uno sin páginas (capítulo · %); las graba quien integra.

### T7 — feature:home — tarjeta «Seguir leyendo» de corrido y «Retomar» que sigue encadenando
- crear: []
- modificar: ['feature/home/src/main/kotlin/app/lectio/feature/home/HomeUiState.kt', 'feature/home/src/main/kotlin/app/lectio/feature/home/HomeMapping.kt', 'feature/home/src/main/kotlin/app/lectio/feature/home/HomeViewModel.kt', 'feature/home/src/main/kotlin/app/lectio/feature/home/HomeScreen.kt', 'feature/home/src/main/kotlin/app/lectio/feature/home/HomeRoute.kt', 'feature/home/src/test/kotlin/app/lectio/feature/home/HomeMappingTest.kt', 'feature/home/src/test/kotlin/app/lectio/feature/home/HomeRouteTest.kt', 'feature/home/src/test/kotlin/app/lectio/feature/home/HomeViewModelTest.kt', 'feature/home/src/test/kotlin/app/lectio/feature/home/Samples.kt', 'feature/home/src/test/kotlin/app/lectio/feature/home/HomeScreenshotTest.kt']
- depende de: ['T3a', 'T4']

HomeViewModel. El constructor (líneas 78-106) cambia ObserveTextOverview por ObserveBookProgress, y continueOverview (124-127) pasa a Flow<BookProgress?>.
HomeMapping.state (20-33) recibe `progress: BookProgress?`. continueCard (82-92) sale de progress.overview y le añade `continuous = !text.isCurated` y `place = progress.place?.toLabel()`. resumeCard (68-79) le añade `continuous` = plannedBy == FREE && levelId == null && el texto, buscado en entries, no es curado.
HomeUiState. ResumeCard (24-30) y ContinueCard (56-65) ganan los campos.
HomeScreen.ContinueCardView (275-296): de corrido, la línea bookPlaceText(place) en lugar de chunkLabel (298-302); si no, como hoy.
HomeRoute (31-71). Gana `onReadContinuously: (textId: String) -> Unit` sin valor por defecto (su KDoc lo exige), y onResumeSession pasa a recibir continuous. ContinueReading (línea 62) llama a onReadContinuously(textId) si es de corrido y a onReadChunk si no; Resume (63) pasa continuous.
HomeViewModelTest: el falso SessionRepository (línea 229, `by untouched`) tiene que sobreescribir lastWordReadIn.

Tests:
  - HomeMappingTest: un texto propio da ContinueCard con continuous y place; uno curado, sin continuous y con la etiqueta de trozo de siempre; ResumeCard.continuous es false para una sesión del programa o de un texto curado.
  - HomeRouteTest: ContinueReading → onReadContinuously(textId) o onReadChunk según continuous; Resume → onResumeSession(sessionId, textId, continuous).
  - HomeViewModelTest: la tarjeta sale de ObserveBookProgress y se actualiza cuando cambia el marcador.
  - HomeScreenshotTest: la tarjeta con «Capítulo · página · %»; la graba quien integra.

### T8 — app — ruta de corrido, cableado de la navegación y DI de ObserveBookProgress
- crear: ['app/src/main/kotlin/app/lectio/trainer/di/ReadingFlowModule.kt']
- modificar: ['app/src/main/kotlin/app/lectio/trainer/navigation/Destinations.kt', 'app/src/main/kotlin/app/lectio/trainer/navigation/LectioNavHost.kt', 'app/src/test/kotlin/app/lectio/trainer/navigation/LectioNavGraphTest.kt']
- depende de: ['T5b', 'T6', 'T7']

Destinations.kt. Reader (líneas 39-55) gana `val continuous: Boolean = false`, con un KDoc que remite a D1 y D2.
LectioNavHost.kt.
- Home (102-129): `onReadContinuously = { textId -> navController.navigate(Reader(textId, continuous = true)) }` y `onResumeSession = { sessionId, textId, continuous -> navController.navigate(Reader(textId, sessionId = sessionId, continuous = continuous)) }`.
- TextDetail (162-178): `onReadContinuously = { textId -> navController.navigate(Reader(textId, continuous = true)) }`.
- Reader (179-206): `continuous = route.continuous` y `onBookQuestions = { textId -> navController.navigate(BookQuestions(textId)) { popUpTo<Reader> { inclusive = true } } }`. BookQuestions es el destino del área 2: si lo llama de otra forma, quien integra ajusta esta línea.
ReadingFlowModule.kt: @Module @InstallIn(SingletonComponent::class) con `@Provides fun observeBookProgress(overview: ObserveTextOverview, sessions: SessionRepository): ObserveBookProgress`. Es un fichero NUEVO para no pisar LibraryUseCasesModule.kt, que el área 2 puede estar tocando.
No se declara INTERNET ni nada del área 2 (regla 7). COORDINACIÓN: LectioNavHost.kt y Destinations.kt los toca también el área 2, así que la fusión es manual.

Tests:
  - LectioNavGraphTest: la ruta Reader(textId, continuous = true) se registra y hace el viaje de ida y vuelta por toRoute con continuous = true; sin él vale false.
  - NavHostWiringTest y ReachableDestinationsTest siguen pasando sin cambios.

### T9 — Documentación del área 1 (después de integrar el código)
- crear: []
- modificar: ['docs/03-modelo-de-datos.md', 'docs/05-ingesta-de-texto.md', 'docs/07-interfaz-modos-niveles.md', 'docs/10-cuestionario.md', 'docs/09-revision.md', 'docs/01-revision-critica.md']
- depende de: ['T1', 'T2a', 'T2b', 'T3a', 'T3b', 'T4', 'T5a', 'T5b', 'T6', 'T7', 'T8']

Se hace DESPUÉS de integrar el código (lección G405: quien documenta una capa no corre en paralelo con quien la escribe).
- docs/03: §2.1 text.pageMap con sus tres estados; §2.3 continuedToEnd y la regla «trozo leído = completed OR continuedToEnd», con completed intacto (G18); §2.4 el espejo; §4 la migración v10→v11 con sus centinelas.
- docs/05: §5.3, el marcador (continueWith + palabra) y la precisión D12; una sección nueva, «Mapa de páginas», con el algoritmo y sus límites.
- docs/07: §2.1, la línea de lugar y la tarjeta de capítulo en la cuenta atrás de corrido; §7.4, el resumen de la tanda y que de corrido no hay resumen por trozo; §8, la tarjeta del inicio y la ficha.
- docs/10: las líneas ✅ de las decisiones D1–D18 bajo «Decisiones de la fase 9».
- docs/09: huecos G con número correlativo.
- docs/01: conjeturas 🟦 (ancla de 40, mínimo de 12, ventana ×4, ±1 página en zonas editadas).
Los documentos los comparte el área 2: se fusiona a mano.

Tests:
  - Ninguno de código. El barrido de honestidad (skill honestidad) sobre las cadenas nuevas antes de cerrar.

## Cadenas
- book_place_chapter_page_percent (core/i18n) | ES: %1$s · página %2$d de %3$d · %4$d&#160;%% | EN: %1$s · page %2$d of %3$d · %4$d%%
- book_place_page_percent (core/i18n) | ES: Página %1$d de %2$d · %3$d&#160;%% | EN: Page %1$d of %2$d · %3$d%%
- book_place_chapter_percent (core/i18n) | ES: %1$s · %2$d&#160;%% | EN: %1$s · %2$d%%
- book_place_percent (core/i18n) | ES: %1$d&#160;%% leído | EN: %1$d%% read
- book_place_finished (core/i18n) | ES: Terminado | EN: Finished
- reader_continuous_stop_title (feature/reader) | ES: ¿Parar aquí? | EN: Stop here?
- reader_continuous_stop_body (feature/reader) | ES: Se guarda la palabra por la que vas: «Seguir leyendo» te devuelve a ella, también otro día. Leyendo de corrido no se mide la comprensión, así que parar no cambia ninguna medida. | EN: The word you're on is saved: “Continue reading” brings you back to it, even on another day. Continuous reading doesn't measure comprehension, so stopping doesn't change any measurement.
- reader_continuous_stop_confirm (feature/reader) | ES: Parar | EN: Stop
- (se reutiliza) I18nR.reader_exit_cancel | ES: Seguir leyendo | EN: la que ya existe
- reader_sitting_title_stopped (feature/reader) | ES: Has parado aquí | EN: You stopped here
- reader_sitting_title_book_end (feature/reader) | ES: Has llegado al final del libro | EN: You've reached the end of the book
- reader_sitting_chunks (feature/reader, plurals) | ES: one «%d trozo terminado», other «%d trozos terminados» | EN: one «%d chunk finished», other «%d chunks finished»
- reader_sitting_unmeasured_note (feature/reader) | ES: Leyendo de corrido no hay preguntas, así que esta velocidad va sin comprensión medida. Para medirla, abre un trozo desde la ficha del texto. | EN: Continuous reading asks no questions, so this speed comes without measured comprehension. To measure it, open a chunk from the text's page.
- reader_sitting_continue (feature/reader) | ES: Seguir leyendo | EN: Continue reading
- reader_sitting_book_questions (feature/reader) | ES: Responder las preguntas del libro | EN: Answer the book's questions
- reader_sitting_book_questions_note (feature/reader) | ES: Las escribe un modelo de lenguaje a partir de lo que has leído. No son una medida: no cambian tu entrenamiento ni tus estadísticas. | EN: A language model writes them from what you've read. They aren't a measurement: they don't change your training or your statistics.
- (se reutilizan en el resumen de la tanda) I18nR.reader_summary_wpm_real, reader_summary_comprehension, reader_summary_comprehension_unmeasured («sin medir»), reader_summary_words, reader_summary_time, reader_summary_finish
- library_continue_reading (feature/library) | ES: Seguir leyendo | EN: Continue reading
- library_start_reading (feature/library) | ES: Empezar a leer | EN: Start reading
- library_continue_reading_hint (feature/library) | ES: De corrido: al acabar un trozo empieza el siguiente, sin resumen ni preguntas. Para medir la comprensión, abre un trozo de la lista. | EN: Continuously: when a chunk ends the next one starts, with no summary or questions. To measure comprehension, open a chunk from the list.
- El título de capítulo de la tarjeta no es una cadena: es la etiqueta del segmento CHAPTER tal cual. Ninguna cadena nueva enseña un WPM sin «sin medir» al lado (regla 2), ni promete un beneficio (P2), ni contiene frases de docs/00 §4. El «%» español lleva espacio duro escrito &#160; en el XML, no  .

## Riesgos
- La v11 es COMPARTIDA con el área 2: hace falta una sola MIGRATION_10_11 y un solo dueño de LectioDatabase.kt y Daos.kt; si no, dos agentes escriben dos migraciones 10→11 o se pisan VERSION. El 11.json lo genera KSP al compilar y lo compromete quien integra; sin él, MigrationTest no pasa.
- Ficheros que tocan las dos áreas y que hay que fusionar a mano: LectioNavHost.kt, Destinations.kt, core/i18n strings.xml (ES/EN), TextDetailScreen.kt, si el área 2 pone ahí su botón, y los docs/.
- Un volcado lectio-full.json de la v10 NO se puede restaurar en la v11 (WrongSchema). Es la política de siempre, pero ahora le toca al usuario con copias que ya tiene; hay que decírselo al fusionar.
- El índice de palabra global del mapa de páginas depende de que SegmentPlanner y el tokenizador del lector cuenten las mismas palabras por trozo. Lo vigila un test de propiedad (T3a); un cambio futuro del tokenizador movería las páginas de los PDF ya importados (el formato «pm1» deja rehacerlas).
- La alineación usa números 🟦 (ancla de 40 letras, mínimo 12, ventana ×4). En zonas editadas a mano una página puede faltar y sus palabras caen en la anterior (±1 página). La página es la del PDF, no la numeración impresa del libro, que puede diferir (romanos, portadillas).
- Una continuación hereda las palabras 0..N−1 aunque la lectura anterior se saltara algunas hacia delante: el trozo puede contar como leído con palabras sin ver. Es aceptable para el progreso del libro porque `completed` sigue siendo estricto y nada de eso entra en una medida, pero los planes ya no leerán ese trozo como virgen.
- Leyendo de corrido se generan cientos de sesiones «sin medir» por libro. La pestaña de sesiones de las estadísticas se llena (las medias no, porque solo promedian lo medido), y el barrido del adaptativo escribe un adaptive_update NOT_MEASURED por trozo. Si alguien solo lee de corrido, el adaptativo no aprende nada: es honesto (D6), pero hay que decirlo.
- `allowProbe = false` deja sin consumir el sondeo anunciado mientras se lee de corrido: se hará en la próxima lectura trozo a trozo o en «Entrenar». Es lo buscado, pero si nunca se mide, no llega nunca.
- PresentationGate vive en memoria del proceso. Una recreación de la Activity produce un «released» espurio, que es inocuo porque el trabajador vuelve a mirar la puerta. Si el proceso muere leyendo, no hay released: lo cubre el disparo al abrir la app (área 2). Mientras se ve el resumen de la tanda la puerta sigue ocupada y la cola espera a salir del lector.
- Ni los agentes ni esta tarea compilan: las capturas nuevas (resumen de la tanda, tarjeta de capítulo, inicio, ficha) y el 11.json los graba quien integra (recordRoborazziDebug y la compilación de KSP), y hasta entonces verifyRoborazziDebug queda en rojo.
- La precisión D12 cambia lo que proponen «Seguir» y «Siguiente trozo» después de una relectura a medias de un trozo ya leído. Es coherente con docs/07 §7.1, pero algún test de LibraryTest que lo fijara a la regla anterior hay que ajustarlo a docs/, no al código.
- FreeSession.prepare llama a SessionLifecycle.resumable(), que cierra de paso las sesiones caducadas; el inicio ya lo hacía, pero ahora también lo hace el lector de corrido.
- FUERA de esta área: encadenar en el modo 1; preguntas por trozo al leer de corrido; un botón del modo 5 de corrido; el porcentaje en la lista de la biblioteca; rellenar el mapa de páginas al reimportar un PDF antiguo; la numeración impresa; marcar en una columna las sesiones encadenadas (v12 si hiciera falta); EPUB.

## Preguntas abiertas
- Área 2: ¿cómo se llama su destino del cuestionario del libro? T8 cablea `BookQuestions(textId)`, sustituyendo al lector, y ReaderEvent.BookQuestions lleva el textId. ¿Pone su botón en TextDetailScreen, con la fusión que eso supone con T6?
- Área 2: ¿acepta el contrato del gancho? Escuchar `PresentationGate.process.released` en LectioApplication para encolar, y que su trabajador llame a `awaitIdle()` antes de cada petición y de tratar cada respuesta. ¿Y define «trozos para resumir» como los pasos con finishedChunk (completed OR continuedToEnd) de textos propios?
- ¿Quién es el dueño único de MIGRATION_10_11 y de LectioDatabase.kt en la integración? La propuesta es T2a, y el área 2 aporta su SQL de CREATE TABLE para que se añada en esa misma migración.
- ¿Se quiere en esta fase un botón «de corrido en el modo 5» en la ficha? Se recomienda que no: la ruta ya lo admite y lo hereda una sesión guiada que se retoma.
- ¿Conviene marcar en los datos que una sesión se leyó encadenada, para el análisis de fatiga? Se recomienda que no hasta que un análisis lo pida (sería la v12); mientras, se ve por los startedAt consecutivos.