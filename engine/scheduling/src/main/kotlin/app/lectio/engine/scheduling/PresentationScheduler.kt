package app.lectio.engine.scheduling

/**
 * La línea temporal de un tramo de presentación (docs/02 §2.3).
 *
 * 1. **Se cuantizan instantes, no duraciones.** El instante nominal de cada ítem es la suma de las
 *    duraciones anteriores, y lo que se redondea al fotograma más cercano es ese instante. Así el
 *    error de cualquier ítem queda por debajo de medio fotograma y no crece a lo largo del bloque;
 *    redondear cada duración por separado acumula el error (a 60 Hz, 800 WPM se presentaban a 720).
 * 2. **Tiempo absoluto, no relativo.** Cada fotograma pregunta qué ítem toca en su instante, no si
 *    ya pasó la duración del actual. La deriva no se acumula.
 *
 * Un tramo empieza en [firstItem] y llega hasta el final del texto: cada salto del lector (←, →,
 * reiniciar) abre un tramo nuevo desde el ítem de destino, con las mismas duraciones (hueco G1).
 * Los instantes de este objeto son relativos al comienzo del tramo.
 *
 * @param durationsNanos duración nominal de cada ítem de todo el texto, ya renormalizada.
 * @param frameNanos periodo real de refresco del display (`Display.getMode().refreshRate`), no una
 *   constante de 60 Hz.
 */
class PresentationScheduler(
    private val durationsNanos: LongArray,
    val frameNanos: Long,
    val firstItem: Int = 0,
) {
    init {
        require(frameNanos > 0) { "periodo de fotograma no positivo: $frameNanos" }
        require(firstItem in 0..durationsNanos.size) { "el tramo empieza fuera del texto: $firstItem" }
        // con minWordMillis = 60 ms y refresco ≥ 60 Hz, cada ítem dura al menos 3 fotogramas
        for (i in firstItem until durationsNanos.size) {
            require(durationsNanos[i] >= frameNanos) {
                "ítem $i más corto que un fotograma: ${durationsNanos[i]} ns < $frameNanos ns"
            }
        }
    }

    /** Ítems del tramo. */
    val itemCount: Int = durationsNanos.size - firstItem

    /** Ítems del texto entero. */
    val totalItems: Int get() = durationsNanos.size

    /** Instantes nominales sin cuantizar (Σ duraciones anteriores): la referencia del error. */
    private val nominal = LongArray(itemCount + 1).also { a ->
        for (j in 0 until itemCount) a[j + 1] = a[j] + durationsNanos[firstItem + j]
    }

    /** Instantes ya cuantizados que se presentan; la última posición es el final del tramo. */
    private val timeline = LongArray(itemCount + 1) { j ->
        // se redondea el instante acumulado, no cada duración: el error no se acumula
        (nominal[j] + frameNanos / 2) / frameNanos * frameNanos
    }

    /** Duración total del tramo, ya cuantizada. */
    val totalNanos: Long get() = timeline[itemCount]

    /**
     * Índice (del texto entero) del ítem que debe verse en el instante [elapsedNanos] del tramo;
     * -1 si el tramo terminó. Búsqueda binaria sin asignaciones: se llama en cada fotograma.
     */
    fun indexAt(elapsedNanos: Long): Int {
        if (elapsedNanos >= timeline[itemCount] || itemCount == 0) return -1
        var lo = 0
        var hi = itemCount - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (timeline[mid] <= elapsedNanos) lo = mid else hi = mid - 1
        }
        return firstItem + lo
    }

    /**
     * El ítem que toca en un fotograma con marca [elapsedNanos]. Las marcas de vsync llegan con
     * microsegundos de ruido alrededor de los múltiplos del periodo, así que se pregunta por el
     * centro del fotograma: sin ese medio periodo, una marca que llega 50 µs antes del instante de
     * un ítem lo retrasaría un fotograma entero.
     */
    fun indexForFrame(elapsedNanos: Long): Int = indexAt(elapsedNanos + frameNanos / 2)

    /**
     * Instante nominal del ítem [item] desde el comienzo del tramo. `TimingRecorder` compara el
     * real con este y no con el cuantizado: si la línea temporal estuviera mal construida,
     * compararla consigo misma no lo detectaría.
     */
    fun nominalOnsetOf(item: Int): Long = nominal[item - firstItem]

    /** Instante cuantizado en que se presenta el ítem [item], desde el comienzo del tramo. */
    fun onsetOf(item: Int): Long = timeline[item - firstItem]

    fun nominalDurationOf(item: Int): Long = durationsNanos[item]

    /** Un tramo nuevo de las mismas duraciones, desde el ítem [item]. */
    fun from(item: Int): PresentationScheduler = PresentationScheduler(durationsNanos, frameNanos, item)
}
