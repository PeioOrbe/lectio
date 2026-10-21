package app.lectio.feature.drills.run

import app.lectio.core.model.DrillType
import app.lectio.domain.DeviceContext
import app.lectio.engine.drills.DrillTrial
import app.lectio.engine.drills.trial.TrialRun
import app.lectio.feature.drills.DrillFamily
import app.lectio.feature.drills.ThresholdView

/**
 * Una pasada de un ejercicio (docs/07 §4–§5): la introducción, los ensayos —la palabra objetivo antes, la
 * presentación y la respuesta—, el guardado y el resumen. Lo que se presenta vive en objetos planos del
 * motor ([DrillTrial], [TrialRun]) y no en el estado de Compose: el estado solo dice qué pantalla toca.
 */
sealed interface DrillRunUiState {
    data object Loading : DrillRunUiState

    /** Algo falló: se dice, no se deja cargando (docs/07 §8). Guardar se puede reintentar. */
    data class Failed(val reason: FailureReason) : DrillRunUiState

    /**
     * Lo que se dice antes de empezar: los avisos de su familia (P2), la distancia a la pantalla en el campo
     * visual —se pide si no está, y si no, se recuerda— con los grados que caben, y el tiempo del bloque.
     *
     * @property eyeDistanceCm la de Ajustes; 0 si no se ha introducido nunca.
     * @property editingDistance se está cambiando la distancia ya guardada.
     * @property fieldMaxDeg en el campo visual, hasta cuántos grados caben a la derecha; null si todavía no
     *   se conoce la pantalla o la distancia, o si no cabe el nivel ([tooNarrow]).
     * @property columnsDeg en las columnas, los grados que abarca el salto, si se sabe la distancia.
     * @property timeLimitMinutes el tope del bloque en una sesión; null en la práctica libre, que no lo tiene.
     */
    data class Intro(
        val type: DrillType,
        val levelName: String,
        val levelCount: Int,
        val inSession: Boolean,
        val eyeDistanceCm: Int,
        val editingDistance: Boolean,
        val fieldMaxDeg: Double?,
        val tooNarrow: Boolean,
        val columnsDeg: Double?,
        val timeLimitMinutes: Int?,
    ) : DrillRunUiState {
        val family: DrillFamily get() = DrillFamily.of(type)

        /** Hay que pedir la distancia: el campo visual no puede pasar de grados a milímetros sin ella. */
        val asksDistance: Boolean
            get() = family == DrillFamily.VISUAL_FIELD && (eyeDistanceCm == NO_DISTANCE || editingDistance)

        /** Se puede empezar: fuera del campo visual, siempre; en él, con la distancia y con el nivel cabiendo. */
        val canStart: Boolean
            get() = family != DrillFamily.VISUAL_FIELD || (!asksDistance && fieldMaxDeg != null && !tooNarrow)
    }

    /**
     * Las fases de la pasada, que es donde se presenta: [ensayo][trialNumber] en curso y la confirmación de
     * salir, que abandona la pasada.
     */
    sealed interface InPass : DrillRunUiState {
        val trial: DrillTrial
        val trialNumber: Int
        val confirmingExit: Boolean
    }

    /** La palabra objetivo, que se enseña antes del ensayo y fuera de su línea temporal (docs/04 §8.1). */
    data class Target(
        override val trial: DrillTrial,
        override val trialNumber: Int,
        val target: String,
        override val confirmingExit: Boolean = false,
    ) : InPass

    /**
     * El ensayo en pantalla: fijación, estímulo y máscara con el bucle de fotograma. [frozenItem] fija el
     * ítem que se ve sin presentar —la fase del ensayo en el estado— para que las capturas sean
     * deterministas; en la pasada es null y lo decide el reloj de [run].
     *
     * @property held la ventana perdió el foco con el ensayo en pantalla (la cortina de notificaciones, un
     *   diálogo del sistema): el reloj del ensayo está detenido y, al volver, el ensayo se repite.
     */
    data class Presenting(
        override val trial: DrillTrial,
        val run: TrialRun,
        override val trialNumber: Int,
        val frozenItem: Int? = null,
        override val confirmingExit: Boolean = false,
        val held: Boolean = false,
    ) : InPass

    /** La pregunta, con lo tecleado o lo marcado hasta ahora. */
    data class Responding(
        override val trial: DrillTrial,
        override val trialNumber: Int,
        val typed: String = "",
        val selected: Set<String> = emptySet(),
        override val confirmingExit: Boolean = false,
    ) : InPass

    data object Saving : DrillRunUiState

    /** La app pasó a segundo plano en mitad de la pasada: no se guardó nada, y se dice. */
    data class Abandoned(val inSession: Boolean) : DrillRunUiState

    /**
     * El resumen (docs/07 §4–§5): el umbral en su unidad —en ms si es una exposición, el ritmo de las
     * columnas en ms por salto y nunca en WPM (regla 2)—, «≤»/«≥» si es un límite, los aciertos, los ensayos
     * repetidos, la serie de umbrales anteriores del mismo nivel y el nivel siguiente o por qué no se sube.
     *
     * @property correct y [counted]: los aciertos entre los ensayos no marcados (docs/03 §2.4),
     *   de los dos lados en el campo visual; [leftCorrect] de [leftCounted] son los de la izquierda.
     * @property staircaseCorrect y [staircaseCounted]: los de los ensayos que además **mueven la escalera**,
     *   que es la cifra que decide si la progresión se detiene (docs/04 §8). Fuera del campo visual son los
     *   mismos que [correct] y [counted], y entonces no se enseñan aparte.
     * @property flaggedByTiming los ensayos repetidos porque su exposición no duró lo pedido: dicen algo de
     *   la pantalla (P3).
     * @property flaggedByPause los repetidos porque se detuvieron a mitad —pedir salir, perder el foco—:
     *   no dicen nada de la pantalla, y el resumen no los achaca a ella.
     * @property series los umbrales comparables con este, del más antiguo a este (docs/07 §8.3: sin
     *   tendencia con menos de 5).
     */
    data class Summary(
        val type: DrillType,
        val levelName: String,
        val threshold: ThresholdView,
        val correct: Int,
        val counted: Int,
        val staircaseCorrect: Int,
        val staircaseCounted: Int,
        val leftCorrect: Int,
        val leftCounted: Int,
        val flaggedByTiming: Int,
        val flaggedByPause: Int,
        val meanResponseMillis: Int?,
        val stoppedByTime: Boolean,
        val stoppedByFlags: Boolean,
        val timingValid: Boolean,
        val eyeDistanceCm: Int?,
        val series: List<ThresholdView>,
        val level: LevelNews,
        val inSession: Boolean,
        /** En la concordancia, los aciertos de las que concuerdan y de las que no, por separado (docs/04 §8.2). */
        val agreement: AgreementSplit? = null,
    ) : DrillRunUiState {
        val family: DrillFamily get() = DrillFamily.of(type)

        /** La pasada se paró por marcados, y la mayoría fueron paradas, no la pantalla. */
        val stoppedByPauses: Boolean get() = stoppedByFlags && flaggedByPause > flaggedByTiming

        /**
         * No todos los ensayos que cuentan mueven la escalera: hay que enseñar las dos cifras. Solo pasa en
         * el campo visual, donde uno de cada cuatro va a la izquierda.
         *
         * Con [staircaseCounted] a cero **no hay** segunda cifra: la tasa de la escalera es «sin medir», no
         * un 0 % (`DrillPassResult.staircaseAccuracy` es null y la pasada no detiene nada), así que no se
         * enseña un porcentaje fabricado con denominador cero.
         */
        val staircaseDiffers: Boolean get() = staircaseCounted != counted && staircaseCounted > 0
    }

    companion object {
        const val NO_DISTANCE = 0
    }
}

/** Los aciertos de la concordancia, por tipo de frase, entre los ensayos que cuentan. */
data class AgreementSplit(
    val agreeingCorrect: Int,
    val agreeingCounted: Int,
    val disagreeingCorrect: Int,
    val disagreeingCounted: Int,
)

enum class FailureReason {
    LOAD,
    SAVE,
}

/** Lo que el resumen dice del nivel (docs/07 §4). */
sealed interface LevelNews {
    /** Sube: la pasada llegó al corte. */
    data class Up(val levelName: String) : LevelNews

    /** Sigue en [levelName]; se sube al llegar a [cut]. */
    data class Stay(
        val levelName: String,
        val cut: ThresholdView,
    ) : LevelNews

    /**
     * Las dos últimas pasadas con la tasa de sus ensayos que mueven la escalera por debajo del 70 %: la
     * progresión está detenida. Es esa tasa y no el acierto de la pasada (docs/04 §8, `DrillLevelRule`).
     */
    data object Stalled : LevelNews

    /** Ya es el último nivel. */
    data object Last : LevelNews
}

sealed interface DrillRunIntent {
    /** «Empezar»: la ruta le pone el dispositivo ([Begin]). */
    data object Start : DrillRunIntent

    data class Begin(val device: DeviceContext) : DrillRunIntent

    /** Las medidas de la pantalla, para la geometría del campo visual (docs/04 §8). */
    data class Measured(val surface: SurfaceMetrics) : DrillRunIntent

    data object EditDistance : DrillRunIntent

    data class SaveDistance(val centimetres: Int) : DrillRunIntent

    data object TargetSeen : DrillRunIntent

    /** El bucle de fotograma llegó al final de la máscara del ensayo [trialIndex]. */
    data class TrialEnded(val trialIndex: Int) : DrillRunIntent

    data class Type(val symbol: Char) : DrillRunIntent

    data object DeleteTyped : DrillRunIntent

    data class Toggle(val option: String) : DrillRunIntent

    /** La respuesta: una opción, una posición, lo tecleado o lo marcado. */
    data class Answer(val given: String) : DrillRunIntent

    data object RequestExit : DrillRunIntent

    data object CancelExit : DrillRunIntent

    data object ConfirmExit : DrillRunIntent

    data object WentToBackground : DrillRunIntent

    /**
     * La ventana ganó o perdió el foco sin pasar a segundo plano: la cortina de notificaciones, un diálogo
     * —el de salir también—. Sin foco, lo que hay en pantalla puede no verse.
     */
    data class FocusChanged(val focused: Boolean) : DrillRunIntent

    data object Retry : DrillRunIntent

    data object Again : DrillRunIntent

    data object Done : DrillRunIntent
}

/**
 * Lo que la pantalla sabe de sí misma y la geometría del campo visual necesita (docs/04 §8): el ancho de
 * la superficie del ejercicio, los píxeles por milímetro **físicos** (`xdpi`), el margen y el ancho que
 * se reserva por carácter —el avance de la «m» con la letra de los estímulos—.
 */
data class SurfaceMetrics(
    val widthPx: Int,
    val pxPerMm: Double,
    val marginPx: Int,
    val charWidthPx: Double,
)

sealed interface DrillRunEvent {
    data object Exit : DrillRunEvent

    /** El paso de la sesión quedó hecho (docs/02 §4). */
    data class StepDone(val sessionId: String) : DrillRunEvent
}
