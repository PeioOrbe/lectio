package app.lectio.engine.rsvp

/** Los dos modos de temporización, comparables por diseño (docs/04 §2.2, docs/10 §31a+b). */
sealed interface TimingMode {
    /** Todas las palabras casi igual. Sirve de condición de control. */
    data object Constant : TimingMode

    /** Duración modulada por longitud, puntuación y posición. */
    data class Natural(val params: NaturalParams) : TimingMode
}

/**
 * Parámetros de la temporización (docs/04 §2.2). Todos viajan congelados en
 * `SessionConfigSnapshot` (docs/03 §2.3): cambiar uno hoy no reescribe la historia.
 *
 * [minMs] y [maxFactor] también acotan el modo constante.
 */
data class NaturalParams(
    /** Peso del término de longitud. */
    val lengthWeight: Double = 0.35,
    /** Longitud media de palabra en español ≈ 4,8–5,2. */
    val referenceChars: Double = 5.0,
    val syllableWeight: Double = 0.15,
    val commaExtraMs: Int = 30,
    val semicolonExtraMs: Int = 60,
    /** Pausa tras un final de frase. Es un ítem propio con punto de fijación (docs/10 §37c, hueco G2). */
    val periodExtraMs: Int = 100,
    /** Pausa tras un final de párrafo, con su raya de aviso (docs/10 §36b, hueco G2). */
    val paragraphExtraMs: Int = 200,
    /** Fuera de las 5.000 más frecuentes. */
    val rareWordExtraMs: Int = 25,
    /**
     * Extra para las cifras (docs/10 §46d). La especificación no dio valor: 50 ms es una conjetura
     * aprobada el 18-09-2026, a revisar con datos. Una cifra de cuatro dígitos cuesta más de leer
     * que una palabra de cuatro letras.
     */
    val numberExtraMs: Int = 50,
    val sentenceInitialFactor: Double = 1.05,
    /** Suelo absoluto: por debajo, un fotograma a 60 Hz ya no alcanza (docs/10 §33b). */
    val minMs: Int = 60,
    /** Tope RELATIVO: ninguna palabra dura más de 3 × la duración base. */
    val maxFactor: Double = 3.0,
)
