package app.lectio.feature.profile.session

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DrillType
import app.lectio.core.model.SessionPlanKind
import app.lectio.domain.StepDestination

/**
 * El anfitrión de una sesión con plan (docs/fase-6-diseno.md §4): el paso que toca, cerrando la sesión,
 * la sesión ya cerrada o un fallo. Todo sale de la base cada vez que la pantalla vuelve a estar delante;
 * nada de lo que enseña vive solo en memoria.
 */
sealed interface TrainingSessionUiState {
    data object Loading : TrainingSessionUiState

    /**
     * Toca [step]: «3 de 11 · Campo visual · unos 3 min», con Empezar; en el calentamiento, también
     * Saltar. [confirmingExit] es el diálogo de salir; [busy], que un toque ya está en marcha —abrir el
     * paso, saltarlo, salir— y los botones no atienden otro.
     */
    data class Ready(
        val planKind: SessionPlanKind,
        val step: StepCard,
        val confirmingExit: Boolean = false,
        val busy: Boolean = false,
    ) : TrainingSessionUiState

    /** No queda ningún paso pendiente: se cierra la sesión y se va a la fatiga. */
    data object Finishing : TrainingSessionUiState

    /**
     * La sesión está cerrada —abandonada, caducada o cerrada desde otra pantalla— con pasos sin hacer, o no
     * existe: no hay nada que seguir, y lo hecho se conserva.
     */
    data object Closed : TrainingSessionUiState

    /** No se pudo leer o escribir la sesión (docs/07 §8: se dice, no se deja cargando). */
    data object Failed : TrainingSessionUiState
}

/**
 * Lo que se enseña de un paso antes de empezarlo.
 *
 * @property index su `stepIndex`, desde 0: la pantalla dice `index + 1` de [total].
 * @property retention en unas preguntas, si son la retención (`MIN_10`) y no las inmediatas.
 * @property plannedMinutes los minutos orientativos del plan redondeados —0 es menos de un minuto—; null
 *   si el paso no los tiene.
 * @property textTitle el título del texto que lee el paso; null en los que no leen o si ya no está.
 * @property targetWpm el WPM que fija el plan a una lectura: una consigna, no un resultado (docs/10 §179a).
 * @property paired una lectura del par (RSVP sin y con ORP, docs/07 §7.1): mismo WPM que la otra.
 * @property aboutIndex en unas preguntas, el `stepIndex` de la lectura por la que preguntan.
 */
data class StepCard(
    val index: Int,
    val total: Int,
    val kind: BlockKind,
    val retention: Boolean = false,
    val drillType: DrillType? = null,
    val plannedMinutes: Int? = null,
    val textTitle: String? = null,
    val targetWpm: Int? = null,
    val paired: Boolean = false,
    val forLevel: Boolean = false,
    val aboutIndex: Int? = null,
    /**
     * Las palabras por fijación congeladas en el paso, para nombrar el de grupos: con una se presenta
     * palabra a palabra, y el paso se llama así (`planStepName`). null en los pasos que no son de grupos.
     */
    val wordsPerFixation: Int? = null,
) {
    /** El calentamiento se puede saltar (docs/10 §120 b+d); ningún otro paso. */
    val skippable: Boolean get() = kind == BlockKind.WARMUP
}

sealed interface TrainingSessionIntent {
    /** Empieza el paso que toca: abre su pantalla. */
    data object Start : TrainingSessionIntent

    /** Salta el calentamiento: queda `SKIPPED` con su motivo (docs/10 §120d). */
    data object Skip : TrainingSessionIntent

    /** «Salir» o atrás: pregunta antes. */
    data object RequestExit : TrainingSessionIntent

    data object CancelExit : TrainingSessionIntent

    /** Sale de verdad: la sesión se cierra como incompleta, y lo hecho se conserva. */
    data object ConfirmExit : TrainingSessionIntent

    data object Retry : TrainingSessionIntent

    /** Vuelve al inicio sin tocar la sesión: la que ya está cerrada, o la que no se pudo leer. */
    data object GoHome : TrainingSessionIntent
}

/** Lo que el anfitrión pide a la navegación. */
sealed interface TrainingSessionEvent {
    /** Abrir la pantalla del paso: la ruta la decide la navegación, que es quien conoce los destinos. */
    data class OpenStep(val destination: StepDestination) : TrainingSessionEvent

    /** La sesión está cerrada con todos sus pasos: la fatiga y después el resumen, como siempre. */
    data class Finished(val sessionId: String) : TrainingSessionEvent

    /** Volver al inicio: tras salir a mitad, o desde una sesión que ya no se puede seguir. */
    data object Left : TrainingSessionEvent
}
