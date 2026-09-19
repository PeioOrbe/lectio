package app.lectio.engine.orp

/**
 * Configuración del ORP. Todo lo de aquí se congela en `SessionConfigSnapshot` (docs/03 §2.3);
 * los parámetros de la estrategia configurable y el par del A/B son del hueco G4 de la fase 1.
 */
data class OrpConfig(
    /** Desactivado al instalar: se ofrece como algo que probar, no como mejora (docs/10 §41b). */
    val enabled: Boolean = false,
    /** Proporcional con p = 0,35 por defecto (docs/10 §40c). */
    val strategyId: String = OrpStrategyId.PROPORTIONAL,
    val proportion: Double = Proportional.DEFAULT_PROPORTION,
    /** Estrategia configurable: letras que se suman al índice proporcional; puede ser negativo. */
    val customOffset: Int = 0,
    /** Estrategia configurable: índice máximo del ancla. */
    val customMaxIndex: Int = Proportional.DEFAULT_MAX_INDEX,
    /** A/B: las dos estrategias que alternan. Por defecto, la predeterminada contra el control. */
    val abStrategyA: String = OrpStrategyId.PROPORTIONAL,
    val abStrategyB: String = OrpStrategyId.GEOMETRIC,
    /** A/B: semilla de la alternancia; se guarda con la sesión (docs/03 §2.3, `orpAbSeed`). */
    val abSeed: Long = 0L,
) {
    init {
        // también rechaza NaN: un ajuste corrupto tiene que fallar al crearse, no a mitad de un bloque
        require(proportion in 0.0..1.0) { "proporción ORP fuera de [0, 1]: $proportion" }
        require(customMaxIndex >= 0) { "tope ORP negativo: $customMaxIndex" }
    }
}
