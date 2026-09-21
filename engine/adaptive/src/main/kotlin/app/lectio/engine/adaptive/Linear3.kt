package app.lectio.engine.adaptive

import kotlin.math.abs

/**
 * El álgebra lineal de 3 × 3 que necesita [CurveSolver]: resolver el sistema normal e invertirlo
 * para la covarianza. Matrices por filas en un `DoubleArray` de nueve, sin asignar nada más.
 */
internal object Linear3 {
    const val DIM = 3

    /** Un pivote por debajo de esta fracción del mayor elemento no es información, es redondeo. */
    private const val SINGULAR_RATIO = 1e-12

    /**
     * Resuelve `A x = b` por eliminación con pivote parcial. `null` si es singular: con
     * `priorWeight = 0` y todas las observaciones al mismo WPM, hay direcciones que los datos no
     * determinan. El umbral es relativo a la matriz: una de rango 1 deja pivotes de 1e-17 veces el
     * mayor, que no son cero pero tampoco información.
     */
    fun solve(
        matrix: DoubleArray,
        rhs: DoubleArray,
    ): DoubleArray? {
        val a = matrix.copyOf()
        val b = rhs.copyOf()
        val threshold = SINGULAR_RATIO * matrix.maxOf(::abs)
        if (!eliminate(a, b, threshold)) return null
        val x = DoubleArray(DIM)
        for (r in DIM - 1 downTo 0) {
            var s = b[r]
            for (c in r + 1 until DIM) s -= a[r * DIM + c] * x[c]
            x[r] = s / a[r * DIM + r]
        }
        return if (x.all { it.isFinite() }) x else null
    }

    /** La inversa, columna a columna; `null` si es singular. */
    fun invert(matrix: DoubleArray): DoubleArray? {
        val inverse = DoubleArray(DIM * DIM)
        for (col in 0 until DIM) {
            val unit = DoubleArray(DIM).also { it[col] = 1.0 }
            val x = solve(matrix, unit) ?: return null
            for (r in 0 until DIM) inverse[r * DIM + col] = x[r]
        }
        return inverse
    }

    /** Eliminación gaussiana con pivote parcial, en el sitio; `false` si un pivote no llega a [threshold]. */
    private fun eliminate(
        a: DoubleArray,
        b: DoubleArray,
        threshold: Double,
    ): Boolean {
        for (col in 0 until DIM) {
            var pivot = col
            for (r in col + 1 until DIM) if (abs(a[r * DIM + col]) > abs(a[pivot * DIM + col])) pivot = r
            val largest = abs(a[pivot * DIM + col])
            if (threshold <= 0.0 || largest.isNaN() || largest < threshold) return false
            if (pivot != col) swapRows(a, b, pivot, col)
            for (r in col + 1 until DIM) {
                val factor = a[r * DIM + col] / a[col * DIM + col]
                for (c in col until DIM) a[r * DIM + c] -= factor * a[col * DIM + c]
                b[r] -= factor * b[col]
            }
        }
        return true
    }

    private fun swapRows(
        a: DoubleArray,
        b: DoubleArray,
        r1: Int,
        r2: Int,
    ) {
        for (c in 0 until DIM) {
            val t = a[r1 * DIM + c]
            a[r1 * DIM + c] = a[r2 * DIM + c]
            a[r2 * DIM + c] = t
        }
        val t = b[r1]
        b[r1] = b[r2]
        b[r2] = t
    }
}
