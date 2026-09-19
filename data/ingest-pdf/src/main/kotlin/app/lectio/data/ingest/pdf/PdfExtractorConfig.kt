package app.lectio.data.ingest.pdf

/**
 * Umbrales de la extracción de PDF (docs/05 §2.1). Están juntos, con sus valores por defecto, para
 * poder ajustarlos contra los fixtures de docs/05 §7 sin buscar constantes por el código.
 */
data class PdfExtractorConfig(
    /**
     * Hueco horizontal entre dos glifos visibles, en múltiplos del tamaño de la fuente, a partir
     * del cual el renglón se parte en dos líneas. El espacio entre palabras de un texto justificado
     * rara vez pasa de 0,6 veces el cuerpo, y el corredor entre dos columnas mide 1,5 cuerpos o
     * más: con este umbral, en un PDF a dos columnas cada renglón da dos líneas y el limpiador de
     * columnas (§3.6) puede reordenarlas.
     */
    val lineGapFactor: Float = 1.5f,
    /**
     * Diferencia de línea base, en múltiplos del tamaño de la fuente, que abre un trozo nuevo
     * aunque la fuente no cambie. Una llamada de nota volada (§3.8) sube un tercio del cuerpo; la
     * línea base de un renglón normal no se mueve.
     */
    val baselineShiftFactor: Float = 0.15f,
    /** Diferencia de tamaño de fuente, en puntos, que abre un trozo nuevo. */
    val fontSizeTolerancePt: Float = 0.1f,
    /**
     * Bytes del documento que PdfBox guarda en memoria antes de pasar a un fichero temporal en la
     * caché (docs/05 §2.1, «PDF muy grande»). Un libro de 500 páginas pesa decenas de megas, y el
     * montón de un móvil modesto no da para tenerlo entero.
     */
    val mainMemoryBytes: Long = 16_777_216L, // 16 MiB
)
