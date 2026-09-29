package app.lectio.data.export

import app.lectio.core.model.TransferTestRecord

/**
 * `transfers.csv`: una fila por prueba de transferencia (docs/03 §5; `transfer_test`, la v10).
 *
 * **`matched` vacío no es un `0`**, y es la columna en la que la nulabilidad del paquete se gana el
 * sueldo. Vacío significa «no había con qué equiparar» —es la primera prueba de ese número y no tiene
 * anterior, y entonces `reference_segment_id` va vacío también—; `0` significa que los dos trozos
 * **no** cumplieron las tolerancias de docs/08 §4.2 con las de aquel día. Un `0` no invalida la
 * prueba: dice que la comparación con la anterior es más débil, porque cuando ningún texto cumple se
 * usa el más cercano y la fila lo dice. Los dos casos se analizan distinto, y un `0` en lugar del
 * vacío haría creer que la equiparación se intentó y falló cuando no había con qué intentarla.
 *
 * **Ni comprensión ni WPM**, que es lo primero que se viene a buscar aquí: el resultado de la prueba
 * es el de **su paso**, en `steps.csv` por `(session_id, step_index)`. Con las dos casas, una podría
 * contradecir a la otra. La regla 2 se cumple por la vía limpia: esta fila no lleva ninguna de las dos
 * columnas en vez de llevar una sola.
 *
 * **Ni fecha propia**: la de la prueba es el `started_at` de su sesión (`sessions.csv`), que es quien
 * la fecha. El eje de la serie de docs/08 §4.3 sale de ese cruce y no de este fichero.
 *
 * `probe` es **1..4** de las seis pruebas de docs/08 §4.1 —1 RSVP con texto nuevo, 2 texto
 * convencional, 3 género no entrenado, 4 texto difícil—, así que **contar filas aquí no cuenta las
 * seis**: la 5 y la 6 no son lecturas, son ventanas de retención de estas mismas y cada una tiene ya
 * su sitio —la de 10 minutos como un paso con `delay_bucket = MIN_10` en `steps.csv`, la de 24 h como
 * una sonda en `probes.csv`—. Cuál de las cuatro es el juez del proyecto lo dice docs/08 §4.2 y **el
 * diccionario no lo repite**: la app no avisa de cuál es la clave para no provocar un esfuerzo extra
 * solo en esa, y un `README` que lo dijera se leería antes de la siguiente prueba.
 *
 * `difficulty_delta` y `length_ratio` son los de **aquel momento** y no se pueden recalcular: la
 * dificultad de un trozo se puede volver a calcular con otra versión de la fórmula, y entonces la
 * diferencia que se midió aquel día ya no sale. Es el mismo motivo por el que la sesión congela la
 * dificultad de su texto.
 */
object TransferCsv {
    val HEADER = listOf(
        "transfer_test_id",
        "session_id",
        "step_index",
        "probe",
        "text_id",
        "segment_id",
        "reference_segment_id",
        "difficulty_delta",
        "length_ratio",
        "matched",
    )

    fun row(test: TransferTestRecord): List<String> = CsvRow()
        .text(test.id)
        .text(test.sessionId)
        .int(test.stepIndex)
        .int(test.probe)
        .text(test.textId)
        .text(test.segmentId)
        .text(test.referenceSegmentId)
        .number(test.difficultyDelta)
        .number(test.lengthRatio)
        .flag(test.matched)
        .build()

    fun file(tests: List<TransferTestRecord>): String = Csv.file(HEADER, tests.map { row(it) })
}
