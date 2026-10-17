package app.lectio.domain.strength

import app.lectio.engine.strength.StrengthPanel
import java.time.Clock
import java.time.Duration
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * El panel de la fuerza de las últimas semanas (fase 12, capa E, G767; docs/07 §11): lo calcula el motor
 * ([StrengthPanel.of]) con las sesiones del periodo y **todos** los pesos corporales apuntados, porque el de una sesión
 * puede ser uno de días antes o después del periodo. No se guarda nada: se vuelve a calcular cada vez que cambia lo que
 * lee —corregir una serie, apuntar un peso—.
 *
 * **`now` se toma en cada emisión**, no al suscribirse: el motor deja fuera las sesiones que empiezan después de su
 * `now`, así que una pantalla que sigue abierta mientras se graba una sesión nueva no la vería nunca. Las sesiones se
 * piden desde el principio del periodo **al empezar a recoger**, que cae antes que el de cualquier emisión posterior:
 * lo que llega de más lo deja fuera el propio motor.
 *
 * Los días, en [zone], la del sistema: «el martes» es el martes de quien entrena, no el de UTC.
 */
class ObserveStrengthPanel(
    private val history: StrengthHistory,
    private val bodyWeights: BodyWeightLog,
    private val clock: Clock,
    private val zone: ZoneId,
) {
    /** El panel de las últimas [weeks] semanas, una al menos ([StrengthPanel.DEFAULT_WEEKS] de fábrica). */
    operator fun invoke(weeks: Int = StrengthPanel.DEFAULT_WEEKS): Flow<StrengthPanel> {
        require(weeks >= 1) { "un panel de $weeks semanas no tiene periodo" }
        return flow {
            val from = clock.instant().minus(Duration.ofDays(DAYS_PER_WEEK * weeks))
            val panels = combine(history.observeSince(from), bodyWeights.observe()) { sessions, weights ->
                StrengthPanel.of(sessions, weights, zone, now = clock.instant(), weeks = weeks)
            }
            emitAll(panels)
        }
    }

    private companion object {
        const val DAYS_PER_WEEK = 7L
    }
}
