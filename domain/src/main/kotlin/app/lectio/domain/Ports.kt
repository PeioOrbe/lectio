package app.lectio.domain

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/*
 * Puertos del dominio (docs/02 §2): los implementa data/, que depende de aquí y no al revés.
 */

/**
 * La biblioteca (docs/03 §2.1). Los metadatos y los segmentos en Room; el contenido, las notas al
 * pie y la bibliografía apartadas, en ficheros (`texts/{id}.txt`, `texts/{id}.notes.txt` y
 * `texts/{id}.bibliography.txt`).
 */
@Suppress("TooManyFunctions") // un repositorio por agregado: el texto con sus segmentos y sus ficheros
interface TextRepository {
    /**
     * Guarda metadatos, contenido, segmentos, notas y bibliografía, todo o nada (fase 2): no puede
     * quedar un texto a medio trocear ni un fichero sin fila. Falla si ya hay un texto con el mismo
     * `contentHash`.
     */
    suspend fun save(
        record: TextRecord,
        content: String,
        segments: List<TextSegmentRecord> = emptyList(),
        notes: List<String> = emptyList(),
        bibliography: List<String> = emptyList(),
    )

    /** También los quitados de la biblioteca: reimportar el mismo contenido no lo duplica. */
    suspend fun findByHash(hash: String): TextRecord?

    /** También los quitados: una sesión antigua tiene que poder decir qué leyó. */
    suspend fun get(id: String): TextRecord?

    /**
     * El texto limpio entero. Si la fila está y el cuerpo no —lo que deja restaurar desde la nube, que no
     * se lleva `filesDir/texts/` (docs/03 §5.1)—, lanza [TextBodyMissingException]: quien lee puede decir
     * entonces qué pasa y cómo se arregla (reimportar el original, [restoreContent]), en lugar de un fallo
     * cualquiera. Un texto que no existe sigue siendo otro fallo.
     */
    suspend fun content(id: String): String

    /** Las notas al pie apartadas al importar (docs/10 §63b), una por elemento; vacío si no hay. */
    suspend fun notes(id: String): List<String>

    /**
     * La bibliografía apartada al importar (docs/10 §64b), una entrada por elemento; vacío si no hay.
     * Se guarda como las notas: es lo único que la cadena de limpiadores quitaba del cuerpo sin
     * dejarlo en ninguna parte, y un texto importado no se puede volver a extraer del original,
     * porque el fichero no se copia (docs/10 §28a).
     */
    suspend fun bibliography(id: String): List<String>

    /**
     * Repone el contenido de un texto cuya fila existe y cuyo fichero falta, y devuelve si lo escribió.
     *
     * Pasa al restaurar desde la nube: `lectio.db` trae las filas de `text` y `text_segment` con sus
     * sesiones, pero `filesDir/texts/` queda fuera del respaldo, porque con treinta libros se pasa el
     * límite de 25 MB de Auto Backup y entonces no se respalda nada, ni el histórico (docs/03 §5.1).
     * Reimportar el mismo documento da el mismo `contentHash` y encuentra la fila, así que sin esto no
     * habría forma de recuperar el cuerpo. No toca la fila ni los segmentos: los offsets de los trozos
     * siguen valiendo, porque el contenido es el mismo, y por eso solo escribe si el fichero falta.
     */
    suspend fun restoreContent(
        id: String,
        content: String,
        notes: List<String> = emptyList(),
        bibliography: List<String> = emptyList(),
    ): Boolean

    suspend fun markOpened(
        id: String,
        at: Instant,
    )

    /** La biblioteca: sin los quitados. */
    fun observeAll(): Flow<List<TextRecord>>

    fun observe(id: String): Flow<TextRecord?>

    /** Los segmentos de un tipo, por `orderIndex`. */
    suspend fun segments(
        textId: String,
        kind: SegmentKind,
    ): List<TextSegmentRecord>

    suspend fun segment(id: String): TextSegmentRecord?

    /** Capítulos y trozos de un texto, al día. */
    fun observeSegments(textId: String): Flow<List<TextSegmentRecord>>

    /** Cuántos trozos tiene cada texto de la biblioteca (id → trozos), en una sola consulta. */
    fun observeChunkCounts(): Flow<Map<String, Int>>

    /**
     * Cambia los segmentos de un texto por [segments], solo si ninguna sesión leyó todavía ninguno:
     * volver a trocear dejaría huérfano el `segmentId` de esas sesiones. Devuelve si los cambió.
     */
    suspend fun replaceSegments(
        textId: String,
        segments: List<TextSegmentRecord>,
    ): Boolean

    /** Quita el texto de la biblioteca y conserva la fila (borrado lógico, docs/03 §2.1). Los curados no. */
    suspend fun markRemoved(
        id: String,
        at: Instant,
    )

    /** Lo devuelve a la biblioteca. */
    suspend fun restore(id: String)

    /**
     * Borra fila, segmentos, contenido, notas y bibliografía. Solo si no tiene sesiones ni es curado:
     * si no, no hace nada y devuelve false.
     */
    suspend fun delete(id: String): Boolean

    /** Un género puesto o corregido a mano (docs/05 §6): [TextRecord.genreAssignedBy] pasa a `USER`. */
    suspend fun setGenre(
        id: String,
        genre: TextGenre,
    )
}

/**
 * La fila del texto [textId] está y su cuerpo no ([TextRepository.content]). Es lo que queda tras
 * restaurar desde la nube: `lectio.db` vuelve entera y `filesDir/texts/` no, porque con treinta libros
 * pasaría el límite de Auto Backup (docs/03 §5.1). Se arregla reimportando el documento original, que da
 * el mismo `contentHash` y repone el cuerpo ([TextRepository.restoreContent]).
 *
 * Tiene tipo propio para que la pantalla diga eso y no algo falso —«la sesión se cerró», «el texto ya no
 * existe»— (docs/00 P1): quien lo capture lo reconoce directo o como causa de otro fallo. El mensaje es
 * técnico y nunca se enseña.
 */
class TextBodyMissingException(val textId: String) : IllegalStateException("el texto $textId no tiene cuerpo")

/**
 * Las sesiones y todo lo que cuelga de ellas (docs/03 §2.3 y §2.4).
 *
 * Desde la v7 **toda sesión tiene pasos** (docs/03 §2.4). En una sesión
 * [SessionPlanKind.READING] —una lectura de un texto, que es lo que crean hoy el lector, el modo 1 y
 * el programa— el repositorio mantiene el paso 0 como espejo de la sesión ([SessionStepRecord.mirrorOf])
 * en la misma transacción que la escribe: [create], [update], [close] y [saveBlock] no piden nada más
 * a quien llama. Una sesión con plan (`FULL`, `SHORT`, `BASELINE`) nace con todos sus pasos
 * ([createWithSteps]) y no tiene espejo: sus pasos los escribe el dominio con [updateStep],
 * [updateSteps], [saveStepBlock] y [completeQuestionStep].
 */
@Suppress("TooManyFunctions") // un repositorio por agregado: la sesión, sus pasos, sus bloques y su progreso por texto
interface SessionRepository {
    /**
     * Crea una sesión [SessionPlanKind.READING] y su paso 0, espejo de ella, en la misma transacción.
     * Una sesión con plan va por [createWithSteps]: creada aquí no tendría pasos, y falla sin escribir
     * nada ([SessionWriteRules.requireCreatable]).
     */
    suspend fun create(session: SessionRecord)

    /** La sesión al día; si es [SessionPlanKind.READING], también su paso 0, en la misma transacción. */
    suspend fun update(session: SessionRecord)

    /**
     * Guarda [closed] —la sesión ya cerrada— y, si la base la tenía todavía abierta y [addToTotals] lo
     * pide, la suma a los totales de su perfil (docs/03 §2.8: sesiones, tiempo activo y palabras), **en
     * una transacción**. Devuelve si la base la tenía abierta, que es si esta llamada la cerró; con
     * [addToTotals], también si la sumó: cerrar otra vez una ya cerrada la guarda y no suma, y lo que
     * decide es la fila, no el registro que trae quien llama, que puede venir de antes de que otro la
     * cerrara. Si hay que sumar y no hay fila del perfil, falla sin tocar nada.
     *
     * Eran dos escrituras sueltas, y una muerte del proceso entre las dos dejaba la sesión cerrada
     * sin sumar: ningún cierre posterior la encontraba abierta, y los totales se quedaban para
     * siempre por debajo de los que calcula la consulta de siembra de la v6.
     *
     * [addToTotals] lo decide quien cierra, que es [SessionLifecycle.finish], y no el repositorio por el
     * modo de la fila (G578): leer en páginas no es entrenar, y la sesión del lector cómodo se cierra sin
     * sumar su tiempo ni sus palabras a lo entrenado. Sin valor por defecto, para que ningún cierre se
     * quede sin decidirlo.
     *
     * En una sesión [SessionPlanKind.READING] el paso 0 se cierra con ella —`DONE`, su `completedAt`
     * y sus resultados— en la misma transacción, como en [update]: es una escritura de la sesión más,
     * y sin él la biblioteca, los trozos leídos y la ventana de retomar, que leen los pasos, no verían
     * el cierre.
     */
    suspend fun close(
        closed: SessionRecord,
        addToTotals: Boolean,
    ): Boolean

    suspend fun get(id: String): SessionRecord?

    /**
     * Un bloque se guarda entero: sus segmentos y eventos y la sesión al día, en una transacción. Las
     * muestras de timing pueden ir aparte y después (docs/03 §5.1): un bloque guardado puede quedarse
     * sin ellas, pero no hay muestras de un bloque que no se guardó.
     *
     * En una sesión [SessionPlanKind.READING] el bloque es un fragmento de su paso 0 —su
     * `stepIndex` tiene que ser 0, que es el valor por defecto— y el paso 0 se pone al día con la
     * sesión en la misma transacción. En una sesión con plan no toca ningún paso: el fragmento de un
     * paso con su paso al día es [saveStepBlock].
     */
    suspend fun saveBlock(
        session: SessionRecord,
        block: BlockRecord,
        segments: List<BlockSegmentRecord>,
        samples: List<PresentationSampleRecord>,
        events: List<InteractionRecord>,
    )

    suspend fun segmentsOf(blockId: String): List<BlockSegmentRecord>

    /** Los bloques (fragmentos) de una sesión, en su orden; cada uno dice de qué paso es (`stepIndex`). */
    suspend fun blocksOf(sessionId: String): List<BlockRecord>

    /**
     * La sesión sin terminar con la actividad guardada más reciente, si esa actividad es de [since] o
     * posterior: la que se ofrece retomar. La actividad es el mayor de su `startedAt`, el `endedAt` de
     * sus bloques y el `completedAt` de sus pasos (docs/10 §103, precisado al abrir la fase 6), en reloj
     * de pared.
     */
    suspend fun latestOpenSince(since: Instant): SessionRecord?

    /** Las sesiones abiertas cuya última actividad guardada (la de [latestOpenSince]) es anterior a [before]. */
    suspend fun openBefore(before: Instant): List<SessionRecord>

    /**
     * Las sesiones abiertas con un `appVersionCode` distinto de [appVersionCode]: las que se abrieron con
     * otra versión de la app y, por eso, ya no se retoman (`SessionLifecycle.closeExpired`).
     */
    suspend fun openWithOtherVersion(appVersionCode: Int): List<SessionRecord>

    fun observeAll(): Flow<List<SessionRecord>>

    // --- para el adaptativo y los niveles (fase 5) ---

    /** Las que planificó el programa de un nivel (`plannedBy = LEVEL_PROGRAM`), de la más antigua a la más reciente. */
    suspend fun ofLevel(levelId: Int): List<SessionRecord>

    /**
     * Las sesiones cerradas que todavía no dejaron ajuste en `adaptive_update`, de la más antigua a
     * la más reciente: lo que `ApplyPendingOutcomes` pasa por el adaptativo en orden. Vienen también
     * las de un modo sin familia (docs/10 §92b), que nunca dejan ajuste: quien llama las filtra.
     *
     * **Menos las del lector cómodo** ([app.lectio.core.model.ReadingMode.COMFORT], G578), que las quita
     * el repositorio y no quien llama: no pasan nunca por el adaptativo, y sin esto el barrido las vería
     * para siempre —una por trozo leído en páginas— cada vez que el inicio vuelve a primer plano.
     */
    suspend fun closedWithoutOutcome(): List<SessionRecord>

    // --- por texto: biblioteca y progreso (docs/10 §70d, fase 2) ---
    //
    // Desde la v7 las tres últimas leen los **pasos**: una sesión con plan lee varios textos, y lo
    // que leyó lo dicen sus pasos, no su fila. Las de un texto dan lo mismo que antes, por el espejo.

    /** Las sesiones de un texto (`session.textId`), la más reciente primero. */
    fun observeOfText(textId: String): Flow<List<SessionRecord>>

    /**
     * Los trozos leídos de un texto, al día: el `segmentId` de sus pasos completados o de las
     * continuaciones terminadas (`continuedToEnd`, v11), que es como queda leído un trozo que se terminó
     * otro día (`SessionStepRecord.finishedChunk`). Es el progreso del libro, no lo que se puede medir.
     */
    fun observeCompletedSegmentIds(textId: String): Flow<Set<String>>

    /**
     * Las lecturas de un texto, al día: los pasos que lo nombran (`textId`) y **empezaron** (`startedAt`
     * no nulo), de cualquier sesión, el más reciente primero —por `startedAt` y, dentro de una sesión,
     * por `stepIndex`—. En una sesión [SessionPlanKind.READING] es su paso 0, espejo de ella. De aquí
     * sale seguir o repetir (`ReadingSuggestion`): una sesión con plan lee varios trozos en sus pasos,
     * y su fila no dice cuáles (fase 6, revisión de la tarea D1a).
     */
    fun observeReadingsOf(textId: String): Flow<List<SessionStepRecord>>

    /**
     * El tiempo activo leído **en páginas** de un texto (G578, la ficha), en milisegundos y al día: la suma
     * del de sus pasos del lector cómodo ([app.lectio.core.model.ReadingMode.COMFORT]) **ya cerrados**
     * (`DONE`, que en un espejo es «su sesión se cerró»). 0 si no hay ninguno cerrado.
     *
     * **0 no es «no se ha leído en páginas»**: es que no hay ninguna lectura en páginas de este texto
     * cerrada. Una sesión cómoda abierta no suma nada, con lo que lleve, hasta que se cierra: la que se está
     * leyendo, y también la que dejó a medias un proceso muerto, que sigue abierta hasta que algo pase por
     * `SessionLifecycle.closeExpired` —el inicio u otro lector, pasados los 30 minutos—. Un libro leído
     * solo en esa sesión da 0 mientras tanto.
     *
     * Es tiempo y nunca un WPM (CLAUDE.md, regla 2): leer en páginas no se mide, y por eso la ficha
     * (`ObserveTextReadings`) deja esas lecturas fuera de su lista y enseña aparte este tiempo
     * (`ObserveTimeReadInPages`). Solo los cerrados, para que el número no se mueva con cada fragmento
     * guardado.
     */
    fun observeComfortActiveMillis(textId: String): Flow<Long>

    /**
     * La última palabra a la que llegó la lectura de un trozo (v11, fase 9): el `endWordIndex` del
     * fragmento más reciente —por su `endedAt` y, con el mismo instante, por su orden— de cualquier paso
     * de cualquier sesión que leyó [segmentId], el de un paso de una sesión con plan incluido. null sin
     * fragmentos con palabra: los que no llegaron a ninguna (`RecordBlock.NO_WORD`) no dicen dónde se
     * quedó nadie.
     *
     * Es el marcador de «Seguir leyendo» (`ObserveBookProgress`), que no es una columna sino lo que ya se
     * guarda: una sola fuente de verdad, que viaja en el respaldo con las sesiones.
     */
    suspend fun lastWordReadIn(segmentId: String): Int?

    /**
     * Si el texto tiene alguna sesión, o algún paso que lo nombre y que empezó o cuya sesión sigue
     * abierta: decide entre quitarlo de la biblioteca o borrarlo. El paso que no empezó de una sesión
     * cerrada no se leerá nunca y no cuenta.
     */
    suspend fun hasSessions(textId: String): Boolean

    /**
     * Para la biblioteca: por cada texto que algún paso empezó a leer, su última lectura y sus trozos
     * leídos. Un texto que solo está en el plan de una sesión, sin empezar, no sale.
     */
    fun observeReadingSummaries(): Flow<Map<String, TextReadingSummary>>

    /**
     * Borra de `timing.db` las muestras grabadas antes de [before] (docs/10 §29b: se podan a los 6
     * meses). Los agregados de timing de cada bloque siguen en `lectio.db`. Devuelve cuántas borró.
     */
    suspend fun pruneSamplesRecordedBefore(before: Instant): Int

    // --- pasos del plan (v7, docs/03 §2.4 y docs/07 §7.1) ---

    /**
     * Crea una sesión **con plan** y todos sus pasos, `PENDING`, en una transacción: o la sesión con
     * todos sus pasos o nada. El plan no cambia después (docs/07 §7.1).
     *
     * [session] no puede ser [SessionPlanKind.READING], que tiene su paso 0 por espejo y se crea con
     * [create]; [steps] son todos de [session] y sus índices van de 0 a `steps.size - 1`, sin huecos.
     * Si no, falla sin escribir nada ([SessionWriteRules.requirePlan]).
     */
    suspend fun createWithSteps(
        session: SessionRecord,
        steps: List<SessionStepRecord>,
    )

    /** Los pasos de una sesión, por `stepIndex`; vacío si no existe. */
    suspend fun stepsOf(sessionId: String): List<SessionStepRecord>

    /** Un paso, o null si la sesión no lo tiene. */
    suspend fun step(
        sessionId: String,
        stepIndex: Int,
    ): SessionStepRecord?

    /** [stepsOf], al día: vuelve a emitir con cada escritura de un paso de la sesión. */
    fun observeSteps(sessionId: String): Flow<List<SessionStepRecord>>

    /**
     * Sustituye un paso entero por [step], con la misma clave (`sessionId`, `stepIndex`). Falla si el
     * paso no existe. En el paso 0 de una sesión [SessionPlanKind.READING], lo que refleja de la sesión
     * se vuelve a escribir desde ella en su siguiente [update]; lo que no —el plan y las preguntas— se
     * conserva ([SessionStepRecord.mirrorOf]).
     */
    suspend fun updateStep(step: SessionStepRecord)

    /**
     * Varios pasos al día, todos o ninguno: por ejemplo, al preparar las preguntas del paso 4 de la
     * sesión completa, las suyas y las guardadas del paso de retención en la misma escritura
     * (docs/06 §7). Falla sin escribir nada si alguno no existe.
     */
    suspend fun updateSteps(steps: List<SessionStepRecord>)

    /**
     * Un fragmento de un paso de lectura con sus segmentos y eventos y el paso al día ([step], con sus
     * agregados), en una transacción, como [saveBlock]; las muestras de timing, después y en otra base.
     * `block.sessionId` y `block.stepIndex` tienen que ser los de [step]. Falla sin escribir nada si el
     * paso no existe o ya no está pendiente, y, con [session], si la sesión ya se cerró: quien guarda
     * lee las dos filas antes de la transacción y las escribe enteras, así que un fragmento que llega
     * tarde —un guardado después de «he terminado» o de «Salir»— reabriría lo cerrado. El repositorio
     * lo comprueba con lo guardado, dentro de la transacción.
     *
     * Con [session], también la fila de la sesión al día, **en la misma transacción**: es como
     * `RecordStepBlock` suma el fragmento a los agregados de la sesión con plan a la vez que a los de
     * su paso, y una muerte del proceso entre las dos escrituras no puede dejar la sesión por detrás de
     * sus pasos. Tiene que ser la sesión del paso y una sesión con plan: la de un texto guarda sus
     * fragmentos con [saveBlock], que escribe su paso 0 desde ella. Sin [session] no la toca.
     */
    @Suppress("LongParameterList") // todo lo que va en la misma transacción, cada cosa con su nombre
    suspend fun saveStepBlock(
        step: SessionStepRecord,
        block: BlockRecord,
        segments: List<BlockSegmentRecord>,
        samples: List<PresentationSampleRecord>,
        events: List<InteractionRecord>,
        session: SessionRecord? = null,
    )

    /**
     * Completa un paso de preguntas, todo en una transacción: las [answers] (con el `stepIndex` de la
     * **lectura** de la que preguntan, no el del paso de preguntas), el paso [step] (ya `DONE`), el paso
     * de lectura [readingStep] con su comprensión escrita (docs/06 §7) y, si lo hay, el
     * paso de retención [retentionStep] con sus `questionIds`. Una respuesta sin `answeredAt` se guarda
     * con el instante de guardarla. [readingStep] solo va con unas preguntas **inmediatas**: la
     * comprensión de una lectura es la de sus inmediatas, y completar una retención no la toca.
     *
     * Devuelve false sin escribir nada si el paso ya no estaba `PENDING` en la base —completarlo dos
     * veces puntuaría dos veces las mismas preguntas—; true si lo escribió. Falla sin escribir nada si
     * alguno de los pasos no existe, o si lo que llega no cuadra ([SessionWriteRules.requireQuestionStep]):
     * [step] no está `DONE`, [readingStep] no es la lectura por la que pregunta o llega con una
     * retención, o alguna respuesta no cuelga de ella, no lleva su retraso o no es de una de sus
     * preguntas.
     *
     * Las respuestas se guardan **aquí**, con el paso: `ScoreAnswers` las guarda por su cuenta
     * (`saveAnswers`) y sin `stepIndex`, que vale 0; quien lo reutilice para un paso no tiene que
     * guardarlas dos veces y tiene que ponerles el de la lectura.
     */
    suspend fun completeQuestionStep(
        step: SessionStepRecord,
        answers: List<AnswerRecord>,
        readingStep: SessionStepRecord?,
        retentionStep: SessionStepRecord? = null,
    ): Boolean

    /**
     * Los pasos cuya comprensión cuenta para el nivel (`forLevel`, docs/04 §6.6), de todas
     * las sesiones, al día: vuelve a emitir con cada escritura de un paso. Es lo que la pantalla de
     * niveles cruza con [observeAll], que emite con cada escritura de una sesión; en una sesión de un
     * texto es su paso 0, con `forLevel` si la planificó el programa.
     */
    fun observeForLevelSteps(): Flow<List<SessionStepRecord>>
}

/** Lo que la biblioteca necesita saber de las sesiones de un texto (docs/05 §6). */
data class TextReadingSummary(
    /** Cuándo empezó su última sesión, acabada o no. */
    val lastReadAt: Instant,
    /**
     * Trozos distintos leídos: pasos con `segmentId` completados o continuaciones terminadas
     * (`SessionStepRecord.finishedChunk`, v11).
     */
    val completedChunks: Int,
    /**
     * Si alguna sesión completada leyó el texto entero, sin trozo: así se leía en la fase 1. No suma
     * trozos leídos —no hay ninguno—, y sin esto el texto saldría como «0 de N trozos» y sin terminar
     * (ver [LibraryEntry.readWholeBeforeChunks]).
     */
    val readWholeBeforeChunks: Boolean = false,
)

/** Identificadores nuevos. Inyectable para que los tests sean deterministas. */
fun interface IdSource {
    fun newId(): String
}

object UuidIdSource : IdSource {
    override fun newId(): String = UUID.randomUUID().toString()
}

/**
 * Semillas para lo que sortea (CLAUDE.md: nada de aleatoriedad sin semilla). La semilla se guarda
 * en la sesión, así que da igual de dónde salga mientras quede registrada.
 */
fun interface SeedSource {
    fun nextSeed(): Long
}

object NanoTimeSeedSource : SeedSource {
    override fun nextSeed(): Long = System.nanoTime()
}

/** Lo que la sesión registra del dispositivo (docs/03 §2.3); lo rellena la interfaz. */
data class DeviceContext(
    val deviceModel: String,
    val appVersionCode: Int,
    val displayRefreshHz: Float,
    /** Con el ahorro de batería activo el refresco baja y la sesión no vale para análisis (docs/10 §106d). */
    val powerSaveActive: Boolean,
)
