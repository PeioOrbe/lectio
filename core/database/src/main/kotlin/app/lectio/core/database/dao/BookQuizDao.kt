package app.lectio.core.database.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import app.lectio.core.database.entity.BookQuizEntity
import app.lectio.core.database.entity.BookQuizItemEntity
import app.lectio.core.database.entity.QuestionEntity
import app.lectio.core.model.BookQuizScope
import app.lectio.core.model.SegmentKind
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * La marca que el área de la cola del modelo del PC escribe en `question_set.generatorVersion` de los
 * conjuntos del libro (`"ollama-p1/qwen3.5:9b+book-chunk"`). **Tiene que ser la misma** que
 * `BookQuestionMarks.MARK` de `:qgen:api`, que es su casa: `:core:database` no depende de `:qgen:api`, así
 * que aquí va copiada y la igualdad la comprueba quien ve las dos (el repositorio de `:data:sessions`).
 *
 * Sin `%` ni `_`, que en un `LIKE` son comodines: la marca se busca literal.
 */
const val BOOK_QUESTION_MARK = "+book-"

/**
 * Las preguntas del modelo del PC que sirven para el cuestionario del libro: las `REMOTE_LLM` **con la
 * marca del libro** de los trozos y capítulos del texto —por `question_set.segmentId`, con el tipo del
 * segmento por `LEFT JOIN`— y las del libro entero, que no son ningún segmento (`segmentId` nulo y
 * `segmentHash` igual al `contentHash` del texto). Sin trampas.
 *
 * **La marca va además del generador**: un conjunto `REMOTE_LLM` sin ella no es del libro, y el día que el
 * modelo del PC escriba otra cosa no se colará aquí. Es la misma condición que
 * `BookQuestionMarks.isBookSet`, que es la que usa la caché del resolutor para dejarlas fuera de las
 * preguntas inmediatas: las dos puertas tienen que decir lo mismo.
 *
 * Un conjunto cuyo segmento ya no existe —los trozos se rehicieron— se queda fuera: el `LEFT JOIN` da nulo
 * y su `segmentId` no lo es. Ordenado por llegada del conjunto y por su orden dentro de él, para que la
 * lista no baile entre dos lecturas; el orden del cuestionario lo decide la selección, no esto.
 */
private const val REMOTE_BOOK_QUESTIONS =
    "SELECT q.*, qs.segmentId AS setSegmentId, ts.kind AS segmentKind " +
        "FROM question AS q " +
        "JOIN question_set AS qs ON qs.id = q.questionSetId " +
        "LEFT JOIN text_segment AS ts ON ts.id = qs.segmentId " +
        "WHERE qs.generatorId = :generatorId " +
        "AND qs.generatorVersion LIKE '%$BOOK_QUESTION_MARK%' " +
        "AND q.isTrap = 0 " +
        "AND (ts.textId = :textId OR (qs.segmentId IS NULL AND qs.segmentHash = :textHash)) " +
        "ORDER BY qs.createdAt, qs.id, q.orderIndex"

/**
 * Cada cuestionario de un texto con cuántas preguntas tiene y cuántas se acertaron. `LEFT JOIN` para que
 * un cuestionario no desaparezca por no tener filas, y el acierto solo con `isCorrect = 1`: una en blanco
 * (`0`) no lo es, y una sin corregir (`NULL`) tampoco.
 */
private const val SUMMARIES_OF_TEXT =
    "SELECT b.*, COUNT(i.orderIndex) AS asked, " +
        "COALESCE(SUM(CASE WHEN i.isCorrect = 1 THEN 1 ELSE 0 END), 0) AS correct " +
        "FROM book_quiz AS b " +
        "LEFT JOIN book_quiz_item AS i ON i.quizId = b.id " +
        "WHERE b.textId = :textId " +
        "GROUP BY b.id " +
        "ORDER BY b.createdAt DESC, b.id DESC"

/**
 * El cuestionario del libro (fase 9): crearlo con sus preguntas congeladas, retomarlo, entregarlo y
 * volcarlo, y las preguntas del modelo del PC entre las que se elige.
 *
 * **Lo que decide el diseño de estas consultas es que el cuestionario no es una medida** y que lo enseñado
 * se congela. Por eso:
 * - **Ninguna consulta nombra `session`, `session_step`, `answer` ni las del adaptativo**: las respuestas
 *   del libro viven solo en `book_quiz_item`, así que nada de lo que mide puede contarlas.
 * - **No hay ningún `@Update` ni ningún `REPLACE`**, y los dos únicos `UPDATE` escriben lo que cambia al
 *   entregar: `book_quiz.completedAt` ([markCompleted]) y las cuatro columnas de la respuesta
 *   ([answer]). Ni el enunciado, ni las opciones, ni la permutación, ni la correcta, ni la semilla, ni el
 *   alcance tienen camino de reescritura. Añadir aquí un `@Update` de la fila entera lo abriría de golpe.
 *
 * Las dos cosas las vigila `BookQuizIsolationTest` leyendo el código de los DAO, y además que `book_quiz`
 * no aparezca en ningún otro: un segundo DAO con acceso a estas tablas sería un segundo sitio por donde
 * reescribirlas.
 */
@Dao
// Diecisiete funciones: las dos tablas del agregado —el cuestionario y sus preguntas— se crean y se
// entregan en una transacción, así que van en un DAO. Partirlo dejaría las consultas de una misma
// escritura en dos sitios donde buscarlas.
@Suppress("TooManyFunctions")
interface BookQuizDao {

    /** **ABORT**: un cuestionario con este `id` ya escrito hace fallar la inserción y el suyo se queda. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertQuiz(quiz: BookQuizEntity)

    /**
     * **ABORT**: una pregunta repetida —por posición o por (`quizId`, `questionId`), el índice único— hace
     * fallar la inserción entera, y con ella la transacción de [create].
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertItems(items: List<BookQuizItemEntity>)

    /**
     * El cuestionario con **todas** sus preguntas, o nada: uno a medias no sería el que se eligió con su
     * semilla. Las preguntas tienen que ser suyas; una de otro cuestionario se rechaza antes de escribir.
     *
     * Y su alcance tiene que ser coherente (v12, G595): uno de capítulo dice cuál, y uno del libro no nombra
     * ninguno. Se rechaza antes de escribir porque [openOf] busca por los dos: uno de capítulo sin capítulo
     * no lo encontraría nadie, y uno del libro con capítulo no saldría como el abierto del libro.
     */
    @Transaction
    suspend fun create(
        quiz: BookQuizEntity,
        items: List<BookQuizItemEntity>,
    ) {
        require(items.all { it.quizId == quiz.id }) { "las preguntas del cuestionario ${quiz.id} tienen que ser suyas" }
        require((quiz.scope == BookQuizScope.CHAPTER) == (quiz.chapterSegmentId != null)) {
            "el cuestionario ${quiz.id} es ${quiz.scope} y nombra el capítulo ${quiz.chapterSegmentId}: " +
                "uno de capítulo dice cuál, y uno del libro no nombra ninguno"
        }
        insertQuiz(quiz)
        insertItems(items)
    }

    @Query("SELECT * FROM book_quiz WHERE id = :id")
    suspend fun quiz(id: String): BookQuizEntity?

    /** Sus preguntas en el orden en que se enseñaron. */
    @Query("SELECT * FROM book_quiz_item WHERE quizId = :quizId ORDER BY orderIndex")
    suspend fun itemsOf(quizId: String): List<BookQuizItemEntity>

    /**
     * El más reciente **sin entregar** de un texto **con ese alcance** (v12, G595), o null: el del libro
     * con [scope] `BOOK` y [chapterSegmentId] nulo, y el de un capítulo con `CHAPTER` y su capítulo. Quien lo
     * retoma compara lo leído con lo de hoy: si se leyó más, crea otro y este se queda sin entregar, que es
     * un hecho y no un borrador.
     *
     * Sin el alcance, el abierto de un capítulo saldría al pedir el del libro —o el de otro capítulo—, y se
     * retomarían preguntas que no son de lo que se pide. El capítulo se compara con `IS` y no con `=`, que
     * con un nulo no casa nunca: así el del libro, cuyo capítulo es nulo, se encuentra igual.
     */
    @Query(
        "SELECT * FROM book_quiz WHERE textId = :textId AND scope = :scope " +
            "AND chapterSegmentId IS :chapterSegmentId AND completedAt IS NULL " +
            "ORDER BY createdAt DESC, id DESC LIMIT 1",
    )
    suspend fun openOf(
        textId: String,
        scope: BookQuizScope,
        chapterSegmentId: String?,
    ): BookQuizEntity?

    /**
     * Los cuestionarios de un texto, el más reciente primero, con su recuento: preguntas y aciertos, nunca
     * un porcentaje (con una a tres preguntas por capítulo fingiría una resolución que no hay). Al día: se
     * vuelve a emitir al crear o entregar uno. Salen los del libro y los de capítulo juntos; cada fila lleva
     * su alcance, y quien los enseña decide si los separa.
     */
    @Query(SUMMARIES_OF_TEXT)
    fun observeSummariesOf(textId: String): Flow<List<BookQuizSummaryRow>>

    /**
     * Cuántas veces salió cada pregunta en los cuestionarios **de este texto**, entregados o no y **de los
     * dos alcances** (v12, G595): la selección pone antes las que nunca se preguntaron, y una pregunta ya
     * vista en el cuestionario de su capítulo ya está vista para el del libro, y al revés. Las que no
     * salieron nunca no tienen fila.
     */
    @Query(
        "SELECT i.questionId AS questionId, COUNT(*) AS times FROM book_quiz_item AS i " +
            "JOIN book_quiz AS b ON b.id = i.quizId WHERE b.textId = :textId GROUP BY i.questionId",
    )
    suspend fun timesAskedIn(textId: String): List<AskedCountRow>

    /**
     * Las preguntas del libro de [textId] que ha guardado el generador [generatorId] (`REMOTE_LLM`), con
     * el segmento de su conjunto y su tipo; las del libro entero se reconocen por [textHash]. El detalle,
     * en el KDoc de [REMOTE_BOOK_QUESTIONS]. Al día: se vuelve a emitir cuando llega un conjunto nuevo.
     */
    @Query(REMOTE_BOOK_QUESTIONS)
    fun observeRemoteQuestionsOf(
        textId: String,
        textHash: String,
        generatorId: String,
    ): Flow<List<BookQuestionRow>>

    /**
     * Marca un cuestionario como entregado, **solo si no lo estaba**; devuelve las filas tocadas, 0 si ya
     * estaba entregado o no existe. El `AND completedAt IS NULL` es lo que hace idempotente la entrega: un
     * doble toque no corrige dos veces ni le mueve la fecha.
     */
    @Query("UPDATE book_quiz SET completedAt = :completedAt WHERE id = :quizId AND completedAt IS NULL")
    suspend fun markCompleted(
        quizId: String,
        completedAt: Instant,
    ): Int

    /**
     * Escribe la respuesta de una pregunta **sin corregir**; devuelve las filas tocadas, 0 si ya estaba
     * corregida o no existe. Asigna las cuatro columnas de la respuesta y ninguna más: lo enseñado no
     * tiene camino de reescritura. El `AND isCorrect IS NULL` hace que lo corregido no se recorrija aunque
     * alguien llame a esto fuera de [complete].
     */
    // Una columna por parámetro: son las cuatro de la respuesta y la clave de la fila.
    @Suppress("LongParameterList")
    @Query(
        "UPDATE book_quiz_item SET selectedIndex = :selectedIndex, isCorrect = :isCorrect, " +
            "responseMillis = :responseMillis, answeredAt = :answeredAt " +
            "WHERE quizId = :quizId AND orderIndex = :orderIndex AND isCorrect IS NULL",
    )
    suspend fun answer(
        quizId: String,
        orderIndex: Int,
        selectedIndex: Int?,
        isCorrect: Boolean,
        responseMillis: Long,
        answeredAt: Instant,
    ): Int

    /**
     * Entrega un cuestionario con sus respuestas, en una transacción: devuelve **false sin escribir nada**
     * si ya estaba entregado (o no existe), y true si quedó entregado con todas las de [answered].
     *
     * Cada una de [answered] tiene que ser de [quizId] y llegar **corregida** —`isCorrect` y
     * `responseMillis` puestos, y una en blanco con `isCorrect` en `false`—; si no, se rechaza antes de
     * escribir. Su `answeredAt` es el suyo o, si no lo trae, [completedAt], que es cuándo se corrigió.
     * Una posición que no existe o repetida deshace la entrega entera: el cuestionario sigue abierto y al
     * volver se ven las mismas preguntas, que es lo que la pantalla promete.
     */
    @Transaction
    suspend fun complete(
        quizId: String,
        answered: List<BookQuizItemEntity>,
        completedAt: Instant,
    ): Boolean {
        val corrections = answered.map { it.correctionIn(quizId, completedAt) }
        if (markCompleted(quizId, completedAt) != 1) return false
        corrections.forEach { correction ->
            val written = answer(
                quizId = quizId,
                orderIndex = correction.orderIndex,
                selectedIndex = correction.selectedIndex,
                isCorrect = correction.isCorrect,
                responseMillis = correction.responseMillis,
                answeredAt = correction.answeredAt,
            )
            check(written == 1) {
                "la pregunta ${correction.orderIndex} del cuestionario $quizId no existe o ya estaba corregida"
            }
        }
        return true
    }

    /**
     * Todas las filas, para el volcado y el paquete de investigación (docs/03 §5): un cuestionario que no
     * viajara se quedaría sin lo que se preguntó, que no está en ningún otro sitio.
     */
    @Query("SELECT * FROM book_quiz ORDER BY createdAt, id")
    suspend fun allQuizzesForExport(): List<BookQuizEntity>

    /** Todas las filas, para el volcado y el paquete de investigación (docs/03 §5), en el orden enseñado. */
    @Query("SELECT * FROM book_quiz_item ORDER BY quizId, orderIndex")
    suspend fun allItemsForExport(): List<BookQuizItemEntity>

    /**
     * El instante más reciente que escribieron las dos tablas del cuestionario —crear uno, entregarlo y
     * corregir sus preguntas—, de cualquier texto, o null si no hay ninguno. Es lo que lee la copia diaria
     * para saber si hubo actividad (docs/10 §24c), y faltaba desde la fase 9: un día en que solo se
     * respondió el cuestionario de un libro no se copiaba.
     *
     * `answeredAt` va además de `completedAt` aunque se escriban en la misma transacción: la de cada
     * pregunta es la suya si la trae, y puede no coincidir. `MAX` de la unión salta los nulos —uno sin
     * entregar no tiene `completedAt`—; sin filas, da nulo.
     */
    @Query(
        "SELECT MAX(stamp) FROM (" +
            "SELECT createdAt AS stamp FROM book_quiz " +
            "UNION ALL SELECT completedAt AS stamp FROM book_quiz " +
            "UNION ALL SELECT answeredAt AS stamp FROM book_quiz_item)",
    )
    suspend fun lastWrittenAt(): Instant?

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que vuelve
     * de una copia no es más reciente que la que hay, es más vieja, y un cuestionario ya entregado aquí no
     * puede volver a estar sin entregar porque la copia lo estuviera (CLAUDE.md, regla 3).
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde sale el
     * recuento de saltadas sin leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreQuizzes(quizzes: List<BookQuizEntity>): List<Long>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5), con `IGNORE` por lo mismo que [restoreQuizzes]:
     * lo que ya está se queda, respuestas incluidas. Devuelve -1 por cada fila que ya estaba.
     *
     * Una pregunta no entra sin su cuestionario: la clave ajena la rechaza, y un `IGNORE` no alcanza a las
     * claves ajenas. Quien restaura las escribe después de [restoreQuizzes].
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreItems(items: List<BookQuizItemEntity>): List<Long>
}

/** Un cuestionario con su recuento ([BookQuizDao.observeSummariesOf]): preguntas y aciertos, sin porcentaje. */
data class BookQuizSummaryRow(
    @Embedded val quiz: BookQuizEntity,
    val asked: Int,
    val correct: Int,
)

/** Cuántas veces salió una pregunta en los cuestionarios de un texto ([BookQuizDao.timesAskedIn]). */
data class AskedCountRow(
    val questionId: String,
    val times: Int,
)

/**
 * Una pregunta del libro con el segmento de su conjunto ([BookQuizDao.observeRemoteQuestionsOf]).
 * [setSegmentId] y [segmentKind] son nulos en las del libro entero, que no son ningún segmento; el nivel
 * sale de aquí —trozo o capítulo por el tipo, libro por la ausencia—, no de la marca.
 */
data class BookQuestionRow(
    @Embedded val question: QuestionEntity,
    val setSegmentId: String?,
    val segmentKind: SegmentKind?,
)

/** Lo que [BookQuizDao.complete] escribe de una pregunta, ya comprobado. */
private class Correction(
    val orderIndex: Int,
    val selectedIndex: Int?,
    val isCorrect: Boolean,
    val responseMillis: Long,
    val answeredAt: Instant,
)

/**
 * La corrección de esta pregunta para [BookQuizDao.complete], o una excepción si no se puede entregar:
 * de otro cuestionario, sin corregir o en blanco dada por acertada. Fuera de la interfaz para que Room no
 * lo tome por un método del DAO.
 */
private fun BookQuizItemEntity.correctionIn(
    quizId: String,
    completedAt: Instant,
): Correction {
    require(this.quizId == quizId) { "la pregunta $orderIndex es del cuestionario ${this.quizId}, no de $quizId" }
    val verdict = requireNotNull(isCorrect) { "la pregunta $orderIndex de $quizId llega sin corregir" }
    val millis = requireNotNull(responseMillis) { "la pregunta $orderIndex de $quizId llega sin su tiempo" }
    require(selectedIndex != null || !verdict) { "la pregunta $orderIndex de $quizId, en blanco, no puede ser acierto" }
    return Correction(orderIndex, selectedIndex, verdict, millis, answeredAt ?: completedAt)
}
