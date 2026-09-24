package app.lectio.domain

import java.time.Instant
import java.time.ZoneId

/**
 * Qué hacer con la exportación automática de hoy, y **por qué** cuando la respuesta es que no.
 *
 * Un booleano bastaría para decidir, pero no para contarlo: en Ajustes → Datos, «no había nada nuevo
 * que copiar» y «hoy ya se copió» describen situaciones distintas, y «no se ha copiado nunca» es una
 * tercera que conviene que se vea. Decir el motivo que no es hace creer que la app hizo algo que no hizo.
 */
sealed interface DailyExportDecision {
    /** Toca: hay datos nuevos y hoy todavía no se ha copiado. */
    data object Export : DailyExportDecision

    /** No hay nada en la base: la app está recién instalada. */
    data object NothingToExport : DailyExportDecision

    /** Hay datos, pero ninguno nuevo desde la última copia. */
    data class NoNewActivity(val lastExportAt: Instant) : DailyExportDecision

    /** Hoy ya se copió. Vuelve a mirar mañana. */
    data class AlreadyToday(val lastExportAt: Instant) : DailyExportDecision
}

/**
 * La copia automática diaria de `lectio-full.json` (docs/10 §24c, docs/03 §5.1): decide si hoy toca.
 *
 * **«Diaria» es por día del calendario y no por 24 horas rodantes**, y la diferencia se nota: quien
 * entrena a las 21:00 un día y a las 19:00 el siguiente tendría la segunda sesión sin copiar hasta
 * un tercer día, porque no habrían pasado 24 h desde la copia anterior. Un día con actividad tiene
 * que acabar copiado, y con el calendario acaba.
 *
 * Por lo mismo, el día es el **local** y no el UTC: para quien usa la app, «hoy» es su día.
 *
 * Esta clase no exporta nada: solo decide. Lo que escribe es [DataExporter], y quien anota el
 * resultado lo hace **después** de que la escritura termine bien ([ExportStateStore]).
 */
class DecideDailyExport(
    private val state: ExportStateStore,
    private val zone: ZoneId,
) {
    suspend operator fun invoke(now: Instant): DailyExportDecision {
        val activity = state.lastActivityAt()
        val last = state.lastSuccessfulExportAt()
        return when {
            activity == null -> DailyExportDecision.NothingToExport
            // Nunca se ha copiado y hay datos: toca, sea la hora que sea.
            last == null -> DailyExportDecision.Export
            // El orden de los dos siguientes importa: si hoy ya se copió, se dice eso aunque además
            // no haya nada nuevo, que es lo normal —copiar deja la actividad por detrás de la copia—.
            // Al revés, el motivo sonaría a que la app lleva un día sin verte.
            sameLocalDay(last, now) -> DailyExportDecision.AlreadyToday(last)
            !activity.isAfter(last) -> DailyExportDecision.NoNewActivity(last)
            else -> DailyExportDecision.Export
        }
    }

    private fun sameLocalDay(
        a: Instant,
        b: Instant,
    ): Boolean = a.atZone(zone).toLocalDate() == b.atZone(zone).toLocalDate()
}
