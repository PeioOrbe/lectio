package app.lectio.core.model

/**
 * Los ajustes del usuario (docs/03 §3), en Kotlin puro. `:core:datastore` los guarda en
 * `UserSettings` (Proto) y los traduce a esta clase; los valores por defecto viven aquí, una sola
 * vez, y un test de `:domain` comprueba que coinciden con los de los motores.
 *
 * Lo que afecta a la presentación viaja congelado en [SessionConfigSnapshot] (CLAUDE.md, regla 6).
 * Añadidos de la fase 1 a docs/03 §3: `numberExtraMillis` (docs/10 §46d), los parámetros de la
 * estrategia ORP configurable y el par A/B (hueco G4), el tema del lector (G4), las teclas de
 * volumen (§100b), la vibración (§101b) y el marcapasos, que docs/03 §2.3 ya congelaba.
 */
data class UserPreferences(
    // --- velocidad (docs/10 §33b, §34b, §35b) ---
    val minWpm: Int = 100,
    val maxWpm: Int = 900,
    val wpmStep: Int = 25,
    /** Sin valor en la especificación: 250 WPM, cerca de la media adulta, hasta que haya línea base. */
    val defaultWpm: Int = 250,
    // --- temporización (docs/04 §2.2) ---
    val timingMode: TimingModeId = TimingModeId.NATURAL,
    val minWordMillis: Int = 60,
    val maxWordFactor: Double = 3.0,
    val lengthWeight: Double = 0.35,
    val referenceChars: Double = 5.0,
    val syllableWeight: Double = 0.15,
    val commaExtraMillis: Int = 30,
    val semicolonExtraMillis: Int = 60,
    val periodExtraMillis: Int = 100,
    val paragraphExtraMillis: Int = 200,
    val rareWordExtraMillis: Int = 25,
    /** docs/10 §46d; 50 ms es una conjetura aprobada el 18-09-2026. */
    val numberExtraMillis: Int = 50,
    val sentenceInitialFactor: Double = 1.05,
    // --- ORP (docs/10 §40c, §41b, §42b) ---
    val orpEnabled: Boolean = false,
    val orpStrategyId: String = "PROPORTIONAL",
    val orpProportion: Double = 0.35,
    val orpCustomOffset: Int = 0,
    val orpCustomMaxIndex: Int = 5,
    val orpAbStrategyA: String = "PROPORTIONAL",
    val orpAbStrategyB: String = "GEOMETRIC",
    /** Guías verticales arriba y abajo del ancla (§42b); sin ORP no se dibujan (docs/07 §2.1). */
    val centerGuideVisible: Boolean = true,
    // --- agrupación: fase 4, aquí solo para que la sesión los congele ---
    val wordsPerFixation: Int = 1,
    val chunkingStrategyId: String = "NONE",
    val chunkTimingId: String = "NONE",
    val chunkFixedCostMillis: Int = 80,
    val fixationsPerLine: Int = 3,
    val guideLevel: Int = 3,
    // --- apariencia (docs/07 §1.2) ---
    /** Atkinson Hyperlegible Next (§109a), empaquetada el 19-09-2026. */
    val fontFamily: String = FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT,
    val fontSizeSp: Float = 34f,
    val letterSpacingEm: Float = 0f,
    val horizontalMarginDp: Int = 24,
    val readerTheme: ReaderTheme = ReaderTheme.DARK,
    val appThemeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val columnCount: Int = 1,
    val pacerEnabled: Boolean = false,
    val pacerWpm: Int? = null,
    // --- controles (docs/10 §100b, §101b) ---
    val volumeKeysAdjustWpm: Boolean = false,
    val hapticsEnabled: Boolean = true,
    // --- entrenamiento (docs/03 §3, docs/06 §6) ---
    val sessionMinutes: Int = 27,
    val comprehensionTarget: Double = 0.85,
    val comprehensionIncreaseThreshold: Double = 0.90,
    val comprehensionDecreaseThreshold: Double = 0.80,
    val increasePercent: Double = 0.05,
    val decreasePercent: Double = 0.075,
    val sessionsBeforeIncrease: Int = 3,
    /** La fórmula de velocidad efectiva está sin decidir (docs/10 §122, 🟠, fase 3). */
    val scoreFormulaId: String = "NONE",
    val questionTypeWeights: Map<QuestionType, Double> = QuestionType.entries.associateWith { it.defaultWeight },
    // --- privacidad y avanzado ---
    val remoteLlmEnabled: Boolean = false,
    val ondeviceLlmEnabled: Boolean = false,
    val gazeTrackingEnabled: Boolean = false,
    /** 1 de cada N ítems se guarda en `presentation_sample` (docs/03 §2.4). */
    val timingSampleRate: Int = 20,
    val confidenceRatingEnabled: Boolean = false,
)

/** Las fuentes del lector (docs/07 §1.2, docs/10 §109a y §110b). El id se guarda en la sesión. */
object FontFamilyId {
    const val ATKINSON_HYPERLEGIBLE_NEXT = "ATKINSON_HYPERLEGIBLE_NEXT"

    /** Monoespaciada, como condición experimental: ¿mejora el ORP si la métrica es exacta? */
    const val ATKINSON_HYPERLEGIBLE_MONO = "ATKINSON_HYPERLEGIBLE_MONO"

    /** La del sistema: la de las sesiones anteriores al 19-09-2026, y una opción más en Ajustes. */
    const val SYSTEM = "SYSTEM"
}

/**
 * Los ajustes con sus invariantes: `minWpm < maxWpm`, el WPM inicial entre los dos, paso y suelo
 * positivos, y el tope de velocidad por debajo de la que haría que el suelo de palabra igualara o
 * superara la duración base, porque ahí la renormalización de docs/04 §2.2 no tiene solución
 * (`minWordMillis < 60 000 / wpm`). Ajustes y lector pasan por aquí: lo que se guarda y lo que se
 * lee son siempre coherentes, también si un ajuste antiguo dejó de serlo al cambiar otro.
 */
fun UserPreferences.coherent(): UserPreferences {
    val floor = minWordMillis.coerceAtLeast(1)
    val max = minOf(maxWpm, (MILLIS_PER_MINUTE - 1) / floor).coerceAtLeast(2)
    val min = minWpm.coerceIn(1, max - 1)
    return copy(
        minWpm = min,
        maxWpm = max,
        defaultWpm = defaultWpm.coerceIn(min, max),
        wpmStep = wpmStep.coerceAtLeast(1),
        minWordMillis = floor,
    )
}

private const val MILLIS_PER_MINUTE = 60_000
