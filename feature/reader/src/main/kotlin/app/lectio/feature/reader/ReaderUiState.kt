package app.lectio.feature.reader

import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TimingModeId
import app.lectio.feature.reader.block.BlockRunner
import app.lectio.feature.reader.block.Presented

/**
 * Lo que cambia despacio. La presentación en sí —qué ítem se ve en cada fotograma— vive en
 * [BlockRunner], fuera del estado de Compose (docs/10 §21a, docs/02 §5).
 */
sealed interface ReaderUiState {
    data object Loading : ReaderUiState

    /** Los avisos previos (docs/10 §106d, docs/02 §2.3), antes de la cuenta atrás del primer bloque. */
    data class Warnings(
        val powerSaveActive: Boolean,
        val animationsDisabled: Boolean,
    ) : ReaderUiState

    data class Reading(
        val compiled: Presented,
        val runner: BlockRunner,
        val phase: Phase,
        /** El WPM pedido. */
        val wpm: Int,
        val snapshot: SessionConfigSnapshot,
        val minWpm: Int,
        val maxWpm: Int,
        val wpmStep: Int,
        /** El WPM que resulta de renormalizar (§32c); se enseña junto al pedido cuando no coinciden. */
        val resultingWpm: Int = wpm,
        val volumeKeysAdjustWpm: Boolean = false,
        val hapticsEnabled: Boolean = true,
        val showShortcuts: Boolean = false,
        val confirmExit: Boolean = false,
        /** El texto empieza en un bloque que no es el primero: ya se leyó parte (retomar). */
        val resumed: Boolean = false,
        /** Bloque de calibración (docs/08 §7): marca de alto contraste en cada ítem y sin sesión. */
        val calibration: Boolean = false,
        /** El trozo que se lee, para la línea de antes de empezar; null en el texto entero. */
        val chunk: ChunkLabel? = null,
        /**
         * Ya se presentó algo de esta lectura. Distingue la cuenta atrás del principio —donde sí se
         * dice qué trozo es— de las de después del panel o de segundo plano, que caen dentro del
         * bloque y no llevan nada (docs/07 §2.1). Sobrevive a volver a preparar el texto (hueco G12):
         * lo guarda el ViewModel, que es quien construye cada `Reading`.
         */
        val started: Boolean = false,
        /**
         * El nivel de una sesión del programa (docs/07 §6); null en una lectura libre. Con él, la
         * guía y las palabras por fijación son del nivel: el panel lo dice en vez de ofrecerlas, y
         * los atajos no las piden (`ReaderProgram.lockedByLevel`).
         */
        val programLevel: Int? = null,
        /**
         * Es un paso de una sesión con plan (docs/02 §4): nada de lo que congela el snapshot
         * se puede cambiar, así que el panel no lo ofrece ni los atajos lo piden (`StepLocks.lockedByPlan`),
         * y salir cierra la sesión entera.
         */
        val planned: Boolean = false,
        /** Uno de los dos pasos del par: la velocidad tampoco se cambia (docs/07 §7.1). */
        val speedLocked: Boolean = false,
        /**
         * Es la lectura de un bloque de un experimento (docs/10 §179c, decidido al abrir la fase 8).
         * Sale de que la sesión sea `plannedBy = EXPERIMENT` y de nada más.
         *
         * Con él, el WPM del lector **no se pinta** ([wpmVisible]): ver la velocidad mientras se mide es
         * una fuente de expectativa (docs/08 §1). Y la velocidad tampoco se cambia, que no es un extra
         * sino lo que hace que ocultarla tenga sentido: la fijó el preregistro y **es** la condición que
         * se compara (docs/08 §3.1), así que unos botones que mueven un número invisible no serían un
         * control sino una trampa.
         *
         * Fuera de un experimento no cambia nada: el WPM objetivo o en curso, los controles y los
         * ajustes se siguen viendo (docs/10 §179a).
         */
        val experiment: Boolean = false,
    ) : ReaderUiState {
        val orpEnabled: Boolean get() = snapshot.orpEnabled
        val theme: ReaderTheme get() = snapshot.readerTheme

        /**
         * Si el WPM del lector se puede pintar. Es **el** corte de docs/10 §179c, y está aquí para que
         * la pantalla no tenga que preguntar en cada sitio si esto es un experimento: pregunta si puede
         * enseñar la cifra.
         */
        val wpmVisible: Boolean get() = !experiment

        /** Hay un diálogo encima: ni la presentación ni la cuenta atrás corren debajo de él. */
        val modal: Boolean get() = confirmExit || showShortcuts

        /** El bucle de fotograma corre: solo presentando y sin nada encima. */
        val presenting: Boolean get() = phase == Phase.PRESENTING && !modal

        /**
         * Lo que esta lectura no atiende: las palancas del nivel en una sesión del programa, lo congelado en
         * un paso, y la velocidad en el par y en un bloque de un experimento. Los gestos y los atajos no lo
         * piden —ni vibran por ello—; quien decide de verdad es la sesión con que se lee
         * (`SessionBinding.locks`), que vuelve a aplicar estas mismas reglas.
         */
        fun refuses(intent: ReaderIntent): Boolean = (programLevel != null && ReaderProgram.lockedByLevel(intent)) ||
            (planned && StepLocks.lockedByPlan(intent)) ||
            ((speedLocked || experiment) && StepLocks.changesSpeed(intent))
    }

    /** Fin del texto: resumen del bloque, con el WPM real y la comprensión sin medir (CLAUDE.md, regla 2). */
    data class Finished(val summary: BlockSummary) : ReaderUiState

    /**
     * Fin del texto de un paso de una sesión con plan: el paso está cerrado y la navegación vuelve al
     * anfitrión de la sesión. No hay resumen: lo que sigue es otro paso (docs/02 §4).
     */
    data object StepDone : ReaderUiState

    data class Error(val reason: ErrorReason) : ReaderUiState
}

/**
 * Dónde cae el trozo que se va a leer, ya en valores de presentación: «Capítulo 3 · trozo 2 de 5»
 * o «Trozo 2 de 12» (docs/05 §5). Se enseña antes de empezar y no durante el bloque.
 */
data class ChunkLabel(
    /** El título del capítulo; vacío en un texto sin títulos (docs/10 §65b). */
    val chapter: String,
    /** Desde 1. */
    val number: Int,
    val of: Int,
)

enum class Phase {
    /** 3 · 2 · 1 antes de empezar, al reanudar tras el panel y al volver de segundo plano (§38b). */
    COUNTDOWN,

    /** Punto de fijación de 1 s al reanudar tras un toque (§38c). */
    FIXATION,
    PRESENTING,
    PAUSED,
    PANEL,
}

enum class ErrorReason {
    TEXT_NOT_FOUND,
    EMPTY_TEXT,

    /** El paso pedido ya no se puede leer: la sesión se cerró, el paso ya está hecho o no es de este lector. */
    STEP_UNAVAILABLE,
}

/** Lo que se enseña al acabar. Ningún WPM de resultado sin su comprensión: aquí, «sin medir». */
data class BlockSummary(
    val wordsPresented: Int,
    val activeMillis: Long,
    val nominalWpm: Int,
    val achievedWpm: Double,
    val backtrackCount: Int,
    val timingValid: Boolean,
    val timingJitterFrames: Double,
    val completed: Boolean,
    /** Error medio de aparición en fotogramas; el criterio de docs/08 §7 pide menos de 1. */
    val timingErrorMeanFrames: Double = 0.0,
    /** Resumen del bloque de calibración: no hubo sesión y el informe entero está en logcat. */
    val calibration: Boolean = false,
    /** Lo leído era un trozo: se puede repetir, que es una prueba de retención gratis (docs/10 §70d). */
    val chunkRead: Boolean = false,
    /** Queda otro trozo por delante en el mismo texto. */
    val hasNextChunk: Boolean = false,
    /**
     * La sesión que se acaba de cerrar, para poder medir su comprensión (fase 3). null en el
     * bloque de calibración, que no abre sesión.
     */
    val sessionId: String? = null,
    /**
     * Se puede preguntar por lo leído. Pide que el bloque se haya **terminado**: preguntar por lo
     * que no se leyó no mide comprensión, mide adivinación.
     *
     * Que haya preguntas de verdad no se sabe hasta resolverlas, y por eso el botón lleva a la
     * pantalla de comprensión aunque no las haya: allí se dice **por qué** no las hay, que es más
     * útil que un botón que desaparece sin explicación (docs/06 §3.3).
     */
    val canMeasure: Boolean = false,
)

/** Lo que el panel puede cambiar. Lo que congela el snapshot abre sesión nueva en el mismo punto (hueco G12). */
sealed interface ReaderIntent {
    data object TogglePause : ReaderIntent

    data object SpeedUp : ReaderIntent

    data object SpeedDown : ReaderIntent

    data object BackSentence : ReaderIntent

    data object BackParagraph : ReaderIntent

    data object ForwardSentence : ReaderIntent

    data object RestartBlock : ReaderIntent

    data object OpenPanel : ReaderIntent

    data object ClosePanel : ReaderIntent

    data object ToggleOrp : ReaderIntent

    data object ToggleCenterGuide : ReaderIntent

    data class SetTimingMode(val mode: TimingModeId) : ReaderIntent

    data class SetFontSize(val sp: Float) : ReaderIntent

    data class SetTheme(val theme: ReaderTheme) : ReaderIntent

    /**
     * Palabras por fijación (docs/07 §2.7, fase 4). Lo congela el snapshot, así que abre sesión
     * nueva (G12). Se acota a los límites del modelo: las teclas `1`–`9` piden más de los que hay.
     */
    data class SetWordsPerFixation(val words: Int) : ReaderIntent

    /**
     * Fijaciones por renglón en el modo 5 (docs/07 §2.3). Lo congela el snapshot. Las teclas `1`–`9`
     * piden esto en el modo 5 y palabras por fijación en el 4: cada modo, su palanca.
     */
    data class SetFixationsPerLine(val fixations: Int) : ReaderIntent

    /** Nivel de guía (docs/04 §4.4), desde el panel. También lo congela el snapshot. */
    data class SetGuideLevel(val level: Int) : ReaderIntent

    /**
     * La tecla `G` (docs/07 §2.6): el nivel siguiente **hacia abajo**, y del 0 vuelta al 3. Hacia
     * abajo porque es la dirección del entrenamiento: la guía es un andamio, no el destino.
     */
    data object CycleGuideLevel : ReaderIntent

    data object ToggleShortcuts : ReaderIntent

    data object RequestExit : ReaderIntent

    data object CancelExit : ReaderIntent

    data object ConfirmExit : ReaderIntent

    data object DismissWarnings : ReaderIntent

    /** La app pasó a segundo plano: pausa automática (docs/10 §104b). */
    data object WentToBackground : ReaderIntent

    /** La app volvió: si la pausa fue automática, cuenta atrás y sigue (docs/10 §104b). */
    data object CameToForeground : ReaderIntent

    data object CountdownFinished : ReaderIntent

    /** El bucle de fotograma vio terminar el texto. */
    data object BlockEnded : ReaderIntent

    data object ReadAgain : ReaderIntent

    /** «Responder las preguntas» del resumen: abre el cuestionario de comprensión (docs/07 §5). */
    data object Measure : ReaderIntent

    /** «Siguiente trozo» del resumen (docs/10 §70d): abre el que propone la biblioteca. */
    data object NextChunk : ReaderIntent

    /** «Repetir este trozo»: el mismo trozo otra vez, en una sesión nueva y sin salir del lector. */
    data object RepeatChunk : ReaderIntent

    data object Leave : ReaderIntent
}
