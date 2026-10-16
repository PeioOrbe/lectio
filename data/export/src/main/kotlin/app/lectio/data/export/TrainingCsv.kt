package app.lectio.data.export

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.domain.rereadInPages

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
 *
 * `reread_in_pages` (v12, fase 11, G596), **al final**: `1` si entre el final de la lectura medida y la
 * respuesta hubo una lectura en páginas (`mode = COMFORT`) de ese mismo trozo. Una sonda así ya no mide lo
 * que se recordaba de aquella lectura sino de una relectura, y la tarjeta de retención de la app la deja
 * fuera y lo dice (decisión del usuario). **No se guarda en ninguna tabla**: se deduce de los pasos y los
 * fragmentos con `rereadInPages`, de `:domain`, que es donde la regla está escrita una sola vez; repetirla
 * aquí sería la forma de que el fichero y la pantalla acabaran diciendo cosas distintas. Una sonda sin
 * responder da `0`: no hay respuesta que una relectura pudiera tocar.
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
        "reread_in_pages",
    )

    /** [reread] es `reread_in_pages`, y lo calcula quien tiene las sesiones delante: ver [file]. */
    fun row(
        probe: RetentionProbeRecord,
        reread: Boolean,
    ): List<String> = CsvRow()
        .text(probe.id)
        .text(probe.originSessionId)
        .text(probe.originBlockId)
        .text(probe.delayBucket.name)
        .text(probe.scheduledFor.toString())
        .text(probe.notifiedAt?.toString())
        .text(probe.completedAt?.toString())
        .number(probe.score)
        .text(probe.questionSetId)
        // La de la v12, al final para no mover ninguna de las que ya leen los scripts. Ver el KDoc.
        .flag(reread)
        .build()

    /**
     * El fichero entero. Pide los pasos y los fragmentos porque `reread_in_pages` sale de ellos: de qué
     * trozo era la lectura medida, cuándo acabó y qué lecturas en páginas hubo después.
     */
    fun file(
        probes: List<RetentionProbeRecord>,
        steps: List<SessionStepRecord>,
        blocks: List<BlockRecord>,
    ): String = Csv.file(HEADER, probes.map { row(it, rereadInPages(it, steps, blocks)) })
}
