package app.lectio.data.sessions

import app.lectio.core.database.dao.DashboardDao
import app.lectio.core.database.dao.TimedScoringAnswerRow
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.SessionStepRecord
import app.lectio.domain.DashboardRepository
import app.lectio.domain.TimedScoringAnswer
import app.lectio.engine.metrics.RetentionWindows
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * [DashboardRepository] sobre Room (docs/07 §8, fase 7): una traducción, **sin criterio propio**.
 *
 * Todo lo que decide qué se enseña y qué se dice de lo que no —las medias sin las lecturas excluidas
 * (G57), la separación por modo (G90), el par como una observación con dos puntos, el suelo de cuatro
 * ítems (G51)— vive en `:domain`. Aquí no hay ni un filtro que no esté en la consulta, y por eso la
 * consulta lleva el suyo escrito: quien lea este fichero no tiene que preguntarse si además se filtra algo
 * al traducir.
 */
class RoomDashboardRepository(private val dashboard: DashboardDao) : DashboardRepository {

    override fun observeSteps(): Flow<List<SessionStepRecord>> = dashboard.observeSteps().map { rows ->
        rows.map { it.toRecord() }
    }

    override fun observeUnscheduledRetentionAnswers(): Flow<List<TimedScoringAnswer>> =
        dashboard.observeTimedScoringAnswers(UNSCHEDULED).map { rows -> rows.map { it.toAnswer() } }

    private companion object {
        /**
         * Las ventanas **sin cita**, que hoy son la inmediata y la de diez minutos. Las dos con cita no
         * salen de `answer` —sus puntos viven en `retention_probe`, que no tiene `answeredAt`—, así que
         * pedirlas aquí daría filas sin el retraso que docs/07 §8.2 manda poner en el eje.
         *
         * **Derivada y no escrita a mano.** El dueño de la distinción es
         * [RetentionWindows.nominals] (`:engine:metrics`, docs/06 §7): una ventana sin cita es
         * exactamente la que no tiene nominal. Con la lista a mano, una ventana nueva en `DelayBucket`
         * —o una que pasara a ser una cita— dejaría esta consulta callada y equivocada: la curva de
         * docs/07 §8.2 perdería una ventana entera, o traería una cuyo retraso no se puede calcular
         * desde `answer`, y ningún test de este fichero tendría por qué notarlo.
         *
         * Se recorre `DelayBucket.entries` y no `nominals`, que solo tiene las que sí son citas; el
         * orden es el del enum, que va de menos plazo a más.
         */
        val UNSCHEDULED: List<DelayBucket> = DelayBucket.entries.filter { RetentionWindows.nominalOf(it) == null }
    }
}

internal fun TimedScoringAnswerRow.toAnswer() = TimedScoringAnswer(
    sessionId = sessionId,
    stepIndex = stepIndex,
    delayBucket = delayBucket,
    answeredAt = answeredAt,
    type = type,
    isCorrect = isCorrect,
    optionCount = optionCount,
)
