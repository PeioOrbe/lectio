package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.engine.adaptive.AdaptiveConfig
import app.lectio.engine.adaptive.FatigueAdvice
import app.lectio.engine.adaptive.FatigueCap
import app.lectio.engine.adaptive.LevelDefinition

/*
 * El plan de una sesión completa o corta (docs/07 §7.1–7.2, docs/fase-6-diseno.md §3), como datos:
 * qué pasos tiene, qué lee cada uno y con qué configuración y a qué WPM, antes de escribir nada. Lo
 * calcula PlanTrainingSession, lo enseña «Entrenar» y lo escribe StartTrainingSession.
 */

/**
 * Lo que lee un paso: un texto y uno de sus trozos, con las dos filas tal como estaban al planificar.
 * El género, la dificultad con su fórmula y la calidad de la extracción se congelan en el paso al
 * empezar la sesión: para analizar mandan los valores congelados (docs/03 §6), y el texto puede
 * cambiar después.
 *
 * @property chunkPosition dónde cae el trozo entre los del texto, para decirlo antes de empezar; null en
 *   un texto de un solo trozo —un texto completo de los niveles 6–9, un texto del corpus—, que se enseña
 *   como «texto entero» y no como «trozo 1 de 1».
 */
data class PlannedText(
    val text: TextRecord,
    val segment: TextSegmentRecord,
    val chunkPosition: ChunkPosition?,
) {
    init {
        require(segment.textId == text.id) { "el trozo ${segment.id} no es del texto ${text.id}" }
    }

    /**
     * Si es del corpus curado (`source == CURATED`). Los pasos que no son del nivel leen textos propios
     * mientras los haya: el corpus del MVP no se gasta en el par (decidido al abrir la fase 6).
     */
    val curated: Boolean get() = text.source == TextSource.CURATED

    /**
     * Si el texto se extrajo mal (docs/05 §7), con el mismo umbral que una sesión
     * ([SessionLifecycle.LOW_EXTRACTION_QUALITY]): el paso que lo lee queda fuera del análisis.
     */
    val extractionQualityLow: Boolean get() = text.extractionQuality < SessionLifecycle.LOW_EXTRACTION_QUALITY
}

/**
 * Un paso del plan antes de que exista su sesión: lo que [StartTrainingSession] escribe como
 * `session_step` ([toRecord]) y lo que «Entrenar» enseña de él. Los campos significan lo mismo que en
 * [SessionStepRecord].
 *
 * @property index su `stepIndex`: el orden en que se hace, desde 0.
 * @property plannedMillis los minutos orientativos de docs/07 §7.1–7.2, en milisegundos (decidido al
 *   abrir la fase 6: cada paso de lectura lee un trozo entero, dure lo que dure).
 * @property config la configuración congelada con que se presentará (CLAUDE.md, regla 6). En los pasos
 *   que no leen es la de la sesión, que es la del paso del nivel.
 * @property forLevel su comprensión es la que cuenta para el nivel (docs/fase-6-diseno.md §5): el paso
 *   del texto del nivel, uno por plan.
 * @property reading el texto y el trozo que lee; null en los pasos que no leen (calentamiento,
 *   ejercicios, preguntas), que no nombran ningún texto (el contrato de `SessionStepRecord.textId`).
 * @property targetWpm el WPM que fija el plan en un paso que lee, de [SuggestedStart] una vez por bucket;
 *   null en los demás.
 * @property role el papel para el adaptativo: `PROBE` solo en un paso con preguntas de un bucket que pide
 *   sondeo; `STANDARD` en todos los demás, también en los que no leen.
 * @property wpmFromAdaptive si [targetWpm] lo fijó el adaptativo del bucket o es el WPM inicial de los
 *   ajustes, que es lo que hay mientras el bucket no tenga estado. Se enseña con su procedencia: es una
 *   consigna, no un resultado (docs/10 §179a).
 * @property drillType el ejercicio de un paso de ejercicio.
 * @property aboutStepIndex en un paso de preguntas, la lectura por la que pregunta.
 * @property delayBucket en un paso de preguntas, cuándo se responde respecto de esa lectura.
 * @property questionCount en un paso de preguntas, cuántas enseña.
 */
data class PlannedStep(
    val index: Int,
    val kind: BlockKind,
    val mode: ReadingMode,
    val plannedMillis: Long,
    val config: SessionConfigSnapshot,
    val forLevel: Boolean = false,
    val reading: PlannedText? = null,
    val targetWpm: Int? = null,
    val role: SessionRole = SessionRole.STANDARD,
    val wpmFromAdaptive: Boolean = false,
    val drillType: DrillType? = null,
    val aboutStepIndex: Int? = null,
    val delayBucket: DelayBucket? = null,
    val questionCount: Int? = null,
) {
    init {
        // Dos sitios que dicen lo mismo: el tipo del paso y su configuración congelada. Hoy no hay ningún
        // plan con un paso `COLUMNS` —el texto continuo en dos columnas se lee desde «Ejercicios» y se
        // guarda como una lectura del modo 1 con `columnCount = 2`—, pero la ruta del paso ya contempla
        // el tipo, y la pantalla presenta **lo que dice el snapshot**: un paso que se llamara `COLUMNS`
        // sin congelar dos columnas se guardaría como columnas habiéndose leído a una (la trampa que
        // encontró la auditoría de datos). Aquí no puede nacer.
        require(kind != BlockKind.COLUMNS || config.columnCount > ConventionalColumns.ONE) {
            "un paso COLUMNS congela dos columnas, o lo que se presenta no es lo que dice su tipo"
        }
    }

    /**
     * El paso de [sessionId], `PENDING` y sin resultado. La calidad de la extracción de su texto se
     * escribe ya: es un hecho del texto al planificar, y el paso la necesita al cerrarse para decir si
     * queda fuera del análisis.
     *
     * Congela **las dos dificultades**: la del texto entero, que es lo que la fila de la sesión guarda
     * desde la fase 1, y la del **trozo** que lee el paso, que es con la que se equiparan dos lecturas al
     * comparar modos (docs/03 §6). Un paso que no lee no tiene ninguna de las dos.
     */
    fun toRecord(sessionId: String): SessionStepRecord = SessionStepRecord(
        sessionId = sessionId,
        stepIndex = index,
        kind = kind,
        mode = mode,
        status = StepStatus.PENDING,
        plannedMillis = plannedMillis,
        forLevel = forLevel,
        role = role.name,
        textId = reading?.text?.id,
        segmentId = reading?.segment?.id,
        textGenre = reading?.text?.genre,
        textDifficultyScore = reading?.text?.difficultyScore,
        // la del trozo que de verdad se lee: un libro no es homogéneo (docs/03 §2.1), y el análisis por
        // modo equipara lecturas, no libros. La del texto se congela igual, que es lo que la sesión guarda.
        segmentDifficultyScore = reading?.segment?.difficultyScore,
        difficultyFormulaId = reading?.text?.difficultyFormulaId,
        targetWpm = targetWpm,
        config = config,
        drillType = drillType,
        aboutStepIndex = aboutStepIndex,
        delayBucket = delayBucket,
        questionCount = questionCount,
        extractionQualityLow = reading?.extractionQualityLow == true,
    )
}

/**
 * Lo que les falta a los pasos de lectura que no son del nivel para que haya plan: [chunks] trozos sin
 * leer en total, de los que [consecutive] tienen que ser seguidos del mismo texto (el par de la sesión
 * completa, docs/07 §7.1: «texto de dificultad equiparada», que un trozo seguido del mismo texto da por
 * construcción). La completa pide cuatro, dos seguidos; la corta con el paso de fijaciones, uno.
 *
 * Los textos del corpus son de un solo trozo, así que los [consecutive] solo los da hoy un texto
 * propio, y es así como lo tiene que decir «Entrenar»: «dos trozos seguidos de un texto propio», no
 * «cuatro trozos», que con ocho curados sin reservar engañaría. Que sin texto propio la completa no
 * tenga plan es provisional: docs/fase-6-diseno.md §3.1 pide curados en ese caso, y cómo hacer el par
 * con ellos está pendiente de decidir (docs/07 §7.1).
 */
data class ReadingRequirement(
    val chunks: Int,
    val consecutive: Int,
)

/** El plan de la próxima sesión completa, corta o de línea base, o lo que falta para que lo haya. */
sealed interface TrainingPlan {
    val kind: SessionPlanKind
    val level: LevelDefinition

    /**
     * Hay plan: todos sus pasos, en orden (docs/fase-6-diseno.md §3.1 a §3.3). En la completa y en la
     * corta, exactamente uno es del nivel ([levelStep]); la **línea base** no tiene ninguno, porque no
     * cuenta para ningún nivel (docs/10 §83b: se mide antes de entrenar), y su paso «principal» es su
     * primera lectura ([principal]).
     */
    data class Ready(
        override val kind: SessionPlanKind,
        override val level: LevelDefinition,
        val steps: List<PlannedStep>,
    ) : TrainingPlan {
        init {
            require(steps.map { it.index } == steps.indices.toList()) { "los pasos van de 0 a ${steps.size - 1}" }
            require(steps.count { it.forLevel } == if (kind == SessionPlanKind.BASELINE) 0 else 1) {
                "una sesión $kind tiene ${if (kind == SessionPlanKind.BASELINE) "ningún" else "un"} paso del nivel"
            }
            require(steps.any { it.reading != null }) { "un plan lee algún texto" }
            require(levelStep == null || levelStep?.reading != null) { "el paso del nivel lee el texto del nivel" }
        }

        /** El paso del texto del nivel; null en la línea base, que no cuenta para ningún nivel. */
        val levelStep: PlannedStep? get() = steps.singleOrNull { it.forLevel }

        /**
         * El paso «principal» de la sesión, del que su fila toma el género y la dificultad del texto, la
         * configuración congelada, el WPM de partida y el papel: el del nivel, o —en la línea base— su
         * primera lectura. La fila no nombra texto ni trozo (KDoc de `StartTrainingSession`).
         */
        val principal: PlannedStep get() = levelStep ?: steps.first { it.reading != null }

        /** Los minutos orientativos de todos los pasos; la fatiga y el resumen, fuera del plan, no cuentan. */
        val plannedMillis: Long get() = steps.sumOf { it.plannedMillis }
    }

    /**
     * No hay plan, y se dice qué falta en vez de inventar un texto: [levelText] si no hay texto para el
     * paso del nivel (lo que diría `ProgramPlan.NoText`), [reading] si no hay trozos para los demás pasos
     * de lectura, [baseline] si a la línea base le faltan textos reservados sin leer. Al menos uno.
     *
     * @property levelTextAfterOthers el texto del nivel falta **solo** porque los demás pasos de lectura se
     *   llevaron antes los trozos que había —sin ellos sí habría uno—, y esto es lo que se llevaron. En los
     *   niveles 1–5 esos pasos eligen primero (docs/fase-6-diseno.md §3.1): con cuatro trozos sin leer, la
     *   completa lee los cuatro en los pasos 1 a 7 y al del nivel le falta el quinto. «No hay ningún texto
     *   con trozos sin leer» sería falso: hay, pero no tantos como pide la sesión. Null en los demás casos.
     */
    data class Missing(
        override val kind: SessionPlanKind,
        override val level: LevelDefinition,
        val levelText: TextRequirement?,
        val reading: ReadingRequirement?,
        val levelTextAfterOthers: ReadingRequirement? = null,
        val baseline: BaselineRequirement? = null,
    ) : TrainingPlan {
        init {
            require(levelText != null || reading != null || baseline != null) { "un plan que falta dice qué le falta" }
            require(levelTextAfterOthers == null || levelText != null) {
                "solo falta el texto del nivel después de los demás pasos si falta el texto del nivel"
            }
        }
    }
}

/**
 * La sesión que «Entrenar» ofrece primero (decidido al abrir la fase 6): la de Ajustes
 * (`defaultSessionKind`, la completa por defecto) y, cuando la racha de fatiga visual llega a la que
 * docs/10 §137 propone acortar la sesión —tres seguidas por encima de 7, y después descansar
 * ([FatigueCap.advice])—, la corta. Propone, no obliga: las dos siguen a mano.
 */
fun preferredSessionKind(
    prefs: UserPreferences,
    fatigueStreak: Int,
    config: AdaptiveConfig = AdaptiveConfig(),
): SessionPlanKind = if (FatigueCap.advice(fatigueStreak, config) == FatigueAdvice.NONE) {
    prefs.coherent().defaultSessionKind
} else {
    SessionPlanKind.SHORT
}
