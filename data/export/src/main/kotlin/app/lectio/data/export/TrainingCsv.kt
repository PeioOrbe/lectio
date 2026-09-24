package app.lectio.data.export

import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.RetentionProbeRecord

/**
 * `fatigue.csv`: el parte de fatiga de cada sesión (docs/03 §5).
 *
 * **Tres de sus cinco escalas pueden estar vacías, y por motivos distintos que importan**: la
 * dificultad percibida y la concentración no se preguntan en la sesión corta (docs/07 §7.2), y la
 * subvocalización solo se pregunta en los modos que presentan una palabra o un grupo cada vez
 * (docs/10 §135d). Un cero ahí diría «no la noté», que es una respuesta que nadie dio.
 *
 * `seconds_since_session_end` está porque un parte rellenado tres horas después vale menos que uno
 * rellenado al terminar, y quien analice esto tiene que poder ponderarlo o descartarlo. No se
 * descarta aquí: el criterio es de quien analiza, no del exportador.
 */
object FatigueCsv {
    val HEADER = listOf(
        "session_id",
        "visual_fatigue",
        "mental_fatigue",
        "perceived_difficulty",
        "concentration",
        "subvocalization",
        "note",
        "recorded_at",
        "seconds_since_session_end",
    )

    fun row(report: FatigueReportRecord): List<String> = CsvRow()
        .text(report.sessionId)
        .int(report.visualFatigue)
        .int(report.mentalFatigue)
        .int(report.perceivedDifficulty)
        .int(report.concentration)
        .int(report.subvocalization)
        .text(report.note)
        .text(report.recordedAt.toString())
        .long(report.secondsSinceSessionEnd)
        .build()

    fun file(reports: List<FatigueReportRecord>): String = Csv.file(HEADER, reports.map { row(it) })
}

/**
 * `probes.csv`: las sondas de retención diferida programadas, respondidas **o no** (v8, fase 7).
 *
 * **No estaba en la lista de docs/03 §5** porque esa lista se escribió antes de que existiera la
 * tabla, y se añade por una razón concreta: **la sonda que nunca se respondió no está en ningún otro
 * sitio**. Sus respuestas viven en `answers.csv`, sí, pero una fila con `completed_at` vacío es una
 * cita a la que el lector no acudió, y esa es justo la que no aparece si solo se exportan las
 * respuestas. Analizar la retención a 24 h con lo que se contestó, sin saber cuántas se pidieron, es
 * mirar solo a los supervivientes y concluir que la memoria aguanta mejor de lo que aguanta.
 *
 * `notified_at` separa dos abandonos que se parecen y no son lo mismo: la sonda que avisó y no se
 * contestó, y la que nunca llegó a avisar —el aviso no salió, o el sistema lo retuvo—. La primera
 * dice algo del lector; la segunda, de la app.
 *
 * `scheduled_for` es el instante **pedido**, contado desde el fin de la lectura. El retraso real se
 * calcula contra `completed_at`, igual que en `answers.csv`, y también aquí la etiqueta
 * (`delay_bucket`) es el plan y no la medida.
 */
object ProbeCsv {
    val HEADER = listOf(
        "probe_id",
        "origin_session_id",
        "origin_block_id",
        "delay_bucket",
        "scheduled_for",
        "notified_at",
        "completed_at",
        "score",
        "question_set_id",
    )

    fun row(probe: RetentionProbeRecord): List<String> = CsvRow()
        .text(probe.id)
        .text(probe.originSessionId)
        .text(probe.originBlockId)
        .text(probe.delayBucket.name)
        .text(probe.scheduledFor.toString())
        .text(probe.notifiedAt?.toString())
        .text(probe.completedAt?.toString())
        .number(probe.score)
        .text(probe.questionSetId)
        .build()

    fun file(probes: List<RetentionProbeRecord>): String = Csv.file(HEADER, probes.map { row(it) })
}
