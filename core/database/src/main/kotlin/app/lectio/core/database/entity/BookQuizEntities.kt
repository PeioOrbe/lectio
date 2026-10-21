package app.lectio.core.database.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import app.lectio.core.model.BookQuizScope
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SummaryLevel
import java.time.Instant

/**
 * Un cuestionario del libro (fase 9): unas quince preguntas que el modelo del PC escribió sobre lo ya
 * leído de un texto propio. Nace en la **v11**, vacía, y es el espejo en Room de `BookQuizRecord`.
 *
 * **No es una medida, y la garantía es estructural.** Sus respuestas viven aquí y en
 * [BookQuizItemEntity], **no** en `session` ni en `answer`: ninguna media, serie, racha, calendario de
 * transferencia ni el adaptativo pueden contarlas, se olvide quien se olvide de filtrar. Por lo mismo no
 * tiene modo, ni género, ni dificultad, ni configuración congelada: no presenta nada. Lo que lo ata a una
 * lectura es su texto y el alcance que congela al crearse ([bookFinished], [chunksRead], [chunkCount] y
 * [chunksPending]) y, desde la **v12**, de qué es: del libro o de un capítulo ([scope] y
 * [chapterSegmentId], G595). El cuestionario del capítulo es este mismo, con otro alcance, y no otra
 * tabla: comparte con el del libro todo lo que lo hace no ser una medida.
 *
 * **Nace entero y solo cambia [completedAt], una vez** (`BookQuizDao.markCompleted`, con la guarda
 * `completedAt IS NULL`). Ninguna consulta reescribe la semilla, el algoritmo ni el alcance; lo vigila
 * `BookQuizIsolationTest` leyendo el código de los DAO, como la guarda del preregistro de la fase 8.
 *
 * [textId] **no** es clave ajena, como en el resto de tablas que apuntan a un texto: el cuestionario dice
 * lo que se preguntó aunque el texto se quite después. El índice de [textId] es el de todas sus lecturas
 * (el abierto, el último entregado, cuántas veces salió cada pregunta).
 *
 * **Qué significa que la tabla esté vacía:** que nunca se empezó ningún cuestionario del libro, no que no
 * haya preguntas del libro; esas están en `question_set` y `question` (generador `REMOTE_LLM`).
 */
@Entity(tableName = "book_quiz", indices = [Index("textId")])
data class BookQuizEntity(
    @PrimaryKey val id: String,
    val textId: String,
    /** La semilla de `SeededDraws` con que se eligieron las preguntas y se barajaron sus opciones. */
    val seed: Long,
    /** El algoritmo que eligió y barajó (`"book_quiz_v1"`): cambiar el orden de los sorteos es otro id. */
    val selectionId: String,
    val createdAt: Instant,
    /**
     * Cuándo se entregó; **null = sin entregar**, que es un hecho y no un borrador: uno abandonado porque
     * se leyó más se queda así para siempre, porque nada se borra (CLAUDE.md, regla 3).
     */
    val completedAt: Instant?,
    /** Si el libro estaba terminado al crearlo (`chunksRead == chunkCount > 0`); sin él, nada del libro entero. */
    val bookFinished: Boolean,
    /** Trozos leídos enteros al crearlo: solo se pregunta por lo leído (docs/07 §5). */
    val chunksRead: Int,
    val chunkCount: Int,
    /** Trozos leídos que el PC no había procesado al crearlo: sus preguntas irán al cuestionario siguiente. */
    val chunksPending: Int,

    // --- alcance (v12, fase 11) ---
    /**
     * De qué es el cuestionario (G595): del libro, sobre todo lo leído, o de un capítulo, solo con sus
     * preguntas. Por su nombre. `BOOK` en las filas de la v11, y no es un centinela sino **el hecho**: hasta
     * la v12 no había otro alcance. Es parte de lo congelado al crearlo, como [chunksRead]: ninguna
     * consulta lo reescribe.
     *
     * **Sin valor por defecto en Kotlin**, ni este ni [chapterSegmentId], a diferencia de las columnas de
     * la v11: un traductor que se olvidara de ellos guardaría como del libro un cuestionario de capítulo, y
     * `BookQuizDao.openOf` lo ofrecería en el sitio equivocado. Así lo olvidado no compila.
     */
    val scope: BookQuizScope,
    /**
     * El capítulo (`text_segment` CHAPTER) de un cuestionario [BookQuizScope.CHAPTER]; null en uno del
     * libro, y en todas las filas de la v11. No es clave ajena, como [textId].
     */
    val chapterSegmentId: String?,
)

/**
 * Una pregunta de un cuestionario del libro **congelada tal como se enseñó**, y su respuesta. Nace en la
 * **v11**, vacía, y es el espejo en Room de `BookQuizItemRecord`.
 *
 * **Lo enseñado se copia aquí** —enunciado, opciones en el orden enseñado, la permutación, la correcta
 * reindexada, la evidencia y el capítulo con su título— y no se lee del conjunto de preguntas:
 * `RoomQuestionRepository.persist` reescribe un conjunto sin filas en `answer`, y las respuestas del
 * libro, a propósito, no están en `answer`. Sin la copia, lo que se preguntó podría dejar de ser lo que se
 * preguntó. Por eso **no hay camino para reescribir lo congelado**: el único `UPDATE` sobre esta tabla
 * (`BookQuizDao.answer`) asigna las cuatro columnas de la respuesta y nada más.
 *
 * **Claves.** La primaria es (`quizId`, `orderIndex`): la posición en el orden enseñado. El índice
 * **único** (`quizId`, `questionId`) impide preguntar dos veces lo mismo en un cuestionario —crearlo así
 * falla entero—, y el de `questionId` sirve para contar cuántas veces salió cada pregunta. [quizId] es
 * clave ajena con `CASCADE`: una pregunta no significa nada sin su cuestionario y las dos se escriben en
 * la misma transacción. [questionId] y [questionSetId] **no** lo son: se guardan para trazarla, y lo
 * enseñado no depende de que sigan existiendo.
 *
 * **Los cuatro últimos campos distinguen tres estados, y ninguno es un cero**: sin corregir (los cuatro
 * nulos), en blanco ([selectedIndex] nulo e [isCorrect] `false`) y respondida.
 */
@Entity(
    tableName = "book_quiz_item",
    primaryKeys = ["quizId", "orderIndex"],
    foreignKeys = [
        ForeignKey(
            entity = BookQuizEntity::class,
            parentColumns = ["id"],
            childColumns = ["quizId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["quizId", "questionId"], unique = true),
        Index("questionId"),
    ],
)
data class BookQuizItemEntity(
    val quizId: String,
    /** La posición en el orden enseñado: por capítulo y las del libro al final. */
    val orderIndex: Int,
    val questionId: String,
    val questionSetId: String,
    /** De qué nivel sale: trozo, capítulo o libro entero. Por su nombre, como todos los enums. */
    val level: SummaryLevel,
    /** El capítulo (`text_segment` CHAPTER) de la pregunta; null en las del libro y en un texto sin capítulos. */
    val chapterSegmentId: String?,
    /** El `orderIndex` de ese capítulo, para ordenar los grupos del resultado. */
    val chapterOrder: Int?,
    /** Su título **tal como vino**; `""` si no tenía. La pantalla decide qué decir entonces. */
    val chapterLabel: String,
    /** El trozo de la evidencia (`question_set.segmentId` de una de trozo); null en las de capítulo y libro. */
    val evidenceSegmentId: String?,
    val type: QuestionType,
    val stem: String,
    /** Las opciones **en el orden enseñado**, como JSON con el convertidor de `List<String>`. */
    val options: List<String>,
    /**
     * La permutación del barajado como texto, `"2,0,3,1"`: el elemento `i` es el índice, en las opciones
     * de la pregunta original, de la que se enseñó en la posición `i`. Es texto y no una lista para no
     * añadir un convertidor de `List<Int>` a `Converters`; la traducen los repositorios.
     */
    val optionOrder: String,
    /** La correcta **en el orden enseñado**: se corrige contra la que vio quien respondía. */
    val correctIndex: Int,
    /** Sobre el cuerpo del trozo [evidenceSegmentId] **sin trim** (docs/06 §2.2); null sin pasaje. */
    val sourceCharStart: Int?,
    val sourceCharEnd: Int?,
    /** La elegida, en el orden enseñado; **null = en blanco o sin corregir**, lo distingue [isCorrect]. */
    val selectedIndex: Int?,
    /** **null = sin corregir**; una en blanco es `false`. */
    val isCorrect: Boolean?,
    /** Medido con `System.nanoTime`; null sin corregir, y una en blanco sí lo lleva. */
    val responseMillis: Long?,
    /** Reloj de pared: cuándo se corrigió, que es cuándo se entregó. null sin corregir. */
    val answeredAt: Instant?,
)
