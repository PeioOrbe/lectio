package app.lectio.engine.strength

/**
 * Qué lectura de los discos es la de una serie (encargo §3): la carga se lee con la barra **quieta** en los soportes,
 * antes de la primera rep, y entre dos series el usuario recarga dentro del encuadre (encargo §2). Así que la lectura
 * de una serie es la última que el detector hizo entre el final de la anterior y el inicio de esta.
 *
 * Lo que **no** hace: no juzga la lectura —eso es [LoadRules]— ni comprueba que la barra estuviera quieta: que la
 * lectura sea de la barra en los soportes es cosa del detector del PC, y aquí se da por hecho.
 */
object LoadForSet {
    /**
     * La última lectura de [readings] con `previousSetEndMicros ≤ atMicros ≤ setStartMicros`; los dos extremos
     * cuentan. Sin serie anterior ([previousSetEndMicros] null), no hay límite por abajo. Con dos lecturas en el mismo
     * instante, la que va después en la lista, que es la que llegó después. null si no hay ninguna —tampoco si el
     * final de la anterior es posterior al inicio de esta, que no deja ventana—: la carga de esa serie es dudosa por
     * [LoadDoubt.NO_READING].
     */
    fun readingFor(
        readings: List<LoadReading>,
        setStartMicros: Long,
        previousSetEndMicros: Long?,
    ): LoadReading? {
        val window = (previousSetEndMicros ?: Long.MIN_VALUE)..setStartMicros
        var latest: LoadReading? = null
        for (reading in readings) {
            val notEarlier = latest == null || reading.atMicros >= latest.atMicros
            if (reading.atMicros in window && notEarlier) latest = reading
        }
        return latest
    }
}
