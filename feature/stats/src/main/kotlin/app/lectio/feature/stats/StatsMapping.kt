package app.lectio.feature.stats

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.domain.readsInColumns

/*
 * De las sesiones y sus pasos a las filas de las estadísticas (docs/03 §2.4 y docs/04 §6.6), sin
 * estado: lo prueba `StatsMappingTest`. Desde la v7 toda sesión tiene pasos, y las medias salen de
 * ellos; una sesión de un texto tiene un paso, el 0, espejo de la sesión, así que da lo mismo que antes.
 */

/**
 * Las lecturas de una sesión cerrada: los pasos que leyeron un texto y empezaron, cada uno con su modo,
 * sus números y su propia exclusión (docs/04 §6.6). En una sesión de un texto, su paso 0 —el
 * espejo, si no llegó a leerse de la base ([SessionStepRecord.mirrorOf])—, que es la sesión. En una con
 * plan, cada paso de lectura, sin los que no llegaron a empezar: el calentamiento, los ejercicios y las
 * preguntas no leen. Una sesión abierta no tiene todavía ninguna: no hay WPM real ni comprensión que
 * enseñar.
 *
 * Cada lectura lleva cuántos ítems puntuaron en sus inmediatas ([ReadingRow.items]): las del par tienen
 * tres, que no son una medida por sí solos (G51), y las medias las dejan fuera. Y lleva su fórmula de
 * velocidad efectiva ([ReadingRow.scoreFormulaId]), porque dos fórmulas no se promedian (G331).
 *
 * Una sesión de un texto que **no presentó ninguna palabra** —se abrió y se salió, o se cerró por caducidad
 * sin leer— no tiene lectura: las lecturas son las que empezaron, y su «WPM real 0» no es una medida
 * (docs/00 P1, regla 2). La fila sigue en la base, que no se toca; aquí solo no cuenta.
 */
fun readingsOf(
    session: SessionRecord,
    steps: List<SessionStepRecord>,
): List<ReadingRow> {
    val reads = when {
        session.isOpen -> emptyList()
        session.planKind == SessionPlanKind.READING && !session.presentedAnything -> emptyList()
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
            scoreFormulaId = it.scoreFormulaId,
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
 * de ninguna lectura, y su exclusión es la de la sesión entera (docs/04 §6.6). Si ese paso no
 * llegó a empezar, o se abrió sin presentar ninguna palabra, sin números: no hubo lectura que resumir, y su
 * «WPM real 0» se leería como una medida (docs/00 P1).
 *
 * La **línea base** no tiene paso del nivel a propósito (docs/10 §83b) y cae en ese caso: sin números y
 * sin título, porque lee dos textos y ninguno de los dos resume la sesión. Lo que sí sale de su primera
 * lectura es el **modo**: decir «entrenamiento adaptativo» de dos lecturas del modo 1 sería nombrar una
 * condición que no existió. Una **ronda de transferencia** tampoco tiene paso del nivel
 * (`PlanTransferSession`) y cae en el mismo caso: no se resume en una fila, y cada prueba cuenta en las
 * medias de su modo. Vale también para una ronda **de una sola prueba**, que existe —una ronda parcial,
 * porque una prueba sin texto no impide las otras (`TransferPlan.Ready` solo pide una)—: por eso la
 * excepción del experimento va atada a su clase y no a «lee un solo texto».
 *
 * Un **experimento** no tiene paso del nivel —no cuenta para ninguno (docs/04 §6.6)— pero lee **un solo**
 * texto por construcción (`ExperimentPlan.Ready`: una lectura en la condición de su brazo, docs/08 §3), así
 * que esa lectura sí resume la sesión: la fila lleva su título, su modo y sus números. Si no llegó a
 * empezar o no presentó ninguna palabra, sin números, como un plan cerrado antes de su texto del nivel.
 *
 * Una sesión de un texto que **no presentó ninguna palabra** sale sin números: un «WPM real 0» se leería
 * como una medida (docs/00 P1, regla 2), y no hubo lectura que resumir. No se borra nada: es la pantalla la
 * que no lo enseña.
 */
fun sessionRowOf(
    session: SessionRecord,
    steps: List<SessionStepRecord>,
    titles: Map<String, String>,
): SessionRow {
    if (session.planKind == SessionPlanKind.READING) {
        val presented = session.presentedAnything
        return SessionRow(
            id = session.id,
            title = session.textId?.let { titles[it] }.orEmpty(),
            startedAt = session.startedAt,
            mode = session.mode,
            achievedWpm = session.achievedWpm.takeIf { presented },
            comprehension = session.comprehension.takeIf { presented },
            effectiveWpm = session.effectiveWpm.takeIf { presented },
            excluded = session.excludedFromAnalysis,
            inColumns = session.readsInColumns,
        )
    }
    val principal = steps.firstOrNull { it.forLevel }
        ?: steps.singleOrNull { it.textId != null }?.takeIf { session.planKind == SessionPlanKind.EXPERIMENT }
    // Empezado no basta: un paso se marca al abrirse (`markStepStarted`), y uno abierto y abandonado sin
    // presentar nada tiene `startedAt` y un WPM 0 que no es una medida (docs/00 P1), como la lectura vacía.
    val read = principal?.takeIf { it.startedAt != null && it.wordsPresented > 0 }
    // Sin paso que la resuma —la línea base, una ronda de transferencia— el modo sale de su primera lectura:
    // el de la fila es `ADAPTIVE`, que no leyó nadie (`StartTrainingSession`). Sus números y su título siguen
    // fuera: ninguna de sus lecturas la resume (docs/07 §6.2), y la fila lo dice con su propia frase.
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

/**
 * La sesión presentó alguna palabra. Sin ninguna, su WPM real es el 0 de dividir cero entre cero, y no una
 * velocidad: no hay lectura que resumir ni que contar.
 */
private val SessionRecord.presentedAnything: Boolean get() = wordsPresented > 0

private const val MIRROR = SessionStepRecord.MIRROR_STEP
