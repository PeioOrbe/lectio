package app.lectio.domain

import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionStepRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/**
 * Una lectura de un texto: un paso que lo leyó, de cualquier sesión (fase 6). En una lectura de un
 * texto es su paso 0, espejo de la sesión; en una sesión con plan, cada paso que leyó un trozo suyo.
 *
 * La comprensión es la del paso ([SessionStepRecord.comprehension], la bruta), que es la de sus
 * preguntas inmediatas: null es «sin medir». [scoredItems] y [correctItems] son esas mismas respuestas
 * contadas, la trampa fuera ([QuestionRepository.scoringAnswersOf]): con menos de las que hacen una
 * medida por sí sola (G51, [StepQuestionSplit.measuresAlone]) —los tres ítems de un paso del par— la
 * comprensión se enseña como recuento, «2 de 3», y no como un porcentaje que fingiría una resolución que
 * no hay (docs/fase-6-diseno.md §3.4).
 *
 * @property planKind la clase de su sesión: una lectura de un texto, una completa, una corta.
 * @property stepCount los pasos del plan de su sesión, para «paso 9 de 11»; 1 en una lectura de un texto.
 */
data class TextReading(
    val step: SessionStepRecord,
    val planKind: SessionPlanKind,
    val stepCount: Int,
    val scoredItems: Int,
    val correctItems: Int,
)

/**
 * Las lecturas de un texto, al día, la más reciente primero: los pasos que lo nombran y empezaron
 * ([SessionRepository.observeReadingsOf]), no las filas de sesión que lo nombran. Una sesión con plan no
 * nombra texto en su fila —lo nombran sus pasos, que leen varios—, y mirar `session.textId` dejaba sus
 * lecturas fuera de la ficha (fase 6).
 *
 * La clase de cada sesión y cuántos pasos tiene su plan no cambian después de empezarla, así que se
 * leen una vez por sesión. Las respuestas sí se leen con cada cambio: la comprensión de una lectura
 * llega cuando se responden sus preguntas, después de leerla.
 */
class ObserveTextReadings(
    private val sessions: SessionRepository,
    private val questions: QuestionRepository,
) {
    operator fun invoke(textId: String): Flow<List<TextReading>> = flow {
        val plans = mutableMapOf<String, Pair<SessionPlanKind, Int>>()
        emitAll(
            sessions.observeReadingsOf(textId).map { steps ->
                steps.mapNotNull { step ->
                    val plan = plans[step.sessionId] ?: planOf(step.sessionId)?.also { plans[step.sessionId] = it }
                    plan?.let { (kind, count) -> reading(step, kind, count) }
                }
            },
        )
    }

    private suspend fun reading(
        step: SessionStepRecord,
        kind: SessionPlanKind,
        count: Int,
    ): TextReading {
        // sin comprensión no hay respuestas que contar: la lectura está «sin medir»
        val answers = step.comprehension?.let { questions.scoringAnswersOf(step.sessionId, step.stepIndex) }.orEmpty()
        return TextReading(
            step = step,
            planKind = kind,
            stepCount = count,
            scoredItems = answers.size,
            correctItems = answers.count { it.isCorrect },
        )
    }

    /** La clase de la sesión y los pasos de su plan; null si la sesión ya no existe. */
    private suspend fun planOf(sessionId: String): Pair<SessionPlanKind, Int>? {
        val session = sessions.get(sessionId) ?: return null
        val count = if (session.planKind == SessionPlanKind.READING) 1 else sessions.stepsOf(sessionId).size
        return session.planKind to count
    }
}
