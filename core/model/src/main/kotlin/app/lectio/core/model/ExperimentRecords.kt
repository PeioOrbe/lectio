@file:UseSerializers(InstantSerializer::class)

package app.lectio.core.model

import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/*
 * Los tipos de la fase 8: el experimento preregistrado de docs/08 §2–§3 con sus plazas, y las
 * pruebas de transferencia de docs/08 §4. Son el espejo en Kotlin puro de `experiment_run`,
 * `experiment_slot` y `transfer_test` (v10): `:domain`, las pantallas y el volcado de docs/03 §5
 * hablan de esto y no de Room.
 *
 * Lo que manda sobre casi todo lo de aquí es el preregistro (docs/08 §2), que docs/10 §129a deja
 * **bloqueado al empezar**: la fila nace en «Empezar» y ni la hipótesis ni la predicción se pueden
 * reescribir nunca. No es que se bloqueen después: es que no existe el momento en que fueran
 * editables, y por eso el DAO de la v10 no tiene ninguna consulta que las escriba.
 *
 * Como el resto de enumeraciones del módulo, las de este fichero se guardan por su nombre en la base
 * y en las exportaciones: renombrar una constante invalida los datos históricos, así que se añade al
 * final y no se reordena.
 */

/**
 * Cuál de los cinco experimentos base de docs/08 §3 es. Un experimento **sale siempre de uno de los
 * cinco** —no hay experimento libre—, así que `experiment_run.templateId` no es nulo: sin él, el
 * informe no sabría qué predicción sugerida se le ofreció al preregistrar ni con qué brazos comparar.
 *
 * El nombre lleva la letra porque es la que usan docs/08 §3 y docs/10 §176d, y es la que va a aparecer
 * en el informe: llamarlos solo por su contenido obligaría a traducir de vuelta en cada lectura.
 */
enum class ExperimentId {
    /** A. Lectura convencional: la línea base, que no se preregistra (docs/07 §6.2). */
    A_BASELINE,

    /** B. Modo 2 frente al modo 1 al mismo WPM objetivo. Pone a prueba la afirmación central del método. */
    B_RSVP_VS_CONVENTIONAL,

    /** C. Modo 3 frente al modo 2: el ORP encendido y apagado dentro del RSVP. */
    C_ORP_ON_VS_OFF,

    /** D. Modo 4 frente al modo 2 al mismo WPM nominal. La única cuyo resultado docs/01 no predice. */
    D_CHUNKED_VS_WORD_BY_WORD,

    /** E. Modo 5 frente al modo 1: la condición más parecida a la lectura real. */
    E_FIXATIONS_VS_CONVENTIONAL,
}

/**
 * Qué se puede hacer hoy con uno de los cinco. **No es una propiedad del experimento sino del
 * proyecto**: depende del presupuesto de corpus de docs/06 §2.5 y de la decisión de docs/10 §176d, y
 * por eso vive en el catálogo y no en ninguna fila. Un experimento ya preregistrado no la guarda:
 * mientras se ejecuta, lo que dice de él es su `endedAt`.
 */
enum class ExperimentAvailability {
    /** Se puede preregistrar y ejecutar: los dos de la v1, B y D (docs/10 §176d). */
    RUNNABLE,

    /**
     * No es un experimento preregistrado, es la referencia contra la que se comparan los demás: A. Se
     * mide con el plan de línea base de docs/07 §6.2, y quien la ofrezca no ofrece un preregistro.
     */
    BASELINE,

    /**
     * Descrito y sin datos que analizar: C. La idea era que cada sesión de entrenamiento con texto
     * curado dejara la observación pareada gratis (docs/07 §7.1), pero el par lee dos trozos seguidos
     * del mismo texto y cada texto curado es de un solo trozo, así que el par es siempre de un texto
     * propio con preguntas generadas y la regla de oro de docs/06 §1 lo deja fuera. Retirado de la v1
     * el 26-09-2026.
     */
    NO_DATA_SOURCE,

    /**
     * Preconfigurado para cuando el corpus dé de sí: E. No le falta diseño ni predicción, le faltan
     * los 24 trozos curados nunca leídos que pide un experimento (docs/08 §3.1, docs/06 §2.5).
     */
    PRECONFIGURED,
}

/**
 * El diseño de una ejecución. Solo hay un valor porque los cinco experimentos de docs/08 §3 comparan
 * dos condiciones dentro del mismo lector y con el mismo contrapeso; docs/03 §2.9 dejaba abierta la
 * lista («`AB_ALTERNATING`, ...»), y un valor que ninguna pantalla puede elegir sería un valor que
 * nadie puede escribir y que el informe tendría que saber interpretar igual.
 */
enum class ExperimentDesign {
    /**
     * Intrasujeto con contrapeso ABBA por bloques de cuatro sesiones (docs/08 §3.1): neutraliza las
     * tendencias lineales de aprendizaje y de cansancio, que con N=1 son grandes comparadas con lo que
     * se busca. Qué brazo abre cada bloque lo sortea `textAssignmentSeed`.
     */
    WITHIN_SUBJECT_COUNTERBALANCED,
}

/**
 * La medida sobre la que se predice. Son las cinco filas del informe de docs/08 §3.2, y ninguna es un
 * agregado nuevo: todas salen de lo que ya guarda cada sesión.
 */
enum class ExperimentMetric {
    /**
     * Velocidad efectiva, en palabras por minuto (docs/04 §7.2): lleva la comprensión dentro, así que
     * es la única de las dos de velocidad que se puede mirar sola. Es una conjetura de la app
     * (docs/01 🟦) y quien la pinta lo dice.
     */
    EFFECTIVE_WPM,

    /**
     * WPM real de la lectura. Es un **WPM de resultado**, así que no viaja solo (CLAUDE.md, regla 2):
     * el informe de docs/08 §3.2 lo pone con la fila de comprensión al lado, y una predicción sobre él
     * se lee con esa fila delante.
     */
    ACHIEVED_WPM,

    /**
     * Comprensión **bruta**, 0..1 (docs/10 §76b): la corrección por azar se hace por dentro y lo que se
     * enseña es la bruta, así que la predicción se escribe en la misma escala que el informe.
     */
    COMPREHENSION_RAW,

    /**
     * Retrocesos por cada 100 palabras. **Solo compara dos condiciones que tengan ←** (nota de la fase
     * 4 en docs/08 §3.2): contra el modo 1 no la hay, porque lo que el modo 1 guarda son marcas de
     * relectura (docs/03 §2.4), que van en su propia fila. O sea que en B y en E esta fila no compara
     * nada, y una predicción sobre ella no se podría comprobar.
     */
    BACKTRACKS_PER_100_WORDS,

    /**
     * Fatiga visual declarada al terminar, 0..10 (docs/10 §137). Es lo único de las cinco que dice el
     * lector y no la medida, y va en el informe porque una condición más rápida que cansa más no es
     * mejor.
     */
    VISUAL_FATIGUE,
}

/** Hacia dónde apunta la predicción. */
enum class PredictionDirection {
    /** A favor de un brazo concreto, que nombra [PredictedOutcome.favoredArm]. */
    FAVORS_ARM,

    /**
     * Sin diferencia: **ningún** brazo alcanza la diferencia mínima, en ninguna dirección. No es «no
     * se predice nada» —eso es no tener predicción— y no es una predicción más débil: es la que
     * docs/08 §3 deriva de la literatura para B y para C, y es comprobable con el mismo número.
     */
    NO_DIFFERENCE,
}

/**
 * La predicción del preregistro, **estructurada y no en prosa**. docs/03 §2.9 la describía como un
 * `String` y aquí se desvía a propósito: una predicción en prosa no se puede comprobar, y el informe
 * de docs/08 §3.2 tiene que decir «se cumple» o «no se cumple». Guardar las dos —prosa y estructura—
 * serían dos casas para el mismo hecho, que pueden contradecirse (docs/09 G309); la pantalla
 * **redacta** la prosa desde esto. La **hipótesis** sí sigue siendo prosa libre: es cualitativa y no
 * la comprueba nadie.
 */
@Serializable
data class PredictedOutcome(
    val metric: ExperimentMetric,
    val direction: PredictionDirection,
    /**
     * El nombre de un [ReadingMode] de los brazos del experimento; null con
     * [PredictionDirection.NO_DIFFERENCE], que no favorece a ninguno. Es un nombre y no un
     * [ReadingMode] por lo mismo que [ExperimentRunRecord.arms]: la fila dice lo que se preregistró
     * aunque esta versión ya no conozca ese modo.
     */
    val favoredArm: String?,
    /**
     * La diferencia mínima que la predicción pide, en las unidades de [metric] y **sin signo**: la
     * dirección la pone [direction]. Con [ExperimentMetric.COMPREHENSION_RAW] va en 0..1 y no en
     * puntos porcentuales, que es la escala en que se guarda la comprensión.
     *
     * Con [PredictionDirection.NO_DIFFERENCE] no sobra, es lo que hace comprobable la predicción
     * negativa: «no habrá una diferencia de al menos esto **en ninguna dirección**». Sin ella, «sin
     * diferencia» solo se cumpliría con dos números idénticos, que no pasa nunca.
     */
    val minimumDifference: Double,
)

/**
 * Los modos que **no** cuentan retrocesos: los de página, donde no hay ← y lo que se guarda son marcas de
 * relectura (docs/03 §2.4, nota de la fase 4 en docs/08 §3.2). Un experimento con uno de estos brazos no
 * puede predecir sobre [ExperimentMetric.BACKTRACKS_PER_100_WORDS], porque esa fila del informe no
 * compara nada.
 */
private val MODES_WITHOUT_BACKTRACKS = setOf(ReadingMode.CONVENTIONAL.name, ReadingMode.CONVENTIONAL_PACED.name)

/**
 * Si la predicción se puede comprobar contra unos brazos: que la dirección y el brazo favorecido no se
 * contradigan, que el brazo favorecido sea uno de los que compiten, que la diferencia mínima no sea
 * negativa y que **la medida se pueda comparar entre esos brazos**.
 *
 * Lo último es de medida y no de forma: una predicción sobre
 * [ExperimentMetric.BACKTRACKS_PER_100_WORDS] contra el modo 1 —los experimentos B y E— no se puede
 * comprobar nunca, porque el modo 1 no cuenta retrocesos sino marcas de relectura, y dejarla pasar sería
 * bloquear en el preregistro una predicción cuyo veredicto va a ser «no se puede decir». Las otras cuatro
 * medidas las tienen los seis modos de lectura.
 *
 * **Va aquí y no en un `init`** a propósito. Una fila de un volcado ajeno la lee la restauración
 * (docs/03 §5) y una fila incoherente tiene que poder entrar y contarse, no hacer estallar una
 * consulta de Room a media lectura: lo que no puede es pasar por una predicción comprobable. Quien la
 * llama es el preregistro (`:domain`), que es el único momento en que se decide si una predicción
 * entra o no.
 *
 * Recibe los brazos como **nombres** porque así los guarda la fila ([ExperimentRunRecord.arms]); para
 * comprobar una plantilla del catálogo se le pasa `arms.map { it.name }`.
 *
 * Un `NaN` en [PredictedOutcome.minimumDifference] se comprueba **aparte y no sale del `< 0`**: ninguna
 * comparación con `NaN` es cierta, así que `NaN < 0` es falso y un `NaN` se colaría por coherente. Un
 * infinito sí pasa —es una predicción que no se cumple nunca, no una contradicción— y quien lo escriba
 * está diciendo eso.
 */
fun PredictedOutcome.coherentWith(arms: List<String>): Boolean {
    val difference = !minimumDifference.isNaN() && minimumDifference >= 0.0
    val comparableMetric = metric != ExperimentMetric.BACKTRACKS_PER_100_WORDS ||
        arms.none { it in MODES_WITHOUT_BACKTRACKS }
    val arm = when (direction) {
        PredictionDirection.FAVORS_ARM -> favoredArm != null && favoredArm in arms
        PredictionDirection.NO_DIFFERENCE -> favoredArm == null
    }
    return difference && comparableMetric && arm
}

/**
 * Un experimento preregistrado (docs/08 §2, docs/03 §2.9). Nace entero en «Empezar» y **no se
 * reescribe**: de aquí solo cambian [endedAt], que lo cierra una vez, y [conclusion], que es la
 * interpretación del lector.
 *
 * Tres cosas que este registro **no** lleva, y conviene saberlas antes de buscarlas:
 *
 * - **Ni valor p ni intervalo de confianza** (docs/10 §131b): con 12 sesiones por condición un
 *   contraste formal daría una falsa sensación de rigor. El informe compara la diferencia con la
 *   dispersión propia entre sesiones, y eso no se guarda: se calcula de las sesiones.
 * - **Ningún ganador** (docs/10 §132b). La app pone los números; la conclusión la escribe el lector.
 * - **Ningún [SessionConfigSnapshot]**. Congela solo lo que **define la condición** ([targetWpm] y
 *   [chunkWordsPerFixation]); de que ningún otro ajuste se moviera a mitad del experimento se encarga
 *   el informe, comparando los snapshots de sus sesiones y diciendo cuántas divergen. Prevención donde
 *   define la condición, detección para lo demás: son 56 columnas que no se escriben y un hecho que no
 *   se puede contradecir.
 */
@Serializable
data class ExperimentRunRecord(
    val id: String,
    /** De cuál de los cinco de docs/08 §3 salió. */
    val templateId: ExperimentId,
    /** El nombre que le puso el lector («¿Me sirve el ORP?»), no el del catálogo. */
    val name: String,
    /**
     * La hipótesis, en prosa y en las palabras del lector. Se escribe **antes** de la primera sesión y
     * queda bloqueada (docs/08 §2): es la única defensa realista contra el «ya me lo imaginaba».
     */
    val hypothesis: String,
    val prediction: PredictedOutcome,
    val design: ExperimentDesign,
    /**
     * Los brazos, por el nombre de su [ReadingMode] y **en el orden que congeló el preregistro**: el
     * contrapeso ABBA reparte `arms[0]` y `arms[1]`, y el informe rotula sus dos columnas con este
     * orden. Nombres y no [ReadingMode] por lo mismo que `session.experimentArm`: la fila guarda lo que
     * se preregistró aunque un día esta versión ya no conozca ese modo, y un experimento de hace un año
     * tiene que poder leerse igual.
     *
     * No hay tabla `experiment_arm`, contra el diagrama de docs/03 §1: un brazo **es un modo de
     * lectura**, y lo que una tabla aparte tendría que guardar —qué lee cada sesión de cada brazo— es
     * justo [ExperimentSlotRecord], que además reserva los textos.
     */
    val arms: List<String>,
    /** 12 por condición (docs/10 §130b), **sin parada anticipada**: se decide antes y no se mira a medias. */
    val plannedSessionsPerArm: Int,
    /**
     * La semilla del reparto: con ella se reconstruyen el contrapeso y el emparejamiento de textos años
     * después (docs/08 §3.1). Se sortea con `SplitMix64Random`, cuya secuencia no depende de la versión
     * de Kotlin, que es justo lo que hace que «reproducible» signifique algo aquí.
     */
    val textAssignmentSeed: Long,
    /**
     * El género de **todos** los textos del experimento. Uno solo, y no es una simplificación: leer
     * divulgación a 500 WPM no dice nada sobre leer un texto jurídico a 500 WPM (docs/04 §6), así que un
     * experimento que mezclara géneros metería esa varianza dentro de la comparación.
     */
    val genre: TextGenre,
    /**
     * El WPM objetivo de los brazos con marcapasos, congelado aquí y no leído de los ajustes en cada
     * sesión: es **lo que define la condición** —B compara dos modos «al mismo WPM objetivo»— y moverlo a
     * mitad compararía dos cosas distintas. Es un WPM **pedido** y no un resultado, así que se puede
     * mirar solo (docs/10 §179a).
     */
    val targetWpm: Int,
    /**
     * Las palabras por fijación del brazo que agrupa; null cuando ningún brazo agrupa. Congelado por lo
     * mismo que [targetWpm]: en D es la condición, y con otro número D compararía otra cosa.
     */
    val chunkWordsPerFixation: Int?,
    /**
     * El móvil con que se mide. **Un experimento vale en un solo móvil** (docs/10 §14a): el refresco y el
     * tamaño de la pantalla entran en lo que se mide, y media ejecución en otro teléfono no se compara
     * con la otra media. Quien lo ejecute en otro sitio lo empieza de nuevo.
     */
    val deviceModel: String,
    /** La versión de la app que lo ejecutó: la del motor que presentó y midió. */
    val appVersionCode: Int,
    /** Cuándo se preregistró, que es cuándo empezó: no hay borrador anterior a esta fila. */
    val startedAt: Instant,
    /**
     * Cuándo se cerró; null mientras está en curso. **Como máximo hay uno con esto en null**: dos
     * experimentos a la vez intercalarían condiciones y arruinarían los dos, y lo garantiza el
     * preregistro en un solo sitio, porque SQLite no tiene índice parcial en Room.
     */
    val endedAt: Instant?,
    /**
     * La conclusión, en prosa y del lector; null mientras no la escriba. **Es lo único de esta fila que
     * se puede reescribir** (docs/10 §132b): una interpretación se puede cambiar al volver a mirar los
     * números, y no es una medida. La hipótesis y la predicción, que sí lo condicionan, no.
     */
    val conclusion: String?,
)

/**
 * Una plaza del experimento: la sesión número [sessionIndex] leerá el trozo [segmentId] con el brazo
 * [arm]. Las escribe el reparto entero al preregistrar, en la misma transacción que su experimento, y
 * son a la vez el plan y la **reserva**: mientras la plaza está sin cumplir, su trozo no lo puede
 * gastar una sesión de entrenamiento.
 */
@Serializable
data class ExperimentSlotRecord(
    val id: String,
    val runId: String,
    /**
     * Su posición en el orden contrapesado, **desde 0**: con 12 por condición, de 0 a 23. Con [runId]
     * hace único el reparto, que es lo que lo vuelve idempotente —preregistrar dos veces no duplica
     * plazas—, y es el orden en que se ofrecen.
     */
    val sessionIndex: Int,
    /** El brazo, por el nombre de su [ReadingMode]: uno de los de [ExperimentRunRecord.arms]. */
    val arm: String,
    val textId: String,
    /**
     * El trozo que toca. **Ningún trozo aparece dos veces en el mismo experimento**: el reparto empareja
     * los textos por dificultad y da uno de cada par a cada brazo (docs/08 §3.1), así que repetir uno
     * metería el recuerdo del texto en la comparación.
     */
    val segmentId: String,
    /**
     * La sesión que la cumplió; null mientras no se ha leído. Una sesión **no cumple dos plazas** y una
     * plaza cumplida **no se reasigna**: lo que se leyó, se leyó. Es también lo que distingue la reserva
     * viva —null, y su experimento sin cerrar— de la plaza ya gastada.
     */
    val sessionId: String?,
)

/**
 * Una prueba de transferencia (docs/08 §4): una lectura de texto curado nunca leído que se intercala en
 * el entrenamiento para ver si la mejora sale del formato o del entrenamiento. Una fila por prueba y por
 * **paso de lectura**, que es quien la mide.
 *
 * [probe] es **1..4** de las seis de docs/08 §4.1. Las pruebas **5 y 6** —comprensión a 10 minutos y
 * retención a 24 horas— no son lecturas: son ventanas de retención de estas mismas, y cada una tiene ya
 * su sitio, que **no es el mismo**: la de 10 minutos la sirve la propia sesión, como un paso con
 * `delayBucket = MIN_10` cuyas respuestas van a [AnswerRecord] (fase 6), y solo la de 24 h es una sonda
 * ([RetentionProbeRecord], fase 7).
 *
 * **Lo que no lleva**, y es tan importante como lo que lleva:
 *
 * - **Ninguna comprensión y ningún WPM.** El resultado de la prueba es el de su paso, en
 *   [SessionStepRecord]: aquí se guarda qué se leyó y contra qué se equipara, no cómo salió. Con las dos
 *   casas, una podría contradecir a la otra.
 * - **Cuántas sesiones de entrenamiento había** no se guarda: lo cuenta el panel desde `session`, y el
 *   eje del gráfico de docs/08 §4.3 sale de ahí.
 * - **Ni fecha propia**: la de su sesión es la única casa ([SessionRecord.startedAt]), que es quien la
 *   fecha. Por eso «la última prueba de este número» se ordena por la sesión y no por esta fila.
 */
@Serializable
data class TransferTestRecord(
    val id: String,
    val sessionId: String,
    /** El paso de lectura que la mide. Con [sessionId], único: una prueba por paso. */
    val stepIndex: Int,
    /**
     * Cuál de las cuatro de docs/08 §4.1 es: 1 RSVP con texto nuevo, 2 texto convencional, 3 género no
     * entrenado, 4 texto difícil. **La 2 es el juez del proyecto** —si la velocidad efectiva en texto
     * convencional no se mueve, el entrenamiento ha mejorado el manejo de la app y nada más—, y la app
     * **no avisa de cuál es la clave** (docs/08 §4.2), para no provocar un esfuerzo extra solo en esa.
     */
    val probe: Int,
    val textId: String,
    val segmentId: String,
    /**
     * El trozo de la prueba **anterior de este mismo número**, con el que se equipara; null cuando no
     * había ninguna. Sin él, [difficultyDelta] y [lengthRatio] no tienen contra qué leerse.
     */
    val referenceSegmentId: String?,
    /**
     * La dificultad de [segmentId] menos la de [referenceSegmentId], con el signo: positivo, esta prueba
     * era más difícil. null cuando no había referencia.
     *
     * Se guarda aunque parezca derivable de los dos trozos porque **no lo es**: la dificultad de
     * `text_segment` se puede recalcular con otra versión de la fórmula, y entonces la diferencia **de
     * aquel momento** ya no se puede reconstruir. Es el mismo motivo por el que la sesión congela la
     * dificultad de su texto.
     */
    val difficultyDelta: Double?,
    /**
     * Las palabras de [segmentId] entre las de [referenceSegmentId]: 1,0 es la misma longitud y 1,1 un
     * 10 % más largo. null cuando no había referencia. Congelado por lo mismo que [difficultyDelta].
     */
    val lengthRatio: Double?,
    /**
     * Si los dos trozos cumplieron las tolerancias de docs/08 §4.2 (±0,05 de dificultad y ±10 % de
     * longitud) **con las de aquel día**: la regla puede cambiar, y entonces el veredicto guardado sigue
     * diciendo qué se decidió al medir.
     *
     * **Es nulo a propósito**: null = «no había con qué equiparar», que es la primera prueba de ese
     * número, y no es lo mismo que un false. Y un false no invalida nada: dice que la comparación con la
     * anterior es más débil, porque si ningún texto cumplía las tolerancias se usa el más cercano y la
     * fila lo dice. Quien la pinte lo tiene que decir también.
     */
    val matched: Boolean?,
)
