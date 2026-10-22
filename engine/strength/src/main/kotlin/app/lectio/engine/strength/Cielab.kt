package app.lectio.engine.strength

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Un color en CIELAB con el blanco D65: [l], de 0 —negro— a 100 —blanco—, y [a] y [b], los dos ejes del tono. */
internal data class Lab(
    val l: Double,
    val a: Double,
    val b: Double,
)

/**
 * Lo que hace falta de colorimetría para comparar dos colores fotografiados ([DiscColors]): de sRGB a CIELAB, y la
 * diferencia CIEDE2000 entre dos. Las dos con sus fórmulas publicadas y nada propio, así que sus números no son 🟦: lo
 * que es 🟦 es dónde se corta ([DiscColors]).
 */
internal object Cielab {
    /**
     * El color sRGB de [argb] —el alfa no cuenta— en CIELAB con el blanco D65 (IEC 61966-2-1 y CIE 15), con la luz
     * multiplicada por [light]: 1, la de la foto. Atenuar la luz es escalar la luminancia lineal **sin tocar la
     * cromaticidad** y contra el mismo blanco: el mismo papel con menos luz.
     */
    @Suppress("MagicNumber") // la matriz de sRGB a XYZ y las constantes de CIELAB, las publicadas
    fun fromArgb(
        argb: Int,
        light: Double = 1.0,
    ): Lab {
        require(light > 0.0) { "una luz de $light no deja ver ningún color" }
        val red = linear((argb shr 16) and 0xFF) * light
        val green = linear((argb shr 8) and 0xFF) * light
        val blue = linear(argb and 0xFF) * light
        val fx = labF((0.4124564 * red + 0.3575761 * green + 0.1804375 * blue) / WHITE_X)
        val fy = labF((0.2126729 * red + 0.7151522 * green + 0.0721750 * blue) / WHITE_Y)
        val fz = labF((0.0193339 * red + 0.1191920 * green + 0.9503041 * blue) / WHITE_Z)
        return Lab(l = 116 * fy - 16, a = 500 * (fx - fy), b = 200 * (fy - fz))
    }

    /**
     * La diferencia CIEDE2000 entre [first] y [second] (Sharma, Wu y Dalal, 2005), con kL = kC = kH = 1: en torno a 1,
     * lo justo que se nota a simple vista; de 30 en adelante, dos colores que nadie confunde.
     */
    @Suppress("MagicNumber") // los coeficientes publicados de CIEDE2000
    fun deltaE2000(
        first: Lab,
        second: Lab,
    ): Double {
        val meanChroma = (hypot(first.a, first.b) + hypot(second.a, second.b)) / 2
        val g = (1 - chromaWeight(meanChroma)) / 2
        val one = Primed.of(first, g)
        val two = Primed.of(second, g)
        val deltaHue = 2 * sqrt(one.c * two.c) * sin(Math.toRadians(hueDifference(one, two) / 2))
        val meanL = (one.l + two.l) / 2
        val meanC = (one.c + two.c) / 2
        val meanH = meanHue(one, two)
        val t = 1 -
            0.17 * cos(Math.toRadians(meanH - 30)) +
            0.24 * cos(Math.toRadians(2 * meanH)) +
            0.32 * cos(Math.toRadians(3 * meanH + 6)) -
            0.20 * cos(Math.toRadians(4 * meanH - 63))
        val deltaTheta = 30 * exp(-((meanH - 275) / 25).pow(2))
        val rotation = -sin(Math.toRadians(2 * deltaTheta)) * 2 * chromaWeight(meanC)
        val lightness = (two.l - one.l) / (1 + 0.015 * (meanL - 50).pow(2) / sqrt(20 + (meanL - 50).pow(2)))
        val chroma = (two.c - one.c) / (1 + 0.045 * meanC)
        val hue = deltaHue / (1 + 0.015 * meanC * t)
        return sqrt(lightness * lightness + chroma * chroma + hue * hue + rotation * chroma * hue)
    }

    /** `√(C⁷ / (C⁷ + 25⁷))`, que pesa la saturación en G y en R_T. */
    @Suppress("MagicNumber") // el 25 de CIEDE2000
    private fun chromaWeight(chroma: Double): Double = sqrt(chroma.pow(7) / (chroma.pow(7) + 25.0.pow(7)))

    /** Δh′, de −180° a 180°; 0 si alguno de los dos es un gris, que no tiene tono. */
    @Suppress("MagicNumber") // media vuelta y una vuelta
    private fun hueDifference(
        one: Primed,
        two: Primed,
    ): Double {
        val difference = two.h - one.h
        return when {
            one.c * two.c == 0.0 -> 0.0
            difference > 180 -> difference - 360
            difference < -180 -> difference + 360
            else -> difference
        }
    }

    /** H̄′, la media de los dos tonos por el lado corto de la vuelta; con un gris, la suma, como pide la fórmula. */
    @Suppress("MagicNumber") // media vuelta y una vuelta
    private fun meanHue(
        one: Primed,
        two: Primed,
    ): Double {
        val sum = one.h + two.h
        return when {
            one.c * two.c == 0.0 -> sum
            abs(one.h - two.h) <= 180 -> sum / 2
            sum < 360 -> (sum + 360) / 2
            else -> (sum - 360) / 2
        }
    }

    /** El canal sRGB de 0 a 255 en luz lineal, de 0 a 1 (IEC 61966-2-1). */
    @Suppress("MagicNumber") // la curva publicada de sRGB
    private fun linear(channel: Int): Double {
        val value = channel / 255.0
        return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
    }

    /** La f de CIELAB: la raíz cúbica, y una recta cerca del negro. */
    @Suppress("MagicNumber") // las constantes publicadas de CIELAB
    private fun labF(t: Double): Double = if (t > EPSILON) cbrt(t) else t / (3 * DELTA * DELTA) + 4.0 / 29

    /** L′, C′ y h′ —en grados, de 0 a 360— de un color, con su a* estirado por G. Un gris tiene h′ = 0. */
    private class Primed(
        val l: Double,
        val c: Double,
        val h: Double,
    ) {
        companion object {
            @Suppress("MagicNumber") // una vuelta
            fun of(
                lab: Lab,
                g: Double,
            ): Primed {
                val a = (1 + g) * lab.a
                val c = hypot(a, lab.b)
                val degrees = Math.toDegrees(atan2(lab.b, a))
                val h = when {
                    c == 0.0 -> 0.0
                    degrees < 0 -> degrees + 360
                    else -> degrees
                }
                return Primed(l = lab.l, c = c, h = h)
            }
        }
    }

    /** El blanco D65, el mismo que sale de la matriz con los tres canales a 1. */
    private const val WHITE_X = 0.95047
    private const val WHITE_Y = 1.0
    private const val WHITE_Z = 1.08883

    /** El 6/29 de CIELAB, y su cubo: por debajo, la raíz cúbica pasa a ser una recta. */
    private const val DELTA = 6.0 / 29
    private const val EPSILON = DELTA * DELTA * DELTA
}
