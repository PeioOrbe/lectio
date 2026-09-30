package app.lectio.feature.experiments

import app.lectio.core.model.ExperimentDesign
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.ExperimentTemplate
import app.lectio.core.model.FixationLimits
import app.lectio.core.model.PredictedOutcome
import app.lectio.core.model.PredictionDirection
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.domain.NewExperiment
import app.lectio.domain.PreregisterResult
import kotlin.math.roundToInt

/*
 * El preregistro (docs/08 §2, docs/10 §129a): el formulario que se rellena **antes** de la primera
 * sesión y que queda bloqueado. Valores de presentación; quien decide si entra es
 * `PreregisterExperiment`, y lo que devuelve cuando no entra son sus negativas, que esta pantalla
 * enseña una por una.
 *
 * **La predicción no tiene campo de texto, y es el motivo de que esta pantalla exista** (docs/09
 * G334): se elige con controles —medida, dirección, condición y diferencia mínima— y se **redacta en
 * prosa** debajo, que es la frase que se lee antes de decidir. Una prosa que se pudiera separar de la
 * estructura acabaría contradiciéndola, y entonces habría dos casas para el mismo hecho.
 *
 * **No hay borrador**: nada de lo que se escribe aquí se guarda hasta «Empezar», y lo que se escribe
 * en «Empezar» ya no se puede cambiar.
 */

/** Los límites del WPM objetivo, tal como los tiene puestos quien lee (docs/10 §26b: el paso, 25). */
data class WpmLimits(
    val min: Int,
    val max: Int,
    val step: Int,
)

/**
 * La predicción, por sus partes.
 *
 * @property favoredArm la condición que la predicción dice que dará el valor **más alto** de [metric].
 *   «Más alto» es literal y no «mejor»: es lo que el informe comprueba, y en los retrocesos y en la
 *   fatiga visual más alto es peor. La app no dice cuál es mejor (docs/10 §132b). Null con
 *   [PredictionDirection.NO_DIFFERENCE], que no nombra ninguna.
 * @property differenceSteps la diferencia mínima, en pasos del control. Se guarda en pasos y no en su
 *   valor para que sumar y restar no acumule error: en la comprensión un paso es un centésimo, y
 *   sumar tres veces 0,05 no da 0,15.
 */
data class PredictionForm(
    val metric: ExperimentMetric,
    /**
     * **null es «sin elegir», y es el estado de partida cuando el catálogo no sugiere nada** (D y E,
     * que docs/08 §3 deja **abiertas**). La primera versión caía en `FAVORS_ARM` con el primer brazo,
     * así que el formulario del único experimento ejecutable de predicción abierta llegaba con una
     * predicción direccional **que había escrito la app**, y el informe la enseñaría luego como «tu
     * predicción». Eso es justo lo que el preregistro existe para impedir (docs/08 §2). Lo encontró la
     * revisión de la capa D.
     */
    val direction: PredictionDirection?,
    val favoredArm: ReadingMode?,
    val differenceSteps: Int,
) {
    /** Si la predicción está completa: sin dirección no hay nada que comprobar y no se puede preregistrar. */
    val chosen: Boolean
        get() = direction != null &&
            (direction == PredictionDirection.NO_DIFFERENCE || favoredArm != null)
}

/**
 * El formulario entero. [arms] y [design] salen del catálogo y no se eligen: lo que define un
 * experimento es de cuál de los cinco sale (docs/08 §3).
 *
 * @property chunkWordsPerFixation las palabras por fijación de la condición agrupada; **null cuando
 *   ninguna agrupa**, que es todo menos D. El formulario no pregunta lo que no define ninguna condición.
 * @property targetWpm el WPM objetivo, que se congela en la fila. Es un WPM **pedido** y no un
 *   resultado, así que se puede mirar solo (docs/10 §179a).
 */
data class SetupForm(
    val templateId: ExperimentId,
    val name: String,
    val hypothesis: String,
    val arms: List<ReadingMode>,
    val design: ExperimentDesign,
    val prediction: PredictionForm,
    val sessionsPerArm: Int,
    val genre: TextGenre,
    val targetWpm: Int,
    val wpm: WpmLimits,
    val chunkWordsPerFixation: Int?,
)

/**
 * La pantalla.
 *
 * @property form null mientras se leen los ajustes, que son de donde salen el WPM de partida y sus
 *   límites.
 * @property submitting «Empezar» está escribiendo: no se puede tocar otra vez, porque escribiría dos
 *   experimentos.
 * @property rejection la negativa que devolvió el caso de uso, tal cual. **Ninguna escribió nada** y
 *   todas dicen qué falta, así que el formulario sigue en pie y se puede arreglar y volver a intentarlo.
 * @property failed no se pudo escribir por un fallo que no es una negativa; se dice y se puede
 *   reintentar.
 */
data class SetupUiState(
    val form: SetupForm? = null,
    val submitting: Boolean = false,
    val rejection: PreregisterResult.Rejected? = null,
    val failed: Boolean = false,
)

sealed interface SetupIntent {
    data class ChangeName(val value: String) : SetupIntent

    data class ChangeHypothesis(val value: String) : SetupIntent

    data class ChangeMetric(val value: ExperimentMetric) : SetupIntent

    data class ChangeDirection(val value: PredictionDirection) : SetupIntent

    data class ChangeFavoredArm(val value: ReadingMode) : SetupIntent

    /** Sube o baja la diferencia mínima en pasos del control. */
    data class ChangeDifference(val by: Int) : SetupIntent

    /** Sube o baja las sesiones por condición, de dos en dos: el contrapeso reparte de cuatro en cuatro. */
    data class ChangeSessions(val by: Int) : SetupIntent

    data class ChangeGenre(val value: TextGenre) : SetupIntent

    /** Sube o baja el WPM objetivo, en pasos de los ajustes. */
    data class ChangeTargetWpm(val by: Int) : SetupIntent

    data class ChangeChunkWords(val by: Int) : SetupIntent

    /** «Empezar»: escribe el experimento y todas sus plazas, o devuelve una negativa. */
    data object Start : SetupIntent

    data object Back : SetupIntent
}

/**
 * Del catálogo y de los ajustes al formulario, y del formulario a lo que el caso de uso pide. Son
 * funciones puras: se prueban sin dominio ni Compose.
 */
internal object SetupMapping {
    /** Las sesiones por condición se mueven de dos en dos: el contrapeso ABBA pide un número par. */
    const val SESSIONS_STEP = 2

    /** Como poco, dos sesiones por condición: un bloque ABBA entero. */
    const val MIN_SESSIONS_PER_ARM = 2

    /**
     * Como mucho. **Es un tope del control y no una regla del dominio**: `PreregisterExperiment` acepta
     * cualquier número par, y este solo evita que el más se quede sin fondo. Con 24 por condición son 96
     * trozos curados, muy por encima de lo que cualquier corpus va a dar.
     */
    const val MAX_SESSIONS_PER_ARM = 24

    /** Un paso de la diferencia mínima en las dos medidas de velocidad, en WPM. */
    const val WPM_DIFFERENCE_STEP = 5

    /** Un paso en la comprensión: un punto, que es un centésimo de la escala 0..1 en que se guarda. */
    const val COMPREHENSION_DIFFERENCE_STEP = 0.01

    /** Como poco un paso: una diferencia mínima de cero no distingue nada que se pueda comprobar. */
    const val MIN_DIFFERENCE_STEPS = 1

    /** Como mucho. Tope del control, por lo mismo que [MAX_SESSIONS_PER_ARM]. */
    const val MAX_DIFFERENCE_STEPS = 40

    /** El formulario de partida: lo que da el catálogo, con los ajustes de quien lee como valores. */
    fun form(
        template: ExperimentTemplate,
        prefs: UserPreferences,
    ): SetupForm {
        val arms = template.arms
        val metric = template.suggestedPrediction?.metric ?: ExperimentMetric.EFFECTIVE_WPM
        return SetupForm(
            templateId = template.id,
            name = "",
            hypothesis = "",
            arms = arms,
            // los cinco ejecutables tienen diseño; la línea base, que no lo tiene, no llega a esta pantalla
            design = template.design ?: ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
            prediction = prediction(template.suggestedPrediction, metric, arms),
            sessionsPerArm = template.defaultSessionsPerArm ?: MIN_SESSIONS_PER_ARM,
            genre = TextGenre.DIVULGACION,
            targetWpm = prefs.defaultWpm.coerceIn(prefs.minWpm, prefs.maxWpm),
            wpm = WpmLimits(prefs.minWpm, prefs.maxWpm, prefs.wpmStep),
            chunkWordsPerFixation = chunkWords(arms, prefs.wordsPerFixation),
        )
    }

    /**
     * La predicción de partida: la sugerida del catálogo cuando la hay, y si no una abierta sobre la
     * velocidad efectiva, que es la única de las dos de velocidad que se puede mirar sola porque lleva
     * la comprensión dentro. Abierta **no** es «sin predicción»: es que docs/08 §3 no se atreve a
     * predecir y la escribe quien preregistra, que es lo que el preregistro pide.
     */
    fun prediction(
        suggested: PredictedOutcome?,
        metric: ExperimentMetric,
        arms: List<ReadingMode>,
    ): PredictionForm {
        val direction = suggested?.direction
        return PredictionForm(
            metric = metric,
            direction = direction,
            favoredArm = when (direction) {
                null, PredictionDirection.NO_DIFFERENCE -> null
                PredictionDirection.FAVORS_ARM ->
                    arms.firstOrNull { it.name == suggested?.favoredArm } ?: arms.firstOrNull()
            },
            differenceSteps = suggested?.let { stepsOf(metric, it.minimumDifference) } ?: metric.defaultSteps,
        )
    }

    /** Lo que vale un paso del control en las unidades de la medida. */
    private val ExperimentMetric.valueOfStep: Double
        get() = when (this) {
            ExperimentMetric.EFFECTIVE_WPM, ExperimentMetric.ACHIEVED_WPM -> WPM_DIFFERENCE_STEP.toDouble()
            ExperimentMetric.COMPREHENSION_RAW -> COMPREHENSION_DIFFERENCE_STEP
            ExperimentMetric.BACKTRACKS_PER_100_WORDS, ExperimentMetric.VISUAL_FATIGUE -> UNIT_STEP
        }

    /**
     * Lo que se propone cuando el catálogo deja la predicción abierta. Son cifras del control, no
     * medidas: 20 WPM, 10 puntos de comprensión, 2 retrocesos por cada 100 palabras y 1 punto de fatiga.
     */
    private val ExperimentMetric.defaultSteps: Int
        get() = when (this) {
            ExperimentMetric.EFFECTIVE_WPM, ExperimentMetric.ACHIEVED_WPM -> DEFAULT_WPM_STEPS
            ExperimentMetric.COMPREHENSION_RAW -> DEFAULT_COMPREHENSION_STEPS
            ExperimentMetric.BACKTRACKS_PER_100_WORDS -> DEFAULT_BACKTRACK_STEPS
            ExperimentMetric.VISUAL_FATIGUE -> MIN_DIFFERENCE_STEPS
        }

    /** La diferencia mínima que se guarda, en las unidades de la medida. */
    fun minimumDifference(
        metric: ExperimentMetric,
        steps: Int,
    ): Double = steps * metric.valueOfStep

    /**
     * El número que se enseña de esa diferencia: WPM en las dos de velocidad, **puntos** en la
     * comprensión —que se guarda en 0..1 y se lee en puntos—, y la propia cifra en las otras dos.
     */
    fun shownDifference(
        metric: ExperimentMetric,
        steps: Int,
    ): Int = when (metric) {
        ExperimentMetric.EFFECTIVE_WPM, ExperimentMetric.ACHIEVED_WPM -> steps * WPM_DIFFERENCE_STEP
        else -> steps
    }

    /** Los pasos que hacen ese valor, para partir de una predicción sugerida. */
    fun stepsOf(
        metric: ExperimentMetric,
        value: Double,
    ): Int = (value / metric.valueOfStep).roundToInt().coerceIn(MIN_DIFFERENCE_STEPS, MAX_DIFFERENCE_STEPS)

    /** La medida cambia: la diferencia mínima vuelve a la de esa medida, porque las unidades son otras. */
    fun withMetric(
        form: PredictionForm,
        metric: ExperimentMetric,
    ): PredictionForm = form.copy(metric = metric, differenceSteps = metric.defaultSteps)

    /**
     * La dirección cambia. Sin diferencia no nombra condición —y `coherentWith` la rechaza si la
     * nombra—; a favor de una, se propone la primera de los brazos, en el orden que congela el
     * preregistro.
     */
    fun withDirection(
        form: PredictionForm,
        direction: PredictionDirection,
        arms: List<ReadingMode>,
    ): PredictionForm = when (direction) {
        PredictionDirection.NO_DIFFERENCE -> form.copy(direction = direction, favoredArm = null)
        PredictionDirection.FAVORS_ARM ->
            form.copy(direction = direction, favoredArm = form.favoredArm ?: arms.firstOrNull())
    }

    /**
     * La predicción estructurada que se guarda. Pide una **elegida** ([PredictionForm.chosen]): sin
     * dirección no hay predicción que comprobar, y quien llama no puede preregistrar hasta que la haya.
     */
    fun predictionOf(form: SetupForm): PredictedOutcome = PredictedOutcome(
        metric = form.prediction.metric,
        direction = requireNotNull(form.prediction.direction) {
            "no se puede preregistrar sin dirección: la predicción la escribe quien preregistra (docs/08 §2)"
        },
        favoredArm = form.prediction.favoredArm
            ?.name
            ?.takeIf { form.prediction.direction == PredictionDirection.FAVORS_ARM },
        minimumDifference = minimumDifference(form.prediction.metric, form.prediction.differenceSteps),
    )

    /** Lo que se le pasa al caso de uso. El nombre y la hipótesis van tal cual: son del lector. */
    fun newExperiment(form: SetupForm): NewExperiment = NewExperiment(
        templateId = form.templateId,
        name = form.name,
        hypothesis = form.hypothesis,
        prediction = predictionOf(form),
        genre = form.genre,
        targetWpm = form.targetWpm,
        chunkWordsPerFixation = form.chunkWordsPerFixation,
        sessionsPerArm = form.sessionsPerArm,
    )

    /**
     * Las palabras por fijación de partida; null si ninguna condición agrupa. Con una sola no hay grupo
     * (`MissingChunkSize`), así que se parte de dos aunque los ajustes tengan una.
     */
    private fun chunkWords(
        arms: List<ReadingMode>,
        preferred: Int,
    ): Int? = if (ReadingMode.CHUNKED in arms) {
        preferred.coerceIn(
            FixationLimits.MIN_WORDS_PER_FIXATION + 1,
            FixationLimits.MAX_WORDS_PER_FIXATION,
        )
    } else {
        null
    }

    /** Un paso en las medidas que se cuentan de una en una: los retrocesos y la fatiga visual. */
    private const val UNIT_STEP = 1.0

    /** 20 WPM: el orden del ejemplo de docs/08 §2, y lo que el catálogo sugiere en B. */
    private const val DEFAULT_WPM_STEPS = 4

    /** 10 puntos de comprensión bruta. */
    private const val DEFAULT_COMPREHENSION_STEPS = 10

    /** 2 retrocesos por cada 100 palabras. */
    private const val DEFAULT_BACKTRACK_STEPS = 2
}
