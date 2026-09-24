package app.lectio.domain

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillTrialRecord
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus

/**
 * Lo que una escritura de [SessionRepository] o de [DrillRepository] tiene que cumplir y la base no
 * puede imponer (docs/fase-6-diseno.md §2–§6): `drill_result.sessionId` y `answer.stepIndex` no son
 * claves ajenas, y que un paso esté hecho o que unas respuestas cuelguen de la lectura por la que
 * preguntan no se escribe en SQL.
 *
 * Lo comprueban **las mismas funciones** en el repositorio de Room (`:data:sessions`) y en los dobles
 * de las pruebas de `:domain`: si solo lo hiciera Room, un error de quien llama pasaría en verde los
 * tests de dominio y fallaría en el móvil. Todas lanzan [IllegalArgumentException] antes de escribir
 * nada; lo que depende de lo que ya hay guardado (que el paso exista, que siga pendiente) lo mira el
 * repositorio dentro de su transacción.
 */
object SessionWriteRules {
    /** [SessionRepository.create]: solo una sesión `READING`, que tiene su paso 0 por espejo. */
    fun requireCreatable(session: SessionRecord) {
        require(session.planKind == SessionPlanKind.READING) {
            "una sesión ${session.planKind} se crea con createWithSteps: creada así no tendría pasos"
        }
    }

    /** [SessionRepository.createWithSteps]: una sesión con plan y sus pasos, numerados de 0 a n-1. */
    fun requirePlan(
        session: SessionRecord,
        steps: List<SessionStepRecord>,
    ) {
        require(session.planKind != SessionPlanKind.READING) {
            "una sesión READING se crea con create: su paso 0 es su espejo"
        }
        require(steps.all { it.sessionId == session.id }) { "todos los pasos son de la sesión ${session.id}" }
        require(steps.map { it.stepIndex }.sorted() == steps.indices.toList()) {
            "los pasos van de 0 a ${steps.size - 1}, sin huecos ni repetidos"
        }
    }

    /** [SessionRepository.saveBlock]: una sesión `READING` solo tiene el paso 0. */
    fun requireSessionBlock(
        session: SessionRecord,
        block: BlockRecord,
    ) {
        if (session.planKind == SessionPlanKind.READING) {
            require(block.stepIndex == SessionStepRecord.MIRROR_STEP) {
                "una sesión de un texto solo tiene el paso 0, y el bloque ${block.id} dice ${block.stepIndex}"
            }
        }
    }

    /**
     * [SessionRepository.saveStepBlock]: el fragmento es de su paso y, si llega la sesión, es la del
     * paso y tiene plan: una sesión `READING` guarda sus fragmentos con `saveBlock`, que escribe su
     * paso 0 desde ella, y escribir los dos por separado los desfasaría.
     */
    fun requireStepBlock(
        step: SessionStepRecord,
        block: BlockRecord,
        session: SessionRecord? = null,
    ) {
        require(block.sessionId == step.sessionId && block.stepIndex == step.stepIndex) {
            "el bloque ${block.id} no es del paso ${step.stepIndex} de ${step.sessionId}"
        }
        if (session != null) {
            require(session.id == step.sessionId) { "la sesión ${session.id} no es la del paso de ${step.sessionId}" }
            require(session.planKind != SessionPlanKind.READING) {
                "una sesión de un texto guarda sus fragmentos con saveBlock: su paso 0 es su espejo"
            }
        }
    }

    /**
     * [SessionRepository.completeQuestionStep]: [step] es un paso de preguntas ya `DONE` —uno que
     * llega pendiente seguiría pendiente, y retomar lo puntuaría otra vez—; [readingStep], si lo hay,
     * es la lectura por la que pregunta, y [retentionStep], otro paso que pregunta por ella. Cada
     * respuesta es de la sesión, cuelga de esa lectura (su `stepIndex`, no el del paso de preguntas ni
     * el 0 por defecto de [AnswerRecord]), lleva el retraso del paso y es de una de sus preguntas.
     *
     * **Solo unas preguntas inmediatas reescriben la lectura** (docs/fase-6-diseno.md §3.4): la
     * comprensión de un paso de lectura es la de sus inmediatas, y la leen el adaptativo, el nivel, los
     * máximos del perfil y el resumen. Una retención (`MIN_10`, el paso 10 de la completa) va sin
     * [readingStep]: con él, su comprensión —la de lo que queda a los diez minutos— sustituiría a la
     * de la lectura, y un paso solo la daría como si fuera la inmediata.
     */
    fun requireQuestionStep(
        step: SessionStepRecord,
        answers: List<AnswerRecord>,
        readingStep: SessionStepRecord?,
        retentionStep: SessionStepRecord?,
    ) {
        val about = requireNotNull(step.aboutStepIndex) {
            "el paso ${step.stepIndex} de ${step.sessionId} no pregunta por ninguna lectura"
        }
        require(step.status == StepStatus.DONE) { "el paso de preguntas ${step.stepIndex} se completa ya DONE" }
        require(readingStep == null || readingStep.isStep(step.sessionId, about)) {
            "la lectura de las preguntas del paso ${step.stepIndex} es el paso $about de ${step.sessionId}"
        }
        require(readingStep == null || step.delayBucket == DelayBucket.IMMEDIATE) {
            "el paso ${step.stepIndex} de ${step.sessionId} es ${step.delayBucket}: solo las inmediatas escriben " +
                "la comprensión de la lectura (docs/fase-6-diseno.md §3.4), y una retención va sin ella"
        }
        require(
            retentionStep == null ||
                (retentionStep.sessionId == step.sessionId && retentionStep.aboutStepIndex == about),
        ) { "la retención pregunta por la misma lectura, el paso $about de ${step.sessionId}" }
        answers.forEach { answer ->
            require(answer.sessionId == step.sessionId) { "las respuestas son de la sesión ${step.sessionId}" }
            require(answer.stepIndex == about) {
                "la respuesta a ${answer.questionId} cuelga del paso ${answer.stepIndex} y no de la lectura " +
                    "por la que pregunta, el $about (docs/fase-6-diseno.md §2.1)"
            }
            require(answer.delayBucket == step.delayBucket) {
                "la respuesta a ${answer.questionId} es ${answer.delayBucket} y el paso, ${step.delayBucket}"
            }
            require(answer.questionId in step.questionIds) {
                "${answer.questionId} no es una de las preguntas del paso ${step.stepIndex}"
            }
        }
    }

    /**
     * [DrillRepository.saveRun]: los ensayos son de la pasada y sus recuentos cuadran con ellos
     * —`trialCount`, todos, marcados incluidos; `flaggedCount`, los marcados; `correctCount`, los
     * aciertos de los que cuentan; `staircaseTrialCount` y `staircaseCorrectCount`, los que además mueven
     * la escalera, los que no fueron a la izquierda (`side != 'LEFT'`), y sus aciertos—; [block] y [step]
     * van juntos y solo en una pasada de sesión, los tres del mismo paso, y el paso llega `DONE`.
     */
    fun requireDrillRun(
        result: DrillResultRecord,
        trials: List<DrillTrialRecord>,
        block: BlockRecord?,
        step: SessionStepRecord?,
    ) {
        require(trials.all { it.drillResultId == result.id }) { "los ensayos son de la pasada ${result.id}" }
        require(result.trialCount == trials.size) {
            "trialCount son todos los ensayos, marcados incluidos: ${result.trialCount} y hay ${trials.size}"
        }
        require(result.flaggedCount == trials.count { it.flagged }) { "flaggedCount no cuadra con los ensayos" }
        require(result.correctCount == trials.count { !it.flagged && it.isCorrect }) {
            "correctCount son los aciertos de los ensayos que cuentan, los no marcados"
        }
        val driving = trials.filter { !it.flagged && it.side != LEFT_SIDE }
        require(result.staircaseTrialCount == driving.size) {
            "staircaseTrialCount son los ensayos que cuentan y mueven la escalera, los que no fueron a la " +
                "izquierda: ${result.staircaseTrialCount} y hay ${driving.size}"
        }
        require(result.staircaseCorrectCount == driving.count { it.isCorrect }) {
            "staircaseCorrectCount son los aciertos de los ensayos que mueven la escalera"
        }
        require((block == null) == (step == null)) { "el fragmento y el paso van juntos" }
        require((step == null) == (result.sessionId == null)) {
            "una pasada de una sesión guarda su fragmento y su paso; una libre, ninguno"
        }
        if (step != null && block != null) {
            require(result.sessionId == step.sessionId && result.stepIndex == step.stepIndex) {
                "la pasada ${result.id} no es del paso ${step.stepIndex} de ${step.sessionId}"
            }
            requireStepBlock(step, block)
            require(step.status == StepStatus.DONE) { "el paso de una pasada guardada está hecho" }
        }
    }

    private fun SessionStepRecord.isStep(
        sessionId: String,
        stepIndex: Int,
    ): Boolean = this.sessionId == sessionId && this.stepIndex == stepIndex

    /**
     * El lado que **no** mueve la escalera (`Side.LEFT` de `:engine:drills`, en `drill_trial.side`): en el
     * campo visual es otra condición (docs/10 §117b), y fuera de él ningún ensayo lleva ese lado.
     */
    private const val LEFT_SIDE = "LEFT"
}
