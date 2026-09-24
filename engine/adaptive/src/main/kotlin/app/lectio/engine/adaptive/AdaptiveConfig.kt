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

/** Desde dónde se reajusta la curva cuando [ChangeDetection] ve un cambio en la ventana. */
enum class ChangePrior {
    /**
     * El ajuste de las observaciones de **antes** del cambio, desde el prior del bucket: los datos
     * viejos dejan de contar uno a uno, pero lo que decían se queda como punto de partida. La nueva
     * curva se busca cerca de la vieja, con la penalización de siempre ([AdaptiveConfig.priorWeight]
     * y [AdaptiveConfig.priorScale]) alrededor de ella.
     */
    PRE_CHANGE_FIT,

    /**
     * El prior del bucket ([AdaptiveState.prior]), el de la configuración o el de la línea base:
     * olvida los datos viejos y también lo que decían.
     */
    BUCKET_PRIOR,
}

/**
 * 🟦 Detector de cambio en el ajuste, para el criterio (c) de docs/04 §6.5. **No guarda estado**:
 * se deriva de la ventana de observaciones en cada actualización, así que un bucket se reconstruye
 * rehaciendo su historial igual que sin él. Lo usa [ChangeDetector]; la regla, entera, está allí.
 *
 * En corto: cada observación de la ventana se compara con la curva ajustada con todas ellas, en
 * desviaciones típicas del ruido de sus ítems; un CUSUM hacia arriba y otro hacia abajo, sumados
 * desde la observación más reciente hacia atrás, dicen si lo último se aparta de la curva en una
 * dirección más de lo que el ruido explica. Si alguno pasa de [threshold], la curva se reajusta
 * solo con las observaciones posteriores al punto de cambio —[minObservations] como poco— y desde
 * el prior que diga [prior].
 *
 * @property threshold el umbral *h* del CUSUM, en desviaciones típicas acumuladas. Alto, pocas
 *   falsas alarmas y una detección lenta; bajo, lo contrario. Una falsa alarma no es gratis: el
 *   reajuste sobre pocas observaciones mueve la estimación, y eso es justo lo que el criterio (b)
 *   de §6.5 mide.
 * @property minObservations *m*: el reajuste tras un cambio usa al menos estas observaciones,
 *   aunque el punto de cambio estimado deje menos detrás: con una o dos, seis ítems cada una, la
 *   curva no se sostiene sola.
 * @property reference el valor de referencia *κ* del CUSUM: lo que cada observación tiene que
 *   apartarse de la curva, en desviaciones típicas, para sumar hacia la alarma. La regla habitual es
 *   la mitad del desplazamiento que se quiere detectar; el escalón del +15 % de (c), leído en la
 *   sostenible del lector estrecho, desplaza cada sesión unas 0,5 desviaciones típicas
 *   (0,80 → 0,90 corregido, con una desviación de 0,19 para seis ítems), y de ahí el 0,25.
 * @property prior desde dónde se reajusta tras el cambio: [ChangePrior].
 * @property priorWeight el peso del prior en ese reajuste; `null`, el de [AdaptiveConfig.priorWeight].
 *   No estaba en la propuesta de partida: en la primera pasada de la rejilla 2c, con el de la
 *   configuración (3), cada alarma movía la estimación de golpe —con *h* = 5, el salto máximo de (b)
 *   fue del 28,9 % en el lector estrecho, del 55,8 % en el ancho y de más del 1.000 % en el de techo
 *   bajo—. Con 30 el reajuste se queda más cerca del ajuste de antes y el salto se contiene, pero el
 *   detector deja de mover (c).
 */
data class ChangeDetection(
    val threshold: Double,
    val minObservations: Int = DEFAULT_MIN_OBSERVATIONS,
    val reference: Double = DEFAULT_REFERENCE,
    val prior: ChangePrior = ChangePrior.PRE_CHANGE_FIT,
    val priorWeight: Double? = null,
) {
    init {
        require(threshold.isFinite() && threshold > 0.0) { "el umbral del CUSUM tiene que ser positivo: $threshold" }
        require(priorWeight == null || (priorWeight.isFinite() && priorWeight >= 0.0)) {
            "el peso del prior del reajuste no puede ser negativo: $priorWeight"
        }
        require(minObservations >= 1) { "el reajuste tras un cambio necesita una observación: $minObservations" }
        require(reference.isFinite() && reference >= 0.0) { "la referencia del CUSUM no es negativa: $reference" }
    }

    companion object {
        /** La mitad del desplazamiento por sesión del escalón de (c) en el lector estrecho; el porqué, arriba. */
        const val DEFAULT_REFERENCE = 0.25

        /**
         * El menor *m* de la rejilla 2c: con 10 no se cumple ningún par más (KDoc de
         * [AdaptiveConfig.changeDetection]), y menos observaciones obligadas dejan que el reajuste
         * crea antes lo posterior al cambio.
         */
        const val DEFAULT_MIN_OBSERVATIONS = 5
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
     * `:tools:simulator` del 21-09-2026 (entonces `GridSearch` era ventana ∈ {20, 40} × vida media
     * ∈ {ninguna, 6, 8, 12, 16, 24}, tres lectores × diez semillas; hoy `--rejilla` recorre la de
     * [exploreOnHighStreak], y cada punto de aquella se repite con `--ventana N --vida-media M`)
     * no lo confirmó: con vida media de 6 a 24 el retraso ante un escalón del +15 % de la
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
     * recupera w50 dentro del 8 % con 25 bloques de seis ítems repartidos entre w50 − 3s y
     * w50 + 1,5s, sin plazo ni lazo (`PsychometricFitTest`), con la misma tolerancia del 8 % del
     * criterio (a) de §6.5; el criterio (a) en lazo cerrado lo mide `SimulatorAcceptanceTest`, y hoy
     * solo se cumple en el lector estrecho (docs/04 §6.5). Con escalas de 100 en w50 y 50 en s el
     * prior pesaba demasiado y un lector con el codo en 590 se quedaba en 540 tras cuarenta bloques.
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
     * ese orden, y no explora con el objetivo inalcanzable ni tras un sondeo. No sale de docs/04:
     * §6.3 deja las reglas, con la curva activa, como comprobación de cordura, y esto vuelve a poner
     * su subida encima de la curva. Es un añadido de la app.
     *
     * Existe por el criterio (c) de §6.5. El lazo lee a la sostenible estimada, y cuando el techo
     * verdadero sube esa velocidad cae en la meseta de la curva nueva, donde seis ítems por sesión
     * dicen «casi todo bien» y nada sobre dónde está ahora el cruce: el ajuste solo puede
     * moverse si alguien lee más deprisa. La racha alta es justo la señal de que se está leyendo
     * por debajo del cruce.
     *
     * **Se queda apagada (21-09-2026)**, y [probeOnHighStreak] también: lo eligió la rejilla de
     * `:tools:simulator` (`GridSearch`, `./gradlew simulate -Popts="--rejilla"`): ventana 40 × vida
     * media {ninguna, 16} × explora {no, sí} × sondea racha {no, sí}, tres lectores, con las diez
     * semillas del test y otra pasada con treinta, por la regla de siempre —pares lector × criterio
     * que se cumplen y, a igualdad, la holgura mínima de los que se cumplen—. Resumida, con el peor
     * lector de cada columna: (a) error · sesión de convergencia al 90 % / (b) salto máximo /
     * (c) retraso al 90 % / pares, diez semillas y entre paréntesis treinta:
     * - ninguna · no · no: 27,6 % · 99 / 18,1 % / 77 / **3/9**, holgura 0,30 (20,0 % · 79 / 18,1 % /
     *   83 / 3/9, holgura 0,22): la elegida, que es el motor de antes.
     * - ninguna · no · sí: 28,7 % · 101 / 16,7 % / 73 / 3/9, holgura 0,21 (21,0 % · 84 / 16,7 % /
     *   82 / 3/9, 0,12).
     * - ninguna · sí · no: 27,6 % · 99 / 17,9 % / 72 / 2/9 (20,0 % · 81 / 17,9 % / 82 / 2/9): explorar
     *   sube el salto de (b) en el estrecho del 4,7 % al 10,2 %, y ese par deja de cumplirse.
     * - ninguna · sí · sí: idéntica a «no · sí» en las dos pasadas, porque el sondeo de la sesión
     *   siguiente devuelve el objetivo a la sostenible ([AdjustmentReason.PROBE_RESULT]) y borra la
     *   exploración antes de que nadie lea a esa velocidad.
     * - 16 · no · no: 21,5 % · 85 / 17,9 % / 118 / 3/9 (21,5 % · 63 / 17,9 % / 112 / 3/9);
     *   16 · no · sí y 16 · sí · sí: 17,5 % · 91 / 16,3 % / 93 / 3/9 (20,9 % · 74 / 18,0 % / 90 /
     *   **1/9**); 16 · sí · no: 21,5 % · 91 / 17,9 % / 118 / 3/9 (21,5 % · 63 / 17,9 % / 112 / 3/9).
     *
     * (c) por lector, al 90 % y con diez semillas: sin nada 38 / 77 / 72; sondeo 44 / 71 / 73;
     * exploración 44 / 50 / 72. Ninguna combinación baja de 33 en ningún lector, y el porqué está en
     * el CSV (`--csv`): con el disparador de §6.3 —tres 6/6 seguidos— la exploración dispara una
     * vez cada 30–40 sesiones tras el escalón, porque a la sostenible vieja el 6/6 sale con 0,63 y
     * un 5/6 corta la racha; la sesión explorada lee una vez al +5 % y la siguiente vuelve a la
     * estimación (CURVE) o al sondeo (PROBE_RESULT); y aunque se dispare cada sesión ≥ 5/6
     * (`--sesiones-racha 1 --umbral-subida 0.83`, dos ajustes del usuario) el retraso al 90 % se
     * queda en 35 / 36 / 41.
     *
     * 🟦 Por qué, como hipótesis y no como conclusión: la memoria del ajuste, que promedia 40
     * observaciones con pesos iguales y tarda ~40 sesiones en olvidar las de antes del escalón. Lo
     * medido no la confirma: con el mismo disparador y vida media 16 el retraso da 37 / 38 / 121,
     * peor en el techo bajo. Pero la vida media arrastra el confundido de [recencyHalfLife]: el
     * prior pesa fijo, y con unas 19 observaciones efectivas de 40 pesa el doble en relación. La
     * prueba sin él, con el mismo disparador y [priorWeight] a 1,5 para que pese lo mismo en
     * relación (21-09-2026, diez semillas): ventana 20, 15 / 23 / 44, a costa de (b), que sube a
     * 15,5 / 16,9 / 31,1 % y no se cumple en ningún lector; vida media 16, 34 / 37 / 72. Cortar la
     * ventana recorta el retraso y ponderarla no, y ninguna de las dos se acerca a las 6 sesiones:
     * explorar no da lo que (c) pide, olvidar lo da solo en parte y a cambio de (b), y qué hacer con
     * eso espera una decisión. El encargo 2c la puso a prueba olvidando con motivo, con un detector
     * de cambio ([changeDetection]), y con este diseño de lecturas la descarta como causa principal:
     * lo que frena la detección es lo poco que informan las lecturas a la sostenible, no la memoria
     * del ajuste. Hasta dónde llega esa cifra, y que no es un límite de (c), lo dice [changeDetection].
     */
    val exploreOnHighStreak: Boolean = false,
    /**
     * 🟦 Sondeo por racha: con el mismo disparador que [exploreOnHighStreak], la sesión siguiente es
     * de sondeo al [probeFactor] de la sostenible estimada —al paso y sin pasar de `maxWpm`, como
     * el sondeo por meseta— aunque no haya meseta, y la racha se consume. El contador
     * `sessionsSinceProbe` se pone a cero cuando esa sesión de sondeo entra, igual que con el de
     * meseta (docs/10 §89b), así que la cadencia de uno de cada cinco cuenta desde él. El sondeo por
     * meseta no cambia. Tampoco sale de docs/04, cuyo §6.5 solo sondea con meseta. Un sondeo lee
     * donde la curva es más empinada que en la meseta, y es la lectura que más informa sobre el
     * cruce (`TrueCurve.crossingStandardError` en el simulador).
     * **Se queda apagado**: la rejilla de [exploreOnHighStreak] (21-09-2026) lo deja con los mismos
     * 3/9 pares que sin él y menos holgura (0,21 frente a 0,30; con treinta semillas 0,12 frente a
     * 0,22), y con vida media 16 y treinta semillas cae a 1/9. El sondeo vive solo en el ajuste
     * ([Adjustment.probeNext]), no en el estado, y `:domain` hoy solo honra un sondeo si
     * [AdaptiveState.probeDue] también lo dice, que es el de meseta: encenderlo pide ese cambio.
     */
    val probeOnHighStreak: Boolean = false,
    /**
     * 🟦 El detector de cambio en el ajuste ([ChangeDetection], [ChangeDetector]): si lo reciente ya
     * no casa con la curva, el ajuste deja de creer lo antiguo. `null` es el motor de siempre, bit a
     * bit (la huella de `ClosedLoopTest` lo vigila). No sale de docs/04, cuyo §6.2 ajusta sobre las
     * últimas *K* a peso igual: es un añadido de la app para el criterio (c) de §6.5, y la hipótesis
     * que pone a prueba es la de [exploreOnHighStreak], que la memoria del ajuste es lo que retrasa
     * el seguimiento.
     *
     * **Se queda apagado (21-09-2026)**: lo eligió la rejilla de `:tools:simulator` (`GridSearch`,
     * `./gradlew simulate -Popts="--rejilla"`, encargo 2c: *h* ∈ {3, 5, 8} × *m* ∈ {5, 10} × prior
     * del reajuste ∈ {el ajuste de antes del cambio, el del bucket} × peso de ese prior ∈ {el de
     * [priorWeight], 30}, sobre el motor por defecto, tres lectores, diez semillas y otra pasada con
     * treinta) por la regla de siempre. Ningún detector cumple más pares que el motor sin él —3/9,
     * holgura 0,30; con treinta semillas, 0,22—, y los únicos que empatan, *h* = 8 con peso 30 y
     * cualquiera de los dos priores, lo hacen porque casi no disparan: 0,6 falsas alarmas por 100
     * sesiones estables y el escalón sin detectar en el 90 % de las realizaciones. El empate lo gana
     * el primero de la rejilla, que es el de siempre. Resumida, con el peor lector de cada columna:
     * (b) salto máximo / (c) retraso al 90 % / arranques de falsa alarma por 100 sesiones estables
     * en la peor realización / primera alarma hacia arriba tras el escalón, al 90 % / pares; diez
     * semillas y, entre paréntesis, treinta:
     * - sin detector: 18,1 % / 77 / – / – / **3/9** (18,1 % / 83 / 3/9).
     * - *h* = 3, prior de antes del cambio: 300 % / 125–130 / 8,0 / 93–94 / 1/9 (300 % / 76–98 / 9,1
     *   / 93–100 / 1/9); con peso 30, 25,9 % / 124 / 8,5–10,2 / 78 / 1–2/9 (39–40 % / 101–120 / 1/9).
     * - *h* = 5: 1.143 % / 75–83 / 2,8 / nunca / 1/9 (1.143 % / 67–71 / 3,4 / nunca / 1/9); con peso
     *   30, 18,1–19,5 % / 80–85 / 2,3 / nunca / 2/9 (31–32 % / 83 / 2,8 / nunca / 1–2/9).
     * - *h* = 8: 27,6 % / 79 / 1,1 / nunca / 1/9 (igual con treinta, y 83 de (c)); con peso 30,
     *   18,1 % / 77 / 0,6 / nunca / 3/9 (18,1 % / 83 / 3/9): el motor sin detector.
     * - prior del bucket, en el mismo orden: 500 % / 78–124 / 8,5–9,7 / 72–78 / 1/9; 867 % / 72 /
     *   1,7–2,8 / nunca / 1/9; 32,4 % / 79 / 0,6 / nunca / 1/9; con peso 30, 66–67 % / 125–135 / 8,0 /
     *   94 / 1/9; 65 % / 86 / 1,7–2,3 / nunca / 1/9; y *h* = 8, el mismo empate a 3/9.
     *
     * La columna de la primera alarma cuenta también las falsas (`ChangeAlarms.detectionDelay`), y
     * en el ancho y el de techo bajo es sobre todo eso: en sus realizaciones **sin** escalón, desde
     * la misma sesión, salta una alarma hacia arriba en el mismo plazo en el 70–100 % de ellas con
     * diez semillas y en el 77–93 % con treinta, según el detector con *h* = 3. Solo el estrecho ve
     * el escalón: 11–18 sesiones al 90 %, frente a un 10–40 % de realizaciones estables con alarma
     * en ese plazo (9–18 y 13–30 % con treinta).
     *
     * Lo mejor que el detector consigue en (c) es el lector estrecho con *h* = 3, *m* = 5 y el prior
     * de antes del cambio: 12 sesiones de retraso al 90 % (15 con treinta semillas), 6/10 por debajo
     * de 6, frente a 38; en el ancho, 62 frente a 77, y en el de techo bajo 51 (*h* = 5, peso 30)
     * frente a 72. Siempre rompiendo (b) en algún lector: cada alarma, verdadera o falsa, reajusta la
     * curva sobre pocas observaciones. En el estable no todas son ruido —con *h* = 8, la semilla 1 del
     * estrecho lleva de la sesión 105 a la 120 la estimación un 12–20 % por debajo de la verdad, y el
     * detector lo ve—, pero la corrección llega de golpe, un 24 % en una sesión, y (b) mide eso.
     *
     * Por qué no llega, en dos cifras. La primera es del estadístico: el residuo se mide contra la
     * curva ajustada **con** las observaciones nuevas, que las absorbe; sin ruido, un escalón del
     * +15 % en el lector estrecho se detecta en la sesión 15 con *h* = 3 —contra la curva de antes
     * serían 9— y con *h* = 5 u 8 no se detecta nunca, mientras que uno del −15 % se ve en la 3, la 5
     * y la 9 (`ChangeDetectorTest`): subir deja la lectura en la meseta de la curva nueva, y bajar la
     * pone en su parte empinada. La segunda no depende del estadístico sino de dónde lee el lazo:
     * leyendo a la sostenible, seis ítems separan la curva de antes del escalón de la de después con
     * 0,161 nats de información por sesión en el lector estrecho, 0,031 en el ancho y 0,008 en el de
     * techo bajo (la divergencia de Kullback-Leibler entre las dos binomiales), y un sondeo al 115 %
     * con 1,00 / 0,055 / 0,025. Con **este** diseño de lecturas —cuatro sesiones a la sostenible y un
     * sondeo al 115 %, que además solo sale con meseta, así que uno de cada cinco es lo más que hay—,
     * la aproximación asintótica de Lorden para el retraso de **detección**, `(1 + o(1)) · ln(sesiones
     * entre falsas alarmas) / información por sesión` cuando ese intervalo crece, da con una falsa
     * alarma cada 100 sesiones unas 14 sesiones en el estrecho, 129 en el ancho y 396 en el de techo
     * bajo; y detectar en 5 admitiría una falsa alarma cada 5 sesiones en el estrecho y cada 1,1–1,2
     * en los otros dos.
     *
     * Hasta dónde llegan esas cifras, en tres límites. Son una aproximación para intervalos largos
     * entre falsas alarmas, no un mínimo exacto con 100. Valen para esta forma de leer y no para
     * cualquier detector: leyendo siempre al 115 %, la misma cuenta da 4,6 sesiones en el estrecho
     * —o detectar en 5 con una falsa alarma cada 150—, 84 en el ancho y 186 en el de techo bajo, a
     * costa de leer por debajo del objetivo, a un 58 % bruto en el estrecho frente al 85 %. Y acotan
     * la detección, no (c): (c) mide cuándo la estimación entra en la banda del ±8 % y se queda, y una
     * estimación que ya iba sesgada hacia arriba puede quedar dentro sin haber detectado nada —sin
     * detector, el techo bajo tiene semillas con retraso 0, 0 y 3, donde la cuenta da 396—.
     *
     * 🟦 Con esos límites, y con este diseño de lecturas, la hipótesis de la memoria queda descartada
     * como causa principal del retraso: no es que el ajuste tarde en olvidar —el detector olvida y no
     * llega—, es que lo que el lazo lee a la sostenible casi no distingue un techo del otro. En el
     * estrecho el límite lo pone la forma de leer y no el criterio. El 23-09-2026 se decidió (docs/10
     * §159) que el algoritmo entre con los tres pares que cumple y que los criterios no se reescriban
     * para que pasen; las salidas que docs/04 §6.5 deja abiertas, sin decidir, son cambiar el diseño
     * de lecturas —leer más a menudo por encima de la sostenible, con lo que cuesta en comprensión— o
     * el de preguntas —más ítems por sesión—.
     */
    val changeDetection: ChangeDetection? = null,
    /** Un sondeo lee al 115 % de la velocidad sostenible (§6.5). */
    val probeFactor: Double = 1.15,
    /** docs/10 §89b: con meseta, una sesión de cada cinco es de sondeo. */
    val probeEvery: Int = 5,
    /**
     * Si el bucket admite sondeos (§6.5). Un sondeo es un ritmo impuesto por encima de la sostenible,
     * y en la página libre —el modo 1 sin marcapasos, la familia `FREE_PAGE`— nadie impone ritmo: el
     * lector abre la sesión sin sugerencia y con el papel corriente (G137), así que un sondeo
     * anunciado no llegaría nunca, y el resumen lo prometería en cada sesión con meseta. Apagado,
     * [Adjustment.probeNext] es siempre falso, ni el contador ni la racha lo programan, y la meseta
     * no aconseja sondear; `sessionsSinceProbe` sigue contando, que es lo que es. `:domain` lo apaga
     * para esa familia (`adaptiveConfigOf`). Encendido por defecto, que es el motor de siempre: la
     * huella de `ClosedLoopTest` no se mueve.
     */
    val probesAllowed: Boolean = true,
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
        require(changeDetection == null || changeDetection.minObservations <= window) {
            "el reajuste tras un cambio no puede pedir más observaciones (${changeDetection?.minObservations}) " +
                "que la ventana ($window)"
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
