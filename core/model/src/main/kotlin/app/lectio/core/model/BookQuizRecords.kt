@file:UseSerializers(InstantSerializer::class)

package app.lectio.core.model

import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/*
 * Los tipos del cuestionario del libro (fase 9): unas quince preguntas que el modelo del PC escribió
 * sobre lo que ya se leyó de un texto propio, por trozos, por capítulos y del libro entero. Son el
 * espejo en Kotlin puro de `book_quiz` y `book_quiz_item` (v11): `:domain`, las pantallas y el volcado
 * de docs/03 §5 hablan de esto y no de Room.
 *
 * **El cuestionario del libro no es una medida**, y la garantía es estructural y no una bandera: sus
 * respuestas viven en estas dos tablas y **no** en `session` ni en `answer`, así que ninguna media,
 * serie, racha, calendario de transferencia ni el adaptativo pueden contarlas, se olvide quien se
 * olvide de filtrar. Es el mismo razonamiento que el del preregistro de la fase 8. Por lo mismo no hay
 * aquí ninguna comprensión ni ningún WPM: el resultado se enseña en recuento («11 de 15»), nunca en
 * porcentaje, porque con una a tres preguntas por capítulo un porcentaje fingiría una resolución que
 * no hay y se leería como la comprensión medida (docs/00 P1).
 *
 * El nivel de cada pregunta es [SummaryLevel], el mismo enum que el de los resúmenes que la
 * escribieron: una sola casa para CHUNK, CHAPTER y BOOK. Como el resto de enumeraciones del módulo,
 * las de estos registros se guardan por su nombre en la base y en las exportaciones.
 */

/**
 * Un cuestionario del libro (`book_quiz`, v11). **No cuelga de ninguna sesión**: no tiene modo, ni
 * género, ni dificultad, ni [SessionConfigSnapshot], porque no presenta nada; lo que lo ata a una
 * lectura es su texto y el alcance que congela al crearse. Desde la v12 (fase 11) puede preguntar por un
 * capítulo y no por el libro ([scope] y [chapterSegmentId]); sus preguntas siguen siendo
 * [BookQuizItemRecord] y tampoco son una medida.
 *
 * Nace entero, con sus preguntas, en una transacción, y de aquí solo cambia [completedAt], una vez.
 * Nada se borra (CLAUDE.md, regla 3): un cuestionario abandonado se queda con [completedAt] nulo.
 */
@Serializable
data class BookQuizRecord(
    val id: String,
    val textId: String,
    /**
     * La semilla de `SeededDraws` (`:engine:drills`) con que se eligieron las preguntas y se barajaron
     * sus opciones. Con [selectionId] reproduce lo que se enseñó; lo enseñado no depende de ella para
     * leerse, porque va congelado en cada [BookQuizItemRecord].
     */
    val seed: Long,
    /**
     * El algoritmo que eligió y barajó: `"book_quiz_v1"`. Cambiar el orden de los sorteos es otro
     * identificador, o la semilla guardada dejaría de reproducir lo que se enseñó.
     */
    val selectionId: String,
    val createdAt: Instant,
    /**
     * Cuándo se entregó; **null = sin entregar**. Las respuestas se escriben todas al entregar, en la
     * misma transacción que pone esto y solo si seguía nulo: un doble toque no corrige dos veces.
     *
     * Uno sin entregar se retoma con las mismas preguntas mientras el alcance no cambie ([chunksRead] y
     * [bookFinished]); si se leyó más, se crea otro y este se queda nulo para siempre, que es el hecho
     * «no se entregó» y no un borrador pendiente. Sortear otra vez al volver dejaría repetir hasta que
     * salieran las fáciles.
     */
    val completedAt: Instant?,
    /**
     * Si el libro estaba terminado al crearlo: `chunksRead == chunkCount > 0`, la misma definición que
     * `TextHeader.finished`. En false no entra ninguna pregunta del libro entero. Este campo, los tres
     * siguientes y los dos de la v12 ([scope] y [chapterSegmentId]) son **el alcance congelado**: lo que
     * se había leído cuando se eligió y sobre qué parte del libro pregunta.
     */
    val bookFinished: Boolean,
    /** Trozos leídos enteros al crearlo. Solo se pregunta por lo leído (docs/07 §5). */
    val chunksRead: Int,
    val chunkCount: Int,
    /**
     * Trozos ya leídos que el modelo del PC **no había procesado** al crearlo. Las preguntas que lleguen
     * después no entran en este cuestionario sino en el siguiente, y esto es lo que deja decirlo al
     * mirarlo después.
     */
    val chunksPending: Int,
    /**
     * Sobre qué pregunta (v12, fase 11, G595): el libro leído hasta ahí, como en la fase 9, o **un
     * capítulo** terminado de leer. Se guarda por su nombre. [BookQuizScope.BOOK] en las filas anteriores
     * a la v12, y es el hecho: la fase 9 solo sabía hacer el del libro.
     *
     * Un cuestionario sin entregar solo se retoma si el alcance coincide (`hasScopeOf`, G595): el del
     * capítulo 4 no es el del libro aunque los recuentos coincidan.
     */
    val scope: BookQuizScope = BookQuizScope.BOOK,
    /**
     * El capítulo (un segmento CHAPTER de `text_segment`) por el que pregunta un cuestionario
     * [BookQuizScope.CHAPTER]; **null** en uno del libro, también en todos los anteriores a la v12. Lo
     * reescribe el reenlace de la restauración, como el texto, porque el identificador del segmento es de
     * cada instalación.
     */
    val chapterSegmentId: String? = null,
)

/**
 * El alcance de un cuestionario del libro ([BookQuizRecord.scope], v12): el libro leído hasta ahí o un
 * capítulo. Se guarda **por su nombre** en la base y en las exportaciones, como el resto de enumeraciones
 * del módulo: renombrar una constante invalida lo escrito, así que se añade al final.
 */
enum class BookQuizScope {
    /** El libro leído hasta ahí, por trozos, por capítulos y entero si está terminado: el de la fase 9. */
    BOOK,

    /**
     * Un capítulo: las preguntas de sus trozos leídos y las del capítulo si se leyó entero, nunca las del
     * libro (la selección `book_quiz_chapter_v1`, G595).
     */
    CHAPTER,
}

/**
 * Una pregunta de un cuestionario del libro **congelada tal como se enseñó**, con su respuesta.
 *
 * Lo enseñado se copia aquí —enunciado, opciones en el orden enseñado, la permutación, la correcta
 * reindexada, la evidencia y el capítulo con su título— y no se lee del conjunto de preguntas, por lo
 * mismo que una sesión congela su [SessionConfigSnapshot]: `RoomQuestionRepository.persist` reescribe
 * un conjunto que no tiene filas en `answer`, y las respuestas del libro, a propósito, no están en
 * `answer`. Sin la copia, lo que se preguntó podría dejar de ser lo que se preguntó.
 *
 * **No lleva la seguridad 1-4** de docs/10 §79b, y es una desviación deliberada: esa escala sirve para
 * separar el azar dentro de una medida, y aquí no hay medida que filtrar.
 *
 * Los cuatro últimos campos distinguen tres estados, y ninguno es un cero:
 *
 * - **sin corregir** (el cuestionario no se ha entregado): los cuatro nulos, que son sus valores por
 *   defecto;
 * - **en blanco**: [selectedIndex] nulo e [isCorrect] `false`;
 * - **respondida**: [selectedIndex] puesto e [isCorrect] el veredicto.
 *
 * Aquí no se comprueba nada al construir, como en el resto de registros del volcado: una fila de una
 * copia ajena tiene que poder leerse y contarse. Lo que decide qué pregunta entra —solo MAIN_IDEA,
 * INFERENCE y CAUSAL, cuatro opciones distintas y no vacías, sin trampa— es la selección de `:domain`.
 */
@Serializable
data class BookQuizItemRecord(
    val quizId: String,
    /**
     * La posición en el orden en que se enseñó, que es el de la selección: por capítulo y las del libro
     * al final. Con [quizId], única.
     */
    val orderIndex: Int,
    /** La pregunta original, para trazarla; lo que se enseñó no se lee de ella sino de aquí. */
    val questionId: String,
    val questionSetId: String,
    /**
     * De qué nivel de la memoria del modelo sale: de un trozo, de un capítulo o del libro entero. Se
     * guarda por su nombre, y esos tres valores son también los de la exportación.
     */
    val level: SummaryLevel,
    /**
     * El capítulo (un segmento CHAPTER de `text_segment`) sobre el que pregunta, o el que contiene su
     * trozo; **null** en las del libro entero y en un texto sin capítulos.
     */
    val chapterSegmentId: String?,
    /** El `orderIndex` de ese capítulo, para ordenar los grupos del resultado; null con [chapterSegmentId]. */
    val chapterOrder: Int?,
    /**
     * El título del capítulo **tal como vino**, y `""` si no tenía. Los grupos del resultado se titulan
     * con esto y no con un número: el capítulo sin título de un prólogo desplazaría la numeración, que
     * contradiría la del lector («Capítulo 5 · página 132»). Qué decir cuando está vacío («Antes del primer
     * título», «Todo el texto», «El libro entero») lo decide la pantalla con [level] y
     * [chapterSegmentId].
     */
    val chapterLabel: String,
    /**
     * El trozo donde está la evidencia: el `question_set.segmentId` de una pregunta de trozo. **null**
     * en las de capítulo y de libro, que no tienen trozo que citar. Nunca el de una sesión: aquí no la
     * hay.
     */
    val evidenceSegmentId: String?,
    /** MAIN_IDEA, INFERENCE o CAUSAL; por su nombre. */
    val type: QuestionType,
    val stem: String,
    /** Las opciones **en el orden en que se enseñaron**: cuatro. */
    val options: List<String>,
    /**
     * La permutación del barajado: `optionOrder[i]` es el índice en las opciones de la pregunta
     * original de la que se enseñó en la posición `i`. Es una permutación de `0..3`.
     */
    val optionOrder: List<Int>,
    /**
     * La correcta **en el orden enseñado**, es decir, `optionOrder.indexOf` de la original. Se corrige
     * contra esta, que es la que vio quien respondía.
     */
    val correctIndex: Int,
    /**
     * Dónde está la respuesta, en `[sourceCharStart, sourceCharEnd)` **del cuerpo del trozo
     * [evidenceSegmentId]**, sin `trim`: la misma convención que [QuestionRecord.sourceCharStart]
     * (docs/06 §2.2). El barajado de las opciones no la toca.
     *
     * **null** en las de capítulo y de libro, que se escribieron con resúmenes y no tienen pasaje; y
     * siempre en MAIN_IDEA, que según docs/06 §2.2 no lleva evidencia aunque su trozo sí esté en
     * [evidenceSegmentId]. Una INFERENCE o una CAUSAL cuya cita no aparece en el trozo no llega aquí:
     * se descarta al generarla.
     */
    val sourceCharStart: Int?,
    val sourceCharEnd: Int?,
    /** La elegida, en el orden enseñado. **null = en blanco o sin corregir**: lo distingue [isCorrect]. */
    val selectedIndex: Int? = null,
    /** **null = sin corregir**; una en blanco es `false`, que no es lo mismo. */
    val isCorrect: Boolean? = null,
    /**
     * Lo que estuvo delante, medido con `System.nanoTime` como en el cuestionario de siempre. null sin
     * corregir; una en blanco sí lo lleva, aunque sea 0.
     */
    val responseMillis: Long? = null,
    /** Reloj de pared: cuándo se corrigió, que es cuándo se entregó el cuestionario. null sin corregir. */
    val answeredAt: Instant? = null,
)
