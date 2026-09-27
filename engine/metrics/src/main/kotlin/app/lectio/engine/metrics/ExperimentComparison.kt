package app.lectio.engine.metrics

import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.PredictedOutcome
import app.lectio.core.model.PredictionDirection
import app.lectio.core.model.coherentWith
import kotlin.math.abs
import kotlin.math.sqrt

/*
 * La comparación entre los dos brazos de un experimento (docs/08 §3.2): la diferencia entre las dos
 * condiciones, la dispersión propia del lector y el veredicto de la predicción que preregistró.
 *
 * Aquí no hay sesiones, ni lecturas, ni Room: son números y un [PredictedOutcome]. Los números los
 * calcula el panel —`dashboardReadingsOf` y `SameScoreFormula.of`, en `:domain`— y esta pieza **no
 * recalcula ninguno**. No es comodidad: es lo que impide que el informe abra un segundo camino para la
 * comprensión y la velocidad efectiva, que es el defecto G331 —una prueba igual de buena valía otro
 * número según la fórmula que tuvieras puesta en Ajustes—.
 *
 * **Ni valor p ni intervalo de confianza** (docs/10 §131b): con 12 sesiones por condición un contraste
 * formal daría una falsa sensación de rigor. Lo que se compara es la diferencia con la dispersión
 * propia entre sesiones, que es un número que este lector sí tiene.
 *
 * **Ningún ganador** (docs/10 §132b), y no es cuestión de nombres: no hay ninguna función que ordene
 * los dos brazos. [ExperimentComparison.difference] tiene signo porque los brazos van en el orden que
 * congeló el preregistro, no porque uno gane; [ExperimentComparison.verdict] es el veredicto de **la
 * predicción del lector** y no una valoración de las condiciones; y la conclusión la escribe él
 * (`experiment_run.conclusion`).
 */

/**
 * Los valores de una medida en un brazo, **en el orden de las sesiones** (docs/08 §3.2).
 *
 * [arm] es el **nombre** de un `ReadingMode`, como lo guarda `ExperimentRunRecord.arms`, y no un
 * `ReadingMode`: la fila dice lo que se preregistró aunque esta versión ya no conozca ese modo, y un
 * experimento de hace un año tiene que poder leerse igual.
 *
 * El orden **no cambia ningún número de aquí** —la media y la desviación son simétricas— y se conserva
 * porque es el del contrapeso, que es como el informe lista las sesiones. Que esta pieza no dependa de
 * él es justo lo que garantiza que reordenar una consulta no pueda mover un veredicto.
 *
 * Una serie **vacía es normal** y no un error: al preregistrar los dos brazos lo están, y es lo que
 * hace nula la diferencia. Lo que no se admite es un valor que no sea un número: un NaN pasaría por la
 * media, por la dispersión y por el veredicto y saldría como un «no se cumple» que nadie midió
 * (docs/00 P1). Estos valores vienen de lecturas ya medidas, así que un NaN solo puede ser un fallo de
 * quien las juntó, y es la misma decisión que toma [corrected] con una comprensión no finita.
 */
data class ArmSeries(
    val arm: String,
    val values: List<Double>,
) {
    init {
        require(values.all { it.isFinite() }) {
            "una serie de medidas no lleva NaN ni infinitos, y de una lectura medida no pueden venir: $values"
        }
    }

    /**
     * La media del brazo, o **null si no hay ni un valor**: eso es «este brazo todavía no tiene
     * sesiones que contar», que no es un cero. Un cero se leería como una medida —un WPM de cero, una
     * comprensión de cero— y aquí no se midió nada.
     */
    val mean: Double? get() = if (values.isEmpty()) null else values.sum() / values.size
}

/**
 * Una fila del informe de docs/08 §3.2: los dos brazos de un experimento en **una** medida, con la
 * diferencia, la dispersión propia del lector y el veredicto de la predicción preregistrada.
 *
 * **El veredicto y [distinguishes] son dos cosas independientes**, y no colapsarlas es la mitad del
 * valor de esta pieza. Una predicción se puede cumplir con una diferencia más pequeña que la variación
 * normal del lector —y entonces se cumple y los datos no separan las condiciones—, y se puede
 * incumplir con una diferencia que sí las separa. El informe tiene que poder decir las dos cosas, que
 * es el punto de docs/08 §3.2: una sola bandera diría una y taparía la otra.
 *
 * **Regla 2 y esta pieza** (CLAUDE.md). [metric] puede ser [ExperimentMetric.ACHIEVED_WPM], y entonces
 * [difference] y las medias de los dos brazos son WPM **de resultado**. Este tipo no es un resumen
 * presentable y no lleva ni una cadena para el lector: es **una fila** de un informe que enseña las
 * cinco a la vez y pone la comprensión justo debajo del WPM real. Quien enseñe un WPM que salga de
 * aquí enseña al lado la comparación de [ExperimentMetric.COMPREHENSION_RAW] del mismo experimento, o
 * no enseña ninguno de los dos.
 *
 * Las cuatro medidas **sin** predicción no construyen un [ExperimentComparison] —no tendrían veredicto
 * que poner—: para ellas el informe usa [ArmSeries.mean], [differenceOf], [pooledWithinArmSd] y
 * [distinguishes] por separado.
 */
data class ExperimentComparison(
    /**
     * La medida comparada. Sale de [PredictedOutcome.metric] y **no es un parámetro propio**: una
     * comparación de una medida juzgada con una predicción sobre otra serían dos casas para el mismo
     * hecho, que pueden contradecirse (docs/09 G309). Así no hay forma de construir esa contradicción.
     */
    val metric: ExperimentMetric,
    /** El brazo `arms[0]` del preregistro, que es la primera columna del informe. */
    val first: ArmSeries,
    /** El brazo `arms[1]`. */
    val second: ArmSeries,
    /**
     * `media(first) − media(second)`, con signo y en las unidades de [metric]; **null si algún brazo
     * no tiene ni un valor**, que es «todavía no hay con qué comparar» y no un cero.
     *
     * El signo es el del orden de los brazos y nada más: no dice cuál va mejor (docs/10 §132b).
     */
    val difference: Double?,
    /**
     * La **dispersión propia entre sesiones** del informe de docs/08 §3.2 (el «±34» del ejemplo): la
     * desviación típica de **muestra agrupada dentro de cada brazo**, o null cuando no se puede
     * calcular. Lo que la define, en [pooledWithinArmSd].
     */
    val dispersion: Double?,
    /**
     * `|difference| >= dispersion`; null si falta alguno de los dos, porque entonces no hay nada que
     * comparar con nada.
     *
     * **Dice exactamente eso y nada más.** Con una dispersión de 0 —los valores de cada brazo
     * idénticos, que con la comprensión bruta puede pasar— cualquier diferencia, incluida la nula,
     * cumple `>= 0` y esto sale a true; no es una afirmación de que las condiciones difieran, y quien
     * lo enseñe enseña [dispersion] al lado. El contrato de la fase no cubre ese caso y queda dicho
     * aquí en vez de inventarle una excepción.
     */
    val distinguishes: Boolean?,
    /** El veredicto de la predicción del lector, que no es una valoración de las condiciones. */
    val verdict: PredictionVerdict,
) {
    companion object {
        /**
         * Compara los dos brazos en la medida de [prediction] y da su veredicto.
         *
         * [first] es `arms[0]` del preregistro y [second] es `arms[1]`: de ese orden salen el signo de
         * [difference] y las dos columnas del informe, así que quien llama los pasa en el orden de la
         * fila y no en otro.
         *
         * **Qué significa «a favor» y por qué no lo decide esta función.** Con
         * [PredictionDirection.FAVORS_ARM] la predicción se cumple si el brazo favorecido saca al otro
         * [PredictedOutcome.minimumDifference] **por arriba**: la resta orientada a ese brazo, y nada
         * más. Es aritmética y no una valoración, porque decidir que en
         * [ExperimentMetric.VISUAL_FATIGUE] o en [ExperimentMetric.BACKTRACKS_PER_100_WORDS] «a favor»
         * significa *menos* sería la app diciendo qué es mejor, que es lo que docs/10 §132b prohíbe.
         * Consecuencia que hay que saber: una predicción de «este brazo cansará menos» se escribe hoy
         * nombrando al **otro** brazo, porque [PredictedOutcome] no tiene forma de decir «más bajo».
         */
        fun of(
            prediction: PredictedOutcome,
            first: ArmSeries,
            second: ArmSeries,
        ): ExperimentComparison {
            val difference = differenceOf(first, second)
            val dispersion = pooledWithinArmSd(first, second)
            return ExperimentComparison(
                metric = prediction.metric,
                first = first,
                second = second,
                difference = difference,
                dispersion = dispersion,
                distinguishes = distinguishes(difference, dispersion),
                verdict = verdictOf(prediction, first, second, difference),
            )
        }
    }
}

/**
 * Qué le pasó a la predicción preregistrada con los datos que hay. Son tres casos y no un booleano
 * porque «no se cumple» y «no se puede decir» no son lo mismo: lo primero es un resultado del
 * experimento —y uno válido, docs/00— y lo segundo es que el experimento no responde a esa pregunta.
 *
 * Ninguno de los tres dice cuál de los dos brazos es mejor (docs/10 §132b): hablan de la predicción.
 */
sealed interface PredictionVerdict {
    /** La predicción se cumple. */
    data object Holds : PredictionVerdict

    /**
     * La predicción **no** se cumple, que es un resultado y no un fallo: si la refuta, el lector ha
     * aprendido algo más interesante todavía (docs/08 §3).
     */
    data object Fails : PredictionVerdict

    /**
     * No se puede decir. Lleva el motivo porque los dos se arreglan distinto —uno leyendo más
     * sesiones, el otro no se arregla— y porque una predicción que no se puede comprobar **nunca** es
     * una predicción refutada.
     */
    data class CannotSay(val reason: CannotSayReason) : PredictionVerdict
}

/**
 * Por qué no se puede decir. Son dos, y el orden en que se miran importa: [PREDICTION_NOT_COMPARABLE]
 * manda sobre [ARM_WITHOUT_DATA], porque leer las 24 sesiones no arregla una predicción que no se
 * puede comprobar y sí arregla la falta de datos.
 */
enum class CannotSayReason {
    /**
     * Un brazo no tiene ni una sesión que contar, así que no hay diferencia que mirar. Se arregla
     * leyendo: es el estado normal de un experimento recién preregistrado.
     */
    ARM_WITHOUT_DATA,

    /**
     * La predicción no se puede comprobar contra estos dos brazos: lo que mira
     * [PredictedOutcome.coherentWith] —la dirección contra el brazo favorecido, el brazo favorecido
     * entre los brazos, una diferencia mínima que sea un número no negativo y que **la medida compare
     * esos brazos**, que es el caso de los retrocesos contra el modo 1— y además que el brazo
     * favorecido nombre **exactamente uno** de los dos, que `coherentWith` no comprueba.
     *
     * Nunca es [PredictionVerdict.Fails]: una predicción cuyo veredicto no puede existir no está
     * refutada, y tratarla como refutada es el defecto que la capa A encontró en `coherentWith`.
     */
    PREDICTION_NOT_COMPARABLE,
}

/**
 * `media(first) − media(second)`, o null si alguno de los dos brazos está vacío.
 *
 * Con las medias y no con la suma total a propósito: los dos brazos pueden tener un número distinto de
 * sesiones medidas —una sesión excluida del análisis no entra en el informe— y una diferencia de sumas
 * mediría eso en vez de la condición.
 */
fun differenceOf(
    first: ArmSeries,
    second: ArmSeries,
): Double? {
    val firstMean = first.mean
    val secondMean = second.mean
    return if (firstMean == null || secondMean == null) null else firstMean - secondMean
}

/**
 * La **dispersión propia entre sesiones** de docs/08 §3.2: la desviación típica de muestra **agrupada
 * dentro de cada brazo** (*pooled within-arm SD*) de la medida, sobre las sesiones que entran en el
 * informe.
 *
 * ```
 * SD = sqrt( ( suma (x_i - media_1)^2 + suma (y_j - media_2)^2 ) / (n_1 + n_2 - 2) )
 * ```
 *
 * 🟦 **Es una elección de esta app** (docs/01 §2.15), no una definición de la literatura: docs/08 §3.2
 * escribe «dispersión entre sesiones: ±34» y ningún documento dice de qué serie. Se elige la de dentro
 * de cada condición porque es contra lo que tiene sentido comparar una diferencia **entre**
 * condiciones: es la variación normal del lector leyendo lo mismo de la misma manera. La desviación de
 * las 24 juntas incluiría el efecto que se busca y taparía justo lo que se mide.
 *
 * De muestra y no de población —divide por `n_1 + n_2 - 2`, una media estimada por brazo—: con 12
 * sesiones por condición, dividir por el número de sesiones subestimaría la variación del lector
 * precisamente cuando hay pocas.
 *
 * **Null, y no cero, con menos de dos valores en algún brazo.** Un brazo con un solo valor no dice
 * nada sobre la variación de dentro de esa condición, y la fórmula agrupada con `n_1 = 1` devolvería
 * exactamente la desviación del **otro** brazo: presentaría la dispersión de una condición como si
 * fuera la de las dos. El informe dice entonces que no se puede comparar, que es lo que pasa.
 *
 * **Qué la haría falsa**: que la variación del lector dentro de una condición dependiera de la
 * condición —dos brazos con dispersiones muy distintas—, y entonces agruparlas describiría mal las
 * dos. Eso se ve en los datos de este lector en cuanto haya un experimento completo, y mirarlo no
 * pierde nada: los valores de cada brazo se guardan enteros.
 */
fun pooledWithinArmSd(
    first: ArmSeries,
    second: ArmSeries,
): Double? {
    val enough = first.values.size >= MINIMUM_VALUES_PER_ARM && second.values.size >= MINIMUM_VALUES_PER_ARM
    return if (!enough) {
        null
    } else {
        val squares = sumOfSquaredDeviations(first.values) + sumOfSquaredDeviations(second.values)
        // Una media estimada por brazo: los grados de libertad son las sesiones menos los dos brazos.
        val degreesOfFreedom = first.values.size + second.values.size - 2
        sqrt(squares / degreesOfFreedom)
    }
}

/**
 * Si la diferencia llega a la dispersión propia: `|difference| >= dispersion`. Null si falta alguno de
 * los dos.
 *
 * Es la frase del informe de docs/08 §3.2 —«la diferencia observada es mucho menor que la variación
 * normal entre tus sesiones, estos datos no distinguen las dos condiciones»— y **no** el veredicto de
 * la predicción, que es otra cosa y se calcula aparte. El KDoc de [ExperimentComparison.distinguishes]
 * dice qué afirma y qué no.
 */
fun distinguishes(
    difference: Double?,
    dispersion: Double?,
): Boolean? = if (difference == null || dispersion == null) null else abs(difference) >= dispersion

/** Menos de esto en un brazo no describe ninguna variación: ver [pooledWithinArmSd]. */
private const val MINIMUM_VALUES_PER_ARM = 2

/**
 * El veredicto, con la incoherencia mirada **antes** que la falta de datos: el KDoc de
 * [CannotSayReason] dice por qué ese orden y no el otro.
 *
 * Las dos reglas del contrato de la fase, tal cual: con [PredictionDirection.FAVORS_ARM] se cumple si
 * la diferencia orientada al brazo favorecido llega al mínimo —y si va en contra **falla**, que no es
 * lo mismo que no poderse decir—; con [PredictionDirection.NO_DIFFERENCE] se cumple si `|diferencia|`
 * se queda **por debajo** del mínimo, así que con el mínimo justo falla. Los dos bordes están escritos
 * en el `>=` y en el `<`, y cada uno tiene su test con el valor exacto.
 */
private fun verdictOf(
    prediction: PredictedOutcome,
    first: ArmSeries,
    second: ArmSeries,
    difference: Double?,
): PredictionVerdict {
    val favoredSign = favoredSignOf(prediction, first, second)
    val comparable = prediction.coherentWith(listOf(first.arm, second.arm)) &&
        (prediction.direction != PredictionDirection.FAVORS_ARM || favoredSign != null)
    return when {
        !comparable -> PredictionVerdict.CannotSay(CannotSayReason.PREDICTION_NOT_COMPARABLE)
        difference == null -> PredictionVerdict.CannotSay(CannotSayReason.ARM_WITHOUT_DATA)
        else -> when (prediction.direction) {
            PredictionDirection.NO_DIFFERENCE -> holdsIf(abs(difference) < prediction.minimumDifference)
            PredictionDirection.FAVORS_ARM ->
                holdsIf(checkNotNull(favoredSign) * difference >= prediction.minimumDifference)
        }
    }
}

/**
 * Con qué signo hay que leer `media(first) − media(second)` para que sea la diferencia **a favor** del
 * brazo que la predicción favorece: `+1` si es [first], `-1` si es [second].
 *
 * Null cuando la predicción no nombra exactamente uno de los dos, y ahí entra un caso que
 * [PredictedOutcome.coherentWith] no ve: solo pregunta si el brazo favorecido **está entre** los
 * brazos, así que una fila con los dos brazos iguales —que de un preregistro no sale, pero de un
 * volcado restaurado sí puede— pasa su comprobación y aquí no, porque entonces no hay ninguna
 * diferencia «a favor» que mirar.
 */
private fun favoredSignOf(
    prediction: PredictedOutcome,
    first: ArmSeries,
    second: ArmSeries,
): Double? {
    val favored = prediction.favoredArm
    return when {
        favored == null -> null
        favored == first.arm && favored != second.arm -> 1.0
        favored == second.arm && favored != first.arm -> -1.0
        else -> null
    }
}

/** El veredicto de una predicción que se pudo comprobar: se cumple o no se cumple. */
private fun holdsIf(held: Boolean): PredictionVerdict = if (held) PredictionVerdict.Holds else PredictionVerdict.Fails

/** La suma de los cuadrados de las desviaciones a la media. Solo se llama con al menos dos valores. */
private fun sumOfSquaredDeviations(values: List<Double>): Double {
    val mean = values.sum() / values.size
    return values.sumOf { (it - mean) * (it - mean) }
}
