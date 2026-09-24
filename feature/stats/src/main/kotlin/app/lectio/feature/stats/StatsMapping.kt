package app.lectio.feature.stats

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.domain.readsInColumns

/*
 * De las sesiones y sus pasos a las filas de las estadísticas (docs/fase-6-diseno.md §2 y §5), sin
 * estado: lo prueba `StatsMappingTest`. Desde la v7 toda sesión tiene pasos, y las medias salen de
 * ellos; una sesión de un texto tiene un paso, el 0, espejo de la sesión, así que da lo mismo que antes.
 */

/**
 * Las lecturas de una sesión cerrada: los pasos que leyeron un texto y empezaron, cada uno con su modo,
 * sus números y su propia exclusión (docs/fase-6-diseno.md §5). En una sesión de un texto, su paso 0 —el
 * espejo, si no llegó a leerse de la base ([SessionStepRecord.mirrorOf])—, que es la sesión. En una con
 * plan, cada paso de lectura, sin los que no llegaron a empezar: el calentamiento, los ejercicios y las
 * preguntas no leen. Una sesión abierta no tiene todavía ninguna: no hay WPM real ni comprensión que
 * enseñar.
 *
 * Cada lectura lleva cuántos ítems puntuaron en sus inmediatas ([ReadingRow.items]): las del par tienen
 * tres, que no son una medida por sí solos (G51), y las medias las dejan fuera.
 */
fun readingsOf(
    session: SessionRecord,
    steps: List<SessionStepRecord>,
): List<ReadingRow> {
    val reads = when {
        session.isOpen -> emptyList()
        session.planKind == SessionPlanKind.READING ->
            listOf(steps.firstOrNull { it.stepIndex == MIRROR } ?: SessionStepRecord.mirrorOf(session))
        else -> steps.filter { it.textId != null && it.startedAt != null }
    }
    return reads.map {
        ReadingRow(
            mode = it.mode,
            achievedWpm = it.achievedWpm,
            comprehension = it.comprehension,
            effectiveWpm = it.effectiveWpm,
            excluded = it.excludedFromAnalysis,
            inColumns = it.readsInColumns,
            items = immediateItemsOf(it, steps),
        )
    }
}

/**
 * Los ítems que puntuaron en las preguntas inmediatas de [reading]: el `questionCount` de su paso de
 * preguntas hecho, que `PrepareStepQuestions` deja en los que puntúan de verdad (la trampa fuera). null si
 * no lo hay: una lectura sin preguntas, o el paso 0 de una sesión de un texto.
 */
private fun immediateItemsOf(
    reading: SessionStepRecord,
    steps: List<SessionStepRecord>,
): Int? = steps.firstOrNull {
    it.kind == BlockKind.TEST &&
        it.aboutStepIndex == reading.stepIndex &&
        it.delayBucket == DelayBucket.IMMEDIATE &&
        it.status == StepStatus.DONE
}?.questionCount

/**
 * La fila de una sesión en la lista. La de un texto, como siempre. La de una sesión con plan, la de su
 * texto del nivel —el paso que su fila resume (`closedWithSteps`)—: su modo, su título, sus números y su
 * exclusión, leídos del paso, porque la fila de la sesión no nombra texto, su modo, `ADAPTIVE`, no es el
 * de ninguna lectura, y su exclusión es la de la sesión entera (docs/fase-6-diseno.md §5). Si ese paso no
 * llegó a empezar, sin números: no hubo lectura que resumir.
 *
 * La **línea base** no tiene paso del nivel a propósito (docs/10 §83b) y cae en ese caso: sin números y
 * sin título, porque lee dos textos y ninguno de los dos resume la sesión. Lo que sí sale de su primera
 * lectura es el **modo**: decir «entrenamiento adaptativo» de dos lecturas del modo 1 sería nombrar una
 * condición que no existió.
 */
fun sessionRowOf(
    session: SessionRecord,
    steps: List<SessionStepRecord>,
    titles: Map<String, String>,
): SessionRow {
    if (session.planKind == SessionPlanKind.READING) {
        return SessionRow(
            id = session.id,
            title = session.textId?.let { titles[it] }.orEmpty(),
            startedAt = session.startedAt,
            mode = session.mode,
            achievedWpm = session.achievedWpm,
            comprehension = session.comprehension,
            effectiveWpm = session.effectiveWpm,
            excluded = session.excludedFromAnalysis,
            inColumns = session.readsInColumns,
        )
    }
    val principal = steps.firstOrNull { it.forLevel }
    val read = principal?.takeIf { it.startedAt != null }
    // Sin paso del nivel —la línea base— el modo sale de su primera lectura: el de la fila es `ADAPTIVE`, que
    // no leyó nadie (`StartTrainingSession`). Sus números y su título siguen fuera: lee dos textos y ninguno
    // la resume (docs/fase-6-diseno.md §3.3), y la fila lo dice con su propia frase.
    val first = principal ?: steps.sortedBy { it.stepIndex }.firstOrNull { it.textId != null }
    return SessionRow(
        id = session.id,
        title = principal?.textId?.let { titles[it] }.orEmpty(),
        startedAt = session.startedAt,
        mode = first?.mode ?: session.mode,
        achievedWpm = read?.achievedWpm,
        comprehension = read?.comprehension,
        effectiveWpm = read?.effectiveWpm,
        excluded = read?.excludedFromAnalysis ?: session.excludedFromAnalysis,
        planKind = session.planKind,
        inColumns = first?.readsInColumns == true,
    )
}

private const val MIRROR = SessionStepRecord.MIRROR_STEP
