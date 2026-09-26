package app.lectio.core.model

/**
 * Uno de los cinco experimentos base de docs/08 §3, **como datos**: con qué se compara, cuántas
 * sesiones pide y qué predicción se le ofrece al preregistrar.
 *
 * No es una fila de ninguna tabla, no se guarda y **no se serializa**: lo que se guarda es el
 * [ExperimentRunRecord] que sale de rellenar el preregistro con esto delante, y de la plantilla solo
 * viaja su [ExperimentRunRecord.templateId]. Por eso el experimento congela en su fila todo lo que lo
 * define —brazos, diseño, predicción, WPM— en vez de remitirse a la plantilla: una plantilla que cambie
 * de brazos o de predicción sugerida **no** puede cambiar lo que se preregistró hace un año.
 */
data class ExperimentTemplate(
    val id: ExperimentId,
    /**
     * null en A: la línea base **no es un diseño**, es la referencia contra la que se comparan los
     * demás. Ponerle uno afirmaría que hay dos condiciones que contrapesar, y solo hay una.
     */
    val design: ExperimentDesign?,
    /**
     * Los modos que compiten, en el orden en que los nombra docs/08 §3. Aquí son [ReadingMode] y no
     * nombres, al contrario que en la fila: una plantilla es de **esta** versión de la app y sus modos
     * los conoce siempre; una fila puede venir de otra.
     */
    val arms: List<ReadingMode>,
    /**
     * Las sesiones por brazo que se proponen al preregistrar; el lector las puede cambiar. **null en A**,
     * que no se preregistra: la línea base es **una** sesión de seis pasos que lee dos textos (docs/07
     * §6.2), así que ni un 2 ni un 12 dirían aquí la verdad, y cuántos textos lee una ronda lo decide
     * `PlanBaselineSession` y no este catálogo.
     */
    val defaultSessionsPerArm: Int?,
    /**
     * La predicción que docs/08 §3 deriva de la literatura, o null cuando la deja **abierta**. null no
     * es «sin predicción»: es que el documento no se atreve a predecir, y entonces la escribe el lector
     * antes de empezar, que es lo que pide el preregistro.
     */
    val suggestedPrediction: PredictedOutcome?,
    val availability: ExperimentAvailability,
)

/**
 * Los cinco experimentos base de docs/08 §3, preconfigurados y **sin una sola cadena para el lector**:
 * el nombre, la hipótesis sugerida y la predicción redactada en prosa viven en `:core:i18n`, que es
 * quien traduce. Aquí solo están los datos con los que se comprueba una predicción.
 *
 * | Id | Brazos | Diseño | Sugerida | Disponibilidad |
 * |---|---|---|---|---|
 * | A | modo 1 | — | — | línea base |
 * | B | modos 2 y 1 | contrapesado | sin diferencia, velocidad efectiva, 20,0 🟦 | ejecutable |
 * | C | modos 3 y 2 | contrapesado | sin diferencia, velocidad efectiva, 20,0 🟦 | sin fuente de datos |
 * | D | modos 4 y 2 | contrapesado | abierta | ejecutable |
 * | E | modos 5 y 1 | contrapesado | abierta | preconfigurado |
 *
 * Dos cosas que hay que leer antes de fiarse de la tabla:
 *
 * - **Los 20,0 WPM efectivos de B y C son una conjetura marcada 🟦 y no una cifra medida**, del orden
 *   del ejemplo de docs/08 §2, y **quien preregistra la puede cambiar**. Es la diferencia por debajo de
 *   la cual la predicción negativa se cumple, así que ponerla más alta hace la predicción más fácil de
 *   cumplir y más pobre: conviene elegirla mirando la dispersión propia entre sesiones, que es contra
 *   lo que el informe compara la diferencia (docs/08 §3.2).
 * - **A no se preregistra porque es la línea base de docs/07 §6.2**: se mide con el plan de línea base
 *   —dos textos del corpus reservados, en el modo 1, con sus preguntas— antes de entrenar, y una
 *   referencia no tiene hipótesis que bloquear ni brazo contra el que comparar. Por eso sus tres campos
 *   de experimento van en null: [ExperimentTemplate.design], [ExperimentTemplate.suggestedPrediction] y
 *   [ExperimentTemplate.defaultSessionsPerArm].
 *
 * Que las predicciones de B y C sean negativas es intencionado (docs/08 §3): si el experimento las
 * confirma, el lector habrá aprendido algo verdadero sobre su propia lectura, y si las refuta, algo más
 * interesante todavía. Una app que predijera lo contrario estaría montando un experimento cuyo
 * resultado ya ha decidido.
 */
object ExperimentCatalog {
    /**
     * Las 12 sesiones por condición de docs/10 §130b, **sin parada anticipada**: el criterio de parada
     * por dispersión quedó fuera a propósito, porque mirar los datos para decidir cuándo parar es
     * exactamente lo que el preregistro existe para evitar.
     */
    const val DEFAULT_SESSIONS_PER_ARM = 12

    /**
     * 🟦 La diferencia mínima de las predicciones sugeridas de B y C, en WPM efectivos. Es una conjetura
     * de la app (docs/01) del orden del ejemplo de docs/08 §2, **no una cifra medida**: ningún dato de
     * este lector la respalda todavía, y el preregistro la puede cambiar.
     */
    const val CONJECTURED_EFFECTIVE_WPM_DIFFERENCE = 20.0

    /**
     * La predicción negativa que comparten B y C: **ninguna** de las dos condiciones saca a la otra
     * [CONJECTURED_EFFECTIVE_WPM_DIFFERENCE] WPM efectivos, en ninguna dirección. Por eso no nombra
     * brazo favorecido: no hay ninguno que favorecer.
     *
     * Va declarada antes que las plantillas que la usan porque un `object` inicializa sus propiedades en
     * el orden en que están escritas: al revés, las dos la verían nula.
     */
    private val NO_EFFECTIVE_WPM_DIFFERENCE = PredictedOutcome(
        metric = ExperimentMetric.EFFECTIVE_WPM,
        direction = PredictionDirection.NO_DIFFERENCE,
        favoredArm = null,
        minimumDifference = CONJECTURED_EFFECTIVE_WPM_DIFFERENCE,
    )

    /**
     * A. Un solo brazo, el modo 1, y ninguna predicción: es la referencia, 200–260 WPM con 85–90 % según
     * docs/08 §3, que es lo que este lector va a comprobar sobre sí mismo.
     */
    private val BASELINE = ExperimentTemplate(
        id = ExperimentId.A_BASELINE,
        design = null,
        arms = listOf(ReadingMode.CONVENTIONAL),
        defaultSessionsPerArm = null,
        suggestedPrediction = null,
        availability = ExperimentAvailability.BASELINE,
    )

    /**
     * B. El modo 2 contra el modo 1 al mismo WPM objetivo.
     *
     * La predicción de docs/08 §3 tiene dos mitades —sin ventaja del RSVP, o desventaja en comprensión
     * literal (Benedetto et al., 2015)— y una predicción estructurada solo mide **una** medida: la
     * sugerida se queda con la comprobable sobre la velocidad efectiva, que lleva la comprensión dentro.
     * La otra mitad se preregistra cambiando la medida a [ExperimentMetric.COMPREHENSION_RAW], y quien
     * quiera las dos ejecuta dos experimentos: comprobar dos predicciones con los mismos datos y quedarse
     * con la que salga es el «ya me lo imaginaba» por la puerta de atrás.
     */
    private val RSVP_VS_CONVENTIONAL = ExperimentTemplate(
        id = ExperimentId.B_RSVP_VS_CONVENTIONAL,
        design = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
        arms = listOf(ReadingMode.RSVP, ReadingMode.CONVENTIONAL),
        defaultSessionsPerArm = DEFAULT_SESSIONS_PER_ARM,
        suggestedPrediction = NO_EFFECTIVE_WPM_DIFFERENCE,
        availability = ExperimentAvailability.RUNNABLE,
    )

    /**
     * C. El ORP encendido contra apagado dentro del RSVP. Mismo diseño y misma predicción sugerida que B,
     * y **sin fuente de datos** con el corpus del MVP: está descrito para que se pueda ejecutar el día
     * que la tenga, no para ofrecerlo hoy (docs/08 §3).
     */
    private val ORP_ON_VS_OFF = ExperimentTemplate(
        id = ExperimentId.C_ORP_ON_VS_OFF,
        design = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
        arms = listOf(ReadingMode.RSVP_ORP, ReadingMode.RSVP),
        defaultSessionsPerArm = DEFAULT_SESSIONS_PER_ARM,
        suggestedPrediction = NO_EFFECTIVE_WPM_DIFFERENCE,
        availability = ExperimentAvailability.NO_DATA_SOURCE,
    )

    /**
     * D. Los grupos contra palabra a palabra al mismo WPM nominal, que los dos modos cumplen porque
     * apuntan al mismo objetivo y no porque se afine una fórmula (docs/09 G63). Predicción **abierta**:
     * es la única condición cuyo resultado docs/01 no se atreve a predecir, y por eso es la apuesta más
     * interesante del proyecto.
     */
    private val CHUNKED_VS_WORD_BY_WORD = ExperimentTemplate(
        id = ExperimentId.D_CHUNKED_VS_WORD_BY_WORD,
        design = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
        arms = listOf(ReadingMode.CHUNKED, ReadingMode.RSVP),
        defaultSessionsPerArm = DEFAULT_SESSIONS_PER_ARM,
        suggestedPrediction = null,
        availability = ExperimentAvailability.RUNNABLE,
    )

    /**
     * E. Las fijaciones guiadas contra el modo 1. Predicción **abierta** y preconfigurado: es la
     * condición más parecida a la lectura real, y lo único que le falta son los trozos curados que pide
     * (docs/06 §2.5).
     */
    private val FIXATIONS_VS_CONVENTIONAL = ExperimentTemplate(
        id = ExperimentId.E_FIXATIONS_VS_CONVENTIONAL,
        design = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
        arms = listOf(ReadingMode.GUIDED_FIXATIONS, ReadingMode.CONVENTIONAL),
        defaultSessionsPerArm = DEFAULT_SESSIONS_PER_ARM,
        suggestedPrediction = null,
        availability = ExperimentAvailability.PRECONFIGURED,
    )

    /**
     * Los cinco, en el orden de docs/08 §3. La lista es explícita y [templateOf] es un `when` exhaustivo:
     * así una plantilla que se quedara fuera de la lista, o un identificador nuevo sin plantilla, no pasan
     * —el segundo no compila— y `ExperimentCatalogTest` comprueba que las dos vías dicen lo mismo.
     */
    val ALL: List<ExperimentTemplate> = listOf(
        BASELINE,
        RSVP_VS_CONVENTIONAL,
        ORP_ON_VS_OFF,
        CHUNKED_VS_WORD_BY_WORD,
        FIXATIONS_VS_CONVENTIONAL,
    )

    /**
     * La plantilla de un identificador. No devuelve null: los cinco existen siempre, y un experimento
     * guardado tiene que poder recuperar la suya para que el informe sepa con qué se comparaba.
     */
    fun templateOf(id: ExperimentId): ExperimentTemplate = when (id) {
        ExperimentId.A_BASELINE -> BASELINE
        ExperimentId.B_RSVP_VS_CONVENTIONAL -> RSVP_VS_CONVENTIONAL
        ExperimentId.C_ORP_ON_VS_OFF -> ORP_ON_VS_OFF
        ExperimentId.D_CHUNKED_VS_WORD_BY_WORD -> CHUNKED_VS_WORD_BY_WORD
        ExperimentId.E_FIXATIONS_VS_CONVENTIONAL -> FIXATIONS_VS_CONVENTIONAL
    }
}
