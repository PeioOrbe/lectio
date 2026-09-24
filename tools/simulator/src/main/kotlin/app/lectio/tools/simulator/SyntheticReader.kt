package app.lectio.tools.simulator

import app.lectio.engine.adaptive.CurveParams
import app.lectio.engine.adaptive.Observation
import app.lectio.engine.metrics.corrected
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Un lector sintético (docs/04 §6.5): la curva verdadera, con nombre. Es la verdad contra la que se
 * mide el motor, así que la logística se calcula aquí y no con la del motor: si el motor tuviera
 * un error en su curva, el simulador lo tiene que ver, no compartirlo.
 *
 * @property curve en escala **corregida por azar**, que es la escala de la curva de §6.2: un
 *   `A = 0,85` es un lector que, leyendo despacio, acierta el 85 % de lo que el azar no le regala
 *   —el 88,75 % bruto con cuatro opciones—, y sostener el 85 % bruto (0,80 corregido) le exige
 *   leer muy por debajo de su `w50`.
 */
data class ReaderProfile(
    val id: String,
    val description: String,
    val curve: CurveParams,
)

/**
 * Los tres perfiles del encargo, 🟦 con los valores que el encargo no fija puestos a mano:
 * - **estrecha**: `s = 30`, `w50 = 450`, el lector con una velocidad límite muy definida (§6.2);
 * - **ancha**: `s = 90`, el prior de la configuración, con `w50 = 500` para que la velocidad
 *   sostenible (329) no coincida con la del estrecho;
 * - **techo bajo**: `A = 0,85`, `w50 = 300`, `s = 40`. La anchura es la media de las otras dos
 *   redondeada hacia el estrecho, porque este perfil ya es el difícil por su techo: el objetivo
 *   corregido (0,80) queda a 0,05 de la asíntota, y ahí la sostenible se mueve `s / (A − 0,80)`
 *   = 800 WPM por cada unidad de `A`, así que ±0,01 en la asíntota son ±4 % de la sostenible.
 */
object ReaderProfiles {
    val NARROW = ReaderProfile(
        id = "estrecha",
        description = "transición estrecha: A = 0,92, w50 = 450, s = 30",
        curve = CurveParams(asymptote = 0.92, w50 = 450.0, slope = 30.0),
    )
    val WIDE = ReaderProfile(
        id = "ancha",
        description = "transición ancha: A = 0,92, w50 = 500, s = 90",
        curve = CurveParams(asymptote = 0.92, w50 = 500.0, slope = 90.0),
    )
    val LOW_CEILING = ReaderProfile(
        id = "techo-bajo",
        description = "techo bajo: A = 0,85, w50 = 300, s = 40",
        curve = CurveParams(asymptote = 0.85, w50 = 300.0, slope = 40.0),
    )

    /** Los tres, en el orden del informe. */
    val STANDARD: List<ReaderProfile> = listOf(NARROW, WIDE, LOW_CEILING)

    fun byId(id: String): ReaderProfile? = STANDARD.firstOrNull { it.id == id }
}

/** La curva de docs/04 §6.2 sobre la verdad del lector: `A / (1 + exp((w − w50) / s))`. */
object TrueCurve {
    fun comprehension(
        curve: CurveParams,
        wpm: Double,
    ): Double = curve.asymptote / (1.0 + exp((wpm - curve.w50) / curve.slope))

    /**
     * La velocidad sostenible verdadera: la fórmula de §6.2, `w50 + s · ln(A / objetivo − 1)`, sobre la
     * curva conocida. Sin recorte a 0: aquí se sabe la verdad, y con estos perfiles es positiva.
     */
    fun sustainableWpm(
        curve: CurveParams,
        targetCorrected: Double,
    ): Double = curve.w50 + curve.slope * ln(curve.asymptote / targetCorrected - 1.0)

    /**
     * La cota de información sobre la velocidad sostenible: el error típico con el que **cualquier**
     * estimador puede situar el cruce de la curva con el objetivo a partir de [items] respuestas
     * leídas todas a [readingAtWpm] (Cramér-Rao sobre una binomial, con `A` y `s` conocidos). El
     * ruido de un ítem es `√(p(1−p))` con `p` la probabilidad bruta de acierto a esa velocidad; lo
     * que un ítem leído ahí dice sobre el cruce es la pendiente de la curva ahí, `A · g · (1 − g) / s`
     * con `g = C(w) / A`, por `(1 − 1/k)` en escala bruta —el cruce se mueve con `w50` uno a uno—;
     * y el error del cruce es el del nivel dividido por la pendiente.
     *
     * La cota depende de **dónde se lee**, y por eso lleva el WPM de lectura: por defecto el propio
     * cruce, que es donde este lazo lee casi siempre, y ahí `g = objetivo / A`. En `w50` la curva es
     * más empinada (`g = 0,5`) y cada ítem informa más: 2,6 veces más en las transiciones estrecha
     * y ancha, 10,6 en el techo bajo. Con 40 sesiones × 6 ítems leídos en el cruce, una transición
     * ancha (s = 90) o un techo a 0,05 del objetivo (g ≈ 0,94, donde la curva es casi plana) dejan
     * el error típico en unos 27 WPM; los mismos 240 ítems leídos en `w50` lo dejan en 16,5 en la
     * ancha, el 5 % de su sostenible. Lo que el criterio (a) de docs/04 §6.5 tiene en contra no es
     * un límite de la información, sino el precio del diseño de lecturas que el controlador elige.
     */
    fun crossingStandardError(
        curve: CurveParams,
        targetCorrected: Double,
        items: Int,
        optionCount: Int,
        readingAtWpm: Double = sustainableWpm(curve, targetCorrected),
    ): Double {
        require(items >= 1) { "sin ítems no hay información: $items" }
        val chance = 1.0 / optionCount
        val g = comprehension(curve, readingAtWpm) / curve.asymptote
        val slopeRaw = (1.0 - chance) * curve.asymptote * g * (1.0 - g) / curve.slope
        val pRaw = chance + (1.0 - chance) * curve.asymptote * g
        return sqrt(pRaw * (1.0 - pRaw) / items) / slopeRaw
    }
}

/** Lo que deja una lectura simulada: la observación para el motor y la comprensión bruta que la produjo. */
data class Reading(
    val observation: Observation,
    val comprehensionRaw: Double,
    val hits: Int,
)

/**
 * Un lector que responde ítem a ítem (docs/04 §6.5): cada uno se acierta con la probabilidad bruta
 * `1/k + (1 − 1/k) · C(w)`, que es el ruido real de la app con cuatro opciones (docs/04 §6.1).
 * Seis ítems por sesión, la trampa aparte y sin contar (docs/06 §3.1), todos con el mismo peso:
 * la ponderación por tipo de docs/06 §6 no cambia la esperanza y sí complica la lectura de las
 * cifras. La comprensión corregida sale de `corrected(raw, k)`, la misma función que usa la
 * medida. Todo el azar viene de [random]: misma semilla, mismas respuestas.
 */
class SyntheticReader(
    val profile: ReaderProfile,
    private val random: Random,
    private val items: Int = ITEMS,
    private val optionCount: Int = OPTIONS,
) {
    init {
        require(items >= 1) { "un lector responde al menos un ítem por sesión: $items" }
        require(optionCount >= 2) { "hacen falta al menos dos opciones: $optionCount" }
    }

    /** La curva de este momento: la del perfil, o la que la deriva del escenario le ha puesto. */
    var curve: CurveParams = profile.curve
        private set

    fun driftTo(curve: CurveParams) {
        this.curve = curve
    }

    /** Probabilidad **bruta** de acertar un ítem a [wpm]: el azar más lo que la curva da de sí. */
    fun hitProbability(wpm: Double): Double {
        val chance = 1.0 / optionCount
        return chance + (1.0 - chance) * TrueCurve.comprehension(curve, wpm)
    }

    /** Una sesión: [items] respuestas binomiales al WPM leído, que es el nominal porque el simulador no renormaliza. */
    fun read(
        wpm: Int,
        probe: Boolean,
    ): Reading {
        val p = hitProbability(wpm.toDouble())
        var hits = 0
        repeat(items) { if (random.nextDouble() < p) hits++ }
        val raw = hits.toDouble() / items
        val observation = Observation(
            wpm = wpm.toDouble(),
            comprehensionCorrected = corrected(raw, optionCount),
            weight = items.toDouble(),
            probe = probe,
        )
        return Reading(observation, raw, hits)
    }

    fun trueSustainable(targetCorrected: Double): Double = TrueCurve.sustainableWpm(curve, targetCorrected)

    companion object {
        /** docs/10 §73b: seis preguntas por texto; la trampa no está entre ellas. */
        const val ITEMS = 6

        /** Cuatro opciones (docs/10 §75b). */
        const val OPTIONS = 4
    }
}
