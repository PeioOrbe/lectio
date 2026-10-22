@file:UseSerializers(InstantSerializer::class)

package app.lectio.core.model

import java.time.Instant
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/*
 * Una sesión y sus bloques, segmentos, muestras y eventos, en Kotlin puro (docs/03 §2.3 y §2.4).
 * Son el espejo de las entidades de `:core:database`; `:data:sessions` traduce entre los dos. Los
 * campos significan lo mismo que en las entidades, que es donde está la documentación larga.
 */

@Serializable
data class SessionRecord(
    val id: String,
    val profileId: String,
    val startedAt: Instant,
    val endedAt: Instant?,
    val mode: ReadingMode,
    val textId: String?,
    val segmentId: String?,
    val levelId: Int?,
    val plannedBy: SessionOrigin,
    /**
     * El papel de la sesión para el adaptativo, por el nombre de su [SessionRole] (docs/04 §6.5):
     * `STANDARD` o `PROBE`, o [SessionRole.NOT_RECORDED] en las filas anteriores a la v6, que no lo
     * guardaron. Se lee con [SessionRole.of], que devuelve null en ese caso.
     */
    val role: String,
    val experimentRunId: String?,
    val experimentArm: String?,
    /** El género y la dificultad del texto tal como estaban al empezar: después pueden cambiar. */
    val textGenre: TextGenre,
    val textDifficultyScore: Double,
    /**
     * Con qué fórmula se midió [textDifficultyScore]. Se copia del texto al empezar y no se vuelve
     * a mirar: `text.difficultyFormulaId` describe la última medida del texto, no esta copia, y
     * para analizar sesiones mandan los valores congelados (docs/03 §6).
     */
    val difficultyFormulaId: String,
    val wordsPresented: Int,
    val charsPresented: Int,
    val syllablesPresented: Int,
    val activeMillis: Long,
    val nominalWpm: Int,
    /** Tiempo nominal de todo lo mostrado: el peso con que [nominalWpm] entra en la media al seguir. */
    val nominalMillis: Long,
    val achievedWpm: Double,
    /** null = sin medir: es lo que se muestra (CLAUDE.md, regla 2). */
    val comprehension: Double?,
    val comprehensionCorrected: Double?,
    val effectiveWpm: Double?,
    val scoreFormulaId: String,
    /**
     * **Columna muerta desde la v7.** Nadie la escribe: se abre a null y ahí se queda. La retención se
     * mide desde la fase 6 en su propio paso —el 10 de la sesión completa, `kind = TEST` con
     * `delayBucket = MIN_10`— y en las respuestas que cuelgan de la lectura por la que pregunta
     * (`answer.delayBucket`). Quien busque «la retención» de una sesión tiene que ir allí, no aquí.
     */
    val retentionImmediate: Double?,
    val backtrackCount: Int,
    val pauseCount: Int,
    val speedAdjustCount: Int,
    val completed: Boolean,
    val timingValid: Boolean,
    val extractionQualityLow: Boolean,
    val powerSaveActive: Boolean,
    val excludedFromAnalysis: Boolean,
    val timingJitterP95Nanos: Long,
    val displayRefreshHz: Float,
    val deviceModel: String,
    val appVersionCode: Int,
    val config: SessionConfigSnapshot,
    /**
     * Qué clase de sesión es (v7): una lectura de un texto, o una con plan —completa, corta, línea
     * base— cuyos pasos escribe el dominio (docs/03 §2.4). Por defecto
     * [SessionPlanKind.READING], que es lo que son todas las que se crean hoy y todas las anteriores a
     * la v7: en ellas el repositorio mantiene el paso 0 como espejo de la sesión
     * ([SessionStepRecord.mirrorOf]).
     */
    val planKind: SessionPlanKind = SessionPlanKind.READING,
    /**
     * Una **continuación** —una lectura que empezó a mitad de su trozo, siguiendo otra— que llegó al
     * final con todas sus palabras vistas (v11, fase 9). Es lo que deja leído un trozo que se terminó
     * otro día: [completed] no cambia de significado («vio el trozo entero en esta sesión», G18), así
     * que una continuación nunca es completa, y sin esto cada tanda dejaría para siempre un trozo sin
     * leer. **Excluye [completed]**: las dos a la vez no las escribe nadie (`SessionLifecycle.finish`).
     *
     * false en las filas anteriores a la v11, y no es un centinela sino un hecho: la regla de la v10 no
     * dejaba que ninguna continuación terminara un trozo. El trozo leído lo dice [finishedChunk].
     */
    val continuedToEnd: Boolean = false,
    /**
     * La **tanda** de lectura de corrido de la que forma parte (v11, fase 9): el mismo identificador en
     * cada sesión de trozo que se leyó encadenada con las demás, sin parar entre un trozo y el
     * siguiente. Lo escribe el lector una vez por tanda. Sirve para contar una tanda como **una** sesión
     * de entrenamiento y no como tantas como trozos (`TransferSchedule`, docs/08 §4.1).
     *
     * null = no la abrió una tanda: una sesión retomada al empezarla conserva el suyo, vacío o de otra
     * tanda. En las filas anteriores a la v11 es también un hecho, «no hubo tanda»: la v10 no sabía
     * leer de corrido.
     */
    val sittingId: String? = null,
) {
    /** Sin cerrar: ni terminada ni abandonada. Es la que se puede retomar (docs/10 §103). */
    val isOpen: Boolean get() = endedAt == null
}

/**
 * Si la sesión dejó **leído** su trozo: lo vio entero de una vez ([SessionRecord.completed]) o lo
 * terminó una continuación ([SessionRecord.continuedToEnd]). Es lo que cuenta el progreso del libro;
 * lo que se puede medir sigue siendo solo [SessionRecord.completed].
 */
val SessionRecord.finishedChunk: Boolean get() = completed || continuedToEnd

/**
 * Un fragmento (docs/03 §2.4): lo leído en un paso entre dos puntos de guardado (G17).
 * En el código sigue llamándose bloque, que es como lo llama docs/03 desde la fase 1.
 */
@Serializable
data class BlockRecord(
    val id: String,
    val sessionId: String,
    val orderIndex: Int,
    val kind: BlockKind,
    val mode: ReadingMode,
    /** Reloj de pared: cuándo empezó y cuándo se cerró el bloque. */
    val startedAt: Instant,
    val endedAt: Instant,
    /** Palabras entre tiempo nominal de todo lo mostrado: con varios segmentos, la media ponderada. */
    val nominalWpm: Int,
    val achievedWpm: Double,
    val wordsPresented: Int,
    /** De las palabras distintas del bloque (docs/04 §7.3). */
    val charsPresented: Int,
    val syllablesPresented: Int,
    val itemsPresented: Int,
    val activeMillis: Long,
    /** Tiempo nominal de todo lo mostrado, repeticiones incluidas: lo que respalda [nominalWpm]. */
    val nominalMillis: Long,
    val backtrackCount: Int,
    val timingErrorMeanNanos: Long,
    val timingJitterP95Nanos: Long,
    /** El jitter del bloque no pasó del umbral (docs/02 §2.3). */
    val timingValid: Boolean,
    /** Error medio firmado: real − nominal, para ver un sesgo constante. */
    val timingErrorSignedNanos: Long,
    /** Apariciones medidas: todas menos la primera de cada tramo. */
    val timingEventCount: Int,
    /**
     * El periodo de fotograma **medido** durante el fragmento: la mediana de los intervalos entre
     * fotogramas consecutivos, sin los que cruzan una pausa (`FrameIntervals`). Comparado con el
     * declarado (`frameNanosOf(session.displayRefreshHz)`) dice si el refresco real era el que se creía
     * —si no, `nominalMillis`, el WPM renormalizado y los milisegundos por palabra están mal en la
     * misma proporción, y [timingValid] no lo ve, porque compara los instantes con una línea temporal
     * cuantizada con ese mismo periodo—.
     *
     * null = **no se midió**: los fragmentos anteriores a la v7, los de un ejercicio sin bastantes
     * intervalos y las lecturas del modo 1 sin marcapasos, que no presentan nada (su medida es el
     * cronómetro, no la línea temporal). No cambia [timingValid] de nada guardado: es su propia marca.
     */
    val framePeriodNanos: Long? = null,
    val comprehension: Double?,
    val comprehensionCorrected: Double?,
    val accuracy: Double?,
    val startWordIndex: Int,
    val endWordIndex: Int,
    /**
     * El paso del plan al que pertenece este fragmento (v7, docs/03 §2.4): un paso de
     * lectura interrumpido deja varios (G17). 0 por defecto, que es el único paso de una sesión
     * [SessionPlanKind.READING] y el de todos los fragmentos anteriores a la v7.
     */
    val stepIndex: Int = 0,
)

/**
 * Un paso del plan de una sesión (`session_step`, v7; docs/03 §2.4): el
 * calentamiento, una lectura, un ejercicio, unas preguntas. Doc. 07 lo llama «bloque»; aquí bloque
 * sigue siendo el fragmento ([BlockRecord]), como desde G17.
 *
 * **Toda sesión tiene pasos.** Una [SessionPlanKind.READING] tiene uno, el 0, que el repositorio
 * escribe como espejo de la sesión ([mirrorOf]); las demás nacen con todos los suyos, que escribe el
 * dominio. Los campos significan lo mismo que en `SessionStepEntity`.
 *
 * Los valores por defecto son los de un paso que todavía no ha empezado, los mismos con que nace una
 * sesión (`SessionLifecycle.start`): recuentos a cero, `timingValid` verdadero, fuera del análisis
 * hasta que se cierre completo y válido, y sin comprensión medida.
 */
@Serializable
data class SessionStepRecord(
    val sessionId: String,
    val stepIndex: Int,
    // --- identidad y plan ---
    val kind: BlockKind,
    val mode: ReadingMode,
    val status: StepStatus = StepStatus.PENDING,
    /**
     * Por qué un paso [StepStatus.SKIPPED] no se hizo (docs/06 §7: «`SKIPPED` con su
     * motivo»): el resumen tiene que poder decir por qué no hay retención. null en los demás estados y
     * en los pasos migrados, que no se saltaron.
     */
    val skipReason: StepSkipReason? = null,
    /** Los minutos orientativos de docs/07 §7.1–7.2, en milisegundos; 0 en los pasos migrados. */
    val plannedMillis: Long = 0L,
    /** Su comprensión es la que cuenta para el nivel (docs/04 §6.6). */
    val forLevel: Boolean = false,
    /** El nombre de un [SessionRole], o [SessionRole.NOT_RECORDED] si la sesión no lo guardó. */
    val role: String = SessionRole.STANDARD.name,
    // --- lectura: null en los pasos que no leen ---
    /**
     * El texto que lee el paso. **Solo lo llevan los pasos que leen**: la biblioteca cuenta como
     * lectura de un texto todo paso empezado que lo nombre, y las guardas de borrar y de volver a
     * trocear protegen el texto y el trozo de un paso que empezó o cuya sesión sigue abierta
     * (docs/03 §2.4).
     */
    val textId: String? = null,
    val segmentId: String? = null,
    /** El género y la dificultad del texto al planificar el paso: después pueden cambiar. */
    val textGenre: TextGenre? = null,
    /**
     * La dificultad del **texto entero**, no la del trozo que lee este paso: es la que la sesión
     * congela desde la fase 1. Para equiparar lo que se leyó de verdad está
     * [segmentDifficultyScore], que es lo que el paso lee (docs/03 §2.1: la dificultad se recalcula
     * por segmento «porque un libro no es homogéneo»).
     */
    val textDifficultyScore: Double? = null,
    /**
     * La dificultad del **trozo** que lee el paso (`text_segment.difficultyScore`), congelada al
     * planificar. Es con la que se equiparan dos lecturas al comparar modos: el paso 8 de una completa
     * puede ser un diálogo y el 9 una digresión técnica del mismo libro.
     *
     * null = **no se congeló la del trozo**, y lo que hay es la del texto ([textDifficultyScore]): los
     * pasos migrados a la v7, el paso 0 de una sesión que leyó el texto entero (fase 1) y el de las
     * sesiones de un texto abiertas antes de que `SessionLifecycle.start` la congelara —la fila de la
     * sesión no la guarda, y el historial no se rellena—. No es un cero ni «da igual»: es que no se sabe.
     */
    val segmentDifficultyScore: Double? = null,
    /** Con qué fórmula se midieron las dos dificultades: el texto y su trozo se miden con la misma. */
    val difficultyFormulaId: String? = null,
    /** El WPM que fijó el plan; null en los pasos sin ritmo impuesto y en los migrados. */
    val targetWpm: Int? = null,
    /**
     * La configuración congelada con que se presenta el paso (CLAUDE.md, regla 6). No es nula: en
     * los pasos que no leen es copia de la de su sesión.
     */
    val config: SessionConfigSnapshot,
    // --- ejercicio ---
    val drillType: DrillType? = null,
    // --- preguntas ---
    /** El paso de lectura del que pregunta. */
    val aboutStepIndex: Int? = null,
    val delayBucket: DelayBucket? = null,
    /** Cuántas enseña. */
    val questionCount: Int? = null,
    /**
     * El conjunto de la primera de [questionIds]. Lo que enseña el paso lo dice [questionIds]: en uno
     * que junta dos variantes —las 10 preguntas de la línea base, docs/07 §6.2— el
     * conjunto de cada pregunta sale de ella (`question.questionSetId`), no de aquí.
     */
    val questionSetId: String? = null,
    /** Los ids de las preguntas que enseña, en orden; vacío hasta que se preparan (docs/06 §7). */
    val questionIds: List<String> = emptyList(),
    // --- resultado: se escribe al terminar; en los migrados, copia de la sesión ---
    /** Reloj de pared: cuándo empezó. null mientras no ha empezado. */
    val startedAt: Instant? = null,
    /** Reloj de pared: cuándo se terminó o se cerró. Cuenta como actividad para retomar (docs/10 §103). */
    val completedAt: Instant? = null,
    /** La lectura llegó al final; el ejercicio terminó. */
    val completed: Boolean = false,
    val wordsPresented: Int = 0,
    val charsPresented: Int = 0,
    val syllablesPresented: Int = 0,
    val activeMillis: Long = 0L,
    val nominalMillis: Long = 0L,
    val nominalWpm: Int = 0,
    val achievedWpm: Double = 0.0,
    val backtrackCount: Int = 0,
    val timingValid: Boolean = true,
    val timingJitterP95Nanos: Long = 0L,
    val extractionQualityLow: Boolean = false,
    val excludedFromAnalysis: Boolean = true,
    /**
     * El refresco declarado de la pantalla que presentó **este** paso, con el que se construyó su línea
     * temporal (`frameNanosOf`). null = no se anotó: los pasos migrados y los que no presentan nada.
     *
     * Va en el paso y no solo en la sesión porque una sesión de 27 minutos presenta en cuatro modos y
     * una pantalla de refresco adaptativo puede cambiar de tasa entre dos pasos: quien convierta a
     * fotogramas los errores de sus muestras (docs/08 §7) necesita el periodo con que se presentó cada
     * uno, no el de la primera lectura de la sesión.
     */
    val displayRefreshHz: Float? = null,
    /**
     * El ahorro de batería estaba activo al presentar **este** paso (docs/10 §106d). null = no se anotó.
     * La fila de la sesión lo marca para siempre en cuanto se ve una vez, así que no dice en qué paso se
     * activó; la exclusión del paso sigue saliendo de la sesión, y esto dice dónde empezó.
     */
    val powerSaveActive: Boolean? = null,
    /** 0..1 bruta; null = sin medir (CLAUDE.md, regla 2). */
    val comprehension: Double? = null,
    val comprehensionCorrected: Double? = null,
    val effectiveWpm: Double? = null,
    /** La fórmula de [effectiveWpm]; `"NONE"` sin comprensión medida, como en la sesión. */
    val scoreFormulaId: String = NO_SCORE,
    /** Aciertos de un ejercicio, 0..1; null en los pasos que no son ejercicios. */
    val accuracy: Double? = null,
    /**
     * La lectura empezó a mitad de su trozo, continuando otra, y llegó al final con todo visto (v11,
     * fase 9). Excluye [completed]. En el paso 0 de una sesión de un texto es espejo de la sesión
     * (`SessionRecord.continuedToEnd`, donde está el porqué); false en las filas anteriores a la v11, que
     * es la regla de la v10 y no un centinela.
     */
    val continuedToEnd: Boolean = false,
    /**
     * La tanda de lectura de corrido del paso (v11, fase 9); null si no se leyó encadenado, que en las
     * filas anteriores a la v11 es un hecho. En el paso 0 de una sesión de un texto, espejo de la sesión
     * (`SessionRecord.sittingId`).
     */
    val sittingId: String? = null,
) {
    /**
     * Los minutos que el plan le puso al paso (docs/07 §7.1–7.2), redondeados al minuto y nunca menos de
     * uno. Es a la vez lo que el anfitrión anuncia («unos 2 min») y lo que el paso dura: el calentamiento
     * y el tope de un ejercicio en una sesión salen de aquí y no de una constante aparte, que decía 3 en
     * un paso que el plan había dimensionado a 2.
     *
     * [whenMissing] es lo que vale un paso sin minutos ([plannedMillis] = 0, los migrados): lo decide quien
     * pregunta, porque un calentamiento sin minutos hace el más corto y un ejercicio se queda con su tope.
     */
    fun plannedMinutes(whenMissing: Int): Int =
        if (plannedMillis <= 0L) whenMissing else (plannedMillis / MILLIS_PER_MINUTE).roundToInt().coerceAtLeast(1)

    companion object {
        private const val MILLIS_PER_MINUTE = 60_000.0

        /** El único paso de una sesión [SessionPlanKind.READING]: el que refleja la sesión. */
        const val MIRROR_STEP = 0

        /** Sin comprensión medida no hay fórmula (el `NO_SCORE` de `SessionLifecycle`). */
        const val NO_SCORE = "NONE"

        /**
         * El tipo de paso que corresponde a un modo de lectura, cuando no hay otra cosa que lo diga.
         * Es la regla con que el lector etiqueta hoy sus fragmentos —RSVP, RSVP con ORP y grupos con
         * su propio tipo; el modo 5 y el modo 1 como texto real (`ReaderViewModel.kindFor`,
         * `RecordConventionalBlock`)— extendida a los modos que todavía no escriben ninguno: el 6
         * es el campo visual y el 8 unas preguntas. La migración 6 → 7 usa la misma tabla, en SQL,
         * para las sesiones sin fragmentos; `MigrationTest` comprueba que coinciden. La lectura en
         * páginas del lector cómodo ([ReadingMode.COMFORT], fase 11) es texto real, que es también lo
         * que le da el `ELSE` de esa tabla.
         */
        fun kindFor(mode: ReadingMode): BlockKind = when (mode) {
            ReadingMode.RSVP -> BlockKind.RSVP
            ReadingMode.RSVP_ORP -> BlockKind.RSVP_ORP
            ReadingMode.CHUNKED -> BlockKind.CHUNKED
            ReadingMode.PERIPHERAL_DRILL -> BlockKind.VISUAL_FIELD
            ReadingMode.COMPREHENSION_TEST -> BlockKind.TEST
            ReadingMode.CONVENTIONAL,
            ReadingMode.GUIDED_FIXATIONS,
            ReadingMode.SPEED_TEST,
            ReadingMode.ADAPTIVE,
            ReadingMode.SKIMMING,
            ReadingMode.CONVENTIONAL_PACED,
            ReadingMode.COMFORT,
            -> BlockKind.REAL_TEXT
        }

        /**
         * El paso 0 de una sesión [SessionPlanKind.READING]: el espejo que el repositorio escribe en
         * la misma transacción que la sesión (docs/03 §2.4). Así las consultas que leen
         * pasos —la biblioteca, la ventana de retomar, las guardas de los textos— ven igual las
         * sesiones de un texto que las que tienen plan.
         *
         * De la sesión salen el modo, el estado (`DONE` si está cerrada, `PENDING` si no), `forLevel`
         * (`plannedBy = LEVEL_PROGRAM`), el papel, el texto con su género y su dificultad, la
         * configuración, el dispositivo (refresco y ahorro de batería), `startedAt`, `completedAt` (su
         * `endedAt`), todos los resultados —[continuedToEnd] incluido, que es lo que las consultas del
         * progreso leen en el paso desde la v11— y la tanda ([sittingId]). Lo único que no puede salir
         * de ella es la dificultad del **trozo** ([segmentDifficultyScore]), que la fila de la sesión no
         * guarda: la escribe `SessionLifecycle.start` sobre el espejo recién creado, con el trozo que
         * tiene a mano, y de ahí en adelante se conserva de [previous] como lo demás que la sesión no
         * tiene. Sin [previous] queda nula, que es «no se congeló la del trozo». Lo que la sesión no
         * tiene —el tipo, los minutos, el WPM del plan, el ejercicio, las preguntas y los aciertos— se
         * conserva de [previous] si ya había un paso 0, y si no toma el valor de un paso sin plan: el tipo por
         * [kindFor], los minutos a 0 y lo demás nulo o vacío. Por eso escribir la sesión no borra lo que
         * otro haya guardado en su paso 0 (unas preguntas, por ejemplo).
         */
        fun mirrorOf(
            session: SessionRecord,
            previous: SessionStepRecord? = null,
        ): SessionStepRecord {
            require(previous == null || (previous.sessionId == session.id && previous.stepIndex == MIRROR_STEP)) {
                "el paso anterior del espejo es el 0 de la misma sesión"
            }
            val base = previous ?: SessionStepRecord(
                sessionId = session.id,
                stepIndex = MIRROR_STEP,
                kind = kindFor(session.mode),
                mode = session.mode,
                config = session.config,
            )
            return base.copy(
                mode = session.mode,
                status = if (session.isOpen) StepStatus.PENDING else StepStatus.DONE,
                forLevel = session.plannedBy == SessionOrigin.LEVEL_PROGRAM,
                role = session.role,
                textId = session.textId,
                segmentId = session.segmentId,
                textGenre = session.textGenre,
                textDifficultyScore = session.textDifficultyScore,
                difficultyFormulaId = session.difficultyFormulaId,
                config = session.config,
                startedAt = session.startedAt,
                completedAt = session.endedAt,
                completed = session.completed,
                wordsPresented = session.wordsPresented,
                charsPresented = session.charsPresented,
                syllablesPresented = session.syllablesPresented,
                activeMillis = session.activeMillis,
                nominalMillis = session.nominalMillis,
                nominalWpm = session.nominalWpm,
                achievedWpm = session.achievedWpm,
                backtrackCount = session.backtrackCount,
                timingValid = session.timingValid,
                timingJitterP95Nanos = session.timingJitterP95Nanos,
                extractionQualityLow = session.extractionQualityLow,
                excludedFromAnalysis = session.excludedFromAnalysis,
                displayRefreshHz = session.displayRefreshHz,
                powerSaveActive = session.powerSaveActive,
                comprehension = session.comprehension,
                comprehensionCorrected = session.comprehensionCorrected,
                effectiveWpm = session.effectiveWpm,
                scoreFormulaId = session.scoreFormulaId,
                continuedToEnd = session.continuedToEnd,
                sittingId = session.sittingId,
            )
        }
    }
}

/** [SessionRecord.finishedChunk] de un paso: el trozo que lee quedó leído, de una vez o por una continuación. */
val SessionStepRecord.finishedChunk: Boolean get() = completed || continuedToEnd

/**
 * Por qué un paso quedó [StepStatus.SKIPPED] (`session_step.skipReason`, v7). Se guarda por su
 * nombre: un motivo nuevo no cambia el esquema.
 */
enum class StepSkipReason {
    /** Quien entrena lo saltó: el calentamiento es saltable (docs/10 §120 b+d). */
    SKIPPED_BY_READER,

    /**
     * El conjunto de preguntas no daba para este paso: con cuatro ítems, 3 + 1 y **sin retención**,
     * porque un ítem no mide nada (docs/06 §7).
     */
    NOT_ENOUGH_ITEMS,

    /**
     * No hubo preguntas que enseñar: `PrepareQuestions` no devolvió ninguna para el trozo (un texto
     * reservado, o ninguna que pasara la puerta de calidad de docs/06 §3.3).
     */
    NO_QUESTIONS,

    /** El paso del que dependía —la lectura por la que pregunta— no se completó. */
    SOURCE_NOT_DONE,
}

/** Un tramo de un bloque a una velocidad (G1 revisado): cambiar el WPM abre otro. */
@Serializable
data class BlockSegmentRecord(
    val blockId: String,
    val segmentIndex: Int,
    val nominalWpm: Int,
    /** Ítem del texto con el que empezó. */
    val startItem: Int,
    /** Palabras distintas cuyo ítem inicial se mostró en el segmento. */
    val wordsPresented: Int,
    val activeMillis: Long,
    /** Tiempo nominal de lo mostrado en el segmento. */
    val nominalMillis: Long,
    val timingErrorMeanNanos: Long,
    val timingJitterP95Nanos: Long,
)

@Serializable
data class PresentationSampleRecord(
    val blockId: String,
    val segmentIndex: Int,
    val itemIndex: Int,
    val wordIndex: Int,
    val itemChars: Int,
    val itemWords: Int,
    val nominalDurationNanos: Long,
    /** null si no se midió: la aparición la cortó un salto o seguía en pantalla al cerrar. */
    val actualDurationNanos: Long?,
    /** Desde el inicio del segmento. */
    val nominalOnsetNanos: Long,
    val onsetOffsetNanos: Long,
    val orpIndex: Int?,
    /** La estrategia con que se ancló este ítem; con A/B, la de su frase. null si se centró. */
    val orpStrategyId: String?,
    val anchorRelaxed: Boolean,
)

@Serializable
data class InteractionRecord(
    val blockId: String,
    val segmentIndex: Int,
    /** Desde el inicio del segmento. */
    val atOffsetNanos: Long,
    val type: InteractionType,
    val wordIndex: Int,
    /** WPM resultante en SPEED_UP/DOWN; palabra de destino en BACK, FORWARD y RESTART; null en pausa y reanudación. */
    val valueAfter: Int?,
)
