package app.lectio.core.model

import kotlinx.serialization.Serializable

/**
 * Copia inmutable de TODO lo que influye en la presentación (docs/03 §2.3). Si se añade un ajuste
 * nuevo, se añade aquí y se migra con un **centinela explícito** para las filas antiguas (-1,
 * `"UNKNOWN"`), nunca con el valor por defecto actual: hay que poder distinguir "estaba a 0,35"
 * de "no lo sabemos" (CLAUDE.md, regla 6).
 *
 * Añadidos de la fase 1 a docs/03 §2.3, todos desde la primera versión del esquema:
 * [numberExtraMillis] (docs/10 §46d); [orpCustomOffset], [orpCustomMaxIndex], [orpAbStrategyA],
 * [orpAbStrategyB], [readerTheme] y [lexiconId] (hueco G4); [anchorColorArgb] y [guideColorArgb]
 * (decisión del 18-09-2026); [maxWpm], [wpmStep], [hapticsEnabled], [sessionMinutes] y
 * [confidenceRatingEnabled] (auditor-datos, 19-09-2026). De la fase 3: [questionsPerBlock] y
 * [optionCount], que son lo que hace falta para volver a calcular una comprensión corregida. De la
 * fase 11 (v12, G588): [lineHeightEm], [justified], [hyphenated] y [pageTurnAnimated], que el lector
 * cómodo deja elegir y que hasta entonces eran constantes del código sin guardar. Y de la v13:
 * [continuousScroll], si el lector cómodo desplazó el texto en vez de pasar página. Sin valor por defecto,
 * como los demás: quien construye un snapshot dice lo que se pintó, y las filas anteriores llevan su
 * centinela ([LINE_HEIGHT_NOT_RECORDED] y null).
 */
@Serializable
data class SessionConfigSnapshot(
    // --- temporización (docs/04 §2.2, todos los campos de NaturalParams) ---
    val timingMode: TimingModeId,
    val minWordMillis: Int,
    /** Tope relativo: × duración base (docs/04 §2.2). */
    val maxWordFactor: Double,
    val lengthWeight: Double,
    val referenceChars: Double,
    val syllableWeight: Double,
    val commaExtraMillis: Int,
    val semicolonExtraMillis: Int,
    val periodExtraMillis: Int,
    val paragraphExtraMillis: Int,
    val rareWordExtraMillis: Int,
    val numberExtraMillis: Int,
    val sentenceInitialFactor: Double,
    /** Lista de frecuencias que decidió qué palabras eran raras: `"NONE"` sin lista (P7). */
    val lexiconId: String,
    // --- ORP ---
    val orpEnabled: Boolean,
    /** GEOMETRIC | LEFT_OF_CENTER | PROPORTIONAL | CUSTOM | AB. */
    val orpStrategyId: String,
    val orpProportion: Double?,
    val orpCustomOffset: Int?,
    val orpCustomMaxIndex: Int?,
    val orpAbStrategyA: String?,
    val orpAbStrategyB: String?,
    /** Semilla de la alternancia de la estrategia AB (docs/04 §3.1). */
    val orpAbSeed: Long?,
    // --- agrupación ---
    val wordsPerFixation: Int,
    val chunkingStrategyId: String,
    /** PROPORTIONAL | FIXED_PLUS_LINEAR (docs/04 §4.3). */
    val chunkTimingId: String,
    /** El `a` de msGrupo = a + b·caracteres. */
    val chunkFixedCostMillis: Int,
    /** Modo 5: 3 → 2 → 1 (docs/07 §2.3). */
    val fixationsPerLine: Int,
    /** 0 = sin guía … 3 = guía máxima. */
    val guideLevel: Int,
    // --- entrenamiento: umbrales del adaptativo y puntuación (docs/04 §6, docs/06 §6) ---
    val comprehensionTarget: Double,
    val comprehensionIncreaseThreshold: Double,
    val comprehensionDecreaseThreshold: Double,
    val increasePercent: Double,
    val decreasePercent: Double,
    val sessionsBeforeIncrease: Int,
    val questionTypeWeights: Map<QuestionType, Double>,
    // --- apariencia ---
    val fontFamily: String,
    val fontSizeSp: Float,
    val letterSpacingEm: Float,
    val readerTheme: ReaderTheme,
    val textColorArgb: Int,
    val backgroundColorArgb: Int,
    /** Marcador ORP: cada tema tiene el suyo (docs/07 §1.1). */
    val anchorColorArgb: Int,
    val guideColorArgb: Int,
    val horizontalMarginDp: Int,
    val centerGuideVisible: Boolean,
    val columnCount: Int,
    /** Marcapasos en lectura convencional (docs/07 §2.4). */
    val pacerEnabled: Boolean,
    val pacerWpm: Int?,
    /** 1 de cada N: afecta a qué se puede auditar después. */
    val timingSampleRate: Int,
    // --- controles y sesión (docs/07 §9): condicionan lo que el lector pudo hacer ---
    val maxWpm: Int,
    val wpmStep: Int,
    val hapticsEnabled: Boolean,
    val sessionMinutes: Int,
    val confidenceRatingEnabled: Boolean,
    // --- comprensión (fase 3): lo que hace falta para recalcular la medida años después ---
    /** Ítems que puntúan por bloque (docs/10 §77d). */
    val questionsPerBlock: Int,
    /** La *k* de la corrección por azar (docs/04 §7.1): sin ella el porcentaje corregido no se repite. */
    val optionCount: Int,
    // --- la página (fase 11, v12): lo que pinta el renglón además de la letra ---
    /**
     * El interlineado **con que se pintó**, en em (G588): 1,3 en el RSVP ([RsvpText.LINE_HEIGHT_EM]),
     * 1,55 en la página de los modos 1 y 5 ([PagedText.LINE_HEIGHT_EM]) y el que eligió el lector en la
     * cómoda ([ComfortPreferences.lineHeightEm]). **-1 = no se registró**: las filas anteriores a la v12,
     * que lo pintaban con esas mismas constantes pero no lo guardaban. El centinela no es «el de
     * siempre»: deducirlo del modo sería escribir una medida que nadie tomó.
     */
    val lineHeightEm: Float,
    /** Si el texto se pintó justificado. **null = no se registró** (filas anteriores a la v12). */
    val justified: Boolean?,
    /** Si se partieron palabras con guion al final del renglón. **null = no se registró** (anteriores a la v12). */
    val hyphenated: Boolean?,
    /**
     * Si el paso de página se animó. Solo lo hace el lector cómodo; el RSVP y la página de los modos 1 y
     * 5 guardan false, que es lo que hacen. **null = no se registró** (filas anteriores a la v12).
     */
    val pageTurnAnimated: Boolean?,
    // --- cómo se avanza por el texto (v13) ---
    /**
     * Si el texto corrió en **desplazamiento continuo** en vez de pasar página: solo puede hacerlo el lector
     * cómodo, con [ComfortPreferences.pageTurn] en [PageTurnMode.SCROLL]. El RSVP y la página de los modos 1
     * y 5 guardan false, que es lo que hacen: no desplazan nada. **null = no se registró**: las filas
     * anteriores a la v13. Las cómodas de entonces pasaban página, porque no había otra forma, pero eso es
     * deducirlo, y el centinela no deduce (mismo argumento que [lineHeightEm]).
     */
    val continuousScroll: Boolean?,
) {
    companion object {
        /**
         * Congela [prefs] para una sesión que empieza. [lexiconId] sale del léxico en uso y
         * [orpAbSeed] de quien sortea la alternancia; los parámetros de las estrategias que no
         * están en uso se guardan igual, porque definen lo que la sesión *habría* hecho con ellas.
         */
        @Suppress("LongMethod") // un argumento por campo del snapshot, sin lógica
        fun of(
            prefs: UserPreferences,
            lexiconId: String,
            orpAbSeed: Long?,
        ): SessionConfigSnapshot = SessionConfigSnapshot(
            timingMode = prefs.timingMode,
            minWordMillis = prefs.minWordMillis,
            maxWordFactor = prefs.maxWordFactor,
            lengthWeight = prefs.lengthWeight,
            referenceChars = prefs.referenceChars,
            syllableWeight = prefs.syllableWeight,
            commaExtraMillis = prefs.commaExtraMillis,
            semicolonExtraMillis = prefs.semicolonExtraMillis,
            periodExtraMillis = prefs.periodExtraMillis,
            paragraphExtraMillis = prefs.paragraphExtraMillis,
            rareWordExtraMillis = prefs.rareWordExtraMillis,
            numberExtraMillis = prefs.numberExtraMillis,
            sentenceInitialFactor = prefs.sentenceInitialFactor,
            lexiconId = lexiconId,
            orpEnabled = prefs.orpEnabled,
            orpStrategyId = prefs.orpStrategyId,
            orpProportion = prefs.orpProportion,
            orpCustomOffset = prefs.orpCustomOffset,
            orpCustomMaxIndex = prefs.orpCustomMaxIndex,
            orpAbStrategyA = prefs.orpAbStrategyA,
            orpAbStrategyB = prefs.orpAbStrategyB,
            orpAbSeed = orpAbSeed,
            wordsPerFixation = prefs.wordsPerFixation,
            chunkingStrategyId = prefs.chunkingStrategyId,
            chunkTimingId = prefs.chunkTimingId,
            chunkFixedCostMillis = prefs.chunkFixedCostMillis,
            fixationsPerLine = prefs.fixationsPerLine,
            guideLevel = prefs.guideLevel,
            comprehensionTarget = prefs.comprehensionTarget,
            comprehensionIncreaseThreshold = prefs.comprehensionIncreaseThreshold,
            comprehensionDecreaseThreshold = prefs.comprehensionDecreaseThreshold,
            increasePercent = prefs.increasePercent,
            decreasePercent = prefs.decreasePercent,
            sessionsBeforeIncrease = prefs.sessionsBeforeIncrease,
            questionTypeWeights = prefs.questionTypeWeights,
            fontFamily = prefs.fontFamily,
            fontSizeSp = prefs.fontSizeSp,
            letterSpacingEm = prefs.letterSpacingEm,
            readerTheme = prefs.readerTheme,
            textColorArgb = prefs.readerTheme.textArgb,
            backgroundColorArgb = prefs.readerTheme.backgroundArgb,
            anchorColorArgb = prefs.readerTheme.anchorArgb,
            guideColorArgb = prefs.readerTheme.guideArgb,
            horizontalMarginDp = prefs.horizontalMarginDp,
            centerGuideVisible = prefs.centerGuideVisible,
            columnCount = prefs.columnCount,
            pacerEnabled = prefs.pacerEnabled,
            pacerWpm = prefs.pacerWpm,
            timingSampleRate = prefs.timingSampleRate,
            maxWpm = prefs.maxWpm,
            wpmStep = prefs.wpmStep,
            hapticsEnabled = prefs.hapticsEnabled,
            sessionMinutes = prefs.sessionMinutes,
            confidenceRatingEnabled = prefs.confidenceRatingEnabled,
            questionsPerBlock = prefs.questionsPerBlock,
            optionCount = prefs.optionCount,
            // lo que pinta el RSVP, que no son ajustes sino constantes del código: una palabra sola no
            // se justifica, no se parte, no pasa página y no se desplaza
            lineHeightEm = RsvpText.LINE_HEIGHT_EM,
            justified = false,
            hyphenated = false,
            pageTurnAnimated = false,
            continuousScroll = false,
        )

        /** El centinela de [lineHeightEm] en las filas anteriores a la v12: no se registró. */
        const val LINE_HEIGHT_NOT_RECORDED: Float = -1f
    }
}

/**
 * La letra del RSVP que no es un ajuste: el interlineado de la palabra, en em del tamaño congelado. Vive
 * aquí, y no en el lector, por lo mismo que [PagedText]: la pinta `readerTextStyle` (`:feature:reader`) y
 * la congela [SessionConfigSnapshot.of], y los dos tienen que decir lo mismo desde un solo sitio.
 */
object RsvpText {
    /** El interlineado de la palabra: el tamaño × 1,3. */
    const val LINE_HEIGHT_EM: Float = 1.3f
}
