package app.lectio.feature.comprehension

import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import java.time.Instant

/** Las escalas de docs/03 §2.6, en el orden en que se preguntan (docs/07 §7.3). */
enum class FatigueScale {
    VISUAL,
    MENTAL,
    PERCEIVED_DIFFICULTY,
    CONCENTRATION,

    /**
     * Solo en los modos de una palabra o un grupo cada vez y en la sesión completa, que los tiene: por qué
     * también en el modo 4, en [scalesFor].
     */
    SUBVOCALIZATION,
}

/**
 * La pantalla de fatiga (docs/07 §7.3): cargando, el formulario, guardado o la sesión que no se pudo
 * cargar. Es la variable de control del adaptativo (docs/04 §6.4), y por eso va entre el
 * cuestionario y el resumen y no después de él.
 */
sealed interface FatigueUiState {

    data object Loading : FatigueUiState

    /**
     * @property scales las que se piden en esta sesión, en orden ([scalesFor]).
     * @property ratings lo tocado, 0..10 por escala. **Ausente = sin responder**: las escalas no
     *   tienen posición inicial (docs/10 §136b), y un 5 que nadie tocó no es un dato.
     * @property confirmingExit atrás preguntó y espera respuesta.
     * @property saveFailed el último intento de guardar falló: lo respondido sigue ahí y se puede
     *   volver a guardar (docs/07 §8).
     */
    data class Form(
        val scales: List<FatigueScale>,
        val ratings: Map<FatigueScale, Int> = emptyMap(),
        val note: String = "",
        val confirmingExit: Boolean = false,
        val saving: Boolean = false,
        val saveFailed: Boolean = false,
    ) : FatigueUiState {
        /**
         * Todas las escalas que se piden están tocadas, la subvocalización incluida cuando se pide:
         * en el registro un null significa «no se preguntó» (docs/03 §2.6), y guardar una pregunta
         * hecha y sin responder como si no se hubiera hecho sería mentir en la fila.
         */
        val canSave: Boolean get() = !saving && scales.all { it in ratings }

        fun rated(scale: FatigueScale): Int? = ratings[scale]
    }

    /** Guardado: la ruta pasa al resumen. */
    data object Saved : FatigueUiState

    /**
     * La sesión no se pudo cargar —la lectura falló, o no aparece—: se dice en lugar de quedarse
     * cargando (docs/07 §8), y solo queda salir, sin nada que guardar.
     */
    data object Failed : FatigueUiState
}

/** Lo que la pantalla puede hacer. Salir sin guardar no es una intención: lo hace la ruta al confirmar. */
sealed interface FatigueIntent {
    data class Rate(
        val scale: FatigueScale,
        val value: Int,
    ) : FatigueIntent

    data class EditNote(val text: String) : FatigueIntent

    data object Save : FatigueIntent

    data object RequestExit : FatigueIntent

    data object CancelExit : FatigueIntent
}

/**
 * Qué escalas se piden en una sesión (docs/10 §135d, docs/07 §7.1–7.3): lo decide la clase de sesión
 * ([SessionPlanKind]) y, en una lectura de un texto, su modo.
 *
 * - **Completa** (`FULL`): las cuatro y la subvocalización, porque su plan tiene lecturas palabra a
 *   palabra (el par) y por grupos (docs/07 §7.1, bloque 10).
 * - **Corta** (`SHORT`): solo la visual y la mental (docs/07 §7.2, bloque 5: «2 escalas»), que son las
 *   dos que lee la modulación por fatiga (docs/04 §6.4). La dificultad y la concentración quedan a null
 *   en el informe, «no se preguntó» (`FatigueReportRecord`).
 * - **Línea base** (`BASELINE`): las cuatro, sin subvocalización: lee sobre la página, en el modo 1.
 * - **Lectura de un texto** (`READING`): como en la fase 5, por su modo ([scalesFor] con el modo).
 * - **Experimento** (`EXPERIMENT`) y **ronda de transferencia** (`TRANSFER`): **como una lectura de un
 *   texto, por el modo de lo que se leyó**. Las dos leen en una condición concreta —el brazo, o el modo
 *   que pide cada prueba—, así que la pregunta pertinente es la de esa condición, igual que en una
 *   lectura libre. Y no es una elección de estilo: el informe de docs/08 §3.2 tiene **fila de fatiga
 *   visual**, y la visual entra en las cuatro de cualquier modo, así que preguntarla es lo que impide
 *   que esa fila quede vacía para siempre. La subvocalización entra o no según la familia del brazo,
 *   que es justo lo que distingue las condiciones de B y de D.
 */
fun scalesFor(
    planKind: SessionPlanKind,
    mode: ReadingMode,
): List<FatigueScale> = when (planKind) {
    SessionPlanKind.FULL -> FOUR_SCALES + FatigueScale.SUBVOCALIZATION
    SessionPlanKind.SHORT -> listOf(FatigueScale.VISUAL, FatigueScale.MENTAL)
    SessionPlanKind.BASELINE -> FOUR_SCALES
    SessionPlanKind.READING, SessionPlanKind.EXPERIMENT, SessionPlanKind.TRANSFER -> scalesFor(mode)
}

/**
 * Qué escalas se piden en una lectura de un texto según su modo (docs/10 §135d): las cuatro, y la
 * subvocalización **en las familias palabra a palabra y grupos** (`WORD_BY_WORD` y `CHUNKED`), como
 * dicen la línea ✅ de docs/10 §135d, docs/03 §2.6 («en los modos de una palabra o un grupo cada vez»)
 * y docs/09 G128. Entra el modo 4 porque presenta un grupo cada vez en la misma línea temporal que el
 * RSVP (docs/09 G67), con el ritmo impuesto igual, que es lo que hace la pregunta pertinente. Sobre una
 * página, con o sin ritmo —las zonas del modo 5 incluidas—, no. Las sesiones con plan, en [scalesFor]
 * con su clase.
 */
fun scalesFor(mode: ReadingMode): List<FatigueScale> = when (ModeFamily.of(mode)) {
    ModeFamily.WORD_BY_WORD, ModeFamily.CHUNKED -> FOUR_SCALES + FatigueScale.SUBVOCALIZATION
    ModeFamily.PACED_PAGE, ModeFamily.FREE_PAGE, null -> FOUR_SCALES
}

/** Las cuatro de siempre, en el orden en que se preguntan. */
private val FOUR_SCALES = listOf(
    FatigueScale.VISUAL,
    FatigueScale.MENTAL,
    FatigueScale.PERCEIVED_DIFFICULTY,
    FatigueScale.CONCENTRATION,
)

/**
 * El informe tal como se guarda (docs/03 §2.6). Exige [FatigueUiState.Form.canSave]: sin todas las
 * escalas no hay fila que escribir. Una escala que no se pidió va a null, «no se preguntó», y una
 * nota en blanco también: un texto vacío no es una nota.
 */
fun FatigueUiState.Form.toReport(
    sessionId: String,
    recordedAt: Instant,
    secondsSinceSessionEnd: Long,
): FatigueReportRecord {
    require(canSave) { "faltan escalas por responder: ${scales - ratings.keys}" }
    return FatigueReportRecord(
        sessionId = sessionId,
        visualFatigue = ratings.getValue(FatigueScale.VISUAL),
        mentalFatigue = ratings.getValue(FatigueScale.MENTAL),
        perceivedDifficulty = ratings[FatigueScale.PERCEIVED_DIFFICULTY],
        concentration = ratings[FatigueScale.CONCENTRATION],
        subvocalization = ratings[FatigueScale.SUBVOCALIZATION],
        note = note.trim().ifBlank { null },
        recordedAt = recordedAt,
        secondsSinceSessionEnd = secondsSinceSessionEnd,
    )
}

/** Las escalas van de 0 a 10 (docs/03 §2.6). */
val FATIGUE_SCALE_RANGE: IntRange = 0..10
