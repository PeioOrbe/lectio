package app.lectio.engine.orp

/**
 * Dónde dibujar una palabra para que el centro de su letra ancla caiga en el píxel del ancla
 * (docs/04 §3.2): anclar en píxeles, no en índices. La medida del glifo la hace la interfaz con
 * `TextMeasurer`; esta parte es aritmética y se prueba en JVM.
 */
class AnchorPlacement(
    /** Desplazamiento horizontal, en px, del borde izquierdo del texto. */
    val offsetPx: Float,
    /**
     * El ancla se desplazó porque la palabra se salía por un lado. Queda registrado en
     * `PresentationSample.anchorRelaxed` para poder auditarlo.
     */
    val relaxed: Boolean,
    /** La palabra entera cabe en el ancho disponible; si no, hay que partirla (docs/10 §44b). */
    val fits: Boolean,
) {
    companion object {
        /**
         * Coloca un texto de [textWidthPx] cuyo glifo ancla está centrado en [glyphCenterPx]
         * (medido desde el borde izquierdo del texto) para que ese centro caiga en [anchorXPx],
         * sin salirse de `[leftPx, rightPx]`. Un texto centrado se coloca con
         * `glyphCenterPx = textWidthPx / 2`.
         */
        fun place(
            glyphCenterPx: Float,
            textWidthPx: Float,
            anchorXPx: Float,
            leftPx: Float,
            rightPx: Float,
        ): AnchorPlacement {
            val ideal = anchorXPx - glyphCenterPx
            val fits = textWidthPx <= rightPx - leftPx
            val offset = if (fits) ideal.coerceIn(leftPx, rightPx - textWidthPx) else leftPx
            return AnchorPlacement(offset, relaxed = offset != ideal, fits = fits)
        }
    }
}
