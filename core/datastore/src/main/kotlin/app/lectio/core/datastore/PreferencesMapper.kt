package app.lectio.core.datastore

import app.lectio.core.model.AppThemeMode
import app.lectio.core.model.ComfortMargins
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.PageTurnMode
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.TimingModeId
import app.lectio.core.model.UserPreferences
import java.time.Instant

/**
 * Traducción entre el Proto y [UserPreferences]. Un campo ausente del Proto toma el valor por
 * defecto de [UserPreferences]: los valores por defecto se escriben una sola vez, allí.
 *
 * Los instantes van y vienen como epoch millis, como los de la base (`Converters`), así que la ida y
 * vuelta trunca lo que hubiera por debajo del milisegundo. No se pierde nada: los instantes que esta
 * app guarda son fechas de reloj de pared, y las medidas de duración se toman con `System.nanoTime`
 * en otro sitio (CLAUDE.md, regla 4).
 */
internal object PreferencesMapper {
    @Suppress("LongMethod", "CyclomaticComplexMethod") // un campo por línea, sin lógica
    fun toPreferences(s: UserSettings): UserPreferences {
        val d = UserPreferences()
        val n = s.natural
        return UserPreferences(
            minWpm = if (s.hasMinWpm()) s.minWpm else d.minWpm,
            maxWpm = if (s.hasMaxWpm()) s.maxWpm else d.maxWpm,
            wpmStep = if (s.hasWpmStep()) s.wpmStep else d.wpmStep,
            defaultWpm = if (s.hasDefaultWpm()) s.defaultWpm else d.defaultWpm,
            timingMode = timingMode(s) ?: d.timingMode,
            minWordMillis = if (s.hasMinWordMillis()) s.minWordMillis else d.minWordMillis,
            maxWordFactor = if (s.hasMaxWordFactor()) s.maxWordFactor else d.maxWordFactor,
            lengthWeight = if (n.hasLengthWeight()) n.lengthWeight else d.lengthWeight,
            referenceChars = if (n.hasReferenceChars()) n.referenceChars else d.referenceChars,
            syllableWeight = if (n.hasSyllableWeight()) n.syllableWeight else d.syllableWeight,
            commaExtraMillis = if (n.hasCommaExtraMillis()) n.commaExtraMillis else d.commaExtraMillis,
            semicolonExtraMillis = if (n.hasSemicolonExtraMillis()) n.semicolonExtraMillis else d.semicolonExtraMillis,
            periodExtraMillis = if (n.hasPeriodExtraMillis()) n.periodExtraMillis else d.periodExtraMillis,
            paragraphExtraMillis = if (n.hasParagraphExtraMillis()) n.paragraphExtraMillis else d.paragraphExtraMillis,
            rareWordExtraMillis = if (n.hasRareWordExtraMillis()) n.rareWordExtraMillis else d.rareWordExtraMillis,
            numberExtraMillis = if (n.hasNumberExtraMillis()) n.numberExtraMillis else d.numberExtraMillis,
            sentenceInitialFactor = if (n.hasSentenceInitialFactor()) {
                n.sentenceInitialFactor
            } else {
                d.sentenceInitialFactor
            },
            orpEnabled = if (s.hasOrpEnabled()) s.orpEnabled else d.orpEnabled,
            orpStrategyId = if (s.hasOrpStrategyId()) s.orpStrategyId else d.orpStrategyId,
            orpProportion = if (s.hasOrpProportion()) s.orpProportion else d.orpProportion,
            orpCustomOffset = if (s.hasOrpCustomOffset()) s.orpCustomOffset else d.orpCustomOffset,
            orpCustomMaxIndex = if (s.hasOrpCustomMaxIndex()) s.orpCustomMaxIndex else d.orpCustomMaxIndex,
            orpAbStrategyA = if (s.hasOrpAbStrategyA()) s.orpAbStrategyA else d.orpAbStrategyA,
            orpAbStrategyB = if (s.hasOrpAbStrategyB()) s.orpAbStrategyB else d.orpAbStrategyB,
            centerGuideVisible = if (s.hasCenterGuideVisible()) s.centerGuideVisible else d.centerGuideVisible,
            wordsPerFixation = if (s.hasWordsPerFixation()) s.wordsPerFixation else d.wordsPerFixation,
            chunkingStrategyId = if (s.hasChunkingStrategyId()) s.chunkingStrategyId else d.chunkingStrategyId,
            chunkTimingId = if (s.hasChunkTimingId()) s.chunkTimingId else d.chunkTimingId,
            chunkFixedCostMillis = if (s.hasChunkFixedCostMillis()) s.chunkFixedCostMillis else d.chunkFixedCostMillis,
            fixationsPerLine = if (s.hasFixationsPerLine()) s.fixationsPerLine else d.fixationsPerLine,
            guideLevel = if (s.hasGuideLevel()) s.guideLevel else d.guideLevel,
            fontFamily = if (s.hasFontFamily()) s.fontFamily else d.fontFamily,
            fontSizeSp = if (s.hasFontSizeSp()) s.fontSizeSp else d.fontSizeSp,
            letterSpacingEm = if (s.hasLetterSpacingEm()) s.letterSpacingEm else d.letterSpacingEm,
            horizontalMarginDp = if (s.hasHorizontalMarginDp()) s.horizontalMarginDp else d.horizontalMarginDp,
            readerTheme = readerTheme(s) ?: d.readerTheme,
            appThemeMode = appThemeMode(s) ?: d.appThemeMode,
            columnCount = if (s.hasColumnCount()) s.columnCount else d.columnCount,
            pacerEnabled = if (s.hasPacerEnabled()) s.pacerEnabled else d.pacerEnabled,
            pacerWpm = if (s.hasPacerWpm()) s.pacerWpm else d.pacerWpm,
            volumeKeysAdjustWpm = if (s.hasVolumeKeysAdjustWpm()) s.volumeKeysAdjustWpm else d.volumeKeysAdjustWpm,
            hapticsEnabled = if (s.hasHapticsEnabled()) s.hapticsEnabled else d.hapticsEnabled,
            sessionMinutes = if (s.hasSessionMinutes()) s.sessionMinutes else d.sessionMinutes,
            comprehensionTarget = if (s.hasComprehensionTarget()) s.comprehensionTarget else d.comprehensionTarget,
            comprehensionIncreaseThreshold = if (s.hasComprehensionIncreaseThreshold()) {
                s.comprehensionIncreaseThreshold
            } else {
                d.comprehensionIncreaseThreshold
            },
            comprehensionDecreaseThreshold = if (s.hasComprehensionDecreaseThreshold()) {
                s.comprehensionDecreaseThreshold
            } else {
                d.comprehensionDecreaseThreshold
            },
            increasePercent = if (s.hasIncreasePercent()) s.increasePercent else d.increasePercent,
            decreasePercent = if (s.hasDecreasePercent()) s.decreasePercent else d.decreasePercent,
            sessionsBeforeIncrease = if (s.hasSessionsBeforeIncrease()) {
                s.sessionsBeforeIncrease
            } else {
                d.sessionsBeforeIncrease
            },
            scoreFormulaId = if (s.hasScoreFormulaId()) s.scoreFormulaId else d.scoreFormulaId,
            questionTypeWeights = questionTypeWeights(s, d),
            remoteLlmEnabled = if (s.hasRemoteLlmEnabled()) s.remoteLlmEnabled else d.remoteLlmEnabled,
            // el modelo del PC (fase 9, grupo 110): tal cual; normalizar la dirección, devolver un
            // modelo en blanco al de por defecto y borrar el host al apagar es de coherent()
            remoteLlmServerUrl = if (s.hasRemoteLlmServerUrl()) s.remoteLlmServerUrl else d.remoteLlmServerUrl,
            remoteLlmModel = if (s.hasRemoteLlmModel()) s.remoteLlmModel else d.remoteLlmModel,
            remoteLlmAcceptedHost = if (s.hasRemoteLlmAcceptedHost()) {
                s.remoteLlmAcceptedHost
            } else {
                d.remoteLlmAcceptedHost
            },
            // null cuando falta, que es «nunca se confirmó»: leerlo como 0 enviaría lo leído desde 1970
            remoteLlmAcceptedAt = instant(s.remoteLlmAcceptedAtMillis, s.hasRemoteLlmAcceptedAtMillis()),
            ondeviceLlmEnabled = if (s.hasOndeviceLlmEnabled()) s.ondeviceLlmEnabled else d.ondeviceLlmEnabled,
            gazeTrackingEnabled = if (s.hasGazeTrackingEnabled()) s.gazeTrackingEnabled else d.gazeTrackingEnabled,
            timingSampleRate = if (s.hasTimingSampleRate()) s.timingSampleRate else d.timingSampleRate,
            confidenceRatingEnabled = if (s.hasConfidenceRatingEnabled()) {
                s.confidenceRatingEnabled
            } else {
                d.confidenceRatingEnabled
            },
            questionsPerBlock = if (s.hasQuestionsPerBlock()) s.questionsPerBlock else d.questionsPerBlock,
            optionCount = if (s.hasOptionCount()) s.optionCount else d.optionCount,
            chunkMinWords = if (s.hasChunkMinWords()) s.chunkMinWords else d.chunkMinWords,
            chunkMaxWords = if (s.hasChunkMaxWords()) s.chunkMaxWords else d.chunkMaxWords,
            eyeDistanceCm = if (s.hasEyeDistanceCm()) s.eyeDistanceCm else d.eyeDistanceCm,
            defaultSessionKind = defaultSessionKind(s) ?: d.defaultSessionKind,
            trainingTextId = if (s.hasTrainingTextId()) s.trainingTextId else d.trainingTextId,
            trainingCorpusFirst = if (s.hasTrainingCorpusFirst()) s.trainingCorpusFirst else d.trainingCorpusFirst,
            deferredRetentionEnabled = if (s.hasDeferredRetentionEnabled()) {
                s.deferredRetentionEnabled
            } else {
                d.deferredRetentionEnabled
            },
            // los tres que siguen valen null cuando faltan, que es además su valor por defecto: sin
            // aviso, sin apagado automático y contando las omisiones desde el principio
            deferredRetentionNotificationHour = s.deferredRetentionNotificationHour
                .takeIf { s.hasDeferredRetentionNotificationHour() },
            deferredRetentionAutoDisabledAt = instant(
                s.deferredRetentionAutoDisabledAtMillis,
                s.hasDeferredRetentionAutoDisabledAtMillis(),
            ),
            deferredRetentionSkipsCountedFrom = instant(
                s.deferredRetentionSkipsCountedFromMillis,
                s.hasDeferredRetentionSkipsCountedFromMillis(),
            ),
            // el lector cómodo (fase 11, grupo 120) y la carpeta vigilada (grupo 130)
            comfort = comfort(s, d.comfort),
            watchedFolderUri = if (s.hasWatchedFolderUri()) s.watchedFolderUri else d.watchedFolderUri,
            // un campo repetido no tiene «ausente»: vacío es nada visto, que es también el de fábrica
            watchedFolderSeen = s.watchedFolderSeenList.toSet(),
        )
    }

    @Suppress("LongMethod") // un campo por línea, sin lógica
    fun toProto(p: UserPreferences): UserSettings = userSettings {
        minWpm = p.minWpm
        maxWpm = p.maxWpm
        wpmStep = p.wpmStep
        defaultWpm = p.defaultWpm
        timingMode = if (p.timingMode == TimingModeId.CONSTANT) TimingMode.CONSTANT else TimingMode.NATURAL
        minWordMillis = p.minWordMillis
        maxWordFactor = p.maxWordFactor
        natural = naturalTiming {
            lengthWeight = p.lengthWeight
            referenceChars = p.referenceChars
            syllableWeight = p.syllableWeight
            commaExtraMillis = p.commaExtraMillis
            semicolonExtraMillis = p.semicolonExtraMillis
            periodExtraMillis = p.periodExtraMillis
            paragraphExtraMillis = p.paragraphExtraMillis
            rareWordExtraMillis = p.rareWordExtraMillis
            numberExtraMillis = p.numberExtraMillis
            sentenceInitialFactor = p.sentenceInitialFactor
        }
        orpEnabled = p.orpEnabled
        orpStrategyId = p.orpStrategyId
        orpProportion = p.orpProportion
        orpCustomOffset = p.orpCustomOffset
        orpCustomMaxIndex = p.orpCustomMaxIndex
        orpAbStrategyA = p.orpAbStrategyA
        orpAbStrategyB = p.orpAbStrategyB
        centerGuideVisible = p.centerGuideVisible
        wordsPerFixation = p.wordsPerFixation
        chunkingStrategyId = p.chunkingStrategyId
        chunkTimingId = p.chunkTimingId
        chunkFixedCostMillis = p.chunkFixedCostMillis
        fixationsPerLine = p.fixationsPerLine
        guideLevel = p.guideLevel
        fontFamily = p.fontFamily
        fontSizeSp = p.fontSizeSp
        letterSpacingEm = p.letterSpacingEm
        horizontalMarginDp = p.horizontalMarginDp
        readerTheme = readerThemeProtoOf(p.readerTheme)
        themeMode = ThemeMode.forNumber(p.appThemeMode.ordinal + 1)
        columnCount = p.columnCount
        pacerEnabled = p.pacerEnabled
        p.pacerWpm?.let { pacerWpm = it }
        volumeKeysAdjustWpm = p.volumeKeysAdjustWpm
        hapticsEnabled = p.hapticsEnabled
        sessionMinutes = p.sessionMinutes
        comprehensionTarget = p.comprehensionTarget
        comprehensionIncreaseThreshold = p.comprehensionIncreaseThreshold
        comprehensionDecreaseThreshold = p.comprehensionDecreaseThreshold
        increasePercent = p.increasePercent
        decreasePercent = p.decreasePercent
        sessionsBeforeIncrease = p.sessionsBeforeIncrease
        scoreFormulaId = p.scoreFormulaId
        questionTypeWeights.putAll(p.questionTypeWeights.mapKeys { it.key.name })
        remoteLlmEnabled = p.remoteLlmEnabled
        // los tres textos, siempre: no hay null que omitir, y "" ya dice «sin servidor» o «ninguno
        // aceptado», igual que en UserPreferences. La marca, solo si la hay, como las del grupo 100
        remoteLlmServerUrl = p.remoteLlmServerUrl
        remoteLlmModel = p.remoteLlmModel
        remoteLlmAcceptedHost = p.remoteLlmAcceptedHost
        p.remoteLlmAcceptedAt?.let { remoteLlmAcceptedAtMillis = it.toEpochMilli() }
        ondeviceLlmEnabled = p.ondeviceLlmEnabled
        gazeTrackingEnabled = p.gazeTrackingEnabled
        timingSampleRate = p.timingSampleRate
        confidenceRatingEnabled = p.confidenceRatingEnabled
        questionsPerBlock = p.questionsPerBlock
        optionCount = p.optionCount
        chunkMinWords = p.chunkMinWords
        chunkMaxWords = p.chunkMaxWords
        eyeDistanceCm = p.eyeDistanceCm
        // Por su ordinal + 1, y **solo las dos que pueden ser la sesión por defecto**: «Entrenar» ofrece
        // la completa y la corta (docs/07 §7), y `UserPreferences.coherent()` no admite otra cosa. Sin ese
        // filtro, un valor nuevo del enum —los de la fase 8, `EXPERIMENT` y `TRANSFER`— daba un número que
        // el proto no conoce y esta línea lanzaba al guardar. Nada lo guardaba hoy, porque `coherent()` lo
        // devolvía a la completa antes de llegar aquí: era un defecto **latente**, y lo encontró el test de
        // propiedad que recorre el enum entero, que es para lo que lo recorre.
        defaultSessionKind = defaultSessionOf(p.defaultSessionKind)
        // sin elegir no se escribe: ausente es «sin elegir», y un "" se leería como un texto
        p.trainingTextId?.let { trainingTextId = it }
        trainingCorpusFirst = p.trainingCorpusFirst
        deferredRetentionEnabled = p.deferredRetentionEnabled
        // lo que vale null no se escribe: así «no hay hora» y «no lo apagó la app» siguen siendo
        // ausencias en el fichero, y no un 0 que se leería como medianoche o como 1970
        p.deferredRetentionNotificationHour?.let { deferredRetentionNotificationHour = it }
        p.deferredRetentionAutoDisabledAt?.let { deferredRetentionAutoDisabledAtMillis = it.toEpochMilli() }
        p.deferredRetentionSkipsCountedFrom?.let { deferredRetentionSkipsCountedFromMillis = it.toEpochMilli() }
        // el lector cómodo, todos y siempre: no hay null que omitir. El tema va por la misma correspondencia
        // que el del lector; los márgenes y el modo de pasar página, por la suya, escrita a mano (G433)
        comfortTheme = readerThemeProtoOf(p.comfort.theme)
        comfortFont = p.comfort.font
        comfortFontSizeSp = p.comfort.fontSizeSp
        comfortLineHeightEm = p.comfort.lineHeightEm
        comfortMargins = comfortMarginsProtoOf(p.comfort.margins)
        comfortJustified = p.comfort.justified
        comfortHyphenated = p.comfort.hyphenated
        comfortPageTurn = comfortPageTurnProtoOf(p.comfort.pageTurn)
        comfortPageAnimation = p.comfort.pageAnimation
        comfortVolumeKeys = p.comfort.volumeKeys
        watchedFolderUri = p.watchedFolderUri
        // ordenados, para que el mismo conjunto dé siempre el mismo fichero
        watchedFolderSeen.addAll(p.watchedFolderSeen.sorted())
    }

    /** Los ajustes del lector cómodo; cada uno ausente toma el de fábrica de [ComfortPreferences]. */
    private fun comfort(
        s: UserSettings,
        d: ComfortPreferences,
    ): ComfortPreferences = ComfortPreferences(
        theme = readerThemeOf(s.comfortThemeValue).takeIf { s.hasComfortTheme() } ?: d.theme,
        font = if (s.hasComfortFont()) s.comfortFont else d.font,
        fontSizeSp = if (s.hasComfortFontSizeSp()) s.comfortFontSizeSp else d.fontSizeSp,
        lineHeightEm = if (s.hasComfortLineHeightEm()) s.comfortLineHeightEm else d.lineHeightEm,
        margins = comfortMarginsOf(s.comfortMargins.takeIf { s.hasComfortMargins() }) ?: d.margins,
        justified = if (s.hasComfortJustified()) s.comfortJustified else d.justified,
        hyphenated = if (s.hasComfortHyphenated()) s.comfortHyphenated else d.hyphenated,
        pageTurn = pageTurnModeOf(s.comfortPageTurn.takeIf { s.hasComfortPageTurn() }) ?: d.pageTurn,
        pageAnimation = if (s.hasComfortPageAnimation()) s.comfortPageAnimation else d.pageAnimation,
        volumeKeys = if (s.hasComfortVolumeKeys()) s.comfortVolumeKeys else d.volumeKeys,
    )

    /**
     * Epoch millis a [Instant]. **Ausente es null y no 0**: el 0 es el 1 de enero de 1970, una fecha
     * perfectamente válida, y confundirla con «no ha pasado» haría que Ajustes contara que la app apagó
     * las sondas hace medio siglo. En la confirmación del modelo del PC el daño sería peor: es el instante
     * desde el que se envían los libros leídos, y un «nunca» leído como 1970 los enviaría todos.
     */
    private fun instant(
        millis: Long,
        present: Boolean,
    ): Instant? = if (present) Instant.ofEpochMilli(millis) else null

    private fun timingMode(s: UserSettings): TimingModeId? = when (s.timingMode.takeIf { s.hasTimingMode() }) {
        TimingMode.CONSTANT -> TimingModeId.CONSTANT
        TimingMode.NATURAL -> TimingModeId.NATURAL
        else -> null
    }

    private fun readerTheme(s: UserSettings): ReaderTheme? =
        readerThemeOf(s.readerThemeValue).takeIf { s.hasReaderTheme() }

    private fun appThemeMode(s: UserSettings): AppThemeMode? =
        AppThemeMode.entries.getOrNull(s.themeModeValue - 1).takeIf { s.hasThemeMode() }

    private fun defaultSessionKind(s: UserSettings): SessionPlanKind? =
        SessionPlanKind.entries.getOrNull(s.defaultSessionKindValue - 1).takeIf { s.hasDefaultSessionKind() }

    /** Pesos guardados por nombre; los tipos que falten, o que no se reconozcan, toman el por defecto. */
    private fun questionTypeWeights(
        s: UserSettings,
        d: UserPreferences,
    ): Map<QuestionType, Double> = QuestionType.entries.associateWith { type ->
        s.questionTypeWeightsMap[type.name] ?: d.questionTypeWeights.getValue(type)
    }
}

/**
 * La sesión por defecto tal como la guarda el proto: por su ordinal + 1, y **solo la completa y la
 * corta**. Que sea el ordinal es lo que obliga a añadir cualquier clase nueva **al final** de
 * `SessionPlanKind`: intercalarla correría los números de las que ya están guardadas, y un ajuste
 * escrito antes se leería como otro. Cualquier otra clase —una sesión de un experimento, una ronda de
 * transferencia o una lectura de un texto— no es algo que «Entrenar» pueda ofrecer, así que se guarda
 * la completa, que es el valor por defecto de `UserPreferences` y lo que esa misma preferencia lee de
 * vuelta con `coherent()`.
 */
private fun defaultSessionOf(kind: SessionPlanKind): SessionKindProto = when (kind) {
    SessionPlanKind.FULL, SessionPlanKind.SHORT -> checkNotNull(SessionKindProto.forNumber(kind.ordinal + 1))
    else -> checkNotNull(SessionKindProto.forNumber(SessionPlanKind.FULL.ordinal + 1))
}

/**
 * El tema del lector de un número del proto. El orden de los enums del Proto sigue al de :core:model,
 * desplazado por el 0 sin especificar: es la correspondencia del tema del lector desde la fase 1, y la del
 * lector cómodo usa la misma, porque un tema es un tema se guarde donde se guarde. null para el 0 y para
 * un número que no conoce.
 */
private fun readerThemeOf(value: Int): ReaderTheme? = ReaderTheme.entries.getOrNull(value - 1)

/** La vuelta de [readerThemeOf]. */
private fun readerThemeProtoOf(theme: ReaderTheme): ReaderThemeProto =
    checkNotNull(ReaderThemeProto.forNumber(theme.ordinal + 1)) { "tema sin número en el proto: $theme" }

/**
 * Los márgenes del lector cómodo, valor a valor y escritos a mano en las dos direcciones, **nunca por su
 * ordinal** (G433): intercalar un margen nuevo en cualquiera de los dos enums no puede cambiar lo que dice
 * un ajuste ya guardado. null para el sin especificar y para un número que no conoce.
 */
private fun comfortMarginsOf(proto: ComfortMarginsProto?): ComfortMargins? = when (proto) {
    ComfortMarginsProto.COMFORT_MARGINS_NARROW -> ComfortMargins.NARROW
    ComfortMarginsProto.COMFORT_MARGINS_MEDIUM -> ComfortMargins.MEDIUM
    ComfortMarginsProto.COMFORT_MARGINS_WIDE -> ComfortMargins.WIDE
    else -> null
}

/** La vuelta de [comfortMarginsOf], también escrita a mano. */
private fun comfortMarginsProtoOf(margins: ComfortMargins): ComfortMarginsProto = when (margins) {
    ComfortMargins.NARROW -> ComfortMarginsProto.COMFORT_MARGINS_NARROW
    ComfortMargins.MEDIUM -> ComfortMarginsProto.COMFORT_MARGINS_MEDIUM
    ComfortMargins.WIDE -> ComfortMarginsProto.COMFORT_MARGINS_WIDE
}

/**
 * Cómo avanza el lector cómodo (v13), valor a valor y escrito a mano en las dos direcciones, como los
 * márgenes (G433). null para el sin especificar y para un número que no conoce, que se leen como el de
 * fábrica: pasar página.
 */
private fun pageTurnModeOf(proto: ComfortPageTurnProto?): PageTurnMode? = when (proto) {
    ComfortPageTurnProto.COMFORT_PAGE_TURN_PAGES -> PageTurnMode.PAGES
    ComfortPageTurnProto.COMFORT_PAGE_TURN_SCROLL -> PageTurnMode.SCROLL
    else -> null
}

/** La vuelta de [pageTurnModeOf], también escrita a mano. */
private fun comfortPageTurnProtoOf(mode: PageTurnMode): ComfortPageTurnProto = when (mode) {
    PageTurnMode.PAGES -> ComfortPageTurnProto.COMFORT_PAGE_TURN_PAGES
    PageTurnMode.SCROLL -> ComfortPageTurnProto.COMFORT_PAGE_TURN_SCROLL
}
