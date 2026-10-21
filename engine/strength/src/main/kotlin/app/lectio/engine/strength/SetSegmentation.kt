package app.lectio.engine.strength

/**
 * Cierra las series por la pausa (docs/04 §9, encargo §2): reps consecutivas cuya pausa —del `end` de una al
 * `start` de la siguiente— es **menor** que la congelada en la sesión (`setClosingPauseMillis`) forman una serie;
 * una pausa igual o mayor la cierra. Lo hace la tableta y no el PC, que solo detecta reps (G780): así la pausa que
 * decidió las series es la del congelado de la sesión.
 *
 * Por construcción, una serie solo se sabe cerrada **cuando la pausa ya ha pasado**, no en su última rep: el pitido
 * de fin de serie llega con ese retraso, y la pantalla lo dice en vez de disimularlo (encargo §3). Este objeto no
 * sabe nada de eso: parte una lista de reps entera, la de la pasada del fichero. En el directo las parte
 * [LiveSegmenter] a medida que llegan, con esta misma regla, y con la promesa del PC salen las mismas series (G815):
 * el detector es uno y sus entradas, dos.
 *
 * Lo que **no** hace: no decide el ejercicio ([ExerciseVerdicts]), no descarta reps —toda rep cuenta— y no mira la
 * hora de llegada, solo los instantes del vídeo.
 */
object SetSegmentation {
    /**
     * Las series de [reps], en orden de inicio. Las reps se ordenan por su `startMicros` —dos en el mismo instante
     * quedan en el orden en que llegaron— y ninguna se pierde ni se repite: aplanar el resultado devuelve la entrada
     * ordenada. Sin reps, ninguna serie. La pausa se mide de cada rep a la anterior **en ese orden**; dos reps que se
     * solapan dan una pausa negativa, que no cierra nada.
     *
     * @param pauseMicros la pausa que cierra una serie, en micros del vídeo (`setClosingPauseMillis · 1000`).
     */
    fun segment(
        reps: List<RepObservation>,
        pauseMicros: Long,
    ): List<List<RepObservation>> {
        require(pauseMicros > 0) { "la pausa que cierra una serie tiene que durar algo: $pauseMicros µs" }
        val sets = ArrayList<MutableList<RepObservation>>()
        for (rep in reps.sortedBy { it.startMicros }) {
            val current = sets.lastOrNull()
            if (current != null && rep.startMicros - current.last().endMicros < pauseMicros) {
                current.add(rep)
            } else {
                sets.add(mutableListOf(rep))
            }
        }
        return sets
    }
}
