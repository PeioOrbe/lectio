package app.lectio.feature.profile.session

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.domain.StepDestination
import kotlin.math.roundToInt

/** Del paso que toca a lo que enseña el anfitrión, sin estado: lo prueba `TrainingSessionMappingTest`. */
internal object TrainingSessionMapping {
    private const val MILLIS_PER_MINUTE = 60_000.0

    /** [destination] tal como se enseña; [textTitle] es el título del texto que lee, si lee alguno. */
    fun card(
        destination: StepDestination,
        textTitle: String? = null,
    ): StepCard {
        val step = destination.step
        return StepCard(
            index = step.stepIndex,
            total = destination.total,
            kind = step.kind,
            retention = step.delayBucket != null && step.delayBucket != DelayBucket.IMMEDIATE,
            drillType = step.drillType,
            plannedMinutes = minutesOf(step.plannedMillis),
            textTitle = textTitle.takeIf { destination is StepDestination.Reading },
            targetWpm = step.targetWpm.takeIf { destination is StepDestination.Reading },
            paired = step.kind == BlockKind.RSVP || step.kind == BlockKind.RSVP_ORP,
            forLevel = step.forLevel,
            aboutIndex = step.aboutStepIndex,
            wordsPerFixation = step.config.wordsPerFixation.takeIf { step.kind == BlockKind.CHUNKED },
        )
    }

    /**
     * Los minutos orientativos del plan (docs/07 §7.1–7.2), redondeados: los 3 min 20 s de una lectura del
     * par son «unos 3 min» y el minuto y medio de las preguntas de la corta, «unos 2»; por debajo de medio
     * minuto, 0, que se dice «menos de un minuto». null si el paso no tiene minutos (los migrados, con 0).
     */
    fun minutesOf(plannedMillis: Long): Int? =
        if (plannedMillis <= 0L) null else (plannedMillis / MILLIS_PER_MINUTE).roundToInt()
}
