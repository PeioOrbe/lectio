package app.lectio.engine.drills.field

import kotlin.math.atan
import kotlin.math.tan
import kotlinx.serialization.Serializable

/** A qué lado del punto de fijación cae un estímulo (`drill_trial.side`, por su nombre). */
enum class Side {
    LEFT,
    RIGHT,
    CENTER,
}

/**
 * La geometría del campo visual (docs/04 §8, docs/10 §115 y §117b): de grados a píxeles, con la
 * distancia ojo-pantalla y la densidad **física** del display.
 *
 * θ → `d · tan θ` milímetros → píxeles con [pxPerMm], que sale de `DisplayMetrics.xdpi / 25,4`: los
 * píxeles por milímetro de verdad, no los dp, que son una unidad de diseño y pueden estar lejos del
 * tamaño físico. La excentricidad se mide del punto de fijación al **centro** de la palabra.
 *
 * El punto de fijación va a la izquierda del centro ([fixationFraction] 🟦 0,35 del ancho) para que
 * quepa más recorrido a la derecha (§117b): la amplitud perceptiva es asimétrica, ≈ 3–4 caracteres a
 * la izquierda y ≈ 14–15 a la derecha (docs/01 §1). En un móvil de 69 mm de ancho a 35 cm, con
 * 2 mm de margen y palabras de 6 caracteres de 2 mm, caben 6,0° a la derecha y 2,6° a la izquierda;
 * con el punto en el centro serían 4,3° a cada lado.
 *
 * @param pxPerMm píxeles por milímetro horizontales, físicos.
 * @param eyeDistanceCm la distancia ojo-pantalla que introdujo el usuario (20–80 cm, docs/fase-6-diseno.md §8).
 * @param widthPx el ancho útil de la superficie del ejercicio.
 * @param marginPx el margen que no se usa a cada lado.
 * @param charWidthPx el ancho que se reserva por carácter: el avance de la letra más ancha de la
 *   fuente del ejercicio (la «m»), para que dos palabras colocadas por su centro no se pisen.
 */
@Serializable
data class FieldGeometry(
    val pxPerMm: Double,
    val eyeDistanceCm: Double,
    val widthPx: Int,
    val marginPx: Int,
    val charWidthPx: Double,
    val fixationFraction: Double = DEFAULT_FIXATION_FRACTION,
) {
    init {
        require(pxPerMm > 0.0) { "densidad no positiva: $pxPerMm px/mm" }
        require(eyeDistanceCm > 0.0) { "distancia no positiva: $eyeDistanceCm cm" }
        require(widthPx > 0 && marginPx >= 0 && 2 * marginPx < widthPx) {
            "ancho $widthPx o margen $marginPx no válidos"
        }
        require(charWidthPx > 0.0) { "ancho de carácter no positivo: $charWidthPx" }
        require(fixationFraction > 0.0 && fixationFraction < 1.0) { "punto de fijación fuera: $fixationFraction" }
    }

    /** Dónde va el punto de fijación, desde el borde izquierdo de la superficie. */
    val fixationXPx: Double get() = widthPx * fixationFraction

    private val distanceMm: Double get() = eyeDistanceCm * MM_PER_CM

    /** Milímetros en la pantalla de una excentricidad de [degrees]: `d · tan θ`. Con signo. */
    fun millimetresFor(degrees: Double): Double = distanceMm * tan(Math.toRadians(degrees))

    /** Píxeles desde el punto de fijación de una excentricidad de [degrees]. Con signo. */
    fun pxFor(degrees: Double): Double = millimetresFor(degrees) * pxPerMm

    /** Grados de una distancia de [px] píxeles desde el punto de fijación. Con signo. */
    fun degreesFor(px: Double): Double = Math.toDegrees(atan(px / pxPerMm / distanceMm))

    /** El ancho reservado para una palabra de [chars] caracteres. */
    fun wordWidthPx(chars: Int): Double = chars * charWidthPx

    /**
     * La excentricidad máxima a la que cabe el centro de una palabra de [chars] caracteres hacia
     * [side]: la que deja media palabra y el margen dentro de la superficie. 0 si no cabe ninguna.
     */
    fun maxEccentricityDeg(
        side: Side,
        chars: Int,
    ): Double {
        val half = wordWidthPx(chars) / 2
        val room = when (side) {
            Side.RIGHT -> widthPx - marginPx - half - fixationXPx
            Side.LEFT -> fixationXPx - marginPx - half
            Side.CENTER -> 0.0
        }
        return if (room <= 0.0) 0.0 else degreesFor(room)
    }

    /**
     * El ángulo que abarcan [px] píxeles centrados delante del ojo: `2·atan(px / 2d)`. Es la
     * amplitud del salto entre dos columnas separadas [px].
     */
    fun subtendedDegrees(px: Double): Double = 2 * Math.toDegrees(atan(px / 2 / pxPerMm / distanceMm))

    companion object {
        /** 🟦 El punto de fijación, a un 35 % del ancho desde la izquierda. */
        const val DEFAULT_FIXATION_FRACTION = 0.35

        private const val MM_PER_CM = 10.0
        private const val MM_PER_INCH = 25.4

        /** Píxeles por milímetro a partir de los puntos por pulgada físicos (`xdpi`). */
        fun pxPerMmFromDpi(xdpi: Double): Double = xdpi / MM_PER_INCH
    }
}
