package app.lectio.engine.adaptive

/**
 * Los tres parámetros de la curva psicométrica de docs/04 §6.2: `C(w) = A / (1 + exp((w − w50) / s))`.
 *
 * Sirve tanto para un ajuste como para el prior desde el que se ajusta, y para las **escalas** del
 * prior, que son la misma terna leída como «cuánto vale alejarse una unidad» de cada parámetro.
 */
data class CurveParams(
    /** Asíntota: la mejor comprensión que alcanza este lector en este género, aunque lea lentísimo. */
    val asymptote: Double,
    /** WPM en el que la comprensión cae a `A/2`. */
    val w50: Double,
    /** Anchura de la transición: pequeña, una velocidad límite muy definida. */
    val slope: Double,
) {
    init {
        require(asymptote.isFinite() && w50.isFinite() && slope.isFinite()) {
            "los parámetros de la curva tienen que ser números: $this"
        }
        require(slope > 0.0) { "la anchura de la transición tiene que ser positiva: $slope" }
    }
}

/**
 * La escalera ponderada de docs/04 §6.1 (Kaernbach, 1991).
 *
 * @property stepWpm cuánto sube un bloque perfecto. Es el paso de partida: se va reduciendo con las
 *   reversiones.
 * @property minStep el paso no baja de aquí, para que la escalera siga moviéndose.
 * @property decay por cuánto se multiplica el paso cada dos reversiones.
 */
data class StaircaseConfig(
    val stepWpm: Double = 25.0,
    val minStep: Double = 5.0,
    val decay: Double = 0.7,
) {
    init {
        require(stepWpm > 0.0 && minStep > 0.0) { "los pasos tienen que ser positivos: $stepWpm, $minStep" }
        require(minStep <= stepWpm) { "el paso mínimo ($minStep) no puede superar al de partida ($stepWpm)" }
        require(decay > 0.0 && decay <= 1.0) { "la reducción del paso tiene que estar en (0, 1]: $decay" }
    }
}

/**
 * Los parámetros del controlador adaptativo (docs/04 §6), en una sola `data class` como piden las
 * reglas de los motores. **Los umbrales de comprensión no están aquí**: el objetivo, los umbrales
 * de subir y bajar, los porcentajes y `sessionsBeforeIncrease` se leen del `SessionConfigSnapshot`
 * de la sesión que acaba de terminar (§6.3), y con ellos `wpmStep` y `maxWpm`. Así cada ajuste se
 * puede reproducir con la configuración que lo produjo, no con la de hoy.
 *
 * Los valores marcados 🟦 son conjeturas de la app (docs/01): no salen de ningún dato.
 */
data class AdaptiveConfig(
    /** docs/10 §87b: la curva gobierna a partir de aquí; antes, las reglas de §6.3. */
    val minObservationsForCurve: Int = 8,
    /** docs/10 §88b: tope de variación entre sesiones consecutivas, en las dos direcciones. */
    val maxStepFraction: Double = 0.15,
    /** Las últimas *K* observaciones sobre las que se reajusta la curva (§6.2). */
    val window: Int = 40,
    /**
     * 🟦 Vida media del peso de una observación dentro de la ventana, en observaciones contadas
     * desde la más reciente: el peso de cada una se multiplica por `0,5^(edad / vida media)`, así
     * que la última pesa entera, la que está a una vida media pesa la mitad y la ventana deja de
     * ser un promedio uniforme de las últimas *K*. `null` son pesos iguales, que es el ajuste de
     * docs/04 §6.2 tal cual (el golden de `PsychometricFitTest` se mide así).
     *
     * Existe por el criterio (c) de §6.5: con pesos iguales sobre 40 observaciones el centro de
     * masa de la ventana está unas 20 sesiones atrás, y la hipótesis era que olvidar antes
     * seguiría antes un techo que se mueve. **Se queda en `null`** porque la rejilla de
     * `:tools:simulator` (`GridSearch`: ventana ∈ {20, 40} × vida media ∈ {ninguna, 6, 8, 12, 16,
     * 24}, tres lectores × diez semillas; `./gradlew simulate -Popts="--rejilla"` la reproduce
     * entera) no lo confirmó: con vida media de 6 a 24 el retraso ante un escalón del +15 % de la
     * sostenible se queda en 21–43 sesiones al 90 % de las realizaciones en el lector estrecho,
     * igual que sin ella (38), y el salto máximo entre sesiones de (b) sube del 4,7 % al 6–13 %.
     *
     * La rejilla se corrió con el peso del prior fijo en [priorWeight], y eso confunde dos cosas:
     * la penalización del prior no se escala con la suma de los pesos ([CurveSolver]), así que con
     * vida media 6 en una ventana de 40 —unas 9 observaciones efectivas de 40— el prior pesa
     * cuatro veces más en relación, y la rejilla compara «olvidar» y «más prior» a la vez.
     * Aligerar el prior a la vez sí recorta (c): con peso 1 y vida media 12 el retraso al 90 %
     * baja a 22 en el estrecho y a 39 en el ancho (peso 1 solo: 58 y 44; vida media 12 sola: 39 y
     * 60), a costa de (b), que sube al 9,3 % y al 12,7 % y deja de cumplirse en el ancho. Sigue
     * lejos de las 6 sesiones. El cuello de botella no es solo cuánto pesa cada observación sino
     * qué se observa: el lazo lee a la sostenible estimada, que tras el escalón cae en la meseta
     * de la curva nueva, donde seis ítems dicen poco sobre dónde está el cruce. Lo medido, con su
     * fecha, está en la cabecera de `SimulatorAcceptanceTest`; escalar la penalización por la suma
     * de los pesos cambiaría lo que [priorWeight] significa y espera una decisión.
     */
    val recencyHalfLife: Int? = null,
    /** Peso del prior en el ajuste: la penalización cuadrática de [PsychometricFit] va multiplicada por él. */
    val priorWeight: Double = 3.0,
    /** El prior de §6.2 sin línea base: (A = 0,92, w50 = 450, s = 90). */
    val prior: CurveParams = CurveParams(asymptote = 0.92, w50 = 450.0, slope = 90.0),
    /**
     * 🟦 Escalas del prior: la penalización es `priorWeight · Σ((θ − θ0) / escala)²`, así que una
     * escala es «alejarse esto del prior cuesta lo mismo que `priorWeight` unidades de residuo
     * ponderado». Leída como distribución previa, con el ruido de un ítem en escala corregida
     * (σ² ≈ 0,23 por unidad de peso) cada escala equivale a una desviación típica previa de
     * `escala · σ / √priorWeight ≈ 0,28 · escala`: **0,03 en A**, que es la banda 0,90–0,95 en la
     * que el documento sitúa la asíntota; **70 WPM en w50**, la incertidumbre razonable sobre
     * dónde está el codo de un lector del que solo se conoce la línea base; y **27 en s**, con la
     * que el ejemplo de §6.2 (s = 25) queda a poco más de dos desviaciones del prior (90).
     *
     * Las tres son conjeturas calibradas con lectores simulados, no medidas: con ellas la curva
     * recupera w50 dentro del 8 % con 25 bloques de seis ítems (`PsychometricFitTest`), que es el
     * criterio (a) de §6.5. Con escalas de 100 en w50 y 50 en s el prior pesaba demasiado y un
     * lector con el codo en 590 se quedaba en 540 tras cuarenta bloques.
     */
    val priorScale: CurveParams = CurveParams(asymptote = 0.1, w50 = 250.0, slope = 100.0),
    /**
     * 🟦 Varianza mínima por unidad de peso que se admite en la covarianza del ajuste. Un ítem se
     * acierta o se falla, así que con probabilidad de acierto entre 0,85 y 0,92 su varianza está
     * entre 0,07 y 0,13, y llevada a la escala corregida con k = 4 (× 16/9) entre 0,13 y 0,23. Por
     * debajo de eso, unos residuos pequeños son casualidad de pocos puntos, no precisión: sin este
     * suelo, las cinco sesiones sintéticas de §6.2 darían una velocidad sostenible «±2».
     */
    val unitNoiseVariance: Double = 0.15,
    /**
     * 🟦 Exploración por racha con la curva activa. Cuando la racha de sesiones con comprensión
     * **bruta** ≥ `comprehensionIncreaseThreshold` llega a `sessionsBeforeIncrease` —el disparador
     * de la subida de §6.3, leído del snapshot de la sesión—, la propuesta es el máximo de lo que
     * la curva dice y de `objetivo · (1 + increasePercent)`; si gana el suelo, el motivo es
     * [AdjustmentReason.CURVE_EXPLORE] y la racha se consume, como en una subida por regla. Sigue
     * bajo el tope entre sesiones ([maxStepFraction]), el de fatiga y `[minTargetWpm, maxWpm]`, en
     * ese orden, y no explora con el objetivo inalcanzable ni tras un sondeo.
     *
     * Existe por el criterio (c) de §6.5. El lazo lee a la sostenible estimada, y cuando el techo
     * verdadero sube esa velocidad cae en la meseta de la curva nueva, donde seis ítems por sesión
     * dicen «casi todo bien» y nada sobre dónde está ahora el cruce: el ajuste solo puede
     * moverse si alguien lee más deprisa. La racha alta es justo la señal de que se está leyendo
     * por debajo del cruce.
     */
    val exploreOnHighStreak: Boolean = false,
    /**
     * 🟦 Sondeo por racha: con el mismo disparador que [exploreOnHighStreak], la sesión siguiente es
     * de sondeo al [probeFactor] de la sostenible estimada —al paso y sin pasar de `maxWpm`, como
     * el sondeo por meseta— aunque no haya meseta, y la racha se consume. El contador
     * `sessionsSinceProbe` se pone a cero cuando esa sesión de sondeo entra, igual que con el de
     * meseta (docs/10 §89b), así que la cadencia de uno de cada cinco cuenta desde él. El sondeo por
     * meseta no cambia. Un sondeo lee donde la curva es más empinada que en la meseta, y es la
     * lectura que más informa sobre el cruce (`TrueCurve.crossingStandardError` en el simulador).
     */
    val probeOnHighStreak: Boolean = false,
    /** Un sondeo lee al 115 % de la velocidad sostenible (§6.5). */
    val probeFactor: Double = 1.15,
    /** docs/10 §89b: con meseta, una sesión de cada cinco es de sondeo. */
    val probeEvery: Int = 5,
    /** Sesiones del bucket sobre las que se busca la meseta (§6.5). */
    val plateauWindow: Int = 8,
    /**
     * 🟦 Tolerancia práctica de la meseta: si en toda la ventana la velocidad sostenible gana
     * menos de esta fracción de su nivel —`|pendiente| · (ventana − 1) ≤ tolerancia · media`—, es
     * meseta aunque la *t* de Student diga que la pendiente no es cero. La serie que entra sale de
     * reajustes sobre ventanas de 40 observaciones que se solapan en 39, así que sus puntos son
     * casi iguales entre sí y no independientes: sobre ella, la *t* declara tendencia con un
     * +0,1 % por sesión, y la meseta —el caso para el que existen sondeo, palanca y género— no se
     * detectaría nunca. Un 3 % en ocho sesiones queda muy por debajo del error del estimador
     * (±38 sobre 435 en docs/07 §7.4, un 9 %), que es lo que hace que no se distinga de plano.
     */
    val plateauSlopeTolerance: Double = 0.03,
    /** §6.4: fatiga visual o mental media ≥ 5 en las tres últimas → no subir. */
    val fatigueHoldAt: Int = 5,
    /** §6.4: ≥ 7 → frenar. */
    val fatigueBrakeAt: Int = 7,
    /** §6.4: frenar es bajar al 90 % de la velocidad actual. */
    val fatigueBrakeFactor: Double = 0.90,
    /**
     * docs/10 §137 y docs/04 §6.4: una sesión cuenta para la racha de fatiga si su fatiga visual
     * **supera** este valor (> 7, no ≥ 7). 🟦 Se mira la muestra de cada sesión, no la media de
     * tres: §6.4 dice «la fatiga visual media supera 7 en tres sesiones seguidas» y §137 «supera 7
     * tres sesiones seguidas»; con la media, (6, 8, 8) contaría racha y (8, 8, 6) la cortaría, y
     * «seguidas» pierde su sentido. Es distinto de [fatigueBrakeAt], que frena con la media ≥ 7.
     */
    val fatigueStreakAbove: Int = 7,
    /** docs/10 §137c: fatiga visual > [fatigueStreakAbove] tres sesiones seguidas → proponer acortar la sesión. */
    val fatigueShortenStreak: Int = 3,
    /**
     * 🟦 docs/10 §137d dice «escalando a d si continúa», sin cifra: seis es el doble de tres, dos
     * rachas enteras de acortar sin efecto antes de proponer dos días de descanso.
     */
    val fatigueRestStreak: Int = 6,
    /**
     * La *k* con la que se convierte el objetivo bruto a corregido (docs/10 §175a, docs/04 §7.1),
     * **solo para el estado de partida** ([AdaptiveState.initial] y [AdaptiveState.fromBaseline]),
     * donde todavía no hay sesión. En cada actualización la *k* es la que congeló la sesión
     * (`SessionConfigSnapshot.optionCount`): las observaciones se corrigieron con la de su sesión y
     * el objetivo tiene que convertirse con la misma, o el ajuste no se reproduce después (§6.3).
     */
    val optionCount: Int = 4,
    /**
     * Suelo del objetivo. El snapshot congela `maxWpm` pero no `minWpm`, que se aplica en vivo sin
     * cambiar de sesión (docs/07 §2.7, G22), así que el motor no puede leerlo de la sesión:
     * `:domain` construye el controlador con `AdaptiveConfig(minTargetWpm = prefs.minWpm)`, o un
     * mínimo bajado a 60 en Ajustes dejaría al adaptativo sin bajar de 100.
     */
    val minTargetWpm: Int = 100,
    val staircase: StaircaseConfig = StaircaseConfig(),
) {
    init {
        require(minObservationsForCurve >= 1) { "la curva necesita al menos una observación: $minObservationsForCurve" }
        require(maxStepFraction > 0.0 && maxStepFraction < 1.0) {
            "el tope tiene que estar en (0, 1): $maxStepFraction"
        }
        require(window >= minObservationsForCurve) {
            "la ventana ($window) no puede ser menor que lo que activa la curva ($minObservationsForCurve)"
        }
        require(recencyHalfLife == null || recencyHalfLife >= 1) {
            "la vida media se cuenta en observaciones, una como poco: $recencyHalfLife"
        }
        require(priorWeight >= 0.0) { "el peso del prior no puede ser negativo: $priorWeight" }
        require(priorScale.asymptote > 0.0 && priorScale.w50 > 0.0) { "las escalas del prior tienen que ser positivas" }
        require(unitNoiseVariance > 0.0) { "el suelo de ruido tiene que ser positivo: $unitNoiseVariance" }
        require(probeFactor > 1.0) { "un sondeo lee por encima del techo: $probeFactor" }
        require(probeEvery >= 1) { "un sondeo cada N sesiones, con N ≥ 1: $probeEvery" }
        require(plateauWindow >= MIN_PLATEAU_WINDOW) {
            "la regresión de la meseta necesita al menos $MIN_PLATEAU_WINDOW puntos: $plateauWindow"
        }
        require(plateauSlopeTolerance >= 0.0) { "la tolerancia de la meseta no es negativa: $plateauSlopeTolerance" }
        require(fatigueHoldAt <= fatigueBrakeAt) {
            "frenar ($fatigueBrakeAt) empieza donde acaba no subir ($fatigueHoldAt)"
        }
        require(fatigueStreakAbove in 0..MAX_FATIGUE) { "la fatiga va de 0 a 10: $fatigueStreakAbove" }
        require(fatigueBrakeFactor > 0.0 && fatigueBrakeFactor <= 1.0) {
            "el freno está en (0, 1]: $fatigueBrakeFactor"
        }
        require(fatigueShortenStreak in 1..fatigueRestStreak) {
            "acortar ($fatigueShortenStreak) va antes que descansar ($fatigueRestStreak)"
        }
        require(optionCount >= 2) { "hacen falta al menos dos opciones: $optionCount" }
        require(minTargetWpm >= 1) { "el suelo del objetivo tiene que ser positivo: $minTargetWpm" }
    }

    companion object {
        /** Con menos de tres puntos no hay grados de libertad para el error típico de la pendiente. */
        const val MIN_PLATEAU_WINDOW = 3

        /** El tope de las escalas de fatiga (docs/03 §2.6). */
        private const val MAX_FATIGUE = 10
    }
}
