package app.lectio.feature.reader

import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TimingModeId
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.domain.BookContext
import app.lectio.feature.reader.block.BlockRunner
import app.lectio.feature.reader.block.Presented

/**
 * Lo que cambia despacio. La presentación en sí —qué ítem se ve en cada fotograma— vive en
 * [BlockRunner], fuera del estado de Compose (docs/10 §21a, docs/02 §5).
 */
sealed interface ReaderUiState {
    data object Loading : ReaderUiState

    /**
     * Los avisos previos (docs/10 §106d, docs/02 §2.3), antes de la cuenta atrás del primer bloque. Con
     * [screenReaderActive], que hay un lector de pantalla que explora al tacto: durante la presentación no
     * puede decir las palabras, y la app lo dice al detectarlo (docs/07 §10). Con [calibration], antes del
     * bloque de calibración, que no deja sesión: el aviso del ahorro de batería no puede hablar de una.
     */
    data class Warnings(
        val powerSaveActive: Boolean,
        val animationsDisabled: Boolean,
        val screenReaderActive: Boolean = false,
        val calibration: Boolean = false,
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
        /**
         * Se lee **de corrido** (fase 9): al acabar el trozo empieza el siguiente en este mismo lector,
         * sin resumen ni preguntas, cada uno en su sesión. Lo decide la lectura y no la ruta
         * (`ContinuousReading.applies`): un texto curado o una sesión del programa no van nunca de corrido.
         *
         * Con él, la cuenta atrás del principio de cada trozo dice dónde va la lectura en el libro ([book])
         * en vez de qué trozo es ([chunk]), y salir es parar: el resumen de la tanda sin salir del lector.
         */
        val continuous: Boolean = false,
        /**
         * Dónde cae el trozo en el libro, para situar cualquier palabra suya con `BookContext.placeAt` sin
         * volver a la base; null en el texto entero y en la calibración. Se lee en la cuenta atrás y en el
         * panel, nunca por fotograma (docs/02 §5).
         */
        val book: BookContext? = null,
        /**
         * El título del capítulo que abre este trozo, para enseñarlo en grande en la cuenta atrás de una
         * lectura de corrido, donde no hay resumen entre trozos que diga que empieza otro capítulo. null si
         * no es de corrido, si el trozo no es el primero de su capítulo, si no se empieza por su primera
         * palabra o si el capítulo no tiene título (`ContinuousReading.chapterCard`).
         */
        val chapterCard: String? = null,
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

    /**
     * Fin de una tanda de lectura de corrido (fase 9): se paró, o se llegó al final del libro. Es el único
     * resumen de corrido —entre dos trozos no hay ninguno— y sale sin salir del lector: desde aquí se sigue
     * leyendo por la palabra guardada, se va al cuestionario del libro o al del último capítulo terminado
     * (fase 11), o se sale.
     */
    data class SittingEnded(val summary: SittingSummary) : ReaderUiState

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

/**
 * Por qué una lectura no se puede hacer. Cada valor tiene su frase (`messageRes`), que dice lo que pasó y
 * nunca el mensaje de una excepción. La comparte el modo 1.
 */
enum class ErrorReason {
    TEXT_NOT_FOUND,
    EMPTY_TEXT,

    /**
     * El paso pedido no es para este lector: no existe, no lee ningún texto o se lee en otra pantalla (el
     * modo 1). Un paso ya hecho, o de una sesión cerrada, no llega aquí: sigue con la sesión
     * ([ReaderEvent.StepDone], docs/02 §4).
     */
    STEP_UNAVAILABLE,

    /**
     * El texto tiene fila y no cuerpo: la copia de la nube no se lleva los textos (docs/03 §5.1). Se arregla
     * reimportando el documento original. Si es un paso de un entrenamiento, la sesión sigue abierta; en una
     * lectura libre no se llegó a abrir ninguna.
     */
    BODY_MISSING,

    /**
     * Algo de lo que la lectura lee o escribe en el móvil falló (docs/07 §8): casi siempre una escritura en la
     * base —abrir la sesión, un fragmento, cerrarla, un ajuste que reabre—, y también lo poco que se lee fuera
     * de la preparación tolerante —los ajustes, el texto de calibración—. Lo que no llegó a guardarse se ha
     * perdido. La pantalla no dice cuál de las dos falló ni promete recuperarlo, y la lectura se deja ahí en
     * vez de llevarse el proceso.
     */
    SAVE_FAILED,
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

/**
 * El resumen de una **tanda** de lectura de corrido (fase 9): la suma de las sesiones de trozo que la tanda
 * cerró —las terminadas, la parada y las que cerró un ajuste congelado (G12)—, que se enseña al parar o al
 * llegar al final del libro. **No se guarda**: la unidad de medida sigue siendo la sesión (docs/03 §2.3), y
 * lo que une las de una tanda en los datos es su `sittingId`.
 *
 * Ningún WPM de resultado sin su comprensión (CLAUDE.md, regla 2): de corrido no hay preguntas, así que
 * [achievedWpm] se enseña siempre con «Comprensión: sin medir» al lado, también cuando no hay cifra.
 */
data class SittingSummary(
    /** El texto de la tanda: el cuestionario del libro es suyo. */
    val textId: String,
    /** Las palabras de todas las sesiones de la tanda. */
    val wordsPresented: Int,
    /** El tiempo activo de todas ellas, en milisegundos. */
    val activeMillis: Long,
    /**
     * El WPM real de la tanda, de las sumas —Σ palabras / Σ tiempo activo—, y no la media de los WPM de
     * cada trozo, que pesaría igual un trozo leído a medias que uno entero.
     *
     * null si la tanda no llegó a presentar ninguna palabra o no tuvo tiempo activo —se paró en la cuenta
     * atrás—: un «WPM real 0» se leería como una medida, y no hubo ninguna (docs/00 P1, regla 2). La
     * pantalla lo dice en lugar de la cifra.
     */
    val achievedWpm: Double?,
    /** Los trozos que la tanda dejó leídos (`finishedChunk`): de una vez o terminados por una continuación. */
    val chunksFinished: Int,
    /**
     * Dónde quedó la lectura en el libro: la palabra siguiente a la última vista al parar, o el final del
     * último trozo al llegar al final del libro. Lleva `finished` igual a [bookFinished] y, sin terminar,
     * nunca el 100 %: quien llega al final del último trozo con alguno anterior sin leer no ha terminado el
     * libro (H13), y la etiqueta no puede decir «Terminado». null sin lugar en el libro (texto entero).
     */
    val place: BookPlaceLabel?,
    /**
     * El libro está leído entero: **todos** sus trozos (`chunksRead == chunkCount`), no solo el último.
     * Solo puede serlo al llegar al final ([reachedBookEnd]).
     */
    val bookFinished: Boolean,
    /**
     * La tanda llegó al final del libro: detrás del último trozo leído no queda ninguno sin leer. Puede
     * quedar alguno **antes** ([chunksLeft]): de corrido no se vuelve al principio. false si se paró.
     */
    val reachedBookEnd: Boolean = false,
    /**
     * Los trozos sin leer que quedan en el libro al llegar al final con huecos (H13); 0 si se terminó y
     * también si se paró, que no los cuenta.
     */
    val chunksLeft: Int = 0,
    /**
     * Se ofrece «Responder las preguntas del libro», con la misma regla que la tarjeta de la ficha
     * (`BookQuizOffer.visible`): en un texto que puede ir al modelo del PC, con la función encendida o con
     * algo que enseñar. Solo al llegar al final del libro; llega un momento después de enseñarse el resumen,
     * que no lo espera.
     */
    val offerBookQuiz: Boolean = false,
    /**
     * En lugar del botón, la línea que dice que las preguntas del libro están apagadas en Ajustes: el texto
     * podría ir al modelo del PC y la función está apagada, sin preguntas de antes. En un texto que no va al
     * PC —curado, reservado o quitado— no se dice nada, porque encenderla no cambiaría nada (P1).
     */
    val bookQuizTurnedOff: Boolean = false,
    /**
     * «Responder las preguntas del capítulo» (fase 11, G609): el cuestionario del **último capítulo que la
     * tanda dejó leído entero** (G633), solo si sus preguntas están listas (G632). null si la tanda no terminó
     * ningún capítulo, si el texto no tiene capítulos o si las del capítulo todavía no están, que es lo más
     * frecuente: esperan a que el modelo del PC procese lo recién leído. Al parar y al llegar al final del
     * libro; llega un momento después de enseñarse el resumen, como [offerBookQuiz].
     */
    val chapterQuiz: SittingChapterQuiz? = null,
)

/**
 * El cuestionario de capítulo que ofrece el resumen de una tanda (fase 11, G609 y G633): el del último
 * capítulo que la tanda dejó leído entero, con sus preguntas listas (G632). Como el del libro, **no es una
 * medida** (CLAUDE.md, regla 8): no mueve el adaptativo ni entra en ninguna media, y la pantalla lo dice.
 */
data class SittingChapterQuiz(
    /** El segmento CHAPTER del capítulo: lo que la navegación pasa al cuestionario (`BookQuiz.chapterSegmentId`). */
    val chapterSegmentId: String,
    /**
     * El título del capítulo tal como vino, sin blancos alrededor; vacío en uno sin título, que es lo que va
     * antes del primer título del libro y así se nombra (como en el cuestionario).
     */
    val label: String,
    /**
     * Cuántas tendría el cuestionario si se empieza ahora (`BookQuizOffer.quizSize`), con los topes de
     * `ChapterQuizSelection`: el número que se puede prometer. 0 si hay uno empezado de este capítulo sobre lo
     * leído de hoy, porque entonces se retoma con las suyas, que la oferta no cuenta, y no se dice ningún número.
     */
    val questions: Int,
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

    /**
     * La ventana ganó ([focused]) o perdió el foco sin pasar por segundo plano (docs/10 §104b, docs/07 §2.7):
     * la cortina de notificaciones bajada, o una ventana del sistema encima, no dan `ON_PAUSE`, y sin esto
     * el lector seguiría presentando palabras que nadie ve. Perderlo pausa como el segundo plano, sin punto
     * de guardado; recuperarlo, si la pausa fue automática, da la cuenta atrás. Lo que el propio lector
     * abre encima —el panel y sus diálogos— no cuenta: ya para el reloj.
     */
    data class FocusChanged(val focused: Boolean) : ReaderIntent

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

    /**
     * «Seguir leyendo» del resumen de la tanda (fase 9): otra tanda de corrido, por la palabra guardada del
     * libro, en una sesión nueva y sin salir del lector.
     */
    data object ContinueReading : ReaderIntent

    /** «Responder las preguntas del libro» del resumen de la tanda (fase 9): abre el cuestionario del libro. */
    data object OpenBookQuiz : ReaderIntent

    /**
     * «Responder las preguntas del capítulo» del resumen de la tanda (fase 11, G609): abre el cuestionario del
     * capítulo que el resumen ofrece (`SittingSummary.chapterQuiz`). Sin oferta no hace nada.
     */
    data object OpenChapterQuiz : ReaderIntent

    data object Leave : ReaderIntent
}
