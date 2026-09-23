package app.lectio.domain

import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.SessionRecord
import app.lectio.engine.adaptive.FatigueCap
import app.lectio.engine.adaptive.FatigueSample
import java.time.Instant

/*
 * La fatiga que el controlador lee al cerrar cada sesión (docs/04 §6.4): las muestras, cuántas y
 * hasta cuándo. La leen igual `ApplySessionOutcome` y `ReconstructAdaptiveState`, y por eso vive
 * aparte y una sola vez.
 */

/** Las dos escalas que el motor lee de un informe de fatiga (docs/04 §6.4). */
fun FatigueReportRecord.toSample(): FatigueSample = FatigueSample(visualFatigue, mentalFatigue)

/**
 * Cuántos informes de fatiga recientes necesita el controlador: las tres últimas modulan (docs/04
 * §6.4) y seis dicen si la fatiga sube (§6.5).
 */
const val FATIGUE_HISTORY: Int = 2 * FatigueCap.RECENT_SESSIONS

/**
 * Hasta cuándo cuenta la fatiga que había al cerrar [session]: el instante de su informe ([own]), o
 * su cierre si no lo tuvo; `null` si sigue abierta. Lo que se rellenó después es de otra sesión
 * posterior, y el ajuste de esta no puede depender de ello.
 */
fun fatigueCutoff(
    session: SessionRecord,
    own: FatigueReportRecord?,
): Instant? = own?.recordedAt ?: session.endedAt

/**
 * La fatiga que había al cerrar [session] (docs/04 §6.4): de [reports], en cualquier orden, los
 * rellenados hasta [fatigueCutoff], y de ellos los últimos [FATIGUE_HISTORY], en orden cronológico.
 * Es **la** regla, escrita una vez: la aplican `ApplySessionOutcome` al cerrar (sobre lo que la
 * consulta ya acotó a ese corte) y `ReconstructAdaptiveState` al rehacer el historial (sobre todos).
 * Sin el corte en el cierre, una sesión aplicada tarde —el lector salió de su fatiga sin guardar y
 * la siguiente se cerró antes que el barrido— modulaba su objetivo con la fatiga de la de después,
 * y la reconstrucción, que sí cortaba, no lo repetía.
 */
fun recentFatigueAt(
    reports: List<FatigueReportRecord>,
    session: SessionRecord,
    own: FatigueReportRecord?,
): List<FatigueReportRecord> {
    val cutoff = fatigueCutoff(session, own) ?: return emptyList()
    return reports.filter { !it.recordedAt.isAfter(cutoff) }.sortedBy { it.recordedAt }.takeLast(FATIGUE_HISTORY)
}

/**
 * Las muestras de fatiga en la forma que el controlador exige: [recent] en orden cronológico y,
 * si la sesión que se cierra tiene informe ([own]), el suyo **el último** y una sola vez, esté o no
 * ya entre los recientes. El controlador comprueba que el último del historial sea el de la sesión.
 */
fun fatigueSamples(
    recent: List<FatigueReportRecord>,
    own: FatigueReportRecord?,
): List<FatigueSample> {
    val others = recent.filter { it.sessionId != own?.sessionId }.map { it.toSample() }
    return if (own == null) others else others.takeLast(FATIGUE_HISTORY - 1) + own.toSample()
}
