package app.lectio.core.model

/**
 * Los ajustes de la fuerza (fase 12), con sus valores de fábrica: **la única fuente** de esos valores, como
 * `UserPreferences` lo es de los de la lectura. Se guardan en su propio fichero de DataStore,
 * `strength_settings.pb`, y no en `UserSettings` (docs/09 G759): es una excepción a la convención de
 * `CLAUDE.md`, con el mismo par que la convención pide —el ajuste y su congelado, [StrengthConfigSnapshot]—.
 *
 * Casi todos los números son conjeturas 🟦 puestas a mano para arrancar (encargo §9, docs/01 §2.20): se
 * revisan con las diez sesiones del criterio de la fase. Los tres umbrales de las dudas, sobre todo, no tienen
 * todavía ninguna escala medida detrás: las confianzas las dará el detector de la capa C (G777).
 *
 * El vídeo se pide por sus **lados largo y corto**, sin orientación: la orientación la decide la tableta en el
 * trípode, y lo que de verdad dé la cámara va al congelado, no lo pedido (G778).
 *
 * El emparejamiento con el PC —su dirección y su token— no está aquí: llega con la capa B, que es la que lo usa
 * (G766), y el token, cifrado como pide doc. 10 §26c.
 */
data class StrengthPreferences(
    val setClosingPauseMillis: Int = 15_000,
    val exerciseDoubtThreshold: Double = 0.80,
    val repDoubtThreshold: Double = 0.80,
    /**
     * El umbral de la carga 🟦 (capa C2a). La confianza del PC en la carga es una **probabilidad**: con 0,80, una de
     * cada cinco lecturas «seguras» justo en el umbral podría estar mal, y el criterio 1 de la fase pide cero cargas
     * mal leídas entre las seguras en unas cien. El mismo umbral vale para arrastrar una carga (`LoadOrigin.CARRIED`):
     * la de la raíz del tramo por el producto de «los mismos discos» hasta ella, que también es una probabilidad del
     * mismo detector de que la carga dada sea la buena. Se
     * guarda en un campo nuevo de `strength_settings.pb` —el de antes era de la lectura por color, otra escala
     * (G777)—, así que toda tableta toma este en la sesión siguiente.
     */
    val loadDoubtThreshold: Double = 0.95,
    val maxRestDoubts: Int = 3,
    val reconciliationToleranceMillis: Int = 2_000,
    val barWeightKg: Double = 20.0,
    /** Vacía no se guarda nunca: el inventario de fábrica son los cuatro pesos, dos de cada (encargo §2). */
    val discs: List<DiscSpec> = DEFAULT_DISCS,
    val bodyWeightValidityDays: Int = 7,
    val oneRmFormulaId: String = StrengthDefinitions.EPLEY_V1,
    val videoLongSidePx: Int = 1920,
    val videoShortSidePx: Int = 1080,
    val videoFps: Int = 30,
    val videoBitrateBps: Int = 8_000_000,
) {
    /**
     * Los ajustes con sus invariantes, como `UserPreferences.coherent()`: cada número dentro de
     * [StrengthLimits], y el inventario con sentido —pesos positivos, cuentas de 0 a [StrengthLimits.MAX_DISC_COUNT],
     * medidas dentro de lo que un disco puede medir o null—. Un inventario vacío vuelve al de fábrica: sin discos
     * no se puede leer ninguna carga, y eso no lo elige nadie. Dos entradas del mismo peso se quedan en la
     * primera: el detector busca un color por peso.
     *
     * Lo que está fuera de rango se acota y no se descarta, salvo una medida de disco imposible, que pasa a null:
     * una medida acotada sería una medida inventada.
     */
    fun coherent(): StrengthPreferences = copy(
        setClosingPauseMillis = setClosingPauseMillis.coerceIn(StrengthLimits.SET_PAUSE_MILLIS),
        exerciseDoubtThreshold = threshold(exerciseDoubtThreshold, DEFAULT.exerciseDoubtThreshold),
        repDoubtThreshold = threshold(repDoubtThreshold, DEFAULT.repDoubtThreshold),
        loadDoubtThreshold = threshold(loadDoubtThreshold, DEFAULT.loadDoubtThreshold),
        maxRestDoubts = maxRestDoubts.coerceIn(StrengthLimits.MAX_REST_DOUBTS),
        reconciliationToleranceMillis = reconciliationToleranceMillis.coerceIn(StrengthLimits.RECONCILIATION_MILLIS),
        barWeightKg = barWeightKg.takeIf { it.isFinite() }?.coerceIn(StrengthLimits.BAR_KG) ?: DEFAULT.barWeightKg,
        discs = coherentDiscs(discs),
        bodyWeightValidityDays = bodyWeightValidityDays.coerceIn(StrengthLimits.BODY_WEIGHT_VALIDITY_DAYS),
        oneRmFormulaId = oneRmFormulaId.takeIf { it in ONE_RM_FORMULAS } ?: StrengthDefinitions.EPLEY_V1,
        // El corto nunca mayor que el largo: dos lados cruzados se ordenan, no se inventan.
        videoLongSidePx = maxOf(videoLongSidePx, videoShortSidePx).coerceIn(StrengthLimits.VIDEO_LONG_SIDE_PX),
        videoShortSidePx = minOf(videoLongSidePx, videoShortSidePx).coerceIn(StrengthLimits.VIDEO_SHORT_SIDE_PX),
        videoFps = videoFps.coerceIn(StrengthLimits.VIDEO_FPS),
        videoBitrateBps = videoBitrateBps.coerceIn(StrengthLimits.VIDEO_BITRATE_BPS),
    )

    /**
     * Lo que congela una sesión al empezar: las reglas, de los ajustes **ya coherentes**, y el vídeo, de lo que de
     * verdad dio la cámara ([capture], G778). [repDefinitionId] no es un ajuste: es la definición de rep con la que
     * se analiza ([StrengthDefinitions.REP_V1] mientras sea la única).
     */
    fun snapshot(
        capture: CaptureFormat,
        repDefinitionId: String = StrengthDefinitions.REP_V1,
    ): StrengthConfigSnapshot = coherent().let { p ->
        StrengthConfigSnapshot(
            setClosingPauseMillis = p.setClosingPauseMillis,
            repDefinitionId = repDefinitionId,
            exerciseDoubtThreshold = p.exerciseDoubtThreshold,
            repDoubtThreshold = p.repDoubtThreshold,
            loadDoubtThreshold = p.loadDoubtThreshold,
            maxRestDoubts = p.maxRestDoubts,
            reconciliationToleranceMillis = p.reconciliationToleranceMillis,
            barWeightKg = p.barWeightKg,
            discs = p.discs,
            bodyWeightValidityDays = p.bodyWeightValidityDays,
            oneRmFormulaId = p.oneRmFormulaId,
            cameraLens = capture.lens,
            videoWidth = capture.widthPx,
            videoHeight = capture.heightPx,
            videoFps = capture.fps,
            videoBitrateBps = capture.bitrateBps,
        )
    }

    companion object {
        /** La cámara frontal, para que la pantalla mire al usuario desde el trípode (encargo §2). */
        const val FRONT_LENS = "FRONT"

        /** Las fórmulas del 1RM que el motor conoce. Un id que no esté aquí vuelve a la de Epley. */
        val ONE_RM_FORMULAS: Set<String> = setOf(StrengthDefinitions.EPLEY_V1)

        /** Los discos del usuario (encargo §2): dos de cada peso, sin color ni medidas hasta que los mida. */
        val DEFAULT_DISCS: List<DiscSpec> = listOf(20.0, 15.0, 10.0, 5.0).map { kg ->
            DiscSpec(weightKg = kg, count = 2, colorName = "", colorArgb = null, diameterMm = null, thicknessMm = null)
        }

        private val DEFAULT = StrengthPreferences()

        /** Un umbral que no es un número vuelve al de fábrica; uno fuera de rango, se acota. */
        private fun threshold(
            value: Double,
            factory: Double,
        ): Double = value.takeIf { it.isFinite() }?.coerceIn(StrengthLimits.DOUBT_THRESHOLD) ?: factory

        private fun coherentDiscs(discs: List<DiscSpec>): List<DiscSpec> {
            val kept = discs
                .filter { it.weightKg.isFinite() && it.weightKg in StrengthLimits.DISC_KG }
                .distinctBy { it.weightKg }
                .map { disc ->
                    disc.copy(
                        count = disc.count.coerceIn(0, StrengthLimits.MAX_DISC_COUNT),
                        colorName = disc.colorName.trim(),
                        diameterMm = disc.diameterMm?.takeIf { it in StrengthLimits.DISC_DIAMETER_MM },
                        thicknessMm = disc.thicknessMm?.takeIf { it in StrengthLimits.DISC_THICKNESS_MM },
                    )
                }
            return kept.ifEmpty { DEFAULT_DISCS }
        }
    }
}

/**
 * Los límites de [StrengthPreferences.coherent], en un solo sitio para que la pantalla de configuración
 * construya sus controles con los mismos números (como `ChunkSizeLimits`).
 */
object StrengthLimits {
    val SET_PAUSE_MILLIS = 5_000..60_000
    val DOUBT_THRESHOLD = 0.50..0.99
    val MAX_REST_DOUBTS = 0..10
    val RECONCILIATION_MILLIS = 500..10_000
    val BAR_KG = 5.0..40.0
    val BODY_WEIGHT_VALIDITY_DAYS = 1..60
    val VIDEO_LONG_SIDE_PX = 640..3840
    val VIDEO_SHORT_SIDE_PX = 360..2160
    val VIDEO_FPS = 15..60
    val VIDEO_BITRATE_BPS = 1_000_000..40_000_000

    /**
     * Un peso corporal que se puede apuntar 🟦 (G824). No es un ajuste ni se acota: un peso fuera de aquí no se apunta,
     * porque un peso acotado sería un peso inventado, y una medida no se inventa.
     */
    val BODY_WEIGHT_KG = 30.0..250.0

    /** Un disco de más de 50 kg no es de un gimnasio de casa; uno de 0 no es un disco. */
    val DISC_KG = 0.25..50.0
    const val MAX_DISC_COUNT = 8
    val DISC_DIAMETER_MM = 100..600
    val DISC_THICKNESS_MM = 5..120
}
