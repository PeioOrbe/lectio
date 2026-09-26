package app.lectio.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import app.lectio.core.database.entity.SessionStepEntity
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QuestionType
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * Lo que el panel de docs/07 §8.1–§8.3 necesita leer de golpe (fase 7).
 *
 * **Por qué un DAO propio y no dos consultas más en [SessionDao].** Las de allí sirven a una sesión o a
 * un texto —la biblioteca, la ficha, la ventana de retomar— y están acotadas por su clave. Estas dos no
 * tienen clave: el panel agrega **todo** el historial, y una consulta sin `WHERE` conviene que se lea
 * junta con las otras que tampoco lo tienen, para que nadie la reutilice creyendo que está acotada.
 *
 * **Ninguna agrega en SQL, y es a propósito** (docs/03 §6): las medias del panel dejan fuera las
 * lecturas excluidas del análisis (G57), separan por modo (G90) y por dificultad congelada, y el par de
 * los pasos 4 y 5 cuenta como **una** observación con **dos** puntos. Un `AVG()` que no supiera eso
 * devolvería un número plausible y equivocado, y P1 lo prohíbe: lo que no se midió se dice, no se
 * promedia. Lo que sí hace el SQL es traer las filas una vez en vez de una consulta por sesión.
 *
 * No hay consulta de escritura: el panel **solo lee**.
 */
@Dao
interface DashboardDao {
    /**
     * Todos los pasos de todas las sesiones, por sesión y paso.
     *
     * **Todos, no solo los que leen.** Las lecturas son los pasos con `textId`, pero una lectura sin su
     * paso de preguntas hermano no sabe cuántos ítems la midieron —que es lo que decide si su
     * comprensión se puede enseñar en porcentaje (G51)— ni si su retención a diez minutos se pidió y se
     * saltó. Filtrar aquí por `textId IS NOT NULL` obligaría a una segunda consulta por los pasos `TEST`
     * y dejaría el panel sin denominador.
     *
     * Trae las filas de meses de entrenamiento y las vuelve a emitir con cada escritura de un paso. El
     * panel es una pantalla que se abre a ratos, no un lazo del lector: quien la pinte la recoge en un
     * `stateIn` con `WhileSubscribed`, como `:feature:stats`.
     */
    @Query("SELECT * FROM session_step ORDER BY sessionId, stepIndex")
    fun observeSteps(): Flow<List<SessionStepEntity>>

    /**
     * Las respuestas que **puntúan** de las ventanas [buckets], con **cuándo se respondieron**: lo que
     * falta para la curva de olvido de las dos ventanas sin cita (docs/07 §8.2), la inmediata y la de
     * diez minutos.
     *
     * Tiene que existir aparte de [AnswerDao.scoringAnswersOf] por dos cosas que aquella no da y esta
     * curva necesita: [TimedScoringAnswerRow.answeredAt], que es de donde sale el retraso —`answeredAt`
     * menos el `completedAt` del paso de lectura, que es la fórmula de estas dos ventanas y no la de las
     * diferidas—, y todas las lecturas en una sola consulta en vez de una por paso.
     *
     * Como allí, la **trampa queda fuera** (`q.isTrap = 0`, docs/06 §3.1): no mide comprensión. Y el
     * orden es el de las preguntas dentro de su conjunto, para que puntuarlas dé siempre lo mismo.
     *
     * [buckets] es un parámetro y no una lista literal en el SQL para que el nombre del enum lo escriba
     * el convertidor de Room y no este fichero: una ventana renombrada rompería la consulta en silencio.
     * Quien llama pasa las que quiere; pasarle una ventana **con cita** (`HOURS_24`, `DAYS_7`) no falla,
     * pero sus respuestas no llevan el retraso que manda docs/07 §8.2 —ese sale de `retention_probe` y
     * de `RetentionWindows.effectiveDelay`—, así que no se pide desde aquí.
     */
    @Query(
        """
        SELECT a.sessionId AS sessionId, a.stepIndex AS stepIndex, a.delayBucket AS delayBucket,
               a.answeredAt AS answeredAt, a.isCorrect AS isCorrect,
               q.type AS type, q.optionCount AS optionCount
        FROM answer AS a
        JOIN question AS q ON q.id = a.questionId
        WHERE q.isTrap = 0 AND a.stepIndex IS NOT NULL AND a.delayBucket IN (:buckets)
        ORDER BY a.sessionId, a.stepIndex, q.questionSetId, q.orderIndex
        """,
    )
    fun observeTimedScoringAnswers(buckets: List<DelayBucket>): Flow<List<TimedScoringAnswerRow>>
}

/**
 * Una respuesta que puntúa con cuándo se respondió y de qué lectura cuelga
 * ([DashboardDao.observeTimedScoringAnswers]). No es una tabla: es lo que devuelve el `JOIN`, y por eso
 * cada alias del SQL coincide con el nombre de su campo.
 *
 * [stepIndex] es no nulo aunque la columna sí lo sea: el `WHERE` de la consulta descarta las filas sin
 * paso —una respuesta que no pregunta por ninguna lectura de su sesión—, que no tienen lectura a la que
 * atribuir el retraso.
 */
data class TimedScoringAnswerRow(
    val sessionId: String,
    val stepIndex: Int,
    val delayBucket: DelayBucket,
    /**
     * Reloj de pared. **null = la fila no lo registró** (las anteriores a la v7): entonces el retraso de
     * esa respuesta no se puede calcular, y eso es «sin plazo conocido» y no un retraso de cero
     * (docs/00 P1). Quien pinta la curva las cuenta aparte.
     */
    val answeredAt: Instant?,
    val isCorrect: Boolean,
    val type: QuestionType,
    /** La *k* de su corrección por azar (docs/04 §7.1). */
    val optionCount: Int,
)
