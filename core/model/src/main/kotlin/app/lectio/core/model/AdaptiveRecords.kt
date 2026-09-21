package app.lectio.core.model

import java.time.Instant

/*
 * El estado del controlador adaptativo y el registro de cada ajuste, en Kotlin puro (docs/03 §2.7 y
 * §6). Son el espejo de `AdaptiveStateEntity` y `AdaptiveUpdateEntity` en `:core:database`;
 * `:data:sessions` traduce entre los dos. Lo que el controlador hace con esto está en docs/04 §6.
 */

/**
 * Un bucket del controlador (docs/04 §6, docs/10 §92b): el estado se lleva por perfil × familia de
 * modo × familia de género, porque leer divulgación a 500 WPM no dice nada sobre leer un texto
 * jurídico a 500 WPM, y porque diez modos por diez géneros serían cien buckets casi vacíos.
 */
data class AdaptiveBucket(
    val profileId: String,
    val modeFamily: ModeFamily,
    val genreFamily: GenreFamily,
)

/** El estado de un bucket: lo que sobrevive entre sesiones (docs/03 §2.7). */
data class AdaptiveStateRecord(
    val bucket: AdaptiveBucket,

    // --- la curva psicométrica ajustada, comprensión ≈ f(wpm) (docs/04 §6.2) ---
    /** WPM al que la comprensión predicha está en el punto medio. */
    val w50: Double,
    val slope: Double,
    /** Comprensión máxima alcanzable por este lector en este bucket. */
    val asymptote: Double,
    /** 0..1, sube con el número de observaciones. */
    val fitConfidence: Double,
    val observationCount: Int,

    val currentTargetWpm: Int,
    /** Máximo WPM con comprensión predicha ≥ objetivo. */
    val sustainableWpm: Int,
    /** El «±» de docs/07 §7.4: la estimación va con su incertidumbre, que es tan informativa como ella. */
    val sustainableWpmError: Int,
    val plateauDetected: Boolean,
    val plateauWpm: Int?,
    /**
     * Comprensión **bruta** de la última sesión válida del bucket, que es lo que lee `fallbackAdjust`
     * (docs/04 §6.3): los umbrales de subida y bajada se comparan en escala bruta (docs/10 §175a).
     * null mientras el bucket no tenga ninguna comprensión medida.
     */
    val lastComprehension: Double?,
    val consecutiveHighComprehension: Int,
    val consecutiveLowComprehension: Int,
    /**
     * Sesiones del bucket desde el último sondeo. El sondeo es «una de cada cinco sesiones» (docs/04
     * §6.5): un contador, y no la fecha que ponía docs/03 §2.7.
     */
    val sessionsSinceProbe: Int,
    /**
     * Tope impuesto por fatiga alta reiterada (docs/04 §6.4); null sin tope. Es lo único de la
     * fatiga que vive en el bucket, porque el tope se aplica a un objetivo que es del bucket. La
     * racha de tres sesiones seguidas por encima de 7 (docs/10 §137) no se guarda aquí ni en ningún
     * sitio: la fatiga es una sola serie por sesión, sin bucket, y el controlador la calcula sobre
     * `FatigueRepository.latest(3)`, como hace docs/04 §6.4.
     */
    val fatigueCap: Int?,
    val updatedAt: Instant,
)

/**
 * Un ajuste del controlador: una fila por sesión y bucket. Es el registro que hace reconstruible
 * cada decisión y del que sale la serie de la velocidad sostenible (docs/03 §6, primera fila), sin
 * recalcular nada: lo que se guarda es lo que el controlador vio y lo que decidió con ello.
 */
data class AdaptiveUpdateRecord(
    val id: String,
    val sessionId: String,
    val bucket: AdaptiveBucket,

    // --- lo observado en la sesión; nulo cuando no aportó observación (sin comprensión medida) ---
    /**
     * El WPM de la observación, en el eje de su familia de modo (docs/03 §6). En las tres familias
     * con ritmo impuesto —[ModeFamily.WORD_BY_WORD], [ModeFamily.CHUNKED] y [ModeFamily.PACED_PAGE],
     * con el marcapasos del modo `CONVENTIONAL_PACED` dentro— es el **nominal** de la sesión, que es
     * la palanca que el controlador mueve y lo que la curva relaciona con la comprensión. En
     * [ModeFamily.FREE_PAGE] es el **real** (`achievedWpm`): nadie impone ritmo y el nominal es 0,
     * así que todos los puntos caerían en x = 0. Las dos magnitudes conviven en la misma columna,
     * pero cada fila lleva su familia y la regla es función de ella: no hace falta un identificador
     * de eje aparte, como `scoreFormulaId` sí necesita `session`.
     */
    val observedWpm: Double?,
    val observedComprehensionRaw: Double?,
    val observedComprehensionCorrected: Double?,
    /** Con qué peso entró en el ajuste: menos en un sondeo, nada sin observación. */
    val observationWeight: Double,

    // --- la decisión ---
    /** Por qué se movió el objetivo: el nombre del enum del motor, como `scoreFormulaId` guarda un id. */
    val reason: String,
    val targetBefore: Int,
    val targetAfter: Int,
    val sustainableWpm: Int?,
    val sustainableWpmError: Int?,
    val fitConfidence: Double,
    val observationCount: Int,
    /** Si mandó la curva ajustada o todavía las reglas de docs/04 §6.3. */
    val curveActive: Boolean,
    val plateauDetected: Boolean,
    /** La siguiente sesión del bucket será de sondeo. */
    val probeNext: Boolean,
    /**
     * Lo que se propuso por la fatiga (docs/04 §6.4), por el nombre de cada enum del motor; vacío si
     * nada. En la base va como nombres separados por coma, como `text.cleanersDisabled`: los nombres
     * de un enum no llevan comas, y una lista corta no necesita JSON.
     */
    val fatigueAdvice: List<String>,
    /** Lo que se propuso contra la meseta (docs/04 §6.5), igual que [fatigueAdvice]; vacío si nada. */
    val plateauAdvice: List<String>,
    val recordedAt: Instant,
)
