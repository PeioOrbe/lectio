package app.lectio.domain

import java.time.Instant

/**
 * La actividad de varias bases como una sola (fase 12, docs/09 G712): el instante más reciente de todas, o null si
 * ninguna tiene nada.
 *
 * Existe porque «hubo actividad» decide si hoy se escribe la copia diaria (docs/10 §24c), y hasta la fase 12 solo se
 * miraba `lectio.db`: un día en que solo se entrenara fuerza no habría tenido copia, y lo grabado ese día solo estaría
 * en la tableta. Con esto cada base aporta su fuente y la copia sale si cualquiera de las dos escribió algo.
 *
 * Null de una fuente es «esa base no tiene nada», no un cero ni el 1970: no cuenta para el máximo (docs/00 P1).
 */
class LatestActivity(private vararg val sources: LastActivitySource) : LastActivitySource {
    override suspend fun lastActivityAt(): Instant? = sources.mapNotNull { it.lastActivityAt() }.maxOrNull()
}
