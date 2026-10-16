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
            // Una marca de un día posterior a hoy no es de fiar —el reloj estaba adelantado al copiar, o
            // se cambió la fecha a mano— y se trata como si no hubiera marca: ya se sabe que hay datos.
            // Sin esta rama, cada pasada daría NoNewActivity hasta que el reloj la alcanzara, y la marca
            // solo se reescribe al copiar, así que esos días con actividad no acabarían copiados
            // (docs/03 §5.1). Va después de AlreadyToday: una marca futura del mismo día local es hoy.
            last.isAfter(now) -> DailyExportDecision.Export
            !activity.isAfter(last) -> DailyExportDecision.NoNewActivity(last)
            else -> DailyExportDecision.Export
        }
    }

    private fun sameLocalDay(
        a: Instant,
        b: Instant,
    ): Boolean = a.atZone(zone).toLocalDate() == b.atZone(zone).toLocalDate()
}

/**
 * Qué hizo la copia diaria en esta pasada. Dos casos y no uno, porque «no tocaba» y «tocaba y esto es
 * lo que salió» son las dos cosas que Ajustes → Datos tiene que poder distinguir.
 */
sealed interface DailyExportReport {
    /** No tocaba, con el motivo de [DecideDailyExport]. Nada se ha escrito y nada se ha anotado. */
    data class NotNeeded(val decision: DailyExportDecision) : DailyExportReport

    /** Tocaba y se intentó. El resultado dice si hay copia y, si no la hay, por qué. */
    data class Attempted(val outcome: DailyBackupOutcome) : DailyExportReport
}

/**
 * La copia automática diaria de punta a punta (docs/03 §5.1 punto 2, docs/10 §24c): decidir, escribir
 * y anotar, **en ese orden y solo en ese orden**.
 *
 * Por qué existe además de [DecideDailyExport]: la regla que de verdad protege los datos es que la
 * marca se anote **después** de que la escritura termine bien, y una regla de orden no se puede
 * garantizar en dos clases que no se conocen. Aquí sí, y de una forma que el compilador sostiene: el
 * único instante que llega a [DailyExportMark.recordSuccessfulExport] es el
 * [DailyBackupOutcome.Copied.completedAt] que devuelve quien escribió los bytes. Este caso de uso
 * recibe [Instant] para decidir el día, pero **ese** instante no se anota nunca, y un intento que
 * falló no produce ningún `Copied` del que sacar otro.
 *
 * **La zona se recibe una vez y se usa dos**: para el día del calendario de la decisión y para el día
 * del nombre del fichero. Con dos zonas distintas, la copia del día 26 podría llamarse «25».
 *
 * **Espera a la puerta de la presentación antes de escribir** ([PresentationGate], docs/02 §2.3). El
 * volcado lee las dos bases enteras —`presentation_sample` incluida— y escribe megabytes: es CPU y
 * entrada y salida que se le quitan a una línea temporal medida con `System.nanoTime`, y un fotograma
 * perdido por eso se anotaría como un fallo de timing. [PresentationGate.awaitIdle] va **después** de
 * decidir —si no toca copiar no se espera a nadie— y justo antes de [DailyBackupStore.write]. Si
 * WorkManager para el trabajo mientras espera, la cancelación sale por aquí sin escribir ni anotar, y
 * la pasada siguiente vuelve a ver que toca. Lo que no hace: cancelar una copia ya empezada si después
 * se abre una lectura; la pasada es breve y se anota como cualquier otra.
 *
 * La puerta llega por constructor y **sin valor por defecto**, como los puertos de la capa C: un sitio
 * que construya esto sin decidir qué puerta mira no compila.
 *
 * **Lo que esto no hace: dispararse.** Quién lo llama cada día es WorkManager, y ese trabajador no es
 * de esta pieza. Tampoco reintenta: si sale [DailyBackupOutcome.Failed], la marca se queda como
 * estaba y la siguiente pasada vuelve a ver que hoy toca. Eso es el reintento.
 */
class RunDailyExport(
    private val state: ExportStateStore,
    private val exporter: DataExporter,
    private val backups: DailyBackupStore,
    private val zone: ZoneId,
    private val gate: PresentationGate,
) {
    private val decide = DecideDailyExport(state, zone)

    suspend operator fun invoke(now: Instant): DailyExportReport {
        val decision = decide(now)
        if (decision !is DailyExportDecision.Export) return DailyExportReport.NotNeeded(decision)
        // Con alguien presentando, se espera a que salga: la copia no corre mientras se mide un tiempo.
        gate.awaitIdle()
        val outcome = backups.write(now.atZone(zone).toLocalDate()) { out ->
            // El mismo volcado que `lectio-full.json` de la exportación manual: mismo contenido, otro
            // nombre (docs/03 §5). `writeTo` no cierra el flujo; lo cierra quien lo abrió.
            exporter.writeTo(out, ExportFormat.FULL_JSON)
        }
        // La única rama que anota, y con el instante del propio resultado.
        if (outcome is DailyBackupOutcome.Copied) state.recordSuccessfulExport(outcome.completedAt)
        return DailyExportReport.Attempted(outcome)
    }
}
