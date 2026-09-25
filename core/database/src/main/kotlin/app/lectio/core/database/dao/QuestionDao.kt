package app.lectio.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import app.lectio.core.database.entity.AnswerEntity
import app.lectio.core.database.entity.QuestionEntity
import app.lectio.core.database.entity.QuestionSetEntity
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType

/**
 * Las preguntas y las respuestas (docs/03 §2.5).
 *
 * Lo que decide el diseño de estas consultas es la **regla de oro** de docs/06 §1: una línea base,
 * una prueba de transferencia o un experimento solo admiten conjuntos de calidad A **nunca usados**,
 * y si no queda ninguno la sesión no se puede hacer como medida. De ahí [findUnused], que es la
 * consulta cara y la que no se puede sustituir por «el primero que haya».
 */
@Dao
// Un DAO por agregado: el conjunto y sus ítems, más lo que necesita la regla de oro.
@Suppress("TooManyFunctions")
interface QuestionDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSet(set: QuestionSetEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertQuestions(questions: List<QuestionEntity>)

    @Transaction
    suspend fun upsert(
        set: QuestionSetEntity,
        questions: List<QuestionEntity>,
    ) {
        upsertSet(set)
        upsertQuestions(questions)
    }

    @Query("SELECT * FROM question_set WHERE id = :id")
    suspend fun setById(id: String): QuestionSetEntity?

    @Query("SELECT * FROM question WHERE questionSetId = :setId ORDER BY orderIndex")
    suspend fun questionsOf(setId: String): List<QuestionEntity>

    /** Los conjuntos de un segmento, de más a menos calidad: es el orden en que los quiere §1. */
    @Query(
        """
        SELECT * FROM question_set
        WHERE segmentHash = :segmentHash
        ORDER BY CASE qualityTier WHEN 'A' THEN 0 WHEN 'B' THEN 1 WHEN 'C' THEN 2 ELSE 3 END,
                 createdAt DESC
        """,
    )
    suspend fun setsForSegment(segmentHash: String): List<QuestionSetEntity>

    /**
     * El primer conjunto de la calidad pedida sobre ese segmento **del que nadie ha respondido
     * nada**. Es la consulta que sostiene la regla de oro: un conjunto con una sola respuesta ya no
     * sirve para una medida comparable, porque el lector recuerda la pregunta y no el texto.
     *
     * El orden tiene dos mitades y las dos importan:
     *
     *  - **Por variante primero**, ascendente: se agotan las revisiones de la A antes de pasar a la
     *    B, en vez de ir saltando de una variante a otra.
     *  - **Dentro de cada variante, el más reciente primero**, igual que [setsForSegment]. Un
     *    fichero del corpus puede llegar revisado (`revision` en docs/06 §2.2): la revisión entra
     *    como conjunto nuevo y la anterior se queda —a ella apuntan sus respuestas—, así que de una
     *    misma variante puede haber dos sin responder. Servir la vieja sería medir una línea base
     *    con los ítems que la revisión venía a corregir (docs/06 §1).
     */
    @Query(
        """
        SELECT * FROM question_set AS qs
        WHERE qs.segmentHash = :segmentHash AND qs.qualityTier = :tier
          AND NOT EXISTS (
            SELECT 1 FROM answer AS a
            JOIN question AS q ON q.id = a.questionId
            WHERE q.questionSetId = qs.id
          )
        ORDER BY qs.variant, qs.createdAt DESC
        """,
    )
    suspend fun findUnused(
        segmentHash: String,
        tier: QualityTier = QualityTier.A,
    ): List<QuestionSetEntity>

    /** Si un conjunto ya se respondió, no se reescribe al recargar el corpus (docs/06 §2.2). */
    @Query(
        """
        SELECT COUNT(*) FROM answer AS a
        JOIN question AS q ON q.id = a.questionId
        WHERE q.questionSetId = :setId
        """,
    )
    suspend fun answerCount(setId: String): Int

    /**
     * Todas las filas, para la exportación (docs/03 §5). Es la única consulta que no filtra por nada:
     * un paquete de investigación que se dejara filas fuera describiría otro entrenamiento.
     */
    @Query("SELECT * FROM question_set ORDER BY createdAt")
    suspend fun allSetsForExport(): List<QuestionSetEntity>

    /**
     * Todas las filas, para la exportación (docs/03 §5). Es la única consulta que no filtra por nada:
     * un paquete de investigación que se dejara filas fuera describiría otro entrenamiento.
     */
    @Query("SELECT * FROM question ORDER BY questionSetId, orderIndex")
    suspend fun allQuestionsForExport(): List<QuestionEntity>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreSets(sets: List<QuestionSetEntity>): List<Long>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreQuestions(questions: List<QuestionEntity>): List<Long>
}

/**
 * Las respuestas. Van aparte de las preguntas porque son lo que crece: un conjunto se escribe una
 * vez y se responde muchas, y es lo único de las dos tablas que un análisis vuelve a leer entero.
 */
@Dao
interface AnswerDao {

    @Insert
    suspend fun insertAnswers(answers: List<AnswerEntity>)

    @Query("SELECT * FROM answer WHERE sessionId = :sessionId")
    suspend fun answersOf(sessionId: String): List<AnswerEntity>

    @Query("SELECT * FROM answer WHERE blockId = :blockId")
    suspend fun answersOfBlock(blockId: String): List<AnswerEntity>

    /**
     * Cuántas respuestas de una sesión **puntúan**: sin la trampa (docs/06 §3.1) y solo las de la
     * ventana [bucket], la inmediata por defecto, que es la que mide la comprensión de la sesión.
     * Es el peso con que su observación entra en la curva (docs/04 §6.2): seis ítems dicen más que
     * tres, y una sonda de retención de la fase 7 no diría nada de cómo se leyó.
     */
    @Query(
        """
        SELECT COUNT(*) FROM answer AS a
        JOIN question AS q ON q.id = a.questionId
        WHERE a.sessionId = :sessionId AND q.isTrap = 0 AND a.delayBucket = :bucket
        """,
    )
    suspend fun scoringAnswerCount(
        sessionId: String,
        bucket: DelayBucket = DelayBucket.IMMEDIATE,
    ): Int

    /**
     * Las respuestas que puntúan de un **paso de lectura** (v7, docs/04 §6.6): las de la
     * ventana [bucket] que cuelgan de él (`answer.stepIndex`), sin la trampa, con el tipo y la *k* de
     * su pregunta. Cuántas son es el peso de su observación, y juntas, las del par dan la comprensión
     * de la suya. En el orden de sus preguntas, para que puntuarlas dé siempre lo mismo.
     */
    @Query(
        """
        SELECT q.type AS type, a.isCorrect AS isCorrect, q.optionCount AS optionCount
        FROM answer AS a
        JOIN question AS q ON q.id = a.questionId
        WHERE a.sessionId = :sessionId AND a.stepIndex = :stepIndex AND q.isTrap = 0 AND a.delayBucket = :bucket
        ORDER BY q.questionSetId, q.orderIndex
        """,
    )
    suspend fun scoringAnswersOf(
        sessionId: String,
        stepIndex: Int,
        bucket: DelayBucket = DelayBucket.IMMEDIATE,
    ): List<ScoringAnswerRow>

    /**
     * Todas las filas, para la exportación (docs/03 §5). Es la única consulta que no filtra por nada:
     * un paquete de investigación que se dejara filas fuera describiría otro entrenamiento.
     */
    @Query("SELECT * FROM answer ORDER BY sessionId, stepIndex")
    suspend fun allForExport(): List<AnswerEntity>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreAnswers(answers: List<AnswerEntity>): List<Long>

    /**
     * Las respuestas que ya hay, por lo que las identifica: sesión, pregunta, ventana y paso.
     *
     * `answer` tiene clave primaria autogenerada, así que un `IGNORE` no la deduplica. Se devuelve
     * la clave compuesta como texto porque es lo único que hace falta —comparar— y evita una fila
     * proyectada para una sola consulta. El `-1` es el centinela de un `stepIndex` nulo, que en las
     * respuestas anteriores a la v7 es lo que hay.
     */
    @Query(
        """
        SELECT sessionId || '|' || questionId || '|' || delayBucket || '|' || COALESCE(stepIndex, -1)
        FROM answer
        """,
    )
    suspend fun answerKeys(): List<String>
}

/** Una respuesta que puntúa con lo que la medida necesita de su pregunta ([AnswerDao.scoringAnswersOf]). */
data class ScoringAnswerRow(
    val type: QuestionType,
    val isCorrect: Boolean,
    val optionCount: Int,
)
