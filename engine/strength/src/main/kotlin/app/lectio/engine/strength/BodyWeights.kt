package app.lectio.engine.strength

import app.lectio.core.model.BodyWeightRecord
import java.time.Duration
import java.time.Instant

/**
 * El peso corporal vigente de una sesión (G716): la carga de las dominadas y la que entra en su tonelaje. No se
 * guarda en la serie, porque se apunta a mano y aparte, y se deriva aquí de las entradas de `body_weight`.
 *
 * Un peso vale para las sesiones que **empiezan** a `bodyWeightValidityDays` días de él o menos (7 🟦 de fábrica,
 * congelado en la sesión), **antes o después** (G716): amplía hacia atrás el «7 días desde que se apunta» del
 * encargo para que apuntarlo al terminar de entrenar cuente. Fuera de ese plazo, la carga de las dominadas dice «sin
 * introducir» y su tonelaje no se calcula (encargo §3).
 *
 * Los instantes son de reloj de pared y no del vídeo (docs/09 G719): `startedAt` de la sesión y `recordedAt` de la
 * entrada. Lo que **no** hace: no promedia pesos ni interpola entre dos; elige uno, el que se apuntó más cerca.
 */
object BodyWeights {
    /**
     * La entrada de [entries] más cercana en el tiempo a [sessionStart], antes o después, si está a [validityDays] días
     * o menos; null si ninguna lo está. A igual distancia, la anterior, que es lo que ya se sabía al empezar; con dos
     * en el mismo instante, la última de la lista.
     */
    fun validFor(
        sessionStart: Instant,
        entries: List<BodyWeightRecord>,
        validityDays: Int,
    ): BodyWeightRecord? {
        require(validityDays >= 0) { "un peso no vale un número negativo de días: $validityDays" }
        val validity = Duration.ofDays(validityDays.toLong())
        var nearest: BodyWeightRecord? = null
        for (entry in entries) {
            if (distance(sessionStart, entry) > validity) continue
            if (nearest == null || preferred(entry, nearest, sessionStart)) nearest = entry
        }
        return nearest
    }

    /** Si [entry] vale antes que [current]: más cerca del inicio, o igual de cerca y no después. */
    private fun preferred(
        entry: BodyWeightRecord,
        current: BodyWeightRecord,
        sessionStart: Instant,
    ): Boolean {
        val byDistance = distance(sessionStart, entry).compareTo(distance(sessionStart, current))
        return byDistance < 0 || (byDistance == 0 && entry.recordedAt <= current.recordedAt)
    }

    private fun distance(
        sessionStart: Instant,
        entry: BodyWeightRecord,
    ): Duration = Duration.between(sessionStart, entry.recordedAt).abs()
}
