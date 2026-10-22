package app.lectio.feature.profile

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DrillType
import app.lectio.core.model.SessionPlanKind
import app.lectio.domain.ReadingRequirement
import app.lectio.domain.TextRequirement
import app.lectio.engine.adaptive.FatigueAdvice
import app.lectio.engine.adaptive.LevelDefinition

/*
 * «Entrenar» (docs/02 §4, el «SessionPlan»; docs/07 §6 y §7.1–7.2): la sesión completa o la corta, con
 * el plan que se va a hacer, en valores de presentación. El plan lo calcula el dominio
 * (`PlanTrainingSession`) y aquí solo se traduce a lo que se pinta.
 */

/** «Capítulo 3 · trozo 2 de 5» o «Trozo 2 de 12» (docs/05 §5), como en el lector y en el inicio. */
data class ChunkLabel(
    /** El título del capítulo; vacío en un texto sin títulos (docs/10 §65b). */
    val chapter: String,
    /** Desde 1. */
    val number: Int,
    val of: Int,
)

/**
 * Qué sesión está elegida y por qué sale esa primero (decidido al abrir la fase 6): la de Ajustes
 * (`defaultSessionKind`) o, con la racha de fatiga visual de docs/10 §137, la corta
 * (`preferredSessionKind`). Propone, no obliga: las dos se eligen a mano.
 *
 * @property selected la que enseña el plan: la que se eligió a mano en esta pantalla o, si no, [preferred].
 * @property fatigueAdvice lo que dice la racha: nada, acortar la sesión (§137c) o descansar (§137d).
 * @property fatigueStreak las sesiones seguidas con la fatiga visual por encima de [fatigueAbove].
 */
data class SessionChoice(
    val selected: SessionPlanKind,
    val preferred: SessionPlanKind,
    val fatigueAdvice: FatigueAdvice,
    val fatigueStreak: Int,
    val fatigueAbove: Int,
)

/**
 * El menú del libro: con qué texto entrenar (`PlanTrainingSession`, «El libro elegido»). Es una preferencia
 * que se guarda en Ajustes (`trainingTextId`), y sin elegir los pasos leen el de «Seguir leyendo».
 *
 * @property options los textos con que se puede entrenar, en el orden en que se miran sin elegir ninguno.
 * @property selectedId el elegido; null es «sin elegir», también si el guardado ya no está entre [options].
 */
data class BookChoice(
    val options: List<BookOption>,
    val selectedId: String?,
) {
    val selected: BookOption? get() = options.firstOrNull { it.textId == selectedId }
}

/**
 * Un texto del menú del libro.
 *
 * @property unreadChunks los trozos que le quedan sin leer, de [chunkCount].
 */
data class BookOption(
    val textId: String,
    val title: String,
    val unreadChunks: Int,
    val chunkCount: Int,
)

/**
 * La pantalla entera: la elección, que se queda a la vista mientras se vuelve a planificar, y el plan.
 *
 * @property choice null hasta que se leen los ajustes y el perfil.
 * @property book null hasta que se lee la biblioteca.
 * @property starting «Empezar» está escribiendo la sesión: no se puede tocar otra vez.
 * @property startFailed la sesión no se pudo empezar; se dice y se puede volver a intentar.
 */
data class TrainUiState(
    val choice: SessionChoice? = null,
    val book: BookChoice? = null,
    val content: TrainContent = TrainContent.Loading,
    val starting: Boolean = false,
    val startFailed: Boolean = false,
)

sealed interface TrainContent {
    data object Loading : TrainContent

    /**
     * Hay plan: el nivel y todos los pasos, en orden, con lo que cada uno lee, sus minutos orientativos
     * y su WPM de partida con su procedencia, que es una consigna y no un resultado (docs/10 §179a).
     *
     * @property leverOutsidePlan la palanca del nivel son los grupos (niveles 2 y 4) y este plan no tiene
     *   paso de grupos, que es donde actúa (G133): la corta. Se dice en vez de darla por aplicada.
     * @property stepsOutsideBook con un libro elegido, los pasos que leen otro texto porque el elegido no tiene
     *   lo que piden; 0 sin elegir. Se dice en vez de dejar creer que toda la sesión lee el elegido.
     */
    data class Ready(
        val level: LevelDefinition,
        val steps: List<TrainStep>,
        val leverOutsidePlan: Boolean = false,
        val stepsOutsideBook: Int = 0,
    ) : TrainContent

    /**
     * No hay plan: qué falta, sin inventar un texto. [levelText] si no hay texto para el paso del nivel;
     * [reading] si faltan trozos para los demás pasos de lectura (en la completa, los dos seguidos de un
     * texto propio que lee el par). Al menos uno de los dos.
     *
     * @property levelTextAfterOthers al texto del nivel le falta un trozo porque los demás pasos se llevaron
     *   estos: sí hay trozos sin leer, pero no tantos como lee la sesión (`TrainingPlan.Missing`).
     */
    data class Missing(
        val level: LevelDefinition,
        val levelText: TextRequirement?,
        val reading: ReadingRequirement?,
        val levelTextAfterOthers: ReadingRequirement? = null,
    ) : TrainContent

    /**
     * No se pudo preparar el plan: se dice en lugar de quedarse cargando (docs/07 §8). Sin el mensaje de
     * la excepción, que va al registro: no está traducido ni es para quien lee.
     */
    data object Failed : TrainContent
}

/** Qué hace un paso, para su nombre en la lista. */
enum class TrainStepKind {
    WARMUP,
    FIXATION,
    VISUAL_FIELD,

    /** Uno de los seis de procesamiento (docs/07 §5), que dice [TrainStep.drillType]. */
    DRILL,
    RSVP,
    RSVP_ORP,
    CHUNKED,
    COLUMNS,

    /** La lectura del texto del nivel (el bloque 7 de docs/07 §7.1). */
    LEVEL_TEXT,

    /** Unas preguntas inmediatas sobre una lectura. */
    QUESTIONS,

    /** Las preguntas guardadas de una lectura, unos minutos después (el bloque 9). */
    RETENTION,
    ;

    /**
     * El tipo de paso que guarda la sesión, para nombrarlo con el resto de la app (`planStepName`, en
     * :core:ui). Este enum es de la pantalla y distingue lo que ella distingue —el texto del nivel y las
     * dos clases de preguntas—; el paso guardado lo dice con `forLevel` y con su `delayBucket`.
     */
    val blockKind: BlockKind
        get() = when (this) {
            WARMUP -> BlockKind.WARMUP
            FIXATION -> BlockKind.FIXATION
            VISUAL_FIELD -> BlockKind.VISUAL_FIELD
            DRILL -> BlockKind.DRILL
            RSVP -> BlockKind.RSVP
            RSVP_ORP -> BlockKind.RSVP_ORP
            CHUNKED -> BlockKind.CHUNKED
            COLUMNS -> BlockKind.COLUMNS
            LEVEL_TEXT -> BlockKind.REAL_TEXT
            QUESTIONS, RETENTION -> BlockKind.TEST
        }
}

/**
 * Un paso del plan como se enseña: «4 · RSVP sin ORP · 3 min 20 s», lo que lee y a qué WPM empieza.
 *
 * @property number su posición, desde 1: el `stepIndex` más uno, como «paso 5 de 11» en el inicio.
 * @property plannedSeconds los minutos orientativos de docs/07 §7.1–7.2 (cada paso de lectura lee un
 *   trozo entero, dure lo que dure).
 * @property text en los pasos que leen, el texto y el trozo.
 * @property pace en los pasos que leen, el WPM de partida.
 * @property guideLevel en las fijaciones y el texto del nivel, la guía con que se presentan.
 * @property wordsPerFixation en los grupos, las palabras por fijación del nivel (la palanca de los
 *   niveles 2 y 4 actúa aquí: G133).
 * @property questionCount en unas preguntas, cuántas enseña.
 * @property aboutNumber en unas preguntas, el número del paso de lectura por el que pregunta.
 * @property forLevel es el paso del nivel: el que lee el texto que pide el nivel. Su comprensión cuenta para
 *   el nivel salvo si es un sondeo ([countsForLevel]).
 */
data class TrainStep(
    val number: Int,
    val kind: TrainStepKind,
    val plannedSeconds: Long,
    val text: StepText? = null,
    val pace: StepPace? = null,
    val guideLevel: Int? = null,
    val wordsPerFixation: Int? = null,
    val drillType: DrillType? = null,
    val questionCount: Int? = null,
    val aboutNumber: Int? = null,
    val forLevel: Boolean = false,
) {
    /**
     * Su comprensión cuenta para el nivel: es el paso del nivel y no es un sondeo. Un sondeo lee por encima
     * de la velocidad sostenible a propósito y no cuenta para el nivel (docs/07 §6, `countsForLevelIn`).
     */
    val countsForLevel: Boolean get() = forLevel && pace?.probe != true
}

/**
 * El texto de un paso que lee.
 *
 * @property chunk la posición del trozo; null en un texto de un solo trozo, que se enseña como texto
 *   completo con sus [wordCount] palabras.
 */
data class StepText(
    val title: String,
    val chunk: ChunkLabel?,
    val wordCount: Int,
)

/**
 * El WPM de partida de un paso que lee: una consigna, no un resultado (docs/10 §179a).
 *
 * @property fromAdaptive lo fijó el adaptativo para su bucket; si no, es el WPM inicial de Ajustes.
 * @property probe es un sondeo (docs/04 §6.5): por encima de la velocidad sostenible, a propósito. Su WPM es
 *   el que anunció el último ajuste del bucket, no su objetivo.
 * @property fixedInPair es un paso del par: los dos van al mismo WPM y el lector no deja cambiarlo.
 */
data class StepPace(
    val wpm: Int,
    val fromAdaptive: Boolean,
    val probe: Boolean,
    val fixedInPair: Boolean,
)

sealed interface TrainIntent {
    /** Elegir la completa o la corta: se vuelve a planificar con esa. */
    data class Choose(val kind: SessionPlanKind) : TrainIntent

    /** Elegir con qué texto entrenar, o null para no elegir: se guarda y se vuelve a planificar. */
    data class ChooseBook(val textId: String?) : TrainIntent

    /** «Empezar»: escribe la sesión con todos sus pasos (`StartTrainingSession`) y va a su anfitrión. */
    data object Start : TrainIntent

    data object OpenLibrary : TrainIntent

    data object ImportFile : TrainIntent

    data object Back : TrainIntent
}
