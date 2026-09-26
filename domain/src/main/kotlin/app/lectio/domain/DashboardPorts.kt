package app.lectio.domain

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SessionStepRecord
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/*
 * El puerto que alimenta los agregados del panel (docs/07 §8.1–§8.3, fase 7). Lo implementa
 * `:data:sessions` sobre `DashboardDao`, como los demás puertos de este módulo.
 *
 * **Es un puerto nuevo y no dos métodos más en [SessionRepository]** porque lo que pide es distinto en
 * naturaleza: aquel sirve a una sesión o a un texto y está acotado por su clave; esto lee el historial
 * entero. Un puerto aparte deja también que el panel se pruebe con un doble que no tiene que fingir las
 * treinta y tantas funciones de las sesiones.
 */

/**
 * De dónde lee el panel. **Solo lectura**: ningún agregado escribe nada.
 */
interface DashboardRepository {
    /**
     * Todos los pasos de todas las sesiones, por sesión y `stepIndex`, al día.
     *
     * Vienen **todos** y no solo los que leen: una lectura sin su paso de preguntas hermano no sabe
     * cuántos ítems la midieron —lo que decide si su comprensión se puede enseñar en porcentaje (G51)—
     * ni si su retención a diez minutos se pidió y se saltó, que es el denominador de docs/07 §8.2.
     *
     * Una sesión [app.lectio.core.model.SessionPlanKind.READING] tiene aquí su paso 0, espejo de ella
     * (`SessionStepRecord.mirrorOf`), que el repositorio escribe en la misma transacción que la sesión.
     * Si por lo que sea faltara, quien agrega lo repone desde la sesión con la misma regla que
     * [stepsFor]: así el panel ve las mismas lecturas que el adaptativo.
     */
    fun observeSteps(): Flow<List<SessionStepRecord>>

    /**
     * Las respuestas que puntúan de las ventanas **sin cita** —la inmediata y la de diez minutos—, con
     * cuándo se respondieron y de qué lectura cuelgan.
     *
     * Es lo que falta para la curva de olvido en esas dos ventanas (docs/07 §8.2): su retraso es
     * `answeredAt` menos el `completedAt` del paso de lectura, y ninguna consulta anterior traía
     * `answeredAt`. Las dos ventanas **con** cita no salen por aquí: sus puntos viven en
     * `retention_probe`, que no tiene `answeredAt`, y su retraso lo da
     * `app.lectio.engine.metrics.RetentionWindows.effectiveDelay`
     * ([RetentionRepository.observeCurvePoints]).
     *
     * La trampa queda fuera (docs/06 §3.1) y el orden es el de las preguntas dentro de su conjunto, para
     * que puntuarlas dé siempre lo mismo.
     */
    fun observeUnscheduledRetentionAnswers(): Flow<List<TimedScoringAnswer>>
}

/**
 * Una respuesta que puntúa, con lo que la medida necesita de su pregunta —como [ScoringAnswer]— **más
 * dos cosas**: de qué lectura cuelga y cuándo se respondió.
 *
 * No sustituye a [ScoringAnswer], que es lo que lee el adaptativo y no necesita instantes; existe porque
 * el retraso de la ventana inmediata y de la de diez minutos se mide con el reloj de pared y el del
 * adaptativo no se mide con nada.
 */
data class TimedScoringAnswer(
    val sessionId: String,
    /** El paso de **lectura** del que pregunta (`answer.stepIndex`), no el paso de preguntas. */
    val stepIndex: Int,
    val delayBucket: DelayBucket,
    /**
     * Reloj de pared. **null = la fila no lo registró** (las anteriores a la v7). Entonces el retraso de
     * su lectura en esa ventana no se puede calcular, y eso es «sin plazo conocido»: la respuesta se
     * cuenta como respondida y **no** se dibuja en ningún punto del eje, porque un retraso de cero sería
     * una medida inventada (docs/00 P1).
     */
    val answeredAt: Instant?,
    val type: QuestionType,
    val isCorrect: Boolean,
    /** La *k* de su corrección por azar (docs/04 §7.1). */
    val optionCount: Int,
)
