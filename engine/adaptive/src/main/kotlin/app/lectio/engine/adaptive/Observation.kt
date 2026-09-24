package app.lectio.engine.adaptive

/**
 * Lo que una lectura con preguntas aporta a la curva psicométrica (docs/04 §6.2): a qué WPM se leyó
 * y qué comprensión dio. Desde la fase 6 es un paso de lectura con preguntas inmediatas, o los dos
 * del par juntos, que son una sola (docs/04 §6.6). Es la unidad de la capa meso; el estado no las
 * guarda, se le pasan las últimas *K* del bucket en cada actualización y la curva se reajusta desde el
 * prior.
 *
 * @property wpm el WPM del bloque **en el eje de su familia de modo** (docs/03 §6,
 *   `AdaptiveUpdateRecord.observedWpm`): el **nominal** donde la app impone el ritmo —palabra a
 *   palabra, grupos y página con marcapasos—, porque es la palanca que el controlador mueve y la
 *   velocidad sostenible que sale de la curva se convierte en el siguiente objetivo nominal; y el
 *   **real** en la página libre, donde nadie impone ritmo y el nominal es 0. Quién lo decide es el
 *   dominio, con el modo del paso (`SessionStepRecord.observedWpm`); el motor solo exige que sea
 *   positivo. Cambiar la regla cambiaría en silencio el significado de cada fila de `adaptive_update`
 *   ya guardada.
 * @property comprehensionCorrected la comprensión **corregida por azar** (docs/04 §7.1), que es la
 *   escala en la que trabaja la curva: el modelo tiende a 0 y la bruta tiende al nivel de azar
 *   (docs/10 §175a).
 * @property weight cuánto pesa la observación en el ajuste: los ítems que puntuaron. Un bloque de
 *   seis preguntas dice más que uno de tres, y la trampa no cuenta (docs/06 §3.1).
 * @property probe si el bloque fue un sondeo por encima del techo (§6.5). Entra en la curva como
 *   cualquier otra observación y **no toca las rachas** de §6.3.
 */
data class Observation(
    val wpm: Double,
    val comprehensionCorrected: Double,
    val weight: Double,
    val probe: Boolean = false,
) {
    init {
        require(wpm.isFinite() && wpm > 0.0) { "el WPM de una observación tiene que ser positivo: $wpm" }
        require(comprehensionCorrected in 0.0..1.0) { "la comprensión corregida está en 0..1: $comprehensionCorrected" }
        require(weight.isFinite() && weight > 0.0) { "una observación sin ítems no pesa nada: $weight" }
    }
}
